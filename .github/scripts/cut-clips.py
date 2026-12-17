#!/usr/bin/env python3
"""Cuts short clips out of the emulator's screen recording.

Usage: cut-clips.py RESULT_TXT RECORDING_MP4 RECORDING_START_EPOCH_MS OUT_DIR
       cut-clips.py filter RESULT_TXT RECORDING_MP4 RECORDING_START_EPOCH_MS OUT_DIR

The tour writes TIME <epoch ms> <marker> lines into result.txt. This cuts one short
clip per interesting stretch, scaled down so it can be watched in chat.
"""
import os
import subprocess
import sys

# name -> (start marker, end marker, seconds of lead in before the start marker)
CLIPS = {
    "settings-crossfade": ("cf-settings-start", "cf-settings-end", 0.3),
    "crossfade-effect": ("crossfade-start", "crossfade-end", 0.5),
    "filter": ("filter-start", "filter-end", 0.5),
    "settings-normalisation": ("norm-settings-start", "norm-settings-end", 0.3),
}


# The filter flow is one stretch of the tour that has to skip the library rescans between its
# steps, so it is cut as two segments and joined: (start mark, end mark, lead in, tail out).
# (mark, seconds of lead in, length). The waits between them are the library rescans, which are
# slow on the emulator and say nothing about the feature, so the clip jumps over them.
FILTER_SEGMENTS = [
    ("filter-menu", 1.2, 5.0),
    ("filter-gone", 1.5, 1.6),
    ("filter-list", 0.6, 4.5),
    ("filter-back", 1.2, 1.8),
]


def cut_filter(result_txt, recording, start_ms, out_dir):
    marks = {}
    for line in open(result_txt):
        parts = line.split()
        if len(parts) == 3 and parts[0] == "TIME":
            marks[parts[2]] = int(parts[1])
    pieces = []
    for index, (mark, lead, length) in enumerate(FILTER_SEGMENTS):
        if mark not in marks:
            print(f"filter: missing {mark}")
            return 1
        start = max(0.0, (marks[mark] - start_ms) / 1000.0 - lead)
        end = start + lead + length
        piece = os.path.join(out_dir, f"filter-part{index}.mp4")
        subprocess.run([
            "ffmpeg", "-y", "-loglevel", "error",
            "-ss", f"{start:.2f}", "-to", f"{end:.2f}", "-i", recording,
            "-vf", "scale=480:-2", "-c:v", "libx264", "-crf", "30",
            "-preset", "veryfast", "-an", piece,
        ], check=False)
        if os.path.exists(piece) and os.path.getsize(piece) > 0:
            print(f"filter part {index}: {start:.1f}s to {end:.1f}s, {end - start:.1f}s")
            pieces.append(piece)
        else:
            print(f"filter part {index}: ffmpeg produced nothing ({start:.1f}s to {end:.1f}s)")
            return 1
    listing = os.path.join(out_dir, "filter-parts.txt")
    with open(listing, "w") as handle:
        for piece in pieces:
            handle.write(f"file '{os.path.basename(piece)}'\n")
    out = os.path.join(out_dir, "filter.mp4")
    subprocess.run([
        "ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0",
        "-i", listing, "-c", "copy", out,
    ], check=False)
    for piece in pieces:
        os.remove(piece)
    os.remove(listing)
    print(f"filter: {os.path.getsize(out)} bytes")
    return 0


# The cloud tour's three moments, each cut on its own and joined: the settings screen with the key
# in it, the file list the drive returned, and the track playing from the drive.
CLOUD_SEGMENTS = [
    ("cloud-settings", 0.5, 5.0),
    ("cloud-list", 0.5, 5.0),
    ("cloud-play", 0.5, 6.0),
]


def cut_cloud(result_txt, recording, start_ms, out_dir):
    marks = {}
    for line in open(result_txt):
        parts = line.split()
        if len(parts) == 3 and parts[0] == "TIME":
            marks[parts[2]] = int(parts[1])
    pieces = []
    for index, (mark, lead, length) in enumerate(CLOUD_SEGMENTS):
        if mark not in marks:
            print(f"cloud: missing {mark}")
            return 1
        start = max(0.0, (marks[mark] - start_ms) / 1000.0 - lead)
        end = start + lead + length
        piece = os.path.join(out_dir, f"cloud-part{index}.mp4")
        subprocess.run([
            "ffmpeg", "-y", "-loglevel", "error",
            "-ss", f"{start:.2f}", "-to", f"{end:.2f}", "-i", recording,
            "-vf", "scale=480:-2", "-c:v", "libx264", "-crf", "30",
            "-preset", "veryfast", "-an", piece,
        ], check=False)
        if os.path.exists(piece) and os.path.getsize(piece) > 0:
            print(f"cloud part {index}: {start:.1f}s to {end:.1f}s")
            pieces.append(piece)
        else:
            print(f"cloud part {index}: ffmpeg produced nothing")
            return 1
    listing = os.path.join(out_dir, "cloud-parts.txt")
    with open(listing, "w") as handle:
        for piece in pieces:
            handle.write(f"file '{os.path.basename(piece)}'\n")
    out = os.path.join(out_dir, "cloud.mp4")
    subprocess.run([
        "ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0",
        "-i", listing, "-c", "copy", out,
    ], check=False)
    for piece in pieces:
        os.remove(piece)
    os.remove(listing)
    print(f"cloud: {os.path.getsize(out)} bytes")
    return 0


def main():
    if sys.argv[1] == "cloud":
        return cut_cloud(sys.argv[2], sys.argv[3], int(sys.argv[4]), sys.argv[5])
    if sys.argv[1] == "filter":
        return cut_filter(sys.argv[2], sys.argv[3], int(sys.argv[4]), sys.argv[5])
    result_txt, recording, start_ms, out_dir = (
        sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
    )
    os.makedirs(out_dir, exist_ok=True)
    marks = {}
    for line in open(result_txt):
        parts = line.split()
        if len(parts) == 3 and parts[0] == "TIME":
            marks[parts[2]] = int(parts[1])

    if not marks:
        print("no TIME marks in", result_txt)
        return 1

    for name, (start_mark, end_mark, lead) in CLIPS.items():
        if start_mark not in marks or end_mark not in marks:
            print(f"{name}: missing marks")
            continue
        start = max(0.0, (marks[start_mark] - start_ms) / 1000.0 - lead)
        end = (marks[end_mark] - start_ms) / 1000.0 + 0.5
        out = os.path.join(out_dir, f"{name}.mp4")
        cmd = [
            "ffmpeg", "-y", "-loglevel", "error",
            "-ss", f"{start:.2f}", "-to", f"{end:.2f}", "-i", recording,
            "-vf", "scale=480:-2", "-c:v", "libx264", "-crf", "32",
            "-preset", "veryfast", "-an", out,
        ]
        subprocess.run(cmd, check=False)
        if os.path.exists(out):
            print(f"{name}: {start:.1f}s to {end:.1f}s, {os.path.getsize(out)} bytes")
        else:
            print(f"{name}: ffmpeg produced nothing ({start:.1f}s to {end:.1f}s)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
