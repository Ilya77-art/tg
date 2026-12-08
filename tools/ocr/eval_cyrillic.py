"""Проверка русского OCR на строках составов, отрисованных разными шрифтами «как на снимке».

python3 -I tools/ocr/eval_cyrillic.py <model.onnx> <ru_ingredients.tsv> <lexicon.txt> <fonts...>

Проверка идёт на первых 400 составах файла; словарь для неё строится без них (build_lexicon.py --skip 400).

Для каждой строки: рисуем на светлом фоне, слегка поворачиваем, размываем, жмём в JPEG, уменьшаем
до высоты 64, как на телефоне, и считаем долю ошибочных символов (CER) — по символам и по словам.
"""
import io
import random
import sys

import numpy as np
import onnxruntime as ort
from PIL import Image, ImageDraw, ImageFilter, ImageFont

sys.path.insert(0, __file__.rsplit("/", 1)[0])
from export_cyrillic import CHARACTERS  # noqa: E402
from postprocess import TOKEN, Lexicon, postprocess  # noqa: E402

ALLOWED = set("АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯабвгдеёжзийклмнопрстуфхцчшщъыьэюя"
              "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
              "0123456789!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~ €₽")


def decode(probs):
    """Жадный CTC: лучший символ в каждом столбце, без повторов и «пусто»."""
    p = probs.copy()
    for i, c in enumerate(CHARACTERS, start=1):
        if c not in ALLOWED:
            p[:, i] = 0
    idx = p.argmax(axis=1)
    out, prev = [], 0
    for k in idx:
        if k != prev and k != 0:
            out.append(CHARACTERS[k - 1])
        prev = k
    return "".join(out)


def prepare(img):
    g = img.convert("L")
    w, h = g.size
    nw = max(64, int(np.ceil(64 * w / h)))
    g = g.resize((nw, 64), Image.BICUBIC)
    a = np.asarray(g, dtype=np.float32) / 255.0
    return ((a - 0.5) / 0.5)[None, None]


def render(text, font, rnd):
    size = font.size
    tmp = Image.new("L", (10, 10))
    box = ImageDraw.Draw(tmp).textbbox((0, 0), text, font=font)
    pad = int(size * 0.35)
    W, H = box[2] - box[0] + pad * 2, box[3] - box[1] + pad * 2
    bg = rnd.randint(200, 255)
    fg = rnd.randint(0, 70)
    img = Image.new("L", (W, H), bg)
    ImageDraw.Draw(img).text((pad - box[0], pad - box[1]), text, font=font, fill=fg)
    img = img.rotate(rnd.uniform(-1.5, 1.5), resample=Image.BICUBIC, expand=False, fillcolor=bg)
    img = img.filter(ImageFilter.GaussianBlur(rnd.uniform(0.2, 1.0)))
    noise = np.random.default_rng(rnd.randint(0, 10**9)).normal(0, rnd.uniform(2, 8), (H, W))
    img = Image.fromarray(np.clip(np.asarray(img, np.float32) + noise, 0, 255).astype(np.uint8))
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=rnd.randint(55, 90))
    return Image.open(io.BytesIO(buf.getvalue()))


def lev(a, b):
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def lines(texts, rnd, n):
    out = []
    for t in texts:
        words = t.split()
        i = 0
        while i < len(words) and len(out) < n:
            k = rnd.randint(3, 7)
            out.append(" ".join(words[i:i + k]))
            i += k
        if len(out) >= n:
            break
    return out


def words(t):
    return [w.lower().replace("ё", "е") for w in TOKEN.findall(t)]


def main():
    model, corpus, lexicon, fonts = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:]
    sess = ort.InferenceSession(model)
    lex = Lexicon(lexicon)
    rnd = random.Random(7)
    texts = [l.split("\t", 1)[1].strip() for l in open(corpus, encoding="utf-8")][:400]
    sample = lines(texts, rnd, 400)
    stats = {k: [0, 0, 0] for k in ("сырой", "буквы", "словарь")}  # ошибки символов, неверные слова
    total_chars = total_words = 0
    shown = 0
    for i, text in enumerate(sample):
        font = ImageFont.truetype(fonts[i % len(fonts)], rnd.choice([18, 22, 26, 32, 40]))
        img = render(text, font, rnd)
        raw = decode(sess.run(None, {"image": prepare(img)})[0])
        outs = {"сырой": raw, "буквы": postprocess(raw), "словарь": postprocess(raw, lex)}
        truth = postprocess(text)
        total_chars += len(truth)
        tw = words(truth)
        total_words += len(tw)
        for k, got in outs.items():
            stats[k][0] += lev(got, truth)
            stats[k][1] += lev(words(got), tw)
        if outs["словарь"] != truth and shown < 15:
            shown += 1
            print(f"  было:  {truth}\n  сырой: {raw}\n  итог:  {outs['словарь']}")
    for k, (e, w, _) in stats.items():
        print(f"{k:8s} CER {e / total_chars:.2%}, слов с ошибкой {w / total_words:.1%}")
    print("строк", len(sample), "слов", total_words)


if __name__ == "__main__":
    main()
