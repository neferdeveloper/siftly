#!/usr/bin/env python3
"""Regenerate Siftly's original UI cues using only mathematical sine waves."""

from math import pi, sin
from pathlib import Path
from struct import pack
import wave

RATE = 22050
OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/res/raw"


def sweep(duration_ms, low_hz, high_hz, gain):
    count = round(RATE * duration_ms / 1000)
    duration = count / RATE
    output = []
    for i in range(count):
        t = i / RATE
        # The smooth envelope suppresses clicks; the frequency changes linearly.
        envelope = sin(pi * i / (count - 1)) ** 2
        phase = 2 * pi * (low_hz * t + (high_hz - low_hz) * t * t / (2 * duration))
        output.append(round(32767 * gain * envelope * sin(phase)))
    return output


def silence(duration_ms):
    return [0] * round(RATE * duration_ms / 1000)


def main():
    cues = {
        "siftly_swipe_keep": sweep(65, 520, 880, 0.45),
        "siftly_swipe_trash": sweep(75, 620, 340, 0.45),
        "siftly_empty_trash": sweep(50, 360, 470, 0.40)
        + silence(12)
        + sweep(70, 620, 805, 0.42),
    }
    for name, samples in cues.items():
        with wave.open(str(OUTPUT / f"{name}.wav"), "wb") as audio:
            audio.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
            audio.writeframes(pack(f"<{len(samples)}h", *samples))


if __name__ == "__main__":
    main()
