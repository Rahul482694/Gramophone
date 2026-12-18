#!/usr/bin/env python3
"""Prints "x y" of the centre of the nth uiautomator node whose text or content-desc contains a
string, so a shell script can tap it with `adb shell input tap`. Exits 1 when nothing matches."""
import sys
import xml.etree.ElementTree as ET

path, needle = sys.argv[1], sys.argv[2]
which = int(sys.argv[3]) if len(sys.argv) > 3 else 0
hits = []
for node in ET.parse(path).iter("node"):
    label = (node.get("text") or "") + " " + (node.get("content-desc") or "")
    if needle.lower() in label.lower():
        bounds = node.get("bounds") or ""
        try:
            left_top, right_bottom = bounds.split(":")
            x1, y1 = (int(v) for v in left_top.strip("[]").split(","))
            x2, y2 = (int(v) for v in right_bottom.strip("[]").split(","))
        except ValueError:
            continue
        hits.append(((x1 + x2) // 2, (y1 + y2) // 2, label.strip()))
if len(hits) <= which:
    print("no node matching %r (%d hits)" % (needle, len(hits)), file=sys.stderr)
    sys.exit(1)
print(hits[which][0], hits[which][1])
