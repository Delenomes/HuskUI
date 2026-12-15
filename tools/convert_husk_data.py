#!/usr/bin/env python3
import argparse, json, os


def ref(item):
    return item[5:] if isinstance(item, str) and item.startswith("husk:") else item


def write(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(obj, fh, indent=1, ensure_ascii=False)
        fh.write("\n")


TEST_MAPS = {"playground"}

VANILLA_CONTAINERS = {"chest", "barrel", "chest_minecart", "copper_chest", "trapped_chest"}


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser()
    ap.add_argument("--in", dest="src", default=os.path.join(here, "husk-utils-data"))
    ap.add_argument("--out", default=os.path.join(here, "..", "src", "main", "resources", "assets", "huskui"))
    a = ap.parse_args()

    data = json.load(open(os.path.join(a.src, "husk-data.json"), encoding="utf-8"))
    lang = json.load(open(os.path.join(a.src, "lang-en_us.json"), encoding="utf-8")).get("templates", {})
    stamp = data.get("generated", "")
    out = os.path.abspath(a.out)

    maps = {}
    for mid, m in sorted(data.get("maps", {}).items()):
        if mid in TEST_MAPS:
            continue
        f = m.get("frame") or {}
        maps[mid] = {"name": m.get("name", mid), "centerX": f.get("centerX", 0.0), "centerZ": f.get("centerZ", 0.0),
                     "width": round(f.get("blocksPerPixel", 1.0) * 128, 3),
                     "extracts": m.get("extracts", []), "regions": m.get("pois", [])}
    write(os.path.join(out, "data", "maps.json"), {"formatVersion": 1, "generated": stamp, "maps": maps})

    items = {}
    for iid, it in sorted(data.get("items", {}).items()):
        e = {"name": it.get("name", iid), "rarity": it.get("rarity", ""), "category": it.get("category", ""),
             "type": it.get("type", ""), "stack": it.get("stack", 64),
             "material": "minecraft:" + str(it.get("material", "paper")).lower()}
        if it.get("nexo"):
            e["model"] = "nexo:" + it["nexo"]
        for k in ("maxDurability", "uses", "keyMode", "keyUses", "opens", "healHearts", "useSeconds", "cooldownSeconds",
                  "durationSeconds", "soldBy"):
            if k in it:
                e[k] = it[k]
        items[ref(iid)] = e
    write(os.path.join(out, "data", "items.json"), {"formatVersion": 1, "generated": stamp, "items": items})

    models = {}
    for key, v in sorted(lang.items()):
        if not key.startswith("loot.container."):
            continue
        mid = key[len("loot.container."):]
        name = v.get("t", "") if isinstance(v, dict) else str(v)
        if not name or mid in ("corpse",):
            continue
        sig = ("item:minecraft:" + mid) if mid in VANILLA_CONTAINERS else ("model:nexo:" + mid)
        models.setdefault(name, {"model": sig, "verified": False, "source": "server name of " + mid})
    write(os.path.join(out, "container_models.json"), {"formatVersion": 1, "generated": stamp, "containers": models})

    with open(os.path.join(out, "THIRD_PARTY.md"), "w", encoding="utf-8") as fh:
        fh.write("The files in data/ and container_models.json are converted from the husk-utils datagen output\n"
                 "(https://github.com/Tofaa2/husk-utils, generated " + stamp + ").\n\n")
        fh.write(open(os.path.join(a.src, "LICENSE"), encoding="utf-8").read())

    print(f"maps {len(maps)}, items {len(items)}, container names {len(models)} -> {out}")


if __name__ == "__main__":
    main()
