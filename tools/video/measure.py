"""Pair same-machine native client samples by nearest wall time (milliseconds)."""
from bisect import bisect_left
from math import ceil
from pathlib import Path
import re
import sys


def samples(path):
    data = Path(path).read_text(encoding="utf8", errors="replace")
    return [tuple(map(int, row)) for row in re.findall(r"SSVIDEO (\d+) (\d+) (\d+) (\d+)", data)]


def report(a, b):
    if not a or not b:
        raise ValueError("Both clients must render frames")
    times = [row[0] for row in b]
    drift = []
    stable = []
    for stamp, tick, shown, _ in a:
        i = bisect_left(times, stamp)
        peer = min(b[max(0, i-1):i+1], key=lambda row: abs(row[0] - stamp))
        if abs(peer[0] - stamp) <= 30:
            drift.append(abs((shown - peer[2] + 30) % 60 - 30) * 100)
            if abs(peer[1] - tick) < 4 and tick != 6090 and peer[1] != 6090:
                stable.append(drift[-1])
    if not drift or not stable:
        raise ValueError("No paired frames")
    print("pairs", len(drift), "p95 ms", sorted(drift)[ceil(.95 * len(drift))-1], "max ms", max(drift))
    print("outside seek hold", len(stable), "max ms", max(stable))
    pauses = []
    for rows in (a, b):
        times = sorted(row[3] / 1e6 for row in rows)
        print("samples", len(rows), "p95 ms", times[ceil(.95*len(times))-1], "max ms", times[-1])
        stops = {}
        for stamp, tick, frame, _ in rows:
            if tick < 6090 and frame == tick // 2 % 60:
                stops.setdefault((tick, frame), []).append(stamp)
        pauses.append({k for k, v in stops.items() if v[-1] - v[0] > 2000})
        seek = [stamp for stamp, tick, frame, _ in rows if tick == 6090 and frame == 45]
        if not seek or seek[-1] - seek[0] < 2000 or not any(tick > 6120 for _, tick, _, _ in rows):
            raise ValueError("Missing held seek or resumed loop")


    if not pauses[0].intersection(pauses[1]):
        raise ValueError("Missing shared pause before seek")
    print("shared pause", pauses[0].intersection(pauses[1]))


if __name__ == "__main__":
    report(samples(sys.argv[1]), samples(sys.argv[2]))
