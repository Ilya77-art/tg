"""Офлайн-база штрихкодов для приложения из выжимки дампа Open Food Facts (см. extract.py).

python3 -I tools/barcodes/build.py <slim.tsv.gz> <out-dir>

Что попадает в базу. Приложение ищет код сначала здесь, потом в Open Food Facts онлайн, поэтому
в офлайн-базу не кладём то, что в России и СНГ не отсканируешь, — при сети оно всё равно найдётся:
  - внутренние коды магазинов (EAN-13 на «2», UPC на «02»/«04»): они не уникальны, в чужом магазине
    тот же код — другой товар;
  - товары, которые продаются только в США и Канаде;
  - товары без КБЖУ (только название), кроме продающихся в СНГ.
Товары СНГ (по странам продажи в Open Food Facts или по префиксу GS1) остаются все.

Пишет в <out-dir>:
  barcodes-N.bin   — части базы (каждая ≤ SHARD_BYTES, чтобы файлы влезали в git), формат ниже;
  estimates.tsv    — медианы КБЖУ по первым словам названия: для продуктов, у которых в базе
                     есть только название;
  stats.txt        — сколько чего.

Формат части (big-endian):
  "PBC1" | u16 версия | u16 записей в блоке | u32 записей | u32 блоков
  индекс: блоков × (i64 первый GTIN, u32 смещение блока от начала данных, u32 длина блока)
  данные: блоки, каждый сжат отдельно: версия 1 — zlib, версия 2 — «сырой» поток LZMA2
  со словарём DICT байт (как у xz, без заголовков).
Блок — записи подряд, отсортированные по GTIN:
  varint разница GTIN с предыдущей записью (у первой — с первым GTIN блока, то есть 0)
  u16 маска полей: 0 ккал, 1 белки, 2 жиры, 3 углеводы, 4 сахара, 5 клетчатка, 6 насыщ. жиры,
      7 соль, 8 порция; 9 — напиток (значения на 100 мл)
  u16 на каждое поле из маски: ккал×10, граммы×10, соль×100, порция в граммах
  varint длина + UTF-8 названия, varint длина + UTF-8 бренда (0 — нет)

GTIN — штрихкод как число: «0012345678905» и «12345678905» — один и тот же код (GS1 дополняет нулями).
"""
import array, csv, gzip, html, lzma, math, os, re, struct, sys
from collections import defaultdict

csv.field_size_limit(1 << 30)

BLOCK = 1024
DICT = 1 << 17
SHARD_BYTES = 45 * 1024 * 1024
MIN_N = 15
LZMA2 = [{"id": lzma.FILTER_LZMA2, "preset": 9 | lzma.PRESET_EXTREME, "dict_size": DICT, "lc": 3, "lp": 0, "pb": 0}]

CIS_COUNTRIES = {
    "en:russia", "en:belarus", "en:kazakhstan", "en:ukraine", "en:uzbekistan", "en:armenia", "en:georgia",
    "en:azerbaijan", "en:kyrgyzstan", "en:moldova", "en:tajikistan", "en:turkmenistan",
}
# Префиксы GS1 стран СНГ: Россия 460–469, Киргизия 470, Азербайджан 476, Узбекистан 478, Беларусь 481,
# Украина 482, Молдова 484, Армения 485, Грузия 486, Казахстан 487, Таджикистан 488.
CIS_PREFIXES = tuple(str(p) for p in range(460, 470)) + ("470", "476", "478", "481", "482", "484", "485", "486", "487", "488")
NORTH_AMERICA = {"en:united-states", "en:canada"}

F_KCAL, F_P, F_F, F_C, F_SUG, F_FIB, F_SAT, F_SALT, F_SERV, F_DRINK = range(10)


def num(s, lo=0.0, hi=100.0):
    if not s:
        return None
    try:
        v = float(s)
    except ValueError:
        return None
    if not math.isfinite(v) or v < lo or v > hi:
        return None
    return v


def clean(s, limit):
    # В выгрузке встречаются HTML-сущности: «&quot;Алёнка&quot;».
    s = re.sub(r"\s+", " ", html.unescape(html.unescape(s or ""))).strip(" ,;-")
    if len(s) > limit:
        s = s[:limit].rsplit(" ", 1)[0]
    return s


WORD = re.compile(r"[a-zа-я]{3,}")


def words(name):
    return WORD.findall(name.lower().replace("ё", "е"))


def gs1(code):
    """Код в виде EAN-13 (EAN-8 — как есть): по первым цифрам видно, кто выдал номер."""
    return code if len(code) == 8 else str(int(code)).zfill(13)[-13:]


def store_code(code):
    """Внутренний код магазина: EAN-13 на «2» (весовой товар, своя нумерация) или UPC на «02»/«04»."""
    if len(code) == 8:
        return False
    c = gs1(code)
    return c[0] == "2" or c[:2] in ("02", "04")


def varint(n, out):
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return


def main(src, dst):
    os.makedirs(dst, exist_ok=True)
    best = {}  # gtin -> (score, record)
    stats = defaultdict(lambda: array.array("f"))  # key -> kcal,p,f,c подряд
    n_rows = n_nutr = 0
    with gzip.open(src, "rt", encoding="utf-8") as f:
        r = csv.DictReader(f, delimiter="\t", quoting=csv.QUOTE_NONE)
        for row in r:
            n_rows += 1
            code = row["code"]
            if len(code) < 8 or len(code) > 14:
                continue
            gtin = int(code)
            if gtin == 0:
                continue
            name = clean(row["product_name"] or row["generic_name"], 120)
            if re.fullmatch(r"[\d\W_]*", name):
                name = ""
            brand = clean((row["brands"] or "").split(",")[0], 60)
            kcal = num(row["energy-kcal_100g"], 0, 950)
            if kcal is None:
                kj = num(row["energy-kj_100g"], 0, 4000) or num(row["energy_100g"], 0, 4000)
                kcal = kj / 4.184 if kj is not None else None
            p, fat, c = (num(row[k]) for k in ("proteins_100g", "fat_100g", "carbohydrates_100g"))
            if kcal is None and None not in (p, fat, c):
                kcal = 4 * p + 9 * fat + 4 * c
            if p is not None and fat is not None and c is not None and p + fat + c > 105:
                p = fat = c = kcal = None
            vals = {
                F_KCAL: kcal, F_P: p, F_F: fat, F_C: c,
                F_SUG: num(row["sugars_100g"]), F_FIB: num(row["fiber_100g"]),
                F_SAT: num(row["saturated-fat_100g"]), F_SALT: num(row["salt_100g"], 0, 100),
                F_SERV: num(row["serving_quantity"], 1, 3000),
            }
            if not name and kcal is None:
                continue
            cats = row["categories_tags"]
            drink = "en:beverages" in cats and "en:dairies" not in cats
            has = kcal is not None
            countries = set(filter(None, row["countries_tags"].split(",")))
            cis = bool(countries & CIS_COUNTRIES) or gs1(code).startswith(CIS_PREFIXES)
            us_only = bool(countries & NORTH_AMERICA) and countries <= NORTH_AMERICA | {"en:world"}
            score = (2 if has else 0) + (1 if name else 0) + min(int(row["unique_scans_n"] or 0), 1000) / 2000
            old = best.get(gtin)
            if old is None or score > old[0]:
                best[gtin] = (score, (name, brand, vals, drink), (cis, store_code(code), us_only, has))
            if has and name and None not in (p, fat, c):
                n_nutr += 1
                w = words(name)
                keys = w[:1] + ([" ".join(w[:2])] if len(w) >= 2 else [])
                for k in keys:
                    stats[k].extend((kcal, p, fat, c))
            if n_rows % 500000 == 0:
                print(n_rows, len(best), file=sys.stderr, flush=True)

    # --- Оценки по названию ---
    import numpy as np
    est_rows = []
    for k, arr in stats.items():
        a = np.frombuffer(arr, dtype=np.float32).reshape(-1, 4)
        if len(a) < MIN_N:
            continue
        med = np.median(a, axis=0)
        q1, q3 = np.percentile(a[:, 0], [25, 75])
        spread = (q3 - q1) / max(med[0], 20.0)
        est_rows.append((k, len(a), spread, *med))
    est_rows.sort()
    with open(os.path.join(dst, "estimates.tsv"), "w", encoding="utf-8") as out:
        out.write("# Медианы КБЖУ на 100 г по первым словам названия (Open Food Facts, ODbL).\n")
        out.write("# слово(а)\tпродуктов\tразброс ккал (IQR/медиана)\tккал\tбелки\tжиры\tуглеводы\n")
        for k, n, spread, kc, p, fa, c in est_rows:
            out.write(f"{k}\t{n}\t{spread:.2f}\t{kc:.0f}\t{p:.1f}\t{fa:.1f}\t{c:.1f}\n")

    # --- Двоичная база ---
    dropped = defaultdict(int)
    for g in list(best):
        cis, store, us_only, has = best[g][2]
        if cis:
            continue
        why = "store_code" if store else "us_canada_only" if us_only else None if has else "name_only_outside_cis"
        if why:
            dropped[why] += 1
            del best[g]
    codes = sorted(best)
    scales = {F_KCAL: 10, F_P: 10, F_F: 10, F_C: 10, F_SUG: 10, F_FIB: 10, F_SAT: 10, F_SALT: 100, F_SERV: 1}

    def encode_block(chunk):
        out = bytearray()
        prev = chunk[0]
        for g in chunk:
            name, brand, vals, drink = best[g][1]
            varint(g - prev, out)
            prev = g
            mask = 0
            fields = []
            for fld in range(9):
                v = vals[fld]
                if v is not None:
                    mask |= 1 << fld
                    fields.append(min(int(round(v * scales[fld])), 0xFFFE))
            if drink:
                mask |= 1 << F_DRINK
            out += struct.pack(">H", mask)
            for x in fields:
                out += struct.pack(">H", x)
            nb = name.encode("utf-8")
            varint(len(nb), out)
            out += nb
            bb = brand.encode("utf-8")
            varint(len(bb), out)
            out += bb
        return lzma.compress(bytes(out), format=lzma.FORMAT_RAW, filters=LZMA2)

    blocks = []
    for i in range(0, len(codes), BLOCK):
        chunk = codes[i:i + BLOCK]
        blocks.append((chunk[0], len(chunk), encode_block(chunk)))

    shards = []
    cur = []
    size = 0
    for b in blocks:
        if cur and size + len(b[2]) + 16 > SHARD_BYTES:
            shards.append(cur)
            cur, size = [], 0
        cur.append(b)
        size += len(b[2]) + 16
    if cur:
        shards.append(cur)
    for old in os.listdir(dst):
        if old.startswith("barcodes-") and old.endswith(".bin"):
            os.remove(os.path.join(dst, old))
    for si, sh in enumerate(shards):
        count = sum(b[1] for b in sh)
        head = b"PBC1" + struct.pack(">HHII", 2, BLOCK, count, len(sh))
        index = bytearray()
        off = 0
        for first, _, data in sh:
            index += struct.pack(">qII", first, off, len(data))
            off += len(data)
        with open(os.path.join(dst, f"barcodes-{si}.bin"), "wb") as out:
            out.write(head)
            out.write(index)
            for b in sh:
                out.write(b[2])

    with_nutr = sum(1 for g in codes if best[g][1][2][F_KCAL] is not None)
    cis_n = sum(1 for g in codes if best[g][2][0])
    with open(os.path.join(dst, "stats.txt"), "w") as out:
        print(f"rows {n_rows}\nproducts {len(codes)}\nwith_nutrition {with_nutr}\nname_only {len(codes) - with_nutr}\n"
              f"cis {cis_n}\n" + "".join(f"dropped_{k} {v}\n" for k, v in sorted(dropped.items())) +
              f"estimate_keys {len(est_rows)}\nshards {len(shards)}\nbytes {sum(len(b[2]) + 16 for b in blocks)}", file=out)
    print(open(os.path.join(dst, "stats.txt")).read())


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
