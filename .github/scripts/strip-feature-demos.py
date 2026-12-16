#!/usr/bin/env python3
"""Trims the harness down to the screen tour, for the baseline build.

The baseline runs the same tour against unmodified upstream, which has none of this fork's new
classes, so the feature demos (and the imports they need) cannot be compiled there. Everything the
screen tour uses is defined above the demos, so cutting at the marker leaves a complete file.
"""
import sys

path = sys.argv[1]
source = open(path).read()

marker = "    // ---------------------------------------------------------------- run 2: the new features"
if marker not in source:
    print("could not find the feature demo marker", file=sys.stderr)
    sys.exit(1)

head = source.split(marker)[0].rstrip() + "\n}\n"
lines = [
    line for line in head.splitlines()
    if "logic.utils.AudioCapture" not in line
]
open(path, "w").write("\n".join(lines) + "\n")
print("trimmed", path)
