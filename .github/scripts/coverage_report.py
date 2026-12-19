#!/usr/bin/env python3
"""Merges JaCoCo XML reports line by line and writes what GitHub shows of them.

  coverage_report.py --run <name>=<jacoco.xml> [--run ...] [--sources <dir> ...] [--diff <file>]
                     [--json <file>] [--markdown <file>] [--annotations <file>] [--badge <file>]

Each --run is one JaCoCo XML report (unit tests on Linux, on Windows, the games...), each made against the classes
that run actually executed; a name given again adds its report to that run (game_coverage.py writes one per game). They're merged by source line, not by class: the jars minecraft-essential and
minecraft-dawn ship relocate the libraries they shade, which changes the bytecode of our classes that use them, so the
games' data can't be merged with the unit tests' as JaCoCo .exec files. A line counts as covered if any run covered
it, and as a line at all if any run's report has it.

--sources is where the reports' packages are, relative to the repository (src/main/java), so paths match git's. A
multi-module build gives it once per module (or comma separated): each file is put under the first one that has it.
--diff is `git diff --unified=0` output (base...head): the changed lines are counted, and the ones no run covered
become annotations. --json is read back by pr_report.py (and is the next pull request's baseline), --markdown goes
to the job summary and the Coverage check run, --badge is a shields.io endpoint.

The same script is in minecraft-lunar, minecraft-essential, minecraft-dawn, minecraft-polyplus, prometheus-minecraft,
minecraft-lib, jsonproxy, verity, assetviewer and prometheusreengineer.ing: change it in all ten.
Only the standard library, so it runs on any runner.
"""
import argparse
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from collections import OrderedDict

COMBINED = "combined"


def source_path(roots, package, name):
    """The file's path in the repository: under the first source root that has it, else the first root."""
    paths = ["/".join(part for part in (root.strip("/"), package, name) if part) for root in roots]
    for candidate in paths:
        if os.path.isfile(candidate):
            return candidate
    return paths[0]


def read_report(path, roots):
    """{file path: {line: covered}} from one JaCoCo XML report."""
    # JaCoCo's XML names its DTD; nothing here should fetch it.
    with open(path, "rb") as source:
        data = source.read()
    data = re.sub(rb"<!DOCTYPE[^>]*>", b"", data, count=1)
    root = ET.fromstring(data)
    files = {}
    for package in root.iter("package"):
        for sourcefile in package.findall("sourcefile"):
            path_in_repo = source_path(roots, package.get("name"), sourcefile.get("name"))
            lines = files.setdefault(path_in_repo, {})
            for line in sourcefile.findall("line"):
                number = int(line.get("nr"))
                lines[number] = lines.get(number, False) or int(line.get("ci", "0")) > 0
    return files


def merge(reports):
    """Line union: {file: {line: covered by any}}."""
    merged = {}
    for files in reports.values():
        for path, lines in files.items():
            target = merged.setdefault(path, {})
            for number, covered in lines.items():
                target[number] = target.get(number, False) or covered
    return merged


def within(files, universe):
    """(covered, lines) of a run over every line any run has: a file a run never loaded counts as uncovered there."""
    lines = covered = 0
    for path, numbers in universe.items():
        run = files.get(path, {})
        lines += len(numbers)
        covered += sum(1 for number in numbers if run.get(number))
    return covered, lines


def changed_lines(diff_path):
    """{file: set of added or changed line numbers} from `git diff --unified=0`."""
    changed = {}
    current = None
    with open(diff_path, encoding="utf-8", errors="replace") as source:
        for line in source:
            if line.startswith("+++ "):
                name = line[4:].strip()
                current = None if name == "/dev/null" else re.sub(r"^b/", "", name)
            elif line.startswith("@@") and current:
                match = re.match(r"@@ -\S+ \+(\d+)(?:,(\d+))? @@", line)
                if match:
                    start, count = int(match.group(1)), int(match.group(2) or "1")
                    changed.setdefault(current, set()).update(range(start, start + count))
    return changed


def percent(covered, lines):
    return 100.0 * covered / lines if lines else 100.0


def cell(covered, lines):
    return "%.1f%% (%d/%d)" % (percent(covered, lines), covered, lines) if lines else "–"


def ranges(numbers):
    """Consecutive runs of line numbers, as (first, last)."""
    out = []
    for number in sorted(numbers):
        if out and number == out[-1][1] + 1:
            out[-1][1] = number
        else:
            out.append([number, number])
    return [tuple(r) for r in out]


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--run", action="append", default=[], metavar="NAME=XML")
    parser.add_argument("--sources", action="append", default=[], metavar="DIR")
    parser.add_argument("--diff")
    parser.add_argument("--json")
    parser.add_argument("--markdown")
    parser.add_argument("--annotations")
    parser.add_argument("--badge")
    args = parser.parse_args(argv)
    if not args.run:
        parser.error("no --run")
    roots = [root for value in args.sources for root in value.split(",") if root] or ["src/main/java"]

    reports = OrderedDict()
    for run in args.run:
        name, _, path = run.partition("=")
        try:
            files = read_report(path, roots)
            # The same name again (one report per game, say): one run, a line covered if any report covered it.
            reports[name] = merge({0: reports[name], 1: files}) if name in reports else files
        except (OSError, ET.ParseError) as e:
            # A run that produced no report (a failed job) is left out, and says so.
            print("::warning::%s coverage left out: %s" % (name, e))
    combined = merge(reports)
    names = list(reports) + [COMBINED]
    every = dict(reports, **{COMBINED: combined})

    result = {"runs": OrderedDict(), "files": OrderedDict()}
    for name in names:
        covered, lines = within(every[name], combined)
        result["runs"][name] = {"covered": covered, "lines": lines, "percent": round(percent(covered, lines), 2)}
    for path in sorted(combined):
        result["files"][path] = {name: list(within(every[name], {path: combined[path]})) for name in names}

    uncovered_changed = {}
    if args.diff:
        changed = changed_lines(args.diff)
        changed_total = changed_covered = 0
        for path, numbers in changed.items():
            lines = combined.get(path)
            if not lines:
                continue
            for number in numbers:
                if number in lines:
                    changed_total += 1
                    if lines[number]:
                        changed_covered += 1
                    else:
                        uncovered_changed.setdefault(path, set()).add(number)
        result["changed"] = {"covered": changed_covered, "lines": changed_total,
                             "files": sorted(path for path in changed if path in combined)}

    if args.json:
        with open(args.json, "w", encoding="utf-8") as out:
            json.dump(result, out, indent=1)

    if args.markdown:
        total = result["runs"][COMBINED]
        md = ["### Coverage: %.1f%% of %d lines" % (total["percent"], total["lines"]), ""]
        md.append("Lines covered by each run, and by any of them (" + COMBINED + ").")
        md.append("")
        md.append("| | " + " | ".join(names) + " |")
        md.append("|---|" + "---|" * len(names))
        md.append("| **All files** | " + " | ".join(
            cell(result["runs"][n]["covered"], result["runs"][n]["lines"]) for n in names) + " |")
        changed_files = set(result.get("changed", {}).get("files", []))
        for path in sorted(result["files"], key=lambda p: (p not in changed_files, p)):
            label = path.rsplit("/", 1)[-1]
            if path in changed_files:
                label = "**%s** (changed)" % label
            md.append("| %s | %s |" % (label, " | ".join(cell(*result["files"][path][n]) for n in names)))
        if "changed" in result:
            c = result["changed"]
            md.append("")
            md.append("Changed lines covered: %s." % cell(c["covered"], c["lines"]))
        with open(args.markdown, "w", encoding="utf-8") as out:
            out.write("\n".join(md) + "\n")

    if args.annotations:
        annotations = []
        for path in sorted(uncovered_changed):
            for first, last in ranges(uncovered_changed[path]):
                annotations.append({
                    "path": path, "start_line": first, "end_line": last, "annotation_level": "warning",
                    "title": "Not covered",
                    "message": "No unit test or game run covered %s." % (
                        "this line" if first == last else "lines %d-%d" % (first, last)),
                })
        with open(args.annotations, "w", encoding="utf-8") as out:
            json.dump(annotations, out, indent=1)

    if args.badge:
        value = result["runs"][COMBINED]["percent"]
        color = "brightgreen" if value >= 90 else "green" if value >= 75 else "yellow" if value >= 60 else "orange" \
            if value >= 40 else "red"
        with open(args.badge, "w", encoding="utf-8") as out:
            json.dump({"schemaVersion": 1, "label": "coverage", "message": "%.1f%%" % value, "color": color}, out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
