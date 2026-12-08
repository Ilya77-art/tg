"""Визуальная половина распознавания еды: SigLIP 2 → LiteRT (.tflite) для телефона.

Вход модели: float32 [1, S, S, 3], RGB 0..255 (снимок уже уменьшен до S×S целиком, без обрезки).
Нормировка пикселей (×1/127.5 − 1) встроена в модель. Выход: вектор снимка длиной 1 (L2), [1, D].
Веса 8-битные (dynamic range): модель вчетверо меньше исходной, на процессоре в 5 раз быстрее float16,
а ответы почти те же — на проверке Food-101 точность по справочнику 91,2% против 91,3%.

GitHub не принимает файлы больше 100 МБ, поэтому модель лежит в app/models частями по 90 МБ.
В APK модели нет: телефон скачивает части из репозитория по адресу, закреплённому за коммитом
(FoodModelSource в app/.../data/vision/FoodModel.kt). После новой выгрузки: закоммитить части,
запушить и вписать в FoodModelSource новый коммит, размеры и SHA-256 (тест FoodModelStoreTest сверит).

Запуск (нужны keras-hub, tensorflow; модель скачивается через kagglehub):

    KERAS_BACKEND=tensorflow python3 tools/vision/export_model.py siglip2_large_patch16_256
"""
import glob
import json
import os
import sys

os.environ.setdefault("KERAS_BACKEND", "tensorflow")
os.environ.setdefault("TF_CPP_MIN_LOG_LEVEL", "3")

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
OUT_DIR = os.path.join(REPO, "app/models")
NAME = "food_vision.tflite"
PART = 90 * 1024 * 1024


def preset_dir(name):
    if os.path.isdir(name):
        return name
    import kagglehub
    return kagglehub.model_download(f"keras/siglip/keras/{name}")


def main():
    import keras
    import keras_hub
    import tensorflow as tf

    preset = preset_dir(sys.argv[1])
    conv = json.load(open(os.path.join(preset, "image_converter.json")))["config"]
    size = conv["image_size"][0]
    scale = np.array(conv["scale"], np.float32).reshape(1, 1, 1, 3)
    offset = np.array(conv["offset"], np.float32).reshape(1, 1, 1, 3)
    backbone = keras_hub.models.SigLIPBackbone.from_preset(preset)

    pixels = keras.Input((size, size, 3), batch_size=1, name="pixels")
    x = keras.layers.Rescaling(scale, offset=offset)(pixels)
    e = backbone.vision_encoder({"images": x})
    e = keras.layers.UnitNormalization(axis=-1, name="embedding")(e)
    model = keras.Model(pixels, e)

    work = os.path.join("/tmp", "food_vision.savedmodel")
    model.export(work, format="tf_saved_model")
    converter = tf.lite.TFLiteConverter.from_saved_model(work)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    blob = converter.convert()

    os.makedirs(OUT_DIR, exist_ok=True)
    for old in glob.glob(os.path.join(OUT_DIR, NAME + ".part*")):
        os.remove(old)
    for i in range(0, len(blob), PART):
        with open(os.path.join(OUT_DIR, f"{NAME}.part{i // PART:02d}"), "wb") as f:
            f.write(blob[i:i + PART])
    print(f"{NAME}: {len(blob) / 1e6:.1f} МБ, вход {size}×{size}, частей {(len(blob) + PART - 1) // PART}")


if __name__ == "__main__":
    main()
