"""Склеивает несколько скриншотов в одну полосу: одна картинка вместо семи — меньше токенов на просмотр.

python3 tools/shots_grid.py /tmp/out.png app/build/screens/light/01_diary.png app/build/screens/light/01f_past_day.png
Нужен Pillow: python3 -m pip install --user pillow
"""
import sys

from PIL import Image

out, files = sys.argv[1], sys.argv[2:]
height = 1100
images = [Image.open(f).convert("RGB") for f in files]
images = [i.resize((int(i.width * height / i.height), height)) for i in images]
grid = Image.new("RGB", (sum(i.width for i in images) + 10 * (len(images) - 1), height), "white")
x = 0
for i in images:
    grid.paste(i, (x, 0))
    x += i.width + 10
grid.save(out)
