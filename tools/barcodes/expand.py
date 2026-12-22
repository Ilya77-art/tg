"""Build the Russian product index (Open Food Facts, ODbL) and a separate USDA extension.
python3 tools/barcodes/expand.py app/src/main/assets/barcodes [branded.zip]
No live API calls. Only verified new GTINs with a complete 100 g label are added.
"""
import json
import lzma
from pathlib import Path
import re
import struct
import sys
import zipfile
import zlib

def var(data, i):
    value = shift = 0
    while True:
        v = data[i]
        value |= (v & 127) << shift
        i += 1
        if v < 128:
            return value, i
        shift += 7

def records(path):
    with open(path, 'rb') as f:
        magic, version, _, total, n = struct.unpack('>4sHHII', f.read(16))
        assert magic == b'PBC1' and version in (1, 2)
        index = [struct.unpack('>qII', f.read(16)) for _ in range(n)]
        count = 0
        for code, off, size in index:
            block = f.read(size)
            data = zlib.decompress(block) if version == 1 else lzma.decompress(block, format=lzma.FORMAT_RAW,
                filters=[{'id': lzma.FILTER_LZMA2, 'dict_size': 131072}])
            i = 0
            while i < len(data):
                delta, i = var(data, i)
                code += delta
                begin = i
                mask = (data[i] << 8) | data[i+1]
                i += 2 + 2 * (mask & 511).bit_count()
                length, i = var(data, i)
                name = data[i:i+length]
                i += length
                length, i = var(data, i)
                brand = data[i:i+length]
                i += length
                count += 1
                yield code, mask, name, brand, data[begin:i]
        assert count == total

def valid(code):
    return code > 0 and sum(int(c) * (1 if n % 2 == 0 else 3) for n, c in enumerate(str(code)[::-1])) % 10 == 0

def consistent(k, p, f, c):
    return (0 <= k <= 925 and min(p,f,c) >= 0 and max(p,f,c) <= 100 and p+f+c <= 103
            and abs(k - 4*p - 9*f - 4*c) <= max(26, .23*k))

def index_off(folder):
    seen = set()
    products = []
    for path in sorted(folder.glob('barcodes-*.bin')):
        for code, mask, name, brand, fields in records(path):
            seen.add(code)
            if mask & 15 != 15 or not name or not (b'\xd0' in name+brand or b'\xd1' in name+brand):
                continue
            if not valid(code) or not consistent(*(a/10 for a in struct.unpack_from('>4H', fields, 2))):
                continue
            name, brand = [v.decode().replace('\t',' ').replace('\n',' ').strip() for v in (name,brand)]
            if not re.search('[А-Яа-яЁё]{2}', name+brand) or len(name) < 3:
                continue
            products.append((str(code).zfill(8 if code < 100000000 else 13),name,brand))
    products.sort(key=lambda t: (len(t[1]), t[1],t[0]))
    with (folder/'names.tsv').open('w',encoding='utf-8') as out:
        for record in products:
            print(*record,sep='\t',file=out)
    print(f'OFF_GTINS={len(seen)} SEARCHABLE={len(products)}',flush=True)
    return seen

def foods(path):
    # The FDC archive contains one large array of BrandedFood objects. Decode a record at a time.
    import io
    with zipfile.ZipFile(path) as archive:
        data, = [name for name in archive.namelist() if name.lower().endswith('.json')]
        with io.TextIOWrapper(archive.open(data), encoding="utf-8-sig") as src:
            buf = src.read(1048576)
            pos = buf.index('[') + 1
            decoder = json.JSONDecoder()
            while True:
                if len(buf)-pos < 250000:
                    buf = buf[pos:] + src.read(1048576)
                    pos = 0
                while pos < len(buf) and buf[pos] in ' \r\n\t,':
                    pos += 1
                if buf[pos] == ']':
                    break
                try:
                    row, pos = decoder.raw_decode(buf, pos)
                except json.JSONDecodeError:
                    buf = buf[pos:] + src.read(4194304)
                    row, pos = decoder.raw_decode(buf)
                yield row

def put(v):
    out = bytearray()
    while v >= 128:
        out.append(128 | v & 127)
        v >>= 7
    out.append(v)
    return out

def pack(row, seen):
    code = str(row.get('gtinUpc', '')).strip()
    if not re.fullmatch(r'[0-9]{12,14}',code) or row.get('discontinuedDate'):
        return
    gtin = int(code)
    if gtin in seen or not valid(gtin) or code.zfill(13)[-13:].startswith(('2','02','04')):
        return
    if str(row.get('servingSizeUnit','')).lower() not in ('g','grm'):
        return
    name = ' '.join((row.get('description') or '').split())[:110]
    brand = ' '.join((row.get('brandName') or row.get('brandOwner') or '').split())[:60]
    if len(name) < 3:
        return
    n = {x.get('nutrient',{}).get('id'):x.get('amount') for x in row.get('foodNutrients',[])}
    core = [n.get(key) for key in (1008,1003,1004,1005)]
    if None in core or not consistent(*core):
        return
    if core[0] == 0 and sum(core[1:]) > 1:
        return
    vals = [round(x*10) for x in core]
    # Bit 10 distinguishes the source from OFF. Missing micronutrients stay unknown.
    mask = 15 | 1024
    for bit, key, upper in [(4,2000,core[3]),(5,1079,core[3]),(6,1258,core[2])]:
        v = n.get(key)
        if v is not None and 0 <= v <= upper:
            mask |= 1 << bit
            vals.append(round(v * 10))
    sodium = n.get(1093)
    if sodium is not None and 0 <= sodium <= 40000:
        mask |= 128
        vals.append(round(sodium * 0.25))
    weight = row.get('servingSize')
    if weight is not None and 1 <= weight <= 3000:
        mask |= 256
        vals.append(round(weight))
    out = bytearray(struct.pack('>H'+'H'*len(vals), mask, *vals))
    for label in (name,brand):
        raw = label.encode()
        out += put(len(raw)) + raw
    return gtin, out

def write_shard(rows, dst):
    ordered = sorted(rows)
    idx = bytearray()
    data = bytearray()
    block = 512
    for i in range(0,len(ordered),block):
        part = ordered[i:i+block]
        raw = bytearray()
        prev = part[0]
        for gtin in part:
            raw += put(gtin - prev) + rows[gtin]
            prev = gtin
        chunk = zlib.compress(raw, 6)
        idx.extend(struct.pack('>qII', part[0],len(data),len(chunk)))
        data.extend(chunk)
    dst.write_bytes(struct.pack('>4sHHII',b'PBC1',1,block,len(rows),len(idx)//16)+idx+data)

def extend(folder,path):
    seen = index_off(folder)
    if not path:
        return
    added = {}
    for food in foods(path):
        result = pack(food,seen)
        if result:
            code, fields = result
            added[code] = fields
    assert len(added) > 10000, f'Unexpected USDA dataset: {len(added)} new codes'
    dst = folder/'barcodes-usda.bin'
    write_shard(added,dst)
    assert all(added[gtin] == fields for gtin,_,_,_,fields in records(dst))
    print(f'USDA_NEW={len(added)} TOTAL_GTINS={len(seen)+len(added)}',flush=True)
    (folder/'source.txt').write_text(
        f'Open Food Facts (ODbL) https://world.openfoodfacts.org/data — {len(seen)} GTIN.\n'
        f'USDA Agricultural Research Service. FoodData Central ({Path(path).name}, CC0) '
        f'https://fdc.nal.usda.gov/ — {len(added)} additional GTIN.\n',encoding='utf-8')

if __name__ == '__main__':
    extend(Path(sys.argv[1]), sys.argv[2] if len(sys.argv)>2 else None)
