"""Русские тексты составов из дампа Open Food Facts (products.csv.gz) — для словаря и проверки OCR.

python3 -I tools/ocr/extract_ru_ingredients.py <products.csv.gz> <out.tsv>
Пишет: код \t текст состава (одна строка). Берём тексты, где кириллицы больше половины букв.
"""
import csv, gzip, sys

csv.field_size_limit(1 << 30)


def main(src, dst):
    n = kept = 0
    with gzip.open(src, "rt", encoding="utf-8", errors="replace", newline="") as f, open(dst, "w", encoding="utf-8") as out:
        r = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        head = next(r)
        ci, ti = head.index("code"), head.index("ingredients_text")
        for row in r:
            n += 1
            if len(row) <= ti:
                continue
            t = row[ti].strip()
            if len(t) < 12:
                continue
            letters = [c for c in t if c.isalpha()]
            cyr = sum(1 for c in letters if "Ѐ" <= c <= "ӿ")
            if not letters or cyr * 2 < len(letters):
                continue
            t = " ".join(t.split())
            out.write(f"{row[ci]}\t{t}\n")
            kept += 1
    print(f"строк {n}, русских составов {kept}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
