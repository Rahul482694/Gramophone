#!/usr/bin/env python3
"""Compare two sets of emulator screenshots, screen by screen.

Usage: compare-screens.py BASELINE_DIR FORK_DIR [OUT_DIR]

Screenshots are paired by the name part of the file (the numeric prefix is ignored).
The status bar and the navigation bar are ignored, because the clock and the battery
indicator differ between two runs for reasons that have nothing to do with the app.

For every pair it prints how much of the screen differs and writes a side by side
image with the differing pixels painted red, so a real difference can be looked at.
"""
import os
import sys

import numpy as np
from PIL import Image

IGNORE_TOP = 0.06
IGNORE_BOTTOM = 0.04
# Scrollbars live at the very edge and appear in only some screenshots.
IGNORE_SIDE = 0.015


def screen_name(path):
    base = os.path.basename(path)
    if "-" in base:
        return base.split("-", 1)[1].rsplit(".", 1)[0]
    return base.rsplit(".", 1)[0]


def compare(a, b):
    """Returns (ratio of differing pixels, mask over the whole image)."""
    if a.size != b.size:
        return 1.0, None
    w, h = a.size
    top = int(h * IGNORE_TOP)
    bottom = h - int(h * IGNORE_BOTTOM)
    side = int(w * IGNORE_SIDE)
    na = np.asarray(a, dtype=np.int16)[top:bottom, side:w - side]
    nb = np.asarray(b, dtype=np.int16)[top:bottom, side:w - side]
    delta = np.abs(na - nb).sum(axis=2)
    changed = delta > 24
    mask = np.zeros((h, w), dtype=bool)
    mask[top:bottom, side:w - side] = changed
    return float(changed.mean()), mask


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 1
    baseline_dir, fork_dir = sys.argv[1], sys.argv[2]
    out_dir = sys.argv[3] if len(sys.argv) > 3 else "/tmp/screen-diff"
    os.makedirs(out_dir, exist_ok=True)

    baseline = {}
    for name in sorted(os.listdir(baseline_dir)):
        if name.endswith(".png"):
            baseline[screen_name(name)] = os.path.join(baseline_dir, name)
    fork = {}
    for name in sorted(os.listdir(fork_dir)):
        if name.endswith(".png"):
            fork[screen_name(name)] = os.path.join(fork_dir, name)

    print(f"{'screen':34s} {'diff':>8s}")
    print("-" * 44)
    rows = []
    for name in sorted(set(baseline) & set(fork)):
        a = Image.open(baseline[name]).convert("RGB")
        b = Image.open(fork[name]).convert("RGB")
        ratio, mask = compare(a, b)
        rows.append((name, ratio))
        if ratio > 0.001 and mask is not None:
            marked = np.asarray(b).copy()
            marked[mask] = [255, 0, 0]
            side = Image.new("RGB", (a.width * 2 + 8, a.height), (32, 32, 32))
            side.paste(a, (0, 0))
            side.paste(Image.fromarray(marked), (a.width + 8, 0))
            side.save(os.path.join(out_dir, f"{name}.diff.png"))

    for name, ratio in rows:
        print(f"{name:34s} {ratio * 100:7.2f}%")
    for name in sorted(set(baseline) - set(fork)):
        print(f"{name:34s}    only in baseline")
    for name in sorted(set(fork) - set(baseline)):
        print(f"{name:34s}    only in fork")

    if rows:
        worst = max(rows, key=lambda r: r[1])
        print()
        print(f"screens compared: {len(rows)}  worst: {worst[0]} at {worst[1] * 100:.2f}%")
    return 0


if __name__ == "__main__":
    sys.exit(main())
