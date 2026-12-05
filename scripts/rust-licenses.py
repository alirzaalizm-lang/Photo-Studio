#!/usr/bin/env python3
"""List every crate compiled into graphix-bridge for Android with its declared license.

Reads `cargo metadata --format-version 1 --filter-platform <target>` JSON on stdin (run inside the
upstream workspace with the bridge overlaid) and prints the normal-dependency closure of
graphix-bridge, so the app's licence screen names exactly what ships in the .so.
"""
import json
import sys

meta = json.load(sys.stdin)
pkgs = {p["id"]: p for p in meta["packages"]}
nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
root = next(p["id"] for p in meta["packages"] if p["name"] == "graphix-bridge")
seen, stack = set(), [root]
while stack:
    i = stack.pop()
    if i in seen:
        continue
    seen.add(i)
    for d in nodes[i]["deps"]:
        if any(k.get("kind") in (None, "normal") for k in d["dep_kinds"]):
            stack.append(d["pkg"])
rows = sorted((pkgs[i]["name"], pkgs[i]["version"], pkgs[i].get("license") or ("see " + (pkgs[i].get("license_file") or "crate")), pkgs[i].get("repository") or "") for i in seen)
licenses = {}
for r in rows:
    licenses[r[2]] = licenses.get(r[2], 0) + 1
print("Rust crates compiled into libgraphix_bridge.so (%d crates)" % len(rows))
print("Declared licenses are taken from each crate's Cargo.toml; they differ between crates —")
print("they are not all PhotoCraft's MIT OR Apache-2.0.\n")
print("Summary by license expression:")
for k, v in sorted(licenses.items(), key=lambda kv: -kv[1]):
    print("  %4d  %s" % (v, k))
print()
for name, ver, lic, repo in rows:
    print("%s %s — %s %s" % (name, ver, lic, repo))
