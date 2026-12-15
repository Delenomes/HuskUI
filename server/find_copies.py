#!/usr/bin/env python3
import argparse
import json
import os
import re
import shutil
from collections import defaultdict

UPLOADED = re.compile(r"^(.+)_(\d{4,})_\d{4}-\d{2}-\d{2}\.jsonl$")


def searches(path):
    out = set()
    with open(path, encoding="utf-8", errors="replace") as fh:
        for line in fh:
            if '"search"' not in line:
                continue
            try:
                o = json.loads(line)
                if o.get("k") == "search":
                    out.add((o["s"], o["n"]))
            except (ValueError, KeyError, TypeError):
                pass
    return out


def main():
    ap = argparse.ArgumentParser(description="Find (and move away) uploaded histories that copy another player's.")
    ap.add_argument("dir", nargs="?", default="/var/lib/containerlogger/incoming")
    ap.add_argument("--move", action="store_true", help="move every file of each copy to <dir>_copies/")
    a = ap.parse_args()

    files = defaultdict(list)
    for name in os.listdir(a.dir):
        m = UPLOADED.match(name)
        if m:
            files[m.group(1).lower()].append((int(m.group(2)), name, m.group(1)))

    latest = {}
    for ign, lst in files.items():
        count, name, shown = max(lst)
        s = searches(os.path.join(a.dir, name))
        if s:
            latest[ign] = (shown, name, count, s)

    order = sorted(latest, key=lambda i: (-len(latest[i][3]), -latest[i][2], i))
    copy_of, near = {}, []
    for i, ign in enumerate(order):
        s = latest[ign][3]
        for src in order[:i]:
            if src in copy_of:
                continue
            if s <= latest[src][3]:
                copy_of[ign] = src
                break
        else:
            best = max(order[:i], key=lambda src: len(s & latest[src][3]), default=None)
            if best is not None and len(s & latest[best][3]) >= 0.9 * len(s):
                near.append((ign, best, len(s - latest[best][3])))

    groups = defaultdict(list)
    for ign, src in copy_of.items():
        groups[src].append(ign)
    total = sum(len(files[i]) for i in copy_of)
    for src, cs in sorted(groups.items(), key=lambda g: -len(g[1])):
        shown, name, count, s = latest[src]
        print(f"{shown} ({len(s)} searches, upload {count}): {len(cs)} cop{'y' if len(cs) == 1 else 'ies'}")
        for c in sorted(cs, key=lambda c: latest[c][1].lower()):
            print(f"    {latest[c][0]:<20} {len(latest[c][3]):>6} searches  " + ", ".join(sorted(n for _, n, _ in files[c])))
    for ign, src, own in near:
        print(f"kept: {latest[ign][0]} shares 90%+ of its searches with {latest[src][0]} but has {own} of its own")
    print(f"{len(copy_of)} copied player(s), {total} file(s), out of {len(latest)} players with searches")

    if a.move and copy_of:
        dest = a.dir.rstrip("/") + "_copies"
        os.makedirs(dest, exist_ok=True)
        for ign in copy_of:
            for _, name, _ in files[ign]:
                shutil.move(os.path.join(a.dir, name), os.path.join(dest, name))
        print(f"moved {total} file(s) to {dest}")
    elif copy_of:
        print("dry run: add --move to move them")


if __name__ == "__main__":
    main()
