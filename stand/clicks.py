"""Looks for clicks: single-sample jumps far above the local high-frequency level."""
import sys, wave
import numpy as np

def load(path):
    w = wave.open(path)
    x = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).reshape(-1, 2).astype(np.float64) / 32768
    return x, w.getframerate()

for path in sys.argv[1:]:
    x, rate = load(path)
    found = []
    for c in range(2):
        s = x[:, c]
        d2 = np.abs(s[2:] - 2 * s[1:-1] + s[:-2])
        win = int(0.02 * rate)
        n = len(d2) // win
        blocks = d2[: n * win].reshape(n, win)
        typical = np.median(blocks, axis=1) + 1e-6
        ratio = blocks.max(axis=1) / typical
        loud = blocks.max(axis=1) > 10 ** (-66 / 20)
        for b in np.where((ratio > 60) & loud)[0]:
            found.append((b * win / rate, c, ratio[b], 20 * np.log10(blocks[b].max())))
    found.sort()
    print(f"{path}: {len(found)} suspicious spots")
    for t, c, r, db in found[:12]:
        print(f"  {t:8.3f} s  ch{c}  x{r:6.0f}  {db:6.1f} dB")
