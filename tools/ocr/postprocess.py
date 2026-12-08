"""Прототип исправления распознанного текста состава — то же, что делает приложение (IngredientsText.kt).

1. Похожие буквы: в русском слове латинские a, c, e, o, p, x, y, B, H, K, M, T… становятся русскими,
   в латинском — наоборот; коды добавок — латинская E и цифры («Е1422» → «E1422»).
2. Кавычки: в наборе символов модели нет «», она пишет вместо них «к»/«х».
3. Пробелы перед знаками препинания убираются.
4. Слова не из словаря заменяются ближайшим словарным (1 правка до 6 букв, 2 — длиннее), если такое одно
   или оно намного частотнее других.
"""
import re

LAT2CYR = dict(zip("aAcCeEoOpPxXyBHKMTkmnu", "аАсСеЕоОрРхХуВНКМТкмпи"))
CYR2LAT = {v: k for k, v in LAT2CYR.items() if k not in "kmnu"}
CYR_LETTERS = set("абвгдеёжзийклмнопрстуфхцчшщъыьэюяАБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ")
LAT_LETTERS = set("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ")
TOKEN = re.compile(r"[^\W\d_]+(?:-[^\W\d_]+)*", re.UNICODE)
ECODE = re.compile(r"(?<![^\W\d_])[EЕeе]\s?-?\s?(\d{3,4})([a-jа-е]?)(?![^\W\d_])")


def fix_letters(word):
    cyr = sum(c in CYR_LETTERS for c in word)
    lat = sum(c in LAT_LETTERS for c in word)
    if cyr >= lat and cyr > 0:
        return "".join(LAT2CYR.get(c, c) if c in LAT_LETTERS else c for c in word)
    if lat > cyr:
        return "".join(CYR2LAT.get(c, c) for c in word)
    return word


def fix_case(word):
    """«свИНсКО» → «свинско»: заглавные внутри строчного слова — ошибка распознавания."""
    letters = [c for c in word if c.isalpha()]
    lower = sum(c.islower() for c in letters)
    if lower * 2 > len(letters) and any(c.isupper() for c in word[1:]):
        return word[:1] + word[1:].lower()
    return word


def line_script(text):
    cyr = sum(c in CYR_LETTERS for c in text)
    lat = sum(c in LAT_LETTERS for c in text)
    return "cyr" if cyr >= lat else "lat"


def fix_short(word, script):
    """Одна-две буквы («c», «Ha») сами алфавит не выдают: берём алфавит строки."""
    if script == "cyr" and all(c in LAT2CYR for c in word):
        return "".join(LAT2CYR[c] for c in word)
    if script == "lat" and all(c in CYR2LAT for c in word):
        return "".join(CYR2LAT[c] for c in word)
    return word


def fix_quotes(text):
    # «Клубника» читается как «кКлубниках»: к/k перед заглавной в начале слова и х/x после неё в конце.
    def repl(m):
        inner = m.group(2)
        return "«" + inner + "»"
    text = re.sub(r"(?<![^\s(])([кk])([А-ЯЁ][^\s,;:.)]*?)[хx](?=[\s,;:.)]|$)", repl, text)
    text = re.sub(r"(?<![^\s(])[кk<](?=[А-ЯЁ][а-яё])", "«", text)
    return text


def tidy(text):
    text = re.sub(r"\s+([,.;:)\]%])", r"\1", text)
    text = re.sub(r"([(\[])\s+", r"\1", text)
    text = re.sub(r"\s{2,}", " ", text)
    return text.strip()


class Lexicon:
    def __init__(self, path):
        self.freq = {}
        for line in open(path, encoding="utf-8"):
            w, n = line.rstrip("\n").split("\t")
            self.freq[w] = int(n)
        self.by_len = {}
        for w in self.freq:
            self.by_len.setdefault(len(w), []).append(w)

    def correct(self, word):
        low = word.lower().replace("ё", "е")
        if len(low) < 4 or low in self.freq or not all(c in CYR_LETTERS or c == "-" for c in low):
            return word
        limit = 1 if len(low) <= 6 else 2
        best = []
        for n in range(len(low) - limit, len(low) + limit + 1):
            for w in self.by_len.get(n, ()):
                d = dist(low, w, limit)
                if d <= limit:
                    best.append((d, -self.freq[w], w))
        if not best:
            return word
        best.sort()
        d0 = best[0][0]
        top = [b for b in best if b[0] == d0]
        if len(top) > 1 and -top[0][1] < 5 * -top[1][1]:
            return word  # несколько равных вариантов — не гадаем
        fixed = top[0][2]
        if word[:1].isupper():
            fixed = fixed[:1].upper() + fixed[1:]
        if word.isupper() and len(word) > 1:
            fixed = fixed.upper()
        return fixed


def dist(a, b, limit):
    """Левенштейн с перестановкой соседних букв и ранним выходом."""
    if abs(len(a) - len(b)) > limit:
        return limit + 1
    prev2 = None
    prev = list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        cur = [i] + [0] * len(b)
        lo = i
        for j in range(1, len(b) + 1):
            c = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] != b[j - 1]))
            if prev2 is not None and i > 1 and j > 1 and a[i - 1] == b[j - 2] and a[i - 2] == b[j - 1]:
                c = min(c, prev2[j - 2] + 1)
            cur[j] = c
            lo = min(lo, c)
        if lo > limit:
            return limit + 1
        prev2, prev = prev, cur
    return prev[-1]


def postprocess(text, lexicon=None):
    text = fix_quotes(text)
    script = line_script(text)
    text = TOKEN.sub(lambda m: fix_case(fix_short(m.group(0), script) if len(m.group(0)) <= 2 else fix_letters(m.group(0))), text)
    text = ECODE.sub(lambda m: "E" + m.group(1) + fix_letters(m.group(2)).translate(str.maketrans("абсде", "abcde")), text)
    text = tidy(text)
    if lexicon:
        text = TOKEN.sub(lambda m: "-".join(lexicon.correct(p) for p in m.group(0).split("-"))
                         if m.group(0).lower() not in lexicon.freq else m.group(0), text)
    return text
