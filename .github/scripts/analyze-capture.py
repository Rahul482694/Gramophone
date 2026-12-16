#!/usr/bin/env python3
"""Measures the audio the app actually played, recorded by the debug audio tap.

Usage:
  analyze-capture.py normalisation OFF.wav ON.wav [WINDOW] [--at SECONDS]
      Reports the level step at the handover between a quiet and a loud track, with the
      sound normaliser off and on. The step has to shrink when it is on.
      WINDOW, if given as START:END in seconds, restricts the search to that stretch of the
      recording. --at SECONDS looks within 2.5 seconds of a known handover, which is what the
      emulator run passes: on real music the largest jump in the file is often the music itself,
      not the change of track.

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


def biggest_step(data, rate, window=None):
    """The largest rise over one second, optionally only inside START:END seconds."""
    env, seconds_per_step = envelope(data, rate)
    if len(env) < 40:
        return None
    one_second = max(1, int(1.0 / seconds_per_step))
    steps = []
    for i in range(len(env) - one_second):
        at = i * seconds_per_step
        if window is not None and not (window[0] <= at <= window[1]):
            continue
        before = env[i]
        after = env[i + one_second]
        if before > 1e-4 and after > 1e-4:
            steps.append((db(after) - db(before), at, before, after))
    if not steps:
        return None
    steps.sort(key=lambda s: s[0], reverse=True)
    step, at, before, after = steps[0]
    return step, db(before), db(after), at, steps[:3]


def window_level(data, rate, start_s, end_s):
    """Level of a stretch of the recording, in dBFS."""
    a = max(0, int(start_s * rate))
    b = min(len(data), int(end_s * rate))
    if b - a < int(0.1 * rate):
        return None
    segment = data[a:b].astype(np.float64)
    return db(float(np.sqrt((segment ** 2).mean())))


def sustained_step(data, rate, at):
    """The level before the handover against the level after it has settled.

    Measuring two windows a second apart caught the first moments of the new track, before the
    normaliser has brought it down, and called that the step. The step that matters is the one a
    listener hears once the new track is under way.
    """
    before = window_level(data, rate, at - 2.5, at - 1.0)
    after = window_level(data, rate, at + 1.5, at + 3.0)
    if before is None or after is None:
        return None
    return after - before, before, after


def find_sustained_step(data, rate, search_to=45.0):
    """The biggest settled level change in the recording, which is the change of track."""
    end = min(len(data) / float(rate), search_to)
    best = None
    t = 3.0
    while t < end - 3.0:
        found = sustained_step(data, rate, t)
        if found is not None and (best is None or found[0] > best[0]):
            best = (found[0], t, found[1], found[2])
        t += 0.5
    return best


def parse_window(text):
    if not text:
        return None
    start, _, end = text.partition(":")
    return float(start or 0), float(end or 1e9)


def mode_normalisation(off_path, on_path, window=None, at=None):
    ok = True
    results = {}
    for name, path in (("off", off_path), ("on", on_path)):
        data, rate = load(path)
        if at is not None:
            found = sustained_step(data, rate, at)
            if found is None:
                print(f"{name}: nothing either side of {at:.1f}s in {path}")
                return 1
            step, before, after = found
            where = f"across the handover at {at:.1f}s"
        else:
            found = find_sustained_step(data, rate, window[1] if window else 45.0)
            if found is None:
                print(f"{name}: no usable audio in {path}")
                return 1
            step, where_at, before, after = found
            where = f"at {where_at:.1f}s"
        peak = float(np.abs(data).max())
        clipped = int((np.abs(data) > 0.999).sum())
        results[name] = step
        print(
            f"{name:3s}: level step {step:6.2f} dB {where} "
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
    """Both tracks present through the overlap, the summed level flat, no gap, nothing clipped."""
    data, rate = load(path)
    env, seconds_per_step = envelope(data, rate)
    if len(env) < 40:
        print(f"FAIL: {path} is too short to analyse")
        return 1

    # Walk the recording and find the moment where both tones are in it: the crossfade overlap.
    # The summed loudness of an equal power fade is flat, so the loudest moment is not the overlap
    # and cannot be used to find it.
    # The fade happens in the first seconds of the recording; later on there is other music in it,
    # where both bands can be loud at once for reasons that have nothing to do with a crossfade.
    step = max(1, int(0.1 * rate))
    search_to = min(len(data), int(25 * rate))
    best = None
    for start in range(0, max(0, search_to - step), step):
        segment = data[start:start + step]
        if len(segment) < step:
            break
        low = band_energy(segment, rate, 220.0)
        high = band_energy(segment, rate, 330.0)
        both = min(low, high)
        if best is None or both > best[0]:
            best = (both, start / rate, low, high)
    both, at, low, high = best
    balance = both / max(low, high, 1e-9)
    print(f"both tones together at {at:.1f}s, 220 Hz {low:.0f} against 330 Hz {high:.0f}, balance {balance:.2f}")

    # Flatness and gap across the fade: two seconds either side of the overlap.
    inside = env[max(0, int((at - 2.0) / seconds_per_step)):int((at + 2.0) / seconds_per_step)]
    if len(inside) < 4:
        print("FAIL: no fade to measure around the overlap")
        return 1
    loudest = db(float(inside.max()))
    quietest = db(float(inside.min()))
    print(f"level through the fade: {quietest:.1f} to {loudest:.1f} dBFS, spread {loudest - quietest:.1f} dB")

    clipped = int((np.abs(data) > 0.999).sum())
    print(f"clipped samples: {clipped}, peak {db(float(np.abs(data).max())):.1f} dBFS")

    ok = True
    if balance < 0.05:
        print("FAIL: only one tone is audible at the overlap, so the two tracks never played together")
        ok = False
    if clipped > 0:
        print("FAIL: the output clipped")
        ok = False
    if quietest < -45:
        print(f"FAIL: the level dropped to {quietest:.1f} dBFS in the fade, which is a gap")
        ok = False
    if loudest - quietest > 9:
        print("FAIL: the summed loudness is not flat through the fade")
        ok = False
    return 0 if ok else 1


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    mode = sys.argv[1]
    if mode == "normalisation" and len(sys.argv) >= 4:
        args = sys.argv[4:]
        window = None
        if args and not args[0].startswith("--"):
            window = parse_window(args.pop(0))
        at = None
        if len(args) >= 2 and args[0] == "--at":
            at = float(args[1])
            print(f"measuring the step across the handover at {at:.1f} s")
        return mode_normalisation(sys.argv[2], sys.argv[3], window, at)
    if mode == "crossfade":
        return mode_crossfade(sys.argv[2])
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main())
