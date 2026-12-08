"""Словарь слов из русских составов Open Food Facts (ODbL) — для исправления ошибок распознавания.

    python3 -I tools/ocr/build_lexicon.py <ru_ingredients.tsv> <out.txt> [--skip N]

Строка файла: «слово<TAB>сколько раз встретилось», от частых к редким. Берём только русские тексты
(без украинских і/ї/є/ґ и без явных болгарских слов) и слова, встретившиеся хотя бы в трёх составах:
так опечатки самих составов в словарь не попадают. --skip N — не брать первые N текстов (на них
проверяется точность, см. eval_cyrillic.py).
"""
import re
import sys
from collections import Counter

MIN_DOCS = int(__import__("os").environ.get("MIN_DOCS", "2"))
WORD = re.compile(r"[а-яё]+(?:-[а-яё]+)*")
FOREIGN_LETTERS = set("іїєґўәөүұқңғһ")
BULGARIAN = re.compile(r"\b(захар|брашно|мляко|олио|съдържа|следи от|подобрител|натурален|растително|сол\b)")


def russian(text):
    low = text.lower()
    return not any(c in FOREIGN_LETTERS for c in low) and len(BULGARIAN.findall(low)) < 2


def main():
    src, out = sys.argv[1], sys.argv[2]
    skip = int(sys.argv[sys.argv.index("--skip") + 1]) if "--skip" in sys.argv else 0
    texts = [l.split("\t", 1)[1] for l in open(src, encoding="utf-8")][skip:]
    docs = Counter()
    for t in texts:
        if russian(t):
            docs.update(set(w.replace("ё", "е") for w in WORD.findall(t.lower())))
    words = [(w, n) for w, n in docs.items() if n >= MIN_DOCS and len(w) >= 2]
    words.sort(key=lambda x: (-x[1], x[0]))
    with open(out, "w", encoding="utf-8") as f:
        for w, n in words:
            f.write(f"{w}\t{n}\n")
    print("слов", len(words), "из текстов", len(texts))


if __name__ == "__main__":
    main()
