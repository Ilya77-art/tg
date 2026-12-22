"""Merge the regional Open Food Facts snapshot (ODbL) after expand.py.
Retain existing complete profiles. Store name-only items separately in search.
"""
from pathlib import Path
import collections, csv, gzip, html, json, lzma, re, struct, sys, zlib
from expand import valid, consistent, records, put, write_shard, var
from build import clean, num, store_code

LANG = dict(russia="Россия", belarus="Беларусь", kazakhstan="Казахстан",
            kyrgyzstan="Кыргызстан", uzbekistan="Узбекистан", azerbaijan="Азербайджан",
            armenia="Армения", tajikistan="Таджикистан", turkmenistan="Туркменистан", moldova="Молдова")
FILTERS = [{"id":lzma.FILTER_LZMA2, "dict_size":131072}]

def profile(row):
    kcal = num(row["energy-kcal_100g"],0,925)
    if kcal is None:
        kj = num(row["energy-kj_100g"],0,4000) or num(row["energy_100g"],0,4000)
        if kj is not None:
            kcal = kj / 4.184
    p,f,c = (num(row[t+"_100g"]) for t in ("proteins","fat","carbohydrates"))
    if None in (kcal,p,f,c) or not consistent(kcal,p,f,c) or (kcal==0 and p+f+c>1):
        return None
    mask = 15
    vals = [round(x*10) for x in (kcal,p,f,c)]
    if "en:beverages" in row["categories_tags"].split(","):
        mask |= 512
    for bit,x,mult in [(4,num(row["sugars_100g"],0,c),10),(5,num(row["fiber_100g"]),10),
                       (6,num(row["saturated-fat_100g"],0,f),10),(7,num(row["salt_100g"]),100),
                       (8,num(row["serving_quantity"],1,3000),1)]:
        if x is not None and (bit != 8 or not mask & 512):
            mask |= 1 << bit
            vals.append(round(x*mult))
    return struct.pack(">H"+"H"*len(vals),mask,*vals)

def data(nutrition,name,brand):
    output = bytearray(nutrition or b"\0\0")
    for x in (name,brand):
        raw = x.encode()
        output += put(len(raw)) + raw
    return bytes(output)

def composition(row):
    parts = {}
    txt = " ".join(html.unescape(row["ingredients_text"]).split())
    if 3 <= len(txt) <= 5000 and any(x.isalpha() for x in txt):
        parts["ingredients"] = txt
    tags = sorted({t.split(":")[-1] for t in row["additives_tags"].lower().split(",")
                   if re.fullmatch(r"(?:[a-z]{2}:)?e[0-9]{3,4}[a-z]?[ivx]*",t)})
    if tags:
        parts["additives"] = tags
    for key in ("traces","allergens"):
        values = [t for t in row[key+"_tags"].split(",") if re.fullmatch("en:[a-z-]+",t)]
        if values:
            parts[key] = values
    return parts

def replace_incomplete(path, updates):
    # Repack only affected blocks so every GTIN still occurs exactly once.
    with path.open('rb') as f:
        header = f.read(16)
        _,version,_,total,n = struct.unpack(">4sHHII",header)
        idx = [struct.unpack(">qII",f.read(16)) for _ in range(n)]
        pos = f.tell()
        outidx, chunks = bytearray(),bytearray()
        for i,(first,off,size) in enumerate(idx):
            f.seek(pos+off)
            chunk = f.read(size)
            end = idx[i+1][0] if i+1<n else 10**16
            matches = [k for k in updates if first<=k<end]
            if matches:
                raw = lzma.decompress(chunk,format=lzma.FORMAT_RAW,filters=FILTERS) if version==2 else zlib.decompress(chunk)
                rebuilt, k, j = bytearray(), first, 0
                while j < len(raw):
                    delta,j = var(raw,j)
                    k += delta
                    start = j
                    mask, = struct.unpack_from(">H",raw,j)
                    j += 2+2*(mask&511).bit_count()
                    for _ in range(2):
                        length,j = var(raw,j)
                        j += length
                    fields = raw[start:j]
                    if k in updates:
                        assert fields == updates[k][0]
                        fields = updates[k][1]
                    rebuilt += put(delta) + fields
                raw = bytes(rebuilt)
                chunk = lzma.compress(raw,format=lzma.FORMAT_RAW,filters=FILTERS) if version==2 else zlib.compress(raw)
            outidx.extend(struct.pack(">qII", first,len(chunks),len(chunk)))
            chunks.extend(chunk)
    path.write_bytes(header+outidx+chunks)
    assert {k:d for k,_,_,_,d in records(path) if k in updates} == {k:v[1] for k,v in updates.items()}

def main(folder, src):
    rows = {}
    with gzip.open(src,"rt",encoding="utf-8") as f:
        for r in csv.DictReader(f,delimiter="\t",quoting=csv.QUOTE_NONE):
            code = r["code"]
            k = int(code)
            if not valid(k) or store_code(code):
                continue
            name = clean(r["product_name"] or r["generic_name"],120)
            brand = clean(r["brands"].split(",")[0],60)
            if len(name)<2 or not any(c.isalpha() for c in name):
                continue
            nutrition = profile(r)
            details = composition(r)
            rank = (bool(nutrition), "ingredients" in details, r["last_modified_t"])
            if k not in rows or rank > rows[k][0]:
                rows[k] = (rank,code,name,brand,nutrition,details,r["countries_tags"].split(","))
    covered = {}
    total = 0
    for path in folder.glob("barcodes-*.bin"):
        if path.name=="barcodes-cis.bin":
            continue
        updates = {}
        for k,mask,n,b,fields in records(path):
            total += 1
            if k not in rows:
                continue
            covered[k] = (mask,n.decode(),b.decode(),fields)
            _,_,name,brand,nutrition,*_ = rows[k]
            if mask&15!=15 and nutrition and not mask&1024:
                updates[k] = (fields,data(nutrition,name,brand))
        if updates:
            replace_incomplete(path, updates)
    full = {int(l.split("\t")[0]):l.rstrip("\n").split("\t")[:3]
            for l in (folder/"names.tsv").open(encoding="utf-8")}
    start = set(full)
    new,partial,profiles,markets = {},{}, {}, collections.Counter()
    new_full = fixed = 0
    for k,(_,code,name,brand,nutrition,details,tags) in rows.items():
        ready = bool(nutrition)
        if k not in covered:
            new[k] = data(nutrition,name,brand)
            new_full += int(ready)
        else:
            mask,n,b,fields = covered[k]
            if mask&15==15:
                name,brand = n,b
                ready = bool(n) and consistent(*(x/10 for x in struct.unpack_from(">4H",fields,2)))
                if not ready:
                    continue
            elif ready:
                fixed += 1
            elif mask&1:
                continue
            else:
                # The form opened from search reads these fields from the barcode shard.
                # Preserve the exact same label, including localized names and missing brands.
                name,brand = n,b
        if details:
            profiles[k] = details
        markets.update(tags)
        region = " ".join(LANG[t] for t in tags)
        (full if ready else partial)[k] = [code,name,brand,region]
    assert not (set(partial)&set(full)) and new and new_full and len(profiles)>500
    write_shard(new,folder/"barcodes-cis.bin")
    assert {k:d for k,_,_,_,d in records(folder/"barcodes-cis.bin")} == new
    for filename,table in (("names.tsv",full),("partial.tsv",partial)):
        with (folder/filename).open("w",encoding="utf-8") as f:
            for v in sorted(table.values(),key=lambda t:(len(t)<4,len(t[1]),t[1],t[0])):
                assert all("\t" not in x and "\n" not in x for x in v)
                print(*v,sep="\t",file=f)
    with (folder/"labels.tsv").open("w",encoding="utf-8") as f:
        for k,d in sorted(profiles.items()):
            print(k,json.dumps(d,ensure_ascii=False,separators=(",",":")),sep="\t",file=f)
    # Search by structured codes from OFF or codes printed in the ingredients list.
    known = {re.sub(r"[()]", "", x["code"].lower().replace("а","a"))
             for x in json.loads((folder.parent/"additives.json").read_text(encoding="utf-8"))["additives"]}
    known.update(("e386","e423","e479"))
    found, linked, unverified, complete_links = set(), 0, set(), 0
    code_re = re.compile(r"(?<![\w])[eе][\s\-‐‑–—−]{0,3}(\d{3,4})([a-zасеі])?(?:\s?\(\s?([ivxі]{1,4})\s?\)|([ivxі]{1,4}))?(?![\w])")
    with (folder/"codes.tsv").open("w",encoding="utf-8") as f:
        for k,d in sorted(profiles.items()):
            explicit = {"e"+"".join(m).translate(str.maketrans("асеі","acei"))
                        for m in code_re.findall(d.get("ingredients","").lower())}
            codes = explicit | set(d.get("additives",[]))
            unverified.update(codes-known)
            codes &= known
            if not codes:
                continue
            found.update(codes)
            linked += 1
            complete_links += int(k in full)
            print(k," ".join(sorted(codes)),sep="\t",file=f)
    print("ADDITIVES",len(found),"KNOWN_CODES",linked,"PRODUCTS",len(unverified),"REVIEW",sorted(unverified))
    metadata = dict(linked=linked, complete_links=complete_links, known_codes=len(found),
                    uncertain_codes=len(unverified), added=len(new), added_complete=new_full, improved=fixed, total=total+len(new),
                    searchable=len(full), more_names=len(set(full)-start), label_needed=len(partial),
                    compositions=len(profiles), ingredient_texts=sum("ingredients" in d for d in profiles.values()),
                    with_additive_tags=sum("additives" in d for d in profiles.values()), markets=markets)
    with (folder/"source.txt").open("a",encoding="utf-8") as f:
        print("Open Food Facts · ODbL · https://world.openfoodfacts.org/data",file=f)
        print(json.dumps(metadata,ensure_ascii=False),file=f)
    print("REGION", metadata, flush=True)

if __name__=="__main__":
    main(Path(sys.argv[1]),sys.argv[2])
