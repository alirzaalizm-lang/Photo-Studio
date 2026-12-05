#!/usr/bin/env python3
"""Summarise JUnit XML (Android instrumentation/unit tests) or `cargo test` output as markdown."""
import glob
import re
import sys
import xml.etree.ElementTree as ET

out = []
kind = sys.argv[1]
if kind == "junit":
    total = fail = skip = 0
    for f in sorted(glob.glob(sys.argv[2], recursive=True)):
        root = ET.parse(f).getroot()
        suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
        for s in suites:
            dev = s.get("name", "")
            for c in s.findall("testcase"):
                total += 1
                name = c.get("classname", "").split(".")[-1] + "." + c.get("name", "")
                t = c.get("time", "?")
                failure = c.find("failure")
                if failure is None:
                    failure = c.find("error")
                if failure is not None:
                    fail += 1
                    msg = (failure.get("message") or failure.text or "").strip().splitlines()
                    out.append("- ❌ `%s` (%ss) — %s" % (name, t, (msg[0] if msg else "")[:300]))
                elif c.find("skipped") is not None:
                    skip += 1
                    out.append("- ⏭ `%s`" % name)
                else:
                    out.append("- ✅ `%s` (%ss)" % (name, t))
    print("**%d tests, %d failed, %d skipped** %s\n" % (total, fail, skip, sys.argv[3] if len(sys.argv) > 3 else ""))
    print("\n".join(out))
else:
    text = open(sys.argv[2], encoding="utf-8", errors="replace").read()
    for line in text.splitlines():
        if re.match(r"^test .* \.\.\. ", line) or line.startswith("test result:") or "panicked at" in line:
            out.append(line)
    print("```\n" + "\n".join(out[-200:]) + "\n```")
