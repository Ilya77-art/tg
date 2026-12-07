"""Текстовая половина распознавания еды: описания блюд → матрица для телефона.

Модель «картинка — текст» (SigLIP 2) сравнивает снимок с описаниями блюд. Текстовую часть модели
на телефон не берём: описания известны заранее, их векторы считаются здесь один раз и кладутся
в assets. На телефоне работает только визуальная часть (см. export_model.py).

Запуск (нужны keras-hub, tensorflow, numpy; модель скачивается через kagglehub):

    KERAS_BACKEND=tensorflow python3 tools/vision/build_embeddings.py siglip2_large_patch16_256

Формат app/src/main/assets/models/food_text.bin (little-endian):
    "PTXT", версия int32 = 1, размерность int32, строк int32, scale float32, bias float32,
    длина int32 + UTF-8 с id блюда по строке на каждую строку матрицы, затем матрица float16.
Вероятность блюда = sigmoid(scale · cos(снимок, описание) + bias), по лучшему описанию.
Строки с id «_nonfood» — описания того, что едой не является (кот, экран, документ).
"""
import os
import struct
import sys

os.environ.setdefault("KERAS_BACKEND", "tensorflow")
os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "3")

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
PROMPTS = os.path.join(HERE, "photo_prompts.tsv")
FOODS = os.path.join(REPO, "app/src/main/assets/foods.tsv")
OUT = os.path.join(REPO, "app/src/main/assets/models/food_text.bin")

# Шаблоны подписи: вектор описания — среднее по ним (так ответ меньше зависит от формулировки).
TEMPLATES = [
    "a photo of {}.",
    "a photo of {}, a type of food.",
    "{}",
    "a close-up photo of {} on a plate.",
]


def prompt_rows():
    rows = []
    for line in open(PROMPTS, encoding="utf-8"):
        if not line.strip() or line.startswith("#"):
            continue
        fid, desc = line.rstrip("\n").split("\t")
        rows.append((fid, [d.strip() for d in desc.split("|") if d.strip()]))
    return rows


def catalog_ids():
    ids = set()
    for line in open(FOODS, encoding="utf-8"):
        if line.strip() and not line.startswith("#"):
            ids.add(line.split("\t", 1)[0])
    return ids


def preset_dir(name):
    if os.path.isdir(name):
        return name
    import kagglehub
    return kagglehub.model_download(f"keras/siglip/keras/{name}")


def main():
    import keras_hub
    import tensorflow as tf

    rows = prompt_rows()
    known = catalog_ids()
    # «_nonfood» и другие служебные группы начинаются с «_»: их нет в справочнике.
    unknown = [fid for fid, _ in rows if fid not in known and not fid.startswith("_")]
    if unknown:
        sys.exit(f"нет в foods.tsv: {unknown}")

    preset = preset_dir(sys.argv[1])
    backbone = keras_hub.models.SigLIPBackbone.from_preset(preset)
    pre = keras_hub.models.SigLIPPreprocessor.from_preset(preset)
    pre.image_converter = None

    def embed(texts):
        p = pre({"images": None, "prompts": tf.constant(texts)})
        e = np.asarray(backbone.get_text_embeddings(p["token_ids"]))
        return e / np.linalg.norm(e, axis=1, keepdims=True)

    ids, vectors = [], []
    for fid, descs in rows:
        for d in descs:
            e = embed([t.format(d) for t in TEMPLATES]).mean(0)
            vectors.append(e / np.linalg.norm(e))
            ids.append(fid)
    matrix = np.stack(vectors).astype(np.float16)

    head = backbone.siglip_head
    scale = float(np.exp(np.asarray(head.logit_scale)))
    bias = float(np.asarray(head.logit_bias))

    names = "\n".join(ids).encode("utf-8")
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "wb") as f:
        f.write(b"PTXT")
        f.write(struct.pack("<iiiff", 1, matrix.shape[1], matrix.shape[0], scale, bias))
        f.write(struct.pack("<i", len(names)))
        f.write(names)
        f.write(matrix.astype("<f2").tobytes())
    print(f"{OUT}: {matrix.shape[0]} описаний, {len(set(ids))} блюд, dim {matrix.shape[1]}, "
          f"scale {scale:.4f}, bias {bias:.4f}")


if __name__ == "__main__":
    main()
