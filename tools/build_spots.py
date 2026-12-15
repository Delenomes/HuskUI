#!/usr/bin/env python3
import json, re, sys, os, collections

args = [a for a in sys.argv[1:] if not a.startswith("--")]
out = "container_spots_seed.json"
if "--out" in sys.argv:
    out = sys.argv[sys.argv.index("--out") + 1]
    args = [a for a in args if a != out]
fresh = "--fresh" in sys.argv

DIM = re.compile(r"^(?:minecraft:)?husk_([a-z0-9]+)_(\d+)$")
BLOCKS = ("minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel")
VEC = re.compile(r"[-+]?\d*\.?\d+(?:E[-+]?\d+)?", re.I)

def vec(s):
    try:
        v = [float(x) for x in VEC.findall(s)]
        return v if len(v) == 3 else None
    except Exception:
        return None

data = {"version": 2, "maps": {}}
if not fresh and os.path.exists(out):
    data = json.load(open(out))
done = set(data.get("sources", [])) if not fresh else set()
F = collections.defaultdict(lambda: collections.defaultdict(lambda: {"m": collections.Counter(), "yaw": collections.Counter(), "pitch": collections.Counter(), "tr": collections.Counter()}))
B = collections.defaultdict(lambda: collections.defaultdict(collections.Counter))
raids = collections.Counter(); braids = collections.Counter()
for mp, v in data["maps"].items():
    raids[mp] = v.get("raids", 0); braids[mp] = v.get("braids", 0)
    for s in v["spots"]:
        e = F[mp][(s[0], s[1], s[2])]
        e["m"].update(s[3])
        if len(s) > 4 and s[4] is not None: e["yaw"][s[4]] += 1
        if len(s) > 6 and s[6] is not None: e["pitch"][s[6]] += 1
        if len(s) > 5 and s[5] is not None: e["tr"][tuple(s[5])] += 1
    for b in v.get("blocks", []):
        B[mp][(b[0], b[1], b[2])].update(b[3])

for path in args:
    rec = json.load(open(path))
    per = collections.defaultdict(list)
    for e in rec["entities"]:
        mm = DIM.match(e.get("dim", ""))
        if mm and mm.group(1) not in ("hideout", "hall"):
            per[(mm.group(1), e["dim"])].append(e)
    blk = collections.defaultdict(list)
    for b in rec.get("blocks", []):
        mm = DIM.match(b[5])
        if mm and mm.group(1) not in ("hideout", "hall") and b[3] in BLOCKS:
            blk[(mm.group(1), b[5])].append(b)
    for (mp, dim) in sorted(set(per) | set(blk)):
        tag = f"{os.path.basename(path)}|{dim}"
        if tag in done:
            print("skip (already counted):", tag); continue
        done.add(tag)
        nf = nb = 0
        mine = {}
        for e in per.get((mp, dim), []):
            if e["type"] != "minecraft:item_display":
                continue
            sig = e.get("sig") or ""
            if not (sig.startswith("model:nexo:techno_") or sig.startswith("model:nexo:husk_")) or "corpse" in sig:
                continue
            d = e.get("data") or {}
            tr = None
            if ("24" in d or "12" in d) and "error" not in d:
                tr = tuple(round(x, 4) for x in (vec(d["11"]) if "11" in d else [0, 0, 0]) or [0, 0, 0])
            mine[(round(e["x"], 2), round(e["y"], 2), round(e["z"], 2))] = (sig, e.get("yaw"), e.get("pitch"), tr)
        if mine:
            raids[mp] += 1
        for pos, (sig, yaw, pitch, tr) in mine.items():
            f = F[mp][pos]
            f["m"][sig] += 1
            if yaw is not None: f["yaw"][round(yaw, 2)] += 1
            if pitch is not None: f["pitch"][round(pitch, 2)] += 1
            if tr is not None: f["tr"][tr] += 1
            nf += 1
        got = set()
        for b in blk.get((mp, dim), []):
            B[mp][(b[0], b[1], b[2])]["item:" + b[3]] += 1; got.add(1); nb += 1
        for e in per.get((mp, dim), []):
            if e["type"] == "minecraft:chest_minecart":
                B[mp][(round(e["x"], 2), round(e["y"], 2), round(e["z"], 2))]["item:minecraft:chest_minecart"] += 1; got.add(1); nb += 1
        if got:
            braids[mp] += 1
        print(f"{tag}: {nf} furniture spots, {nb} block/cart spots")

import datetime
res = {"version": 2, "generated": datetime.datetime.utcnow().strftime("%Y-%m-%dT%H:%M:%SZ"), "sources": sorted(done), "maps": {}}
for mp in sorted(set(F) | set(B)):
    spots = []
    for (x, y, z), f in sorted(F[mp].items()):
        yaw = f["yaw"].most_common(1)[0][0] if f["yaw"] else None
        tr = list(f["tr"].most_common(1)[0][0]) if f["tr"] else None
        pitch = f["pitch"].most_common(1)[0][0] if f["pitch"] else None
        spots.append([x, y, z, dict(f["m"].most_common()), yaw, tr, pitch])
    blocks = [[x, y, z, dict(c.most_common())] for (x, y, z), c in sorted(B[mp].items())]
    res["maps"][mp] = {"raids": raids[mp], "braids": braids[mp], "spots": spots, "blocks": blocks}
    print(mp, len(spots), "furniture spots from", raids[mp], "raid(s);", len(blocks), "block/cart spots from", braids[mp], "raid(s)")
os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
with open(out, "w") as f:
    f.write(json.dumps(res, separators=(",", ":")))
print("wrote", out, os.path.getsize(out), "bytes")
