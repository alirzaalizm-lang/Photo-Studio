#!/usr/bin/env python3
"""Turn `am instrument -r` raw output into a markdown test list."""
import re
import sys

text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
api = sys.argv[2] if len(sys.argv) > 2 else "?"
results, cur = [], {}
stack = ""
for line in text.splitlines():
    m = re.match(r"INSTRUMENTATION_STATUS: (\w+)=(.*)", line)
    if m:
        cur[m.group(1)] = m.group(2)
        if m.group(1) == "stack":
            stack = m.group(2)
        continue
    if stack and not line.startswith("INSTRUMENTATION_"):
        stack += "\n" + line
        cur["stack"] = stack
        continue
    m = re.match(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
    if m:
        code = int(m.group(1))
        if code != 1:
            results.append((cur.get("class", "").split(".")[-1] + "." + cur.get("test", ""), code, cur.get("stack", "")))
        cur, stack = {}, ""
ok = sum(1 for r in results if r[1] == 0)
bad = [r for r in results if r[1] in (-1, -2)]
print("**API %s: %d tests, %d passed, %d failed**\n" % (api, len(results), ok, len(bad)))
for name, code, st in results:
    mark = {0: "✅", -1: "💥", -2: "❌", -3: "⏭", -4: "⏭"}.get(code, str(code))
    first = ""
    if code in (-1, -2):
        lines = [l for l in st.splitlines() if l.strip()]
        first = " — " + " | ".join(lines[:3])[:500]
    print("- %s `%s`%s" % (mark, name, first))
if not results:
    print("No test results were reported. Raw tail:\n```\n" + "\n".join(text.splitlines()[-40:]) + "\n```")
tail = [l for l in text.splitlines() if l.startswith(("OK (", "FAILURES", "Tests run", "INSTRUMENTATION_FAILED", "INSTRUMENTATION_RESULT"))]
if tail:
    print("\n```\n" + "\n".join(tail[-6:]) + "\n```")
