"""Справочник пищевых добавок для приложения: app/src/main/assets/additives.json.

Основа — таксономия добавок Open Food Facts (ODbL): названия на русском, классы, оценки EFSA
(дата переоценки, риск превысить допустимую дозу, группы людей, у которых потребление выше
допустимого, сама допустимая доза). Поверх — экспертные описания и уровни риска из curated.tsv.

Запуск (файл таксономии — openfoodfacts-server/taxonomies/additives.txt):
    python3 -I tools/additives/build_additives.py path/to/additives.txt
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CURATED = Path(__file__).with_name("curated.tsv")
NAMES_RU = Path(__file__).with_name("names_ru.tsv")
OUT = ROOT / "app/src/main/assets/additives.json"

CLASS_RU = {
    "en:colour": "Краситель",
    "en:preservative": "Консервант",
    "en:antioxidant": "Антиоксидант",
    "en:sweetener": "Подсластитель",
    "en:flavour-enhancer": "Усилитель вкуса",
    "en:emulsifier": "Эмульгатор",
    "en:thickener": "Загуститель",
    "en:stabiliser": "Стабилизатор",
    "en:sequestrant": "Комплексообразователь",
    "en:humectant": "Влагоудерживающий агент",
    "en:carrier": "Носитель",
    "en:propellent-gas": "Газ-пропеллент",
    "en:coagulant": "Коагулянт",
}
CLASS_ORDER = list(CLASS_RU)

CODE = re.compile(r"^E(\d{3,4})([a-z]?)(?:\(([ivx]+)\))?$", re.I)

# Метки curated.tsv, которые понимает приложение.
TAGS = {
    "kids", "asthma", "pku", "laxative", "sweetener", "iarc2b", "nitro", "banned_eu", "banned_us",
    "aluminium", "phosphate", "microbiome", "gout", "allergy", "emulsifier_cvd", "endocrine", "efsa_hide",
    "not_eu",
}

# Красители и консерванты, разрешённые в ЕС (Регламент 1333/2008, приложение II, с поправками до 2022 года).
# Код из этих диапазонов не из списка — добавка в ЕС не разрешена.
EU_ALLOWED_100_299 = {
    "e100", "e101", "e102", "e104", "e110", "e120", "e122", "e123", "e124", "e127", "e129", "e131", "e132",
    "e133", "e140", "e141", "e142", "e150a", "e150b", "e150c", "e150d", "e151", "e153", "e155", "e160a",
    "e160b", "e160c", "e160d", "e160e", "e161b", "e161g", "e162", "e163", "e170", "e172", "e173", "e174",
    "e175", "e180",
    "e200", "e202", "e210", "e211", "e212", "e213", "e214", "e215", "e218", "e219", "e220", "e221", "e222",
    "e223", "e224", "e226", "e227", "e228", "e234", "e235", "e239", "e242", "e249", "e250", "e251", "e252",
    "e260", "e261", "e262", "e263", "e270", "e280", "e281", "e282", "e283", "e284", "e285", "e290", "e296",
    "e297",
}

# Слишком общие «названия», которые нельзя искать в составе: они не указывают на одну добавку.
GENERIC = re.compile(
    r"краситель|консервант|усилитель|эмульгатор|загустител|стабилизатор|антиокисл|антиоксидант|"
    r"фиксатор|подсластител|регулятор|разрыхлител|глазировател|влагоудерж|желирующ|наполнител|"
    r"улучшител|ароматизатор|пеногасител|носитель|^соль$|^сода$|^воск$|^крахмал$|^уксус$",
    re.I,
)


def key(code: str) -> str:
    m = CODE.match(code.strip())
    if not m:
        return ""
    return ("e" + m.group(1) + (m.group(2) or "") + (m.group(3) or "")).lower()


def display(code: str) -> str:
    m = CODE.match(code.strip())
    return "E" + m.group(1) + (m.group(2) or "").lower() + (f"({m.group(3).lower()})" if m.group(3) else "")


def function_by_range(n: int) -> list[str]:
    ranges = [
        (100, 199, "Краситель"), (200, 259, "Консервант"), (260, 263, "Регулятор кислотности"),
        (264, 269, "Консервант"), (270, 270, "Регулятор кислотности"), (280, 289, "Консервант"),
        (290, 290, "Газ"), (296, 299, "Регулятор кислотности"), (300, 321, "Антиоксидант"),
        (322, 322, "Эмульгатор"), (323, 399, "Регулятор кислотности"), (400, 469, "Загуститель"),
        (470, 499, "Эмульгатор"), (500, 509, "Регулятор кислотности"), (510, 549, "Регулятор кислотности"),
        (550, 569, "Антислёживатель"), (570, 599, "Регулятор кислотности"), (600, 699, "Усилитель вкуса"),
        (900, 900, "Пеногаситель"), (901, 919, "Глазирователь"), (920, 929, "Улучшитель муки"),
        (930, 949, "Упаковочный газ"), (950, 969, "Подсластитель"), (999, 999, "Пенообразователь"),
        (1100, 1199, "Фермент"), (1200, 1399, "Наполнитель"), (1400, 1499, "Модифицированный крахмал"),
        (1500, 1599, "Растворитель"),
    ]
    for lo, hi, name in ranges:
        if lo <= n <= hi:
            return [name]
    return []


def parse_taxonomy(text: str) -> dict:
    entries = {}
    for block in re.split(r"\n\s*\n", text):
        lines = [l for l in block.splitlines() if l.strip() and not l.lstrip().startswith("#")]
        if not lines:
            continue
        parent = None
        names = {}
        props = {}
        for l in lines:
            if l.startswith("<"):
                parent = l[1:].split(":", 1)[1].strip()
                continue
            m = re.match(r"^([a-z_]+):([a-z]{2}):\s*(.*)$", l)
            if m:
                props[m.group(1)] = m.group(3).strip()
                continue
            m = re.match(r"^([a-z]{2}(?:-[a-z]+)?):\s*(.*)$", l)
            if m:
                names[m.group(1)] = [s.strip().replace("\\,", ",") for s in re.split(r"(?<!\\),", m.group(2)) if s.strip()]
        en = names.get("en")
        if not en or not CODE.match(en[0]):
            continue
        k = key(en[0])
        entries[k] = {
            "code": display(en[0]),
            "parent": key(parent) if parent else None,
            "ru": names.get("ru", [])[1:] if names.get("ru", [""])[0].lower().replace("е", "e") == en[0].lower() else names.get("ru", []),
            "en": en[1:],
            "props": props,
        }
    return entries


def parse_curated() -> dict:
    out = {}
    for line in CURATED.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        code, level, tags, summary = line.split("\t")
        tags = [t for t in tags.split(",") if t]
        unknown = set(tags) - TAGS
        if unknown:
            raise SystemExit(f"{code}: неизвестные метки {unknown}")
        out[key(code)] = {"level": int(level), "tags": tags, "summary": summary.strip()}
    return out


def parse_names() -> dict:
    """names_ru.tsv: русское название и правки синонимов (добавить; «-» — убрать)."""
    out = {}
    for line in NAMES_RU.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        cols = line.split("\t") + ["", ""]
        k = key(cols[0])
        if not k:
            raise SystemExit(f"names_ru.tsv: не код добавки {cols[0]!r}")
        syn = [x.strip() for x in cols[2].split(";") if x.strip()]
        out[k] = {
            "name": cols[1].strip() or None,
            "add": [x.lower().replace("ё", "е") for x in syn if not x.startswith("-")],
            "drop": {x[1:].lower().replace("ё", "е") for x in syn if x.startswith("-")},
        }
    return out


def groups(value: str | None) -> list[str]:
    if not value:
        return []
    return [g.strip().removeprefix("en:") for g in value.split(",") if g.strip()]


def main(path: str) -> None:
    taxonomy = parse_taxonomy(Path(path).read_text(encoding="utf-8"))
    curated = parse_curated()
    names_ru = parse_names()
    missing = sorted(set(curated) - set(taxonomy))
    if missing:
        print("нет в таксономии (будут добавлены только из curated):", ", ".join(missing))

    def lineage(k):
        seen = []
        while k and k not in seen:
            seen.append(k)
            k = taxonomy.get(k, {}).get("parent")
        return seen

    additives = []
    for k in sorted(set(taxonomy) | set(curated), key=lambda x: (int(re.match(r"e(\d+)", x).group(1)), x)):
        t = taxonomy.get(k) or {"code": display(k.upper()), "parent": None, "ru": [], "en": [], "props": {}}
        props = t["props"]
        chain = lineage(k)
        own = curated.get(k)
        inherited = next((curated[c] for c in chain if c in curated), None)
        info = own or inherited

        hide_efsa = bool(info and "efsa_hide" in info["tags"])
        risk = None if hide_efsa else (props.get("efsa_evaluation_overexposure_risk", "").removeprefix("en:") or None)
        if info:
            level = info["level"]
            # Высокий риск превысить допустимую дозу (по EFSA) — минимум «умеренный».
            if risk == "high":
                level = max(level, 2)
        elif risk in ("high", "moderate"):
            level = 2
        else:
            level = 1

        number = int(re.match(r"e(\d+)", k).group(1))
        base = re.match(r"e\d+[a-z]?", k).group(0)
        # Групповой код (E150 — все карамельные колеры) разрешён, если разрешён хоть один из группы.
        not_eu = number < 300 and not any(
            a == base or a.startswith(base) or a == re.sub(r"[a-z]$", "", base) for a in EU_ALLOWED_100_299
        )
        if not_eu and not info:
            level = max(level, 2)

        classes = [c.strip() for c in props.get("additives_classes", "").split(",") if c.strip() in CLASS_RU]
        if not classes:
            parent_props = next((taxonomy[c]["props"] for c in chain[1:] if c in taxonomy), {})
            classes = [c.strip() for c in parent_props.get("additives_classes", "").split(",") if c.strip() in CLASS_RU]
        classes.sort(key=CLASS_ORDER.index)
        functions = [CLASS_RU[c] for c in classes][:3] or function_by_range(number)
        if props.get("non_nutritive_sweetener") == "yes" and "Подсластитель" not in functions:
            functions = ["Подсластитель"] + functions

        ru = [n for n in t["ru"] if n and not CODE.match(n.replace("Е", "E").replace("е", "e"))]
        name = None
        if info and info["summary"]:
            # Название — начало описания: до « — » или до конца первого предложения.
            name = re.split(r" — |\.\s", info["summary"], maxsplit=1)[0].strip().rstrip(".")
            if own is None:  # подвид: своё название из таксономии точнее
                name = None
        parent_name = next((taxonomy[c]["ru"][0] for c in chain[1:] if c in taxonomy and taxonomy[c]["ru"]), None)
        if not name and not ru and parent_name:
            sub = t["en"][0] if t["en"] and not re.search(r"[A-Za-z]{3}", t["en"][0]) else ""
            name = parent_name + (f" ({sub})" if sub else "")
        name = name or (ru[0] if ru else (t["en"][0] if t["en"] else t["code"]))
        fix = names_ru.get(k, {"name": None, "add": [], "drop": set()})
        name = fix["name"] or name
        name = name[:1].upper() + name[1:]

        # Синонимы для поиска в составе: русские, без формул и кодов (латиница) и без общих слов.
        names = {
            n.lower().replace("ё", "е") for n in ru
            if len(n) >= 5 and not GENERIC.search(n) and not re.search(r"[a-z]", n.lower())
        }
        names = sorted((names - fix["drop"]) | set(fix["add"]))

        efsa = None
        if not hide_efsa and (props.get("efsa_evaluation_date") or risk):
            date = props.get("efsa_evaluation_date", "")
            year = re.match(r"(\d{4})", date)
            efsa = {
                "year": int(year.group(1)) if year else None,
                "risk": risk,
                "meanOver": groups(props.get("efsa_evaluation_exposure_mean_greater_than_adi")),
                "p95Over": groups(props.get("efsa_evaluation_exposure_95th_greater_than_adi")),
                "adi": props.get("efsa_evaluation_adi"),
            }
            efsa = {k2: v for k2, v in efsa.items() if v not in (None, [], "")}

        entry = {
            "code": t["code"],
            "name": name,
            "level": level,
            "functions": functions,
        }
        if names:
            entry["names"] = names
        tags = [t2 for t2 in (info["tags"] if info else []) if t2 != "efsa_hide"]
        if not_eu and "banned_eu" not in tags:
            tags.append("not_eu")
        if tags:
            entry["tags"] = tags
        if info:
            if info["summary"]:
                entry["summary"] = info["summary"]
            if own is None:
                entry["from"] = taxonomy.get(next(c for c in chain if c in curated), {}).get("code", "")
        if efsa:
            entry["efsa"] = efsa
        if props.get("vegan") in ("no", "maybe"):
            entry["vegan"] = props["vegan"]
        if props.get("vegetarian") in ("no", "maybe"):
            entry["vegetarian"] = props["vegetarian"]
        if props.get("from_palm_oil") in ("yes", "maybe"):
            entry["palm"] = props["from_palm_oil"]
        additives.append(entry)

    OUT.write_text(
        json.dumps({"version": 1, "additives": additives}, ensure_ascii=False, separators=(",", ":")),
        encoding="utf-8",
    )
    by_level = {}
    for a in additives:
        by_level[a["level"]] = by_level.get(a["level"], 0) + 1
    print(f"{len(additives)} добавок, по уровням {dict(sorted(by_level.items()))}, "
          f"с описанием {sum(1 for a in additives if 'summary' in a)}, {OUT.stat().st_size // 1024} КБ")


if __name__ == "__main__":
    main(sys.argv[1])
