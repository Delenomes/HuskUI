#!/usr/bin/env python3
import argparse, csv, glob, json, os, re
from collections import defaultdict
from datetime import datetime, timezone


_CORPSE = re.compile(r"(?i)['\u2019]s corpse|^corpse-\S+$|^\S+-corpse$")


def is_corpse(name):
    return bool(_CORPSE.search(re.sub("\u00a7.", "", str(name)).strip()))


def not_loot(key):
    return key.startswith("head/") or key == "backpack/filler"


NOTE_PREFIX = "money/note_"
_NOTE_KEY = re.compile(r"^money/note_[a-z]+$")
NOTE_KEEP = ("minecraft:custom_model_data", "minecraft:item_model", "minecraft:max_stack_size",
             "minecraft:enchantment_glint_override")
RARITY_COLOR = {"COMMON": "#B7B7B7", "UNCOMMON": "#00FF00", "RARE": "#3DA5FF", "EPIC": "#9900FF",
                "LEGENDARY": "#FFE599", "MYTHIC": "#FF0000", "EXOTIC": "#FF0000"}
OLD_NOTE_RARITY = {"money/small": "COMMON", "money/medium": "UNCOMMON", "money/note": "UNCOMMON",
                   "money/large": "RARE", "money/stash": "EPIC"}
_GREY = "#7A7160"


def is_note_group(key):
    return bool(_NOTE_KEY.match(key or ""))


def _bukkit(stack):
    try:
        pbv = ((stack.get("components") or {}).get("minecraft:custom_data") or {}).get("PublicBukkitValues")
        return pbv if isinstance(pbv, dict) else None
    except AttributeError:
        return None


def note_group(stack):
    pbv = _bukkit(stack)
    if not pbv or "husk:note_amount" not in pbv:
        return None
    r = pbv.get("husk:rarity") or OLD_NOTE_RARITY.get(pbv.get("husk:id", ""))
    return NOTE_PREFIX + r.strip().lower() if r and r.strip() else None


def note_value(stack):
    pbv = _bukkit(stack)
    if not pbv or "husk:note_amount" not in pbv:
        return None
    v = re.sub(r"[^0-9-]", "", str(pbv["husk:note_amount"]))
    return int(v) if v else None


def _text(s, color=None):
    o = {"text": s}
    if color is not None:
        o["color"] = color
    if s or color is not None:
        o["italic"] = False
    return o


def _first_text(e, want=None):
    if not isinstance(e, dict):
        return None
    t = e.get("text") if isinstance(e.get("text"), str) else ""
    if t.strip() and (want is None or t.strip().lower() == want.lower()):
        return _text(t.strip(), e["color"] if isinstance(e.get("color"), str) else None)
    for x in e.get("extra") or []:
        r = _first_text(x, want)
        if r:
            return r
    return None


def _first_coloured(e):
    if not isinstance(e, dict):
        return None
    t = e["text"].strip() if isinstance(e.get("text"), str) else ""
    if t and t not in ("[", "]") and "color" in e:
        return _text(t, e["color"] if isinstance(e.get("color"), str) else None)
    for x in e.get("extra") or []:
        r = _first_coloured(x)
        if r:
            return r
    return None


def note_base(stack, key):
    if not isinstance(stack, dict) or not is_note_group(key):
        return None
    sc = stack.get("components") if isinstance(stack.get("components"), dict) else {}
    rarity = key[len(NOTE_PREFIX):].upper()
    comps = {k: json.loads(json.dumps(sc[k])) for k in NOTE_KEEP if k in sc}
    name_node = _first_text(sc.get("minecraft:item_name")) or _text("Money Note", "#D9C084")
    lore = sc.get("minecraft:lore") if isinstance(sc.get("minecraft:lore"), list) else []
    first = lore[0] if lore else None
    rar = (_first_text(first, rarity) or _first_coloured(first)
           or _text(rarity[0] + rarity[1:].lower(), RARITY_COLOR.get(rarity, "#FFFFFF")))
    paren = _text("(", _GREY)
    paren["extra"] = [rar, _text(")", _GREY)]
    name = _text("")
    name["extra"] = [name_node, " ", paren]
    name["italic"] = False
    comps["minecraft:item_name"] = name
    if first is not None:
        comps["minecraft:lore"] = [json.loads(json.dumps(first))]
    else:
        br = _text("[", _GREY)
        br["extra"] = [json.loads(json.dumps(rar))]
        line = _text("")
        line["extra"] = [br, _text("]", _GREY)]
        line["italic"] = False
        comps["minecraft:lore"] = [line]
    comps["minecraft:custom_data"] = {"PublicBukkitValues": {"husk:id": key, "husk:rarity": rarity, "husk:category": "CURRENCY"}}
    return {"id": stack["id"] if isinstance(stack.get("id"), str) else "minecraft:paper", "count": 1, "components": comps}


def vanilla_sig(stack):
    if not isinstance(stack, dict):
        return None
    comps = stack.get("components") or {}
    if "minecraft:custom_name" in comps or "minecraft:item_name" in comps:
        return None
    iid = stack.get("id")
    lore = comps.get("minecraft:lore") if iid == "minecraft:enchanted_book" and "minecraft:stored_enchantments" not in comps else None
    return json.dumps([iid, comps.get("minecraft:potion_contents"), comps.get("minecraft:stored_enchantments"), lore], sort_keys=True)


def potion_suffix(key):
    return " II" if key.endswith(" II") else " (Long)" if key.endswith(" (Long)") else ""


def potion_variant(stack):
    try:
        pc = (stack.get("components") or {}).get("minecraft:potion_contents")
        p = pc if isinstance(pc, str) else (pc or {}).get("potion", "")
        p = p.split(":")[-1]
        return "strong" if p.startswith("strong_") else "long" if p.startswith("long_") else ""
    except Exception:
        return ""


def language_folds(catalog, weight):
    groups = defaultdict(list)
    for k, st in catalog.items():
        if "/" in k.split(" [")[0]:
            continue
        sig = vanilla_sig(st)
        if sig:
            groups[(sig, potion_suffix(k))].append(k)
    fold = {}
    for keys in groups.values():
        if len(keys) < 2:
            continue
        ascii_keys = [k for k in keys if k.isascii()]
        if not ascii_keys:
            continue
        keep = max(ascii_keys, key=lambda k: (weight.get(k, 0), k))
        for k in keys:
            if k != keep:
                fold[k] = keep
    return fold


def collect(paths):
    out = []
    for p in paths:
        if os.path.isdir(p):
            out += sorted(glob.glob(os.path.join(p, "*.jsonl")))
        else:
            out += sorted(glob.glob(p)) or [p]
    return out


_UPLOADED = re.compile(r"^(.+)_(\d{4,})_\d{4}-\d{2}-\d{2}\.jsonl$")


def latest_uploads(paths):
    best, rest = {}, []
    for p in paths:
        m = _UPLOADED.match(os.path.basename(p))
        if not m:
            rest.append(p)
            continue
        who, n = m.group(1).lower(), int(m.group(2))
        if who not in best or n > best[who][0]:
            best[who] = (n, p)
    return rest + sorted(p for _, p in best.values())


def contributor(path):
    name = os.path.basename(path)
    m = _UPLOADED.match(name)
    if m:
        return m.group(1)
    for suffix in (".personal.jsonl", ".session.jsonl", ".jsonl"):
        if name.endswith(suffix):
            return name[: -len(suffix)]
    return name


def parse_date(s, end=False):
    d = datetime.strptime(s, "%Y-%m-%d").replace(tzinfo=timezone.utc)
    ms = int(d.timestamp() * 1000)
    return ms + 86_400_000 - 1 if end else ms


def canon(v):
    return json.dumps(v, sort_keys=True, separators=(",", ":"), ensure_ascii=False)


def model_sig(stack):
    comps = (stack or {}).get("components") or {}
    sid = (stack or {}).get("id", "")
    im = comps.get("minecraft:item_model")
    if isinstance(im, str):
        return "model:" + im
    cmd = comps.get("minecraft:custom_model_data")
    if cmd is not None:
        return "cmd:" + sid + ":" + canon(cmd)
    return "item:" + sid if sid else None


def best_icon(cands):
    best = None
    for c in cands:
        if best is None:
            best = c
            continue
        cd, bd = c["source"] == "item_display", best["source"] == "item_display"
        if c["votes"] > best["votes"] or (c["votes"] == best["votes"] and cd and not bd):
            best = c
    return best


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("inputs", nargs="+")
    ap.add_argument("-o", "--out", default="collective.json")
    ap.add_argument("--since")
    ap.add_argument("--until")
    ap.add_argument("--rules")
    ap.add_argument("--aliases", help="container_aliases.json ({\"aliases\": {\"duplicate name\": \"kept name\"}}): the duplicates are counted as the kept container")
    ap.add_argument("--base", help="previous collective.json: its item snapshots / icons are kept where new data has none")
    ap.add_argument("--min-searches", type=int, default=1, help="drop containers with fewer searches than this")
    ap.add_argument("--pretty", action="store_true")
    ap.add_argument("--csv")
    ap.add_argument("--models-in")
    ap.add_argument("--models-out")
    args = ap.parse_args()

    rules = json.load(open(args.rules, encoding="utf-8")) if args.rules else {}
    ex_c = set(rules.get("excludeContainers", []))
    ex_i = set(rules.get("excludeItems", []))
    ren_i = rules.get("renameItems", {})
    ren_c = dict(rules.get("renameContainers", {}))
    if args.aliases and os.path.exists(args.aliases):
        al = json.load(open(args.aliases, encoding="utf-8")).get("aliases", {})
        for dup in al:
            kept = al[dup]
            for _ in range(10):
                if kept in al and al[kept] != kept:
                    kept = al[kept]
                else:
                    break
            ren_c.setdefault(dup, kept)
    ex_p = {x.lower() for x in rules.get("excludeContributors", [])}
    since = parse_date(args.since) if args.since else None
    until = parse_date(args.until, end=True) if args.until else None

    files = latest_uploads(collect(args.inputs))
    if not files:
        print("No .jsonl files found: writing an empty summary.")

    seen = set()
    searches = defaultdict(int)
    hits = defaultdict(lambda: defaultdict(int))
    nodes = defaultdict(int)
    nmin, nmax = {}, {}
    per_search = defaultdict(list)
    catalog = {}
    icons = defaultdict(list)
    per_contrib = defaultdict(int)
    skipped = defaultdict(int)
    item_total = defaultdict(int)
    tmin, tmax = None, None
    note_vals = defaultdict(list)
    note_seen = defaultdict(list)

    for path in files:
        who = contributor(path)
        if who.lower() in ex_p:
            print(f"Skipping {os.path.basename(path)} (excluded contributor)")
            continue
        bad = 0
        first = True
        with open(path, encoding="utf-8", errors="replace") as fh:
            for line in fh:
                line = line.strip()
                if not line:
                    continue
                if first:
                    first = False
                    try:
                        meta = json.loads(line)
                    except ValueError:
                        meta = {}
                    if not isinstance(meta, dict) or meta.get("k") != "meta" or meta.get("v") != 5:
                        print(f"Skipping {os.path.basename(path)} (not format v5)")
                        skipped["file not v5"] += 1
                        break
                    continue
                try:
                    o = json.loads(line)
                    k = o.get("k")
                    if k == "search":
                        cont = ren_c.get(o["c"], o["c"])
                        mp = o.get("m") or ""
                        if o.get("corpse"):
                            skipped["player corpse"] += 1
                            continue
                        if not mp:
                            skipped["no map"] += 1
                            continue
                        if is_corpse(cont) or cont in ex_c or o["c"] in ex_c:
                            skipped["excluded container"] += 1
                            continue
                        key = (o["s"], o["n"])
                        if key in seen:
                            skipped["duplicate"] += 1
                            continue
                        seen.add(key)
                        t = o["t"]
                        if (since is not None and t < since) or (until is not None and t > until):
                            skipped["outside date range"] += 1
                            continue
                        tmin = t if tmin is None else min(tmin, t)
                        tmax = t if tmax is None else max(tmax, t)
                        got = []
                        vals = {}
                        for iv in o.get("val") or []:
                            try:
                                vals[int(iv[0])] = int(iv[1])
                            except (TypeError, ValueError, IndexError):
                                pass
                        got_vals = []
                        for idx, (name, _amount) in enumerate(o["i"]):
                            name = ren_i.get(name, name)
                            if not_loot(name):
                                skipped["not loot (player head / filler cell)"] += 1
                                continue
                            if name not in ex_i:
                                got.append(name)
                                if idx in vals and is_note_group(name):
                                    got_vals.append((name, vals[idx]))
                        if not got:
                            skipped["empty search (no loot)"] += 1
                            continue
                        for name, v in got_vals:
                            note_vals[name].append(v)
                        mc = (mp, cont)
                        searches[mc] += 1
                        per_contrib[who] += 1
                        for name in got:
                            hits[mc][name] += 1
                            item_total[name] += 1
                        nodes[mc] += len(got)
                        nmin[mc] = len(got) if mc not in nmin else min(nmin[mc], len(got))
                        nmax[mc] = len(got) if mc not in nmax else max(nmax[mc], len(got))
                        per_search[mc].append(got)
                    elif k == "item":
                        name = ren_i.get(o["key"], o["key"])
                        if name not in ex_i and o.get("stack") is not None:
                            if name.startswith("money/") and not is_note_group(name):
                                g, v = note_group(o["stack"]), note_value(o["stack"])
                                if g and v is not None:
                                    note_seen[g].append(v)
                            old = catalog.get(name)
                            if old is None or (not potion_suffix(name) and potion_variant(old) and not potion_variant(o["stack"])):
                                catalog[name] = o["stack"]
                    elif k == "icon":
                        cont = ren_c.get(o["c"], o["c"])
                        if is_corpse(cont) or cont in ex_c:
                            continue
                        lst = icons[cont]
                        m = next((x for x in lst if x["stack"] == o["stack"]), None)
                        if m:
                            m["votes"] += 1
                        else:
                            lst.append({"source": o.get("source", ""), "votes": 1, "stack": o["stack"]})
                except Exception:
                    bad += 1
        if bad:
            print(f"  {os.path.basename(path)}: {bad} unreadable line(s) skipped")

    if args.base and os.path.exists(args.base):
        base = json.load(open(args.base, encoding="utf-8"))
        if base.get("formatVersion") != 5:
            base = {}
        for k, v in (base.get("catalog") or {}).items():
            catalog.setdefault(ren_i.get(k, k), v)
        for c, ic in (base.get("icons") or {}).items():
            c = ren_c.get(c, c)
            if not icons.get(c) and ic.get("stack") is not None:
                icons[c].append({"source": ic.get("source", ""), "votes": 0, "stack": ic["stack"]})

    for k in [k for k in catalog if not_loot(k)]:
        catalog.pop(k)

    note_fold = {}
    for k in set(catalog) | set(item_total):
        if k.startswith("money/") and not is_note_group(k):
            g = note_group(catalog[k]) if k in catalog else None
            if g is None and k in OLD_NOTE_RARITY:
                g = NOTE_PREFIX + OLD_NOTE_RARITY[k].lower()
            if g:
                note_fold[k] = g
    if note_fold:
        best = {}
        for a, b in note_fold.items():
            if a in catalog and (b not in best or item_total.get(a, 0) > item_total.get(best[b], 0)):
                best[b] = a
        for b, a in best.items():
            if b not in catalog:
                base_snap = note_base(catalog[a], b)
                if base_snap:
                    catalog[b] = base_snap
        for h in hits.values():
            for a, b in note_fold.items():
                if a in h:
                    h[b] += h.pop(a)
        for a, b in note_fold.items():
            if a in item_total:
                item_total[b] += item_total.pop(a)
            catalog.pop(a, None)
        for lst in per_search.values():
            for got in lst:
                got[:] = [note_fold.get(x, x) for x in got]
        print(f"Folded {len(note_fold)} money note key(s) into rarity groups: "
              + ", ".join(f"{a} -> {b}" for a, b in sorted(note_fold.items())))

    fold = language_folds(catalog, item_total)
    if fold:
        for h in hits.values():
            for a, b in fold.items():
                if a in h:
                    h[b] += h.pop(a)
        for a, b in fold.items():
            if a in item_total:
                item_total[b] += item_total.pop(a)
            catalog.pop(a, None)
        for lst in per_search.values():
            for got in lst:
                got[:] = [fold.get(x, x) for x in got]
        print(f"Folded {len(fold)} translated item key(s) into their English keys, e.g. "
              + ", ".join(f"{a} -> {b}" for a, b in list(fold.items())[:5]))

    containers = {}
    for mc in sorted(searches, key=lambda x: (x[0], x[1].lower())):
        if searches[mc] < args.min_searches:
            continue
        items = dict(sorted(hits[mc].items(), key=lambda kv: (-kv[1], kv[0].lower())))
        containers[mc] = {"searches": searches[mc], "nodes": nodes[mc],
                          "minNodes": nmin.get(mc, 0), "maxNodes": nmax.get(mc, 0), "items": items}
    names = sorted({c for _, c in containers}, key=str.lower)

    used_items = {i for c in containers.values() for i in c["items"]}
    maps = {}
    for (mp, cont), c in containers.items():
        maps.setdefault(mp, {"containers": {}})["containers"][cont] = c
    out = {
        "formatVersion": 5,
        "generated": datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC"),
        "validFrom": args.since,
        "maps": dict(sorted(maps.items())),
        "catalog": {k: catalog[k] for k in sorted(catalog, key=str.lower) if k in used_items},
        "icons": {},
        "values": {},
    }
    for g in sorted(set(note_vals) | set(note_seen)):
        vs, seen_vs = note_vals.get(g, []), note_seen.get(g, [])
        if vs or seen_vs:
            out["values"][g] = {"min": min(vs + seen_vs), "max": max(vs + seen_vs), "n": len(vs), "sum": sum(vs)}
    for cont in names:
        b = best_icon(icons.get(cont, []))
        if b:
            out["icons"][cont] = {"source": b["source"], "stack": b["stack"]}

    with open(args.out, "w", encoding="utf-8") as fh:
        if args.pretty:
            json.dump(out, fh, indent=2, ensure_ascii=False)
        else:
            json.dump(out, fh, separators=(",", ":"), ensure_ascii=False)

    if args.csv:
        with open(args.csv, "w", newline="", encoding="utf-8-sig") as fh:
            w = csv.writer(fh)
            w.writerow(["map", "container", "searches", "nodes", "item", "nodes_of_item", "chance_per_node_percent"])
            for (mp, cont), c in containers.items():
                for item, h in c["items"].items():
                    w.writerow([mp, cont, c["searches"], c["nodes"], item, h,
                                round(100 * h / c["nodes"], 3) if c["nodes"] else 0])

    flagged = 0
    for cont in containers:
        runs = per_search[cont]
        counts = sorted(len(r) for r in runs)
        if len(runs) < 40 or counts[0] == counts[-1]:
            continue
        cut = counts[len(counts) // 2]
        low = [r for r in runs if len(r) <= cut]
        high = [r for r in runs if len(r) > cut]
        nl, nh = sum(map(len, low)), sum(map(len, high))
        if min(nl, nh) < 60:
            continue
        for item in containers[cont]["items"]:
            a = sum(r.count(item) for r in low)
            b = sum(r.count(item) for r in high)
            if a + b < 20:
                continue
            fa, fb = a / nl, b / nh
            if max(fa, fb) > 1.6 * max(min(fa, fb), 1e-9):
                if flagged == 0:
                    print("\nShare of nodes differs between small and big searches (lobby-size effect?):")
                flagged += 1
                print(f"  {cont[0]} / {cont[1]} / {item}: {100*fa:.1f}% in searches with <= {cut} nodes ({nl} nodes), "
                      f"{100*fb:.1f}% in bigger ones ({nh} nodes)")
    if flagged == 0:
        print("\nLobby-size check: no item's share of nodes differs noticeably between small and big searches.")

    if args.models_out:
        existing = {}
        if args.models_in and os.path.exists(args.models_in):
            existing = json.load(open(args.models_in, encoding="utf-8")).get("containers", {})
        models = dict(existing)
        drafts = 0
        for cont in names:
            old = existing.get(cont)
            if old is not None and old.get("verified", True) is not False:
                continue
            by_sig = {}
            for c in icons.get(cont, []):
                sg = model_sig(c["stack"])
                if not sg:
                    continue
                e = by_sig.setdefault(sg, {"model": sg, "votes": 0, "source": c["source"], "stack": c["stack"]})
                e["votes"] += c["votes"]
                if c["source"] == "item_display":
                    e["source"] = "item_display"
            ranked = sorted(by_sig.values(), key=lambda e: (-e["votes"], e["source"] != "item_display"))
            entry = {"model": ranked[0]["model"] if ranked else "", "verified": False,
                     "candidates": [{"model": e["model"], "votes": e["votes"], "source": e["source"]} for e in ranked]}
            if ranked:
                entry["stack"] = ranked[0]["stack"]
            models[cont] = entry
            drafts += 1
        with open(args.models_out, "w", encoding="utf-8") as fh:
            json.dump({"formatVersion": 1, "containers": dict(sorted(models.items(), key=lambda kv: kv[0].lower()))},
                      fh, indent=2, ensure_ascii=False)
        confirmed = sum(1 for e in models.values() if e.get("verified", True) is not False)
        print(f"\nWrote {args.models_out}: {confirmed} confirmed, {drafts} draft entr(ies) to check")
        by_model = defaultdict(list)
        for cont, e in models.items():
            m = e.get("model") or model_sig(e.get("stack"))
            if m:
                by_model[m].append(cont)
        shared = {m: cs for m, cs in by_model.items() if len(cs) > 1}
        for m, cs in shared.items():
            print(f"  WARNING shared model {m}: {'; '.join(cs)}")
        multi = [c for c, e in models.items() if e.get("verified", True) is False and len(e.get("candidates", [])) > 1]
        if multi:
            print("  Several candidate models (check which is right): " + "; ".join(multi))
        empty = [c for c, e in models.items() if not e.get("model") and not e.get("stack")]
        if empty:
            print("  No model known yet (fill in by hand): " + "; ".join(empty))

    fmt = lambda ms: datetime.fromtimestamp(ms / 1000, timezone.utc).strftime("%Y-%m-%d") if ms else "-"
    print(f"\nWrote {args.out}: {len(maps)} map(s), {len(containers)} map container(s), {len(used_items)} item(s), "
          f"{sum(c['searches'] for c in containers.values())} search(es), data {fmt(tmin)} .. {fmt(tmax)}")
    print("Contributors: " + (", ".join(f"{n} ({c})" for n, c in sorted(per_contrib.items())) or "none"))
    for g, v in out["values"].items():
        avg = f", average ${v['sum'] / v['n']:,.0f} over {v['n']} note(s)" if v["n"] else " (old snapshots only)"
        print(f"Money notes {g[len(NOTE_PREFIX):]}: ${v['min']:,} - ${v['max']:,}{avg}")
    if skipped:
        print("Skipped: " + ", ".join(f"{n} x{c}" for n, c in skipped.items()))
    low = [(f"{c[0]}/{c[1]}", d["searches"]) for c, d in containers.items() if d["searches"] < 30]
    if low:
        print("Low sample (<30 searches): " + ", ".join(f"{c} ({n})" for c, n in low))
    once = sorted(i for i, n in item_total.items() if n == 1 and i in used_items)
    if once:
        print("Items seen in only one search (check for typos): " + "; ".join(once[:25]) + (" ..." if len(once) > 25 else ""))
    nosnap = sorted(i for i in used_items if i not in catalog)
    if nosnap:
        print("Items without a snapshot (will use a plain icon): " + "; ".join(nosnap[:25]) + (" ..." if len(nosnap) > 25 else ""))
    noicon = [c for c in names if c not in out["icons"]]
    if noicon:
        print("Containers without an icon: " + "; ".join(noicon[:25]))


if __name__ == "__main__":
    main()
