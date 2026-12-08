"""Распознавание русского текста на телефоне: модель EasyOCR cyrillic_g2 (Apache 2.0) → ONNX.

ML Kit на телефоне знает только латиницу, поэтому строки, которые он нашёл, дочитывает эта модель:
VGG-свёртки → два двунаправленных LSTM → CTC по 205 символам (кириллица, латиница, цифры, знаки).
Вход: серое изображение строки высотой 64, яркость (x/255 − 0.5)/0.5, ширина любая.
Выход: вероятности символов по столбцам [T, 205]; 0 — «пусто» (CTC).

PyTorch не нужен: веса читаются прямо из .pth (zip с pickle), сеть собирается из операций ONNX.
BatchNorm вливается в свёртки; порядок вентилей LSTM переставляется из PyTorch (i, f, g, o) в ONNX (i, o, f, c).

    python3 -I tools/ocr/export_cyrillic.py <cyrillic_g2.pth> <out.onnx>

Веса: https://github.com/JaidedAI/EasyOCR/releases/download/v1.6.1/cyrillic_g2.zip (md5 19f85f43d9128a89ac21b8d6a06973fe).
"""
import io
import pickle
import sys
import zipfile

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

CHARACTERS = (
    "0123456789!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~ €₽"
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
    "АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя"
    "ЂђЃѓЄєІіЇїЈјЉљЊњЋћЌќЎўЏџҐґҒғҚқҮүҲҳҶҷӀӏӢӣӨөӮӯ"
)


def load_pth(path):
    """state_dict из .pth нового формата (zip) без PyTorch."""
    z = zipfile.ZipFile(path)
    root = z.namelist()[0].split("/")[0]
    dtypes = {"FloatStorage": np.float32, "HalfStorage": np.float16, "LongStorage": np.int64, "IntStorage": np.int32}

    class Storage:
        def __init__(self, key, dtype):
            self.key, self.dtype = key, dtype

    def rebuild(storage, offset, size, stride, *rest):
        data = np.frombuffer(z.read(f"{root}/data/{storage.key}"), dtype=storage.dtype)
        if not size:
            return data[offset:offset + 1].reshape(())
        itemsize = data.itemsize
        return np.lib.stride_tricks.as_strided(
            data[offset:], shape=tuple(size), strides=tuple(s * itemsize for s in stride)
        ).copy()

    class Unpickler(pickle.Unpickler):
        def find_class(self, module, name):
            if module == "torch._utils" and name == "_rebuild_tensor_v2":
                return rebuild
            if module == "collections" and name == "OrderedDict":
                import collections
                return collections.OrderedDict
            if module == "torch" and name.endswith("Storage"):
                return name
            raise pickle.UnpicklingError(f"неожиданный объект в весах: {module}.{name}")

        def persistent_load(self, pid):
            _, storage_type, key, _location, _numel = pid
            return Storage(key, dtypes[storage_type])

    state = Unpickler(io.BytesIO(z.read(f"{root}/data.pkl"))).load()
    return {k.removeprefix("module."): v for k, v in state.items()}


def build(state):
    nodes, inits = [], []

    def const(name, arr):
        inits.append(numpy_helper.from_array(np.ascontiguousarray(arr), name))
        return name

    def conv(x, idx, bn=None, kernel=3, pad=1):
        w = state[f"FeatureExtraction.ConvNet.{idx}.weight"].astype(np.float32)
        b = state.get(f"FeatureExtraction.ConvNet.{idx}.bias")
        b = np.zeros(w.shape[0], np.float32) if b is None else b.astype(np.float32)
        if bn is not None:
            g = state[f"FeatureExtraction.ConvNet.{bn}.weight"]
            beta = state[f"FeatureExtraction.ConvNet.{bn}.bias"]
            mean = state[f"FeatureExtraction.ConvNet.{bn}.running_mean"]
            var = state[f"FeatureExtraction.ConvNet.{bn}.running_var"]
            k = g / np.sqrt(var + 1e-5)
            w = w * k[:, None, None, None]
            b = (b - mean) * k + beta
        out = f"conv{idx}"
        nodes.append(helper.make_node(
            "Conv", [x, const(f"w{idx}", w), const(f"b{idx}", b.astype(np.float32))], [out],
            kernel_shape=[kernel, kernel], pads=[pad] * 4, strides=[1, 1],
        ))
        relu = f"relu{idx}"
        nodes.append(helper.make_node("Relu", [out], [relu]))
        return relu

    def pool(x, name, kh, kw):
        nodes.append(helper.make_node("MaxPool", [x], [name], kernel_shape=[kh, kw], strides=[kh, kw]))
        return name

    x = conv("image", 0)
    x = pool(x, "pool1", 2, 2)
    x = conv(x, 3)
    x = pool(x, "pool2", 2, 2)
    x = conv(x, 6)
    x = conv(x, 8)
    x = pool(x, "pool3", 2, 1)
    x = conv(x, 11, bn=12)
    x = conv(x, 14, bn=15)
    x = pool(x, "pool4", 2, 1)
    x = conv(x, 18, kernel=2, pad=0)  # [1, 256, 3, T]

    # AdaptiveAvgPool((None, 1)) по высоте → [1, 256, T] → [T, 1, 256] для LSTM.
    nodes.append(helper.make_node("ReduceMean", [x], ["feat"], axes=[2], keepdims=0))
    nodes.append(helper.make_node("Transpose", ["feat"], ["seq"], perm=[2, 0, 1]))

    def reorder(m, h):
        i, f, g, o = np.split(m, 4, axis=0)
        return np.concatenate([i, o, f, g], axis=0)

    def bilstm(x, n):
        p = f"SequenceModeling.{n}"
        h = state[f"{p}.rnn.weight_hh_l0"].shape[1]
        W = np.stack([reorder(state[f"{p}.rnn.weight_ih_l0{s}"], h) for s in ("", "_reverse")])
        R = np.stack([reorder(state[f"{p}.rnn.weight_hh_l0{s}"], h) for s in ("", "_reverse")])
        B = np.stack([
            np.concatenate([reorder(state[f"{p}.rnn.bias_ih_l0{s}"], h), reorder(state[f"{p}.rnn.bias_hh_l0{s}"], h)])
            for s in ("", "_reverse")
        ])
        y = f"lstm{n}"
        nodes.append(helper.make_node(
            "LSTM", [x, const(f"W{n}", W.astype(np.float32)), const(f"R{n}", R.astype(np.float32)), const(f"B{n}", B.astype(np.float32))],
            [y], hidden_size=h, direction="bidirectional",
        ))
        # Y: [T, 2, 1, H] → [T, 1, 2, H] → [T, 1, 2H]
        nodes.append(helper.make_node("Transpose", [y], [f"{y}_t"], perm=[0, 2, 1, 3]))
        nodes.append(helper.make_node("Reshape", [f"{y}_t", const(f"shape{n}", np.array([0, 0, -1], np.int64))], [f"{y}_r"]))
        lw = state[f"{p}.linear.weight"].T.astype(np.float32)
        lb = state[f"{p}.linear.bias"].astype(np.float32)
        nodes.append(helper.make_node("MatMul", [f"{y}_r", const(f"lw{n}", lw)], [f"{y}_m"]))
        nodes.append(helper.make_node("Add", [f"{y}_m", const(f"lb{n}", lb)], [f"ctx{n}"]))
        return f"ctx{n}"

    x = bilstm("seq", 0)
    x = bilstm(x, 1)
    pw = state["Prediction.weight"].T.astype(np.float32)
    pb = state["Prediction.bias"].astype(np.float32)
    nodes.append(helper.make_node("MatMul", [x, const("pw", pw)], ["pred_m"]))
    nodes.append(helper.make_node("Add", ["pred_m", const("pb", pb)], ["pred"]))
    nodes.append(helper.make_node("Squeeze", ["pred", const("axis_b", np.array([1], np.int64))], ["logits"]))
    nodes.append(helper.make_node("Softmax", ["logits"], ["probs"], axis=1))

    graph = helper.make_graph(
        nodes, "cyrillic_ocr",
        [helper.make_tensor_value_info("image", TensorProto.FLOAT, [1, 1, 64, "width"])],
        [helper.make_tensor_value_info("probs", TensorProto.FLOAT, ["steps", pw.shape[1]])],
        inits,
    )
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid("", 17)], producer_name="porcia")
    model.ir_version = 8
    onnx.checker.check_model(model)
    return model


def main():
    state = load_pth(sys.argv[1])
    classes = state["Prediction.weight"].shape[0]
    assert classes == len(CHARACTERS) + 1, (classes, len(CHARACTERS))
    model = build(state)
    onnx.save(model, sys.argv[2])
    print("сохранено", sys.argv[2], "классов", classes)


if __name__ == "__main__":
    main()
