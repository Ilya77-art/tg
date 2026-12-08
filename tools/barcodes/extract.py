"""Первый проход по дампу Open Food Facts (products.csv.gz): оставить нужные поля всех продуктов
с названием или КБЖУ. Результат — TSV для build.py; дамп большой (≈1,5 ГБ gzip), читаем потоком.

python3 -I tools/barcodes/extract.py <products.csv.gz> <out.tsv.gz>
"""
import csv, gzip, sys

FIELDS = [
    "code", "product_name", "generic_name", "brands", "quantity", "countries_tags", "categories_tags",
    "energy-kcal_100g", "energy-kj_100g", "energy_100g", "fat_100g", "saturated-fat_100g", "carbohydrates_100g",
    "sugars_100g", "fiber_100g", "proteins_100g", "salt_100g", "nutriscore_grade", "nova_group",
    "additives_tags", "unique_scans_n", "completeness", "product_quantity", "serving_quantity", "no_nutrition_data",
]

def main(src, dst):
    csv.field_size_limit(1 << 30)
    n = kept = 0
    with gzip.open(src, "rt", encoding="utf-8", errors="replace", newline="") as f, \
            gzip.open(dst, "wt", encoding="utf-8", compresslevel=3) as out:
        r = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        head = next(r)
        idx = [head.index(c) for c in FIELDS]
        out.write("\t".join(FIELDS) + "\n")
        for row in r:
            n += 1
            if len(row) < len(head):
                continue
            vals = [row[i].replace("\t", " ").replace("\n", " ").strip() for i in idx]
            code = vals[0]
            if not code.isdigit() or not (6 <= len(code) <= 14):
                continue
            if not (vals[1] or vals[2] or vals[7] or vals[8] or vals[9]):
                continue
            out.write("\t".join(vals) + "\n")
            kept += 1
            if n % 500000 == 0:
                print(n, kept, file=sys.stderr, flush=True)
    print("rows", n, "kept", kept, file=sys.stderr)

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
