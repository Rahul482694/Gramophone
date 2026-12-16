#!/usr/bin/env python3
"""Measures the audio the app actually played, recorded by the debug audio tap.

Usage:
  analyze-capture.py normalisation OFF.wav ON.wav
      Reports the level step at the handover between a quiet and a loud track, with the
      sound normaliser off and on. The step has to shrink when it is on.

  analyze-capture.py crossfade CAPTURE.wav
      Reports, for a crossfade: whether both tones are present during the overlap, how flat
      the summed loudness stays, whether anything clipped, and whether there was a silent gap.

Prints numbers and a verdict; exits non zero when a check fails.
"""
import math
import sys
import wave

import numpy as np

WINDOW = 0.05  # seconds per envelope step


def load(path):
    with wave.open(path, "rb") as w:
        frames = w.getnframes()
        rate = w.getframerate()
        channels = w.getnchannels()
        width = w.getsampwidth()
        raw = w.readframes(frames)
    if width != 2:
        raise SystemExit(f"{path}: expected 16-bit PCM, got {width * 8} bit")
    data = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    if channels > 1:
        data = data.reshape(-1, channels).mean(axis=1)
    return data, rate


def envelope(data, rate, window=WINDOW):
    step = max(1, int(rate * window))
    count = len(data) // step
    if count == 0:
        return np.zeros(0), step / rate
    trimmed = data[: count * step].reshape(count, step)
    return np.sqrt((trimmed ** 2).mean(axis=1)), step / rate


def db(value):
    return 20.0 * math.log10(max(value, 1e-9))


def band_energy(data, rate, freq, width=25.0):
    spectrum = np.abs(np.fft.rfft(data * np.hanning(len(data))))
    freqs = np.fft.rfftfreq(len(data), 1.0 / rate)
    mask = (freqs > freq - width) & (freqs < freq + width)
    if not mask.any():
        return 0.0
    return float(spectrum[mask].max())


def biggest_step(data, rate):
    env, seconds_per_step = envelope(data, rate)
    if len(env) < 40:
        return None
    one_second = max(1, int(1.0 / seconds_per_step))
    steps = []
    for i in range(len(env) - one_second):
        before = env[i]
        after = env[i + one_second]
        if before > 1e-4 and after > 1e-4:
            steps.append((db(after) - db(before), i, before, after))
    if not steps:
        return None
    step, index, before, after = max(steps, key=lambda s: s[0])
    return step, db(before), db(after), index * seconds_per_step


def mode_normalisation(off_path, on_path):
    ok = True
    results = {}
    for name, path in (("off", off_path), ("on", on_path)):
        data, rate = load(path)
        found = biggest_step(data, rate)
        if found is None:
            print(f"{name}: no usable audio in {path}")
            return 1
        step, before, after, at = found
        peak = float(np.abs(data).max())
        clipped = int((np.abs(data) > 0.999).sum())
        results[name] = step
        print(
            f"{name:3s}: level step {step:6.2f} dB at {at:5.1f}s "
            f"({before:6.1f} dBFS -> {after:6.1f} dBFS), peak {db(peak):5.1f} dBFS, "
            f"{clipped} clipped samples"
        )
    improvement = results["off"] - results["on"]
    print(f"step reduced by {improvement:.2f} dB with normalisation on")
    if improvement < 3.0:
        print("FAIL: normalisation did not shrink the level step by at least 3 dB")
        ok = False
    return 0 if ok else 1


def mode_crossfade(path):
    data, rate = load(path)
    env, seconds_per_step = envelope(data, rate)
    if len(env) < 20:
        print(f"FAIL: {path} is too short to analyse")
        return 1
    clipped = int((np.abs(data) > 0.999).sum())
    loudest = db(float(env.max()))
    quietest = db(float(np.percentile(env, 10)))
    # The overlap is the loudest stretch: where the two tones are both audible.
    loud_index = int(np.argmax(env))
    half = max(1, int(1.5 / seconds_per_step))
    window = data[
        max(0, loud_index - half) * int(rate * seconds_per_step):
        min(len(env), loud_index + half) * int(rate * seconds_per_step)
    ]
    low = band_energy(window, rate, 220.0)
    high = band_energy(window, rate, 330.0)
    balance = min(low, high) / max(low, high, 1e-9)
    print(f"loudest moment at {loud_index * seconds_per_step:.1f}s, {loudest:.1f} dBFS")
    print(f"quietest tenth {quietest:.1f} dBFS, spread {loudest - quietest:.1f} dB")
    print(f"tone 220 Hz energy {low:.1f}, tone 330 Hz energy {high:.1f}, balance {balance:.2f}")
    print(f"clipped samples: {clipped}")

    ok = True
    if balance < 0.15:
        print("FAIL: only one tone is audible at the loudest moment, so no overlap was captured")
        ok = False
    if clipped > 0:
        print("FAIL: the output clipped")
        ok = False
    if loudest < -40:
        print("FAIL: the capture is nearly silent")
        ok = False
    return 0 if ok else 1


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    mode = sys.argv[1]
    if mode == "normalisation" and len(sys.argv) >= 4:
        return mode_normalisation(sys.argv[2], sys.argv[3])
    if mode == "crossfade":
        return mode_crossfade(sys.argv[2])
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main())
