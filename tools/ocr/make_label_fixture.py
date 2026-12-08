"""Тестовый «снимок этикетки» для IngredientsOcrTest: состав в колонке, ниже — пищевая ценность и срок годности.

    python3 -I tools/ocr/make_label_fixture.py <font.ttf> <out.jpg> <out.lines.tsv>

Текст переносится по ширине колонки (с переносом по слогам в одном месте), снимок слегка повёрнут,
размыт, зашумлён и сжат в JPEG. Рамки строк — как их дал бы ML Kit: четыре угла по часовой стрелке
(в .tsv: x0 y0 x1 y1 x2 y2 x3 y3), впритык к буквам.
"""
import io
import math
import random
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

LINES = [
    "Состав: молоко нормализованное, сахар, наполни-",
    "тель «Клубника» (клубника, вода, сахар, загусти-",
    "тель модифицированный крахмал Е1422, пектин,",
    "регулятор кислотности лимонная кислота, ароматизатор",
    "натуральный, краситель кармин), закваска. Может",
    "содержать следы арахиса и кунжута.",
    "",
    "Пищевая ценность в 100 г: белки 2,8 г, жиры 2,5 г,",
    "углеводы 14,1 г. Энергетическая ценность 90 ккал.",
    "Хранить при температуре от +2 до +6 °С.",
]


def main():
    font_path, out_png, out_tsv = sys.argv[1:4]
    rnd = random.Random(11)
    font = ImageFont.truetype(font_path, 34)
    asc, desc = font.getmetrics()
    W, H = 1400, 900
    img = Image.new("L", (W, H), 238)
    draw = ImageDraw.Draw(img)
    x0, y = 90, 80
    boxes = []
    for text in LINES:
        if not text:
            y += 40
            continue
        draw.text((x0, y), text, font=font, fill=35)
        b = draw.textbbox((x0, y), text, font=font)
        boxes.append((text, (b[0], y, b[2], y + asc + desc)))
        y += asc + desc + 10
    angle = 2.0
    img = img.rotate(angle, resample=Image.BICUBIC, center=(W / 2, H / 2), fillcolor=238)
    img = img.filter(ImageFilter.GaussianBlur(0.7))
    noise = np.random.default_rng(rnd.randint(0, 10**6)).normal(0, 5, (H, W))
    img = Image.fromarray(np.clip(np.asarray(img, np.float32) + noise, 0, 255).astype(np.uint8))
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=80)
    open(out_png, "wb").write(buf.getvalue())
    # PIL поворачивает против часовой стрелки: точку (x, y) переводим тем же поворотом.
    a = math.radians(angle)
    cx, cy = W / 2, H / 2

    def rot(x, y):
        dx, dy = x - cx, y - cy
        return cx + dx * math.cos(a) + dy * math.sin(a), cy - dx * math.sin(a) + dy * math.cos(a)

    with open(out_tsv, "w", encoding="utf-8") as f:
        for text, (l, t, r, b) in boxes:
            pts = [rot(l, t), rot(r, t), rot(r, b), rot(l, b)]
            f.write(" ".join(f"{v:.1f}" for p in pts for v in p) + "\t" + text + "\n")


if __name__ == "__main__":
    main()
