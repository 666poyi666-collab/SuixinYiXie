"""Offline verification for StudyRunActivity. Read only the exported benchmark copies."""
import argparse
import csv
import json
import math
from pathlib import Path


def require(condition, message):
    if not condition:
        raise ValueError(message)


def percentile(values, q):
    return sorted(values)[math.ceil(len(values) * q) - 1]


def analyze(original, result, report, rounds, points):
    rows = report.read_text(encoding="utf-8").splitlines()
    require(rows and rows[-1].startswith("status,finished,"), "run did not finish")
    status = rows[-1].split(",")
    print(f"End PSS {status[2]} KiB, display {status[3]} Hz, sampled peak draft {status[4]} bytes")
    frames = list(csv.DictReader(rows[:-1]))
    require({row["phase"] for row in frames if row["phase"].startswith("ink")}
            == {f"ink{i}" for i in range(rounds)}, "missing writing phase")
    for phase in ("ink", "pinch", "fling"):
        block = [row for row in frames if row["phase"].startswith(phase)]
        duration = [int(row["total"]) / 1e6 for row in block]
        deadlines = [row for row in block if int(row.get("deadline", -1)) > 0]
        missed = sum(int(row["total"]) > int(row["deadline"]) for row in deadlines)
        lost = sum(int(row["drops"]) for row in block)
        require(duration, "missing " + phase)
        values = [round(percentile(duration, q), 2) for q in (.5, .95, .99, 1)]
        print(phase, len(block), "P50/P95/P99/max ms", values, "late", missed,
              "/", len(deadlines), "metrics lost", lost)

    before = json.loads(original.read_bytes())
    after = json.loads(result.read_bytes())
    require(before.get("reviewRevision") != after.get("reviewRevision"), "unchanged revision")
    for key in set(before) | set(after):
        if key not in ("pages", "reviewRevision"):
            require(key in before and key in after and before[key] == after[key], "metadata changed")
    old, new = before["pages"], after["pages"]
    expected = {"4": 100 * ((rounds + 1) // 2), "5": 100 * (rounds // 2)}
    require(set(new) == set(old) | {page for page, n in expected.items() if n}, "page set changed")
    used = {s.get("id") for strokes in old.values() for s in strokes}
    total = 0
    zoom = None
    for page, strokes in new.items():
        initial = old.get(page, [])
        require(strokes[:len(initial)] == initial, "original stroke modified on page " + page)
        added = strokes[len(initial):]
        require(len(added) == expected.get(page, 0), "unexpected count on page " + page)
        for stroke in added:
            require(stroke.get("id") and stroke["id"] not in used, "duplicate id")
            used.add(stroke["id"])
            require(stroke["t"] == "pen" and stroke["penProfile"] == "android", "wrong tool")
            if zoom is None:
                zoom = stroke["zoom"]
            require(zoom > 0 and abs(stroke["zoom"] / zoom - 1) < .002, "zoom drift")
            samples = stroke["p"]
            require(len(samples) == points, "missing samples")
            require(all(0 <= p[k] <= 1 for p in samples for k in (0, 1, 2)), "invalid ink")
            if points == 34:
                require([p[3] for p in samples] == list(range(0, 136, 4)), "lost historical events")
            total += len(samples)
        if points == 34:
            # Recover a per-round transform from its endpoints. Zoom can differ across rounds.
            for start in range(0, len(added), 100):
                group = added[start:start + 100]
                x, y = group[0]["p"][0][:2]
                sx = (group[9]["p"][0][0] - x) / .54
                sy = (group[90]["p"][0][1] - y) / (.54 + .012 * math.sin(.3 * 90))
                require(sx > 0 and sy > 0, "invalid transform")
                for i, stroke in enumerate(group):
                    for j, point in enumerate(stroke["p"]):
                        dx = .06 * (i % 10) + .00095 * j
                        dy = .06 * (i // 10) + .012 * math.sin(.24 * j + .3 * i)
                        require(max(abs(point[0] - x - sx * dx), abs(point[1] - y - sy * dy))
                                < 1e-5, "stroke position changed")
    print("Intact originals", sum(map(len, old.values())), "additions", expected, "samples", total)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("result", type=Path)
    parser.add_argument("report", type=Path)
    parser.add_argument("--rounds", type=int, required=True, choices=range(1, 11))
    parser.add_argument("--points", type=int, choices=(6, 34), default=34)
    args = parser.parse_args()
    analyze(args.original, args.result, args.report, args.rounds, args.points)
