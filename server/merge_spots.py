#!/usr/bin/env python3
import argparse, collections, datetime, json, math, os, re, sys

ap = argparse.ArgumentParser()
ap.add_argument("--in", dest="src", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--seed")
ap.add_argument("--quorum", type=int, default=2)
ap.add_argument("--reach", type=float, default=45.0)
ap.add_argument("--session-gap", type=float, default=6 * 3600.0)
ap.add_argument("--transient-after", type=int, default=15)
ap.add_argument("--transient-share", type=float, default=0.6)
ap.add_argument("--transient-min", type=int, default=10)
ap.add_argument("--bosses")
ap.add_argument("--explain", action="store_true")
a = ap.parse_args()

FURN = re.compile(r"^model:nexo:[a-z0-9_]+$")
BLOCK_SIGS = {"item:minecraft:chest", "item:minecraft:trapped_chest", "item:minecraft:barrel"}


def block_sig(sig):
    return sig in BLOCK_SIGS or sig.endswith("copper_chest")
CART = "item:minecraft:chest_minecart"
MAP = re.compile(r"^[a-z0-9]{1,24}$")


def r2(v): return round(float(v), 2)


class Near:
    def __init__(self, items):
        self.g = collections.defaultdict(list)
        for i, (x, y, z, v) in enumerate(items):
            self.g[(math.floor(x / 2), math.floor(z / 2))].append((i, (x, y, z), v))

    def find(self, q, limit):
        cx, cz = math.floor(q[0] / 2), math.floor(q[2] / 2)
        best = None
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                for i, p, v in self.g.get((cx + dx, cz + dz), ()):
                    d = math.dist(q, p)
                    if d < limit and (best is None or (d, i) < best[:2]):
                        best = (d, i, v)
        return best[2] if best else None


class Furn:
    __slots__ = ("models", "yaw", "pitch", "tr", "installs", "cov", "seed", "last")

    def __init__(self):
        self.models = collections.Counter(); self.yaw = collections.Counter(); self.pitch = collections.Counter()
        self.tr = collections.Counter(); self.installs = set(); self.cov = 0; self.seed = False; self.last = 0.0

    def add(self, install, e, t=0.0):
        self.installs.add(install); self.models[e[3]] += 1; self.last = max(self.last, t)
        self.yaw[r2(e[4])] += 1; self.pitch[r2(e[5])] += 1
        if len(e) == 9: self.tr[(round(e[6], 4), round(e[7], 4), round(e[8], 4))] += 1

class Blk:
    __slots__ = ("sigs", "names", "installs", "cov", "seed")

    def __init__(self):
        self.sigs = collections.Counter(); self.names = collections.Counter(); self.installs = set(); self.cov = 0; self.seed = False


F = collections.defaultdict(dict)
P = collections.defaultdict(dict)
B = collections.defaultdict(dict)
raids = collections.Counter(); braids = collections.Counter()
raid_trails = collections.defaultdict(list)
frames = collections.defaultdict(dict)
doors = collections.defaultdict(lambda: collections.defaultdict(dict))
model_names = collections.defaultdict(collections.Counter)
sight = collections.defaultdict(lambda: collections.defaultdict(list))
opened = collections.defaultdict(list)
USERNAME = re.compile(r"^[A-Za-z0-9_]{3,16}$")

if a.seed and os.path.exists(a.seed):
    seed = json.load(open(a.seed))
    for mp, v in seed.get("maps", {}).items():
        raids[mp] += v.get("raids", 0); braids[mp] += v.get("braids", 0)
        for s in v.get("spots", []):
            k = (r2(s[0]), r2(s[1]), r2(s[2]))
            f = F[mp].get(k) or F[mp].setdefault(k, Furn()); f.seed = True
            f.models.update(s[3])
            if len(s) > 4 and s[4] is not None: f.yaw[s[4]] += 1
            if len(s) > 5 and s[5] is not None: f.tr[tuple(s[5])] += 1
            if len(s) > 6 and s[6] is not None: f.pitch[s[6]] += 1
            f.cov += max(sum(s[3].values()), v.get("raids", 0))
        for b in v.get("blocks", []):
            k = (r2(b[0]), r2(b[1]), r2(b[2]))
            x = B[mp].setdefault(k, Blk()); x.seed = True
            x.sigs.update(b[3]); x.cov += max(sum(b[3].values()), v.get("braids", 0))

seen_raid = set(); n_files = 0
for root, _, files in os.walk(a.src):
    for name in sorted(files):
        if not name.endswith(".json") or name.startswith("."):
            continue
        try:
            path = os.path.join(root, name)
            o = json.load(open(path))
            seen_at = os.path.getmtime(path)
            mp, install, raid = o["map"], name.split("_")[0], o["raid"]
            if not MAP.match(mp) or raid in seen_raid:
                continue
            seen_raid.add(raid)
            rt = o.get("t")
            rt = float(rt) if isinstance(rt, (int, float)) and 1.6e9 < rt <= seen_at + 600 else seen_at
            n_files += 1
            fr = o.get("frame")
            if isinstance(fr, dict) and all(isinstance(fr.get(k), (int, float)) for k in ("cx", "cz", "width")) \
                    and 64 <= fr["width"] <= 8192:
                frames[mp][install] = (float(fr["cx"]), float(fr["cz"]), float(fr["width"]))
            for d in o.get("doors") or []:
                if isinstance(d, dict) and str(d.get("key", "")).startswith("key/") and all(isinstance(d.get(k), (int, float)) for k in "xyz"):
                    doors[mp][d["key"]][install] = (float(d["x"]), float(d["y"]), float(d["z"]))
            trail = [(p[0], p[1]) for p in o["trail"]]
            wants_f = bool(o["furniture"]); wants_b = bool(o["blocks"] or o["carts"])
            raid_trails[mp].append((trail, wants_f, wants_b, rt))
            if wants_f: raids[mp] += 1
            if wants_b: braids[mp] += 1
            for e in o["furniture"]:
                if not FURN.match(e[3]): continue
                k = (r2(e[0]), r2(e[1]), r2(e[2]))
                sight[mp][(k, e[3])].append(rt)
                f = F[mp].get(k)
                if f is None:
                    first = P[mp].get(k)
                    if first is None:
                        P[mp][k] = (install, [(e, seen_at)]); continue
                    if first[0] == install:
                        first[1].append((e, seen_at)); continue
                    f = F[mp][k] = Furn()
                    for old, old_at in P[mp].pop(k)[1]: f.add(first[0], old, old_at)
                f.add(install, e, seen_at)
            blk_by_pos = {}
            for e in o["blocks"]:
                if not block_sig(e[3]): continue
                k = (r2(math.floor(e[0])), r2(math.floor(e[1])), r2(math.floor(e[2])))
                x = B[mp].get(k) or B[mp].setdefault(k, Blk()); x.installs.add(install); x.sigs[e[3]] += 1; blk_by_pos[k] = x
            for e in o["carts"]:
                k = (r2(e[0]), r2(e[1]), r2(e[2]))
                x = B[mp].get(k) or B[mp].setdefault(k, Blk()); x.installs.add(install); x.sigs[CART] += 1; blk_by_pos[k] = x
            srch = o.get("searches") or []
            if srch:
                near_blk = Near([(k[0], k[1], k[2], x) for k, x in blk_by_pos.items()])
                near_ent = Near([(e[0], e[1], e[2], e[3]) for e in o["furniture"] if FURN.match(e[3])]
                                + [(e[0], e[1], e[2], CART) for e in o.get("carts") or []])
                near_bsig = Near([(math.floor(e[0]), math.floor(e[1]), math.floor(e[2]), e[3]) for e in o["blocks"] if block_sig(e[3])])
            for q in srch:
                qp = (q["x"], q["y"], q["z"])
                if q.get("kind") == "entity": opened[mp].append((q["name"], qp, rt))
                best = near_blk.find(qp, 2.0)
                if best is not None: best.names[q["name"]] += 1
                sig = near_ent.find(qp, 1.01) if q.get("kind") == "entity" else near_bsig.find(qp, 0.6)
                if sig: model_names[sig][q["name"]] += 1
        except Exception as ex:
            print("skipped", name, ex, file=sys.stderr)

def published(x):
    return x.seed or len(x.installs) >= a.quorum


for mp in set(F) | set(P):
    for k, (inst, es) in P[mp].items():
        f = F[mp].setdefault(k, Furn())
        for e, t in es: f.add(inst, e, t)
    P[mp].clear()
    groups = collections.defaultdict(list)
    for k, f in F[mp].items():
        groups[(math.floor(k[0]), math.floor(k[1]), math.floor(k[2]))].append((k, f))
    merged, folded = {}, 0
    for g in groups.values():
        g.sort(key=lambda kf: (kf[1].last, len(kf[1].installs), sum(kf[1].models.values())))
        k, keep = g[-1]
        for _, f in g[:-1]:
            keep.models.update(f.models); keep.installs |= f.installs; keep.cov += f.cov; keep.seed = keep.seed or f.seed
            folded += 1
        merged[k] = keep
    F[mp] = merged
    if folded:
        print(f"{mp}: {folded} outdated furniture position(s) folded into the newest one in the same block", file=sys.stderr)

def cell(x, z):
    return int(x // 64), int(z // 64)

R2 = a.reach ** 2

def seen(sx, sz, around):
    for pts, x0, x1, z0, z1 in around:
        dx = x0 - sx if sx < x0 else (sx - x1 if sx > x1 else 0)
        dz = z0 - sz if sz < z0 else (sz - z1 if sz > z1 else 0)
        if dx * dx + dz * dz > R2: continue
        for px, pz in pts:
            if (px - sx) ** 2 + (pz - sz) ** 2 <= R2:
                return True
    return False

for mp in set(F) | set(B):
    fcells, bcells = collections.defaultdict(list), collections.defaultdict(list)
    for pos, f in F[mp].items():
        if published(f): fcells[cell(pos[0], pos[2])].append((pos[0], pos[2], f))
    for pos, x in B[mp].items():
        if published(x): bcells[cell(pos[0], pos[2])].append((pos[0], pos[2], x))
    for trail, wf, wb, _ in raid_trails.get(mp, []):
        g = collections.defaultdict(list)
        for x, z in trail: g[cell(x, z)].append((x, z))
        box = {c: (pts, min(p[0] for p in pts), max(p[0] for p in pts), min(p[1] for p in pts), max(p[1] for p in pts))
               for c, pts in g.items()}
        near = {(cx + dx, cz + dz) for cx, cz in g for dx in (-1, 0, 1) for dz in (-1, 0, 1)}
        for c in near:
            lists = [l for l in ((fcells.get(c) if wf else None), (bcells.get(c) if wb else None)) if l]
            if not lists: continue
            around = [box[n] for n in ((c[0] + dx, c[1] + dz) for dx in (-1, 0, 1) for dz in (-1, 0, 1)) if n in box]
            for lst in lists:
                for sx, sz, spot in lst:
                    if seen(sx, sz, around):
                        spot.cov += 1

def sessions(times):
    n, last = 0, None
    for t in sorted(times):
        if last is None or t - last > a.session_gap:
            n, last = n + 1, t
    return n

transient = collections.defaultdict(set)
for mp, by in sight.items():
    infos, cell_raids = [], collections.defaultdict(list)
    for trail, wf, _, t in raid_trails.get(mp, []):
        if not wf: continue
        g = collections.defaultdict(list)
        for x, z in trail: g[cell(x, z)].append((x, z))
        box = {c: (pts, min(p[0] for p in pts), max(p[0] for p in pts), min(p[1] for p in pts), max(p[1] for p in pts))
               for c, pts in g.items()}
        for c in box: cell_raids[c].append(len(infos))
        infos.append((t, box))
    judged = collections.defaultdict(lambda: [0, 0])
    for (pos, sig), times in by.items():
        if sessions(times) > 1:
            judged[sig][0] += 1
            continue
        after, c0 = max(times) + a.session_gap, cell(pos[0], pos[2])
        near = [(c0[0] + dx, c0[1] + dz) for dx in (-1, 0, 1) for dz in (-1, 0, 1)]
        later = 0
        for i in {i for c in near for i in cell_raids.get(c, ())}:
            t, box = infos[i]
            if t > after and seen(pos[0], pos[2], [box[n] for n in near if n in box]):
                later += 1
                if later >= a.transient_after: break
        if later >= a.transient_after:
            judged[sig][0] += 1
            judged[sig][1] += 1
    for sig, (n, once) in sorted(judged.items()):
        flagged = n >= a.transient_min and once >= a.transient_share * n
        if flagged: transient[mp].add(sig)
        if flagged or a.explain:
            print(f"{mp}: {sig} {'looks like a one-off spawn' if flagged else 'is kept'} ({once} of {n} judged positions never seen "
                  f"again){', its spots are dropped' if flagged else ''}", file=sys.stderr)

out = {"version": 2, "generated": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
       "uploads": n_files, "maps": {}}
for mp in sorted(set(F) | set(B) | set(P)):
    spots, blocks = [], []
    for pos, f in sorted(F[mp].items()):
        if not f.seed and len(f.installs) < a.quorum: continue
        if f.models and f.models.most_common(1)[0][0] in transient[mp]: continue
        yaw = f.yaw.most_common(1)[0][0] if f.yaw else None
        pitch = f.pitch.most_common(1)[0][0] if f.pitch else None
        tr = list(f.tr.most_common(1)[0][0]) if f.tr else None
        spots.append([pos[0], pos[1], pos[2], dict(f.models.most_common()), yaw, tr, pitch, f.cov])
    for pos, x in sorted(B[mp].items()):
        if not x.seed and len(x.installs) < a.quorum: continue
        blocks.append([pos[0], pos[1], pos[2], dict(x.sigs.most_common()), x.cov, dict(x.names.most_common())])
    out["maps"][mp] = {"raids": raids[mp], "braids": braids[mp], "spots": spots, "blocks": blocks}
    print(f"{mp}: {len(spots)} furniture spots, {len(blocks)} block/cart spots, {raids[mp]}/{braids[mp]} raids", file=sys.stderr)
def median(v):
    v = sorted(v); n = len(v)
    return v[n // 2] if n % 2 else (v[n // 2 - 1] + v[n // 2]) / 2
out["frames"] = {}
for mp, by in sorted(frames.items()):
    if len(by) < a.quorum: continue
    vals = list(by.values())
    out["frames"][mp] = {"cx": round(median([v[0] for v in vals]), 2), "cz": round(median([v[1] for v in vals]), 2),
                         "width": round(median([v[2] for v in vals]), 2), "installs": len(by)}
    print(f"{mp}: map frame from {len(by)} install(s): {out['frames'][mp]}", file=sys.stderr)
out["doors"] = {}
for mp, keys in sorted(doors.items()):
    for key, by in sorted(keys.items()):
        if len(by) < a.quorum: continue
        vals = list(by.values())
        out["doors"].setdefault(mp, {})[key] = {"x": round(median([v[0] for v in vals]), 2), "y": round(median([v[1] for v in vals]), 2),
                                                "z": round(median([v[2] for v in vals]), 2), "installs": len(by)}
    if mp in out["doors"]:
        print(f"{mp}: {len(out['doors'][mp])} door(s)", file=sys.stderr)
bosses = set()
for mp, rows in sorted(opened.items()):
    fixed = [(k[0], k[1], k[2], 1) for k in B.get(mp, {})]
    fixed += [(k[0], k[1], k[2], 1) for (k, sig), times in sight.get(mp, {}).items()
              if sig not in transient[mp] and sessions(times) > 1]
    fixed += [(k[0], k[1], k[2], 1) for k, f in F.get(mp, {}).items()
              if published(f) and f.models and f.models.most_common(1)[0][0] not in transient[mp]]
    near_fixed = Near(fixed)
    stats = collections.defaultdict(lambda: [0, 0, []])
    for name, qp, t in rows:
        st = stats[name]
        st[0] += 1
        if near_fixed.find(qp, 1.5) is None: st[1] += 1
        st[2].append(t)
    for name, (n, loose, times) in sorted(stats.items()):
        roams = n >= 3 and loose >= 0.8 * n and sessions(times) > 1
        if roams and not USERNAME.match(name):
            bosses.add(name)
            print(f"{mp}: boss container {name!r} ({loose} of {n} opened away from any fixed container, "
                  f"{sessions(times)} raids)", file=sys.stderr)
        elif a.explain and n >= 3 and loose >= 0.5 * n:
            why = "looks like a player name" if roams else f"only {loose} of {n} opened away from fixed containers, {sessions(times)} raid(s)"
            print(f"{mp}: {name!r} is not a boss, {why}", file=sys.stderr)
if a.bosses and os.path.exists(a.bosses):
    try:
        bf = json.load(open(a.bosses))
        bosses |= {n for n in bf.get("add", []) if isinstance(n, str)}
        bosses -= {n for n in bf.get("remove", []) if isinstance(n, str)}
    except Exception as ex:
        print("bosses file skipped:", ex, file=sys.stderr)
out["bosses"] = sorted(bosses)
print(f"bosses: {out['bosses']}", file=sys.stderr)
out["models"] = {}
for sig, names in sorted(model_names.items()):
    if sum(names.values()) < 3: continue
    out["models"][sig] = dict(names.most_common(5))
    top, n = names.most_common(1)[0]
    print(f"model {sig}: {top} ({n} of {sum(names.values())} searches)", file=sys.stderr)
with open(a.out, "w") as fh:
    fh.write(json.dumps(out, separators=(",", ":")))
print(f"{n_files} uploaded raid file(s) merged -> {a.out}", file=sys.stderr)
