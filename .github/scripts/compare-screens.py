#!/usr/bin/env python3
"""Compare two sets of emulator screenshots, screen by screen.

Usage: compare-screens.py BASELINE_DIR FORK_DIR [OUT_DIR]

Screenshots are paired by the name part of the file (the numeric prefix is ignored).
The status bar and the navigation bar are ignored, because the clock and the battery
indicator differ between two runs for reasons that have nothing to do with the app.

For every pair it prints how much of the screen differs and writes a side by side
image with the differing pixels highlighted, so a real difference can be looked at.
"""
import sys
import os
from PIL import Image, ImageChops
import numpy as np

IGNORE_TOP = 0.06
IGNORE_BOTTOM = 0.04


def screen_name(path):
    base = os.path.basename(path)
    if "-" in base:
        return base.split("-", 1)[1].rsplit(".", 1)[0]
    return base.rsplit(".", 1)[0]


def load(path):
    img = Image.open(path).convert("RGB")
    return img


def diff_ratio(a, b):
    if a.size != b.size:
        return 1.0, None
    w, h = a.size
    top = int(h * IGNORE_TOP)
    bottom = h - int(h * IGNORE_BOTTOM)
    na = np.asarray(a, dtype=np.int16)[top:bottom]
    nb = np.asarray(b, dtype=np.int16)[top:bottom]
    delta = np.abs(na - nb).sum(axis=2)
    # a pixel counts as different only if it moved by more than JPEG-ish noise
    changed = delta > 24
    ratio = float(changed.mean())
    mask = np.zeros((h, w, 3), dtype=np.uint8)
    mask[top:bottom][changed] = [255, 0, 0]
    return ratio, mask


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

    print(f"{'screen':32s} {'diff':>8s}")
    print("-" * 42)
    only_base = sorted(set(baseline) - set(fork))
    only_fork = sorted(set(fork) - set(baseline))
    rows = []
    for name in sorted(set(baseline) & set(fork)):
        a = load(baseline[name])
        b = load(fork[name])
        ratio, mask = diff_ratio(a, b)
        rows.append((name, ratio))
        if ratio > 0.001 and mask is not None:
            side = Image.new("RGB", (a.width * 2 + 8, a.height), (32, 32, 32))
            side.paste(a, (0, 0))
            side.paste(b, (a.width + 8, 0))
            overlay = Image.fromarray(mask).convert("RGB")
            side = side.convert("RGB")
            side.paste(overlay.resize((a.width, a.height)), (a.width + 8, 0), overlay.resize((a.width, a.height)))
            side.save(os.path.join(out_dir, f"{name}.diff.png"))

    for name, ratio in rows:
        print(f"{name:32s} {ratio * 100:7.2f}%")
    for name in only_base:
        print(f"{name:32s}    only in baseline")
    for name in only_fork:
        print(f"{name:32s}    only in fork")
    worst = max(rows, key=lambda r: r[1]) if rows else ("-", 0.0)
    print()
    print(f"screens compared: {len(rows)}  worst: {worst[0]} at {worst[1] * 100:.2f}%")
    return 0


if __name__ == "__main__":
    sys.exit(main())
