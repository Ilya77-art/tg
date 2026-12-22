"""Extract a small offline snapshot of Open Food Facts (ODbL), by countries of sale.
python3 tools/barcodes/region_extract.py products.csv.gz region.tsv.gz
"""
import csv
import gzip
import re
import sys
from collections import Counter

COUNTRIES = set("russia belarus kazakhstan kyrgyzstan uzbekistan azerbaijan armenia tajikistan turkmenistan moldova".split())
FIELDS = """code product_name generic_name brands countries_tags ingredients_text additives_tags
allergens_tags traces_tags energy-kcal_100g energy-kj_100g energy_100g proteins_100g fat_100g carbohydrates_100g
sugars_100g fiber_100g saturated-fat_100g salt_100g serving_quantity product_quantity_unit categories_tags
last_modified_t""".split()

def subset(src, dst):
    per_market = Counter()
    count = 0
    csv.field_size_limit(1 << 26)
    with gzip.open(src, "rt", encoding="utf-8-sig", errors="replace", newline="") as f, gzip.open(dst,"wt",encoding="utf-8",newline="") as g:
        r = csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        w = csv.writer(g, delimiter="\t", lineterminator="\n", quoting=csv.QUOTE_NONE, quotechar=None)
        head = next(r)
        idx = [head.index(c) if c in head else -1 for c in FIELDS]
        assert all(i >= 0 for i in idx[:7]), [c for c in FIELDS if c not in head]
        t = head.index("countries_tags")
        w.writerow(FIELDS)
        for row in r:
            if len(row) <= t or not row[t]:
                continue
            markets = {s[3:] for s in row[t].split(",") if s.startswith("en:")} & COUNTRIES
            if not markets or not re.fullmatch(r"(?:[0-9]{8}|[0-9]{12,14})",row[idx[0]]):
                continue
            record = [" ".join(row[i].split()) if 0 <= i < len(row) else "" for i in idx]
            record[4] = ",".join(sorted(markets))
            per_market.update(markets)
            w.writerow(record)
            count += 1
        print("MARKETS",count,dict(per_market))
        assert count >= 2000, "Empty or unexpected OFF export"

if __name__ == "__main__":
    subset(*sys.argv[1:])
