"""Prints a Markdown coverage table from JaCoCo CSV reports: coverage_summary.py linux.csv windows.csv merged.csv

One column per report (named after the file), one row per class plus a total. Lines and branches, covered/total.
"""
import csv
import os
import sys
from collections import OrderedDict

PREFIX = "ing.prometheusreengineer.minecraft.essential"


def read(path):
    classes = OrderedDict()
    with open(path, newline="") as f:
        for row in csv.DictReader(f):
            package = row["PACKAGE"][len(PREFIX):].lstrip(".") or "(root)"
            name = row["CLASS"].split(".")[0]  # fold nested classes into their outer class
            key = (package, name)
            counts = classes.setdefault(key, [0, 0, 0, 0])
            for i, column in enumerate(("LINE_MISSED", "LINE_COVERED", "BRANCH_MISSED", "BRANCH_COVERED")):
                counts[i] += int(row[column])
    return classes


def percent(covered, missed):
    total = covered + missed
    return "n/a" if total == 0 else "%.0f%%" % (100.0 * covered / total)


def cell(counts):
    line_missed, line_covered, branch_missed, branch_covered = counts
    return "%s lines, %s branches" % (percent(line_covered, line_missed), percent(branch_covered, branch_missed))


def main(paths):
    runs = [(os.path.splitext(os.path.basename(p))[0].capitalize(), read(p)) for p in paths]
    keys = []
    for _, classes in runs:
        for key in classes:
            if key not in keys:
                keys.append(key)
    keys.sort()

    print("### Unit test coverage\n")
    print("| Class | " + " | ".join(name for name, _ in runs) + " |")
    print("|---|" + "---|" * len(runs))
    totals = [[0, 0, 0, 0] for _ in runs]
    for package, name in keys:
        cells = []
        for i, (_, classes) in enumerate(runs):
            counts = classes.get((package, name), [0, 0, 0, 0])
            totals[i] = [a + b for a, b in zip(totals[i], counts)]
            cells.append(cell(counts))
        print("| `%s.%s` | %s |" % (package, name, " | ".join(cells)))
    print("| **Total** | " + " | ".join("**%s**" % cell(t) for t in totals) + " |")
    print("\nMixins and `verity/` only run in game, so Verity covers them, not these numbers.")


if __name__ == "__main__":
    main(sys.argv[1:])
