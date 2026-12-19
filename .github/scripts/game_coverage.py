#!/usr/bin/env python3
"""Reports the games' JaCoCo data against the classes each game actually ran.

  game_coverage.py <jacococli.jar> <sources dir>[,<sources dir>...] <out dir> <game dir>...

Each <game dir> holds a game's .exec file(s) and the classes its JaCoCo agent dumped (classdumpdir): the game's class
loaders transform the patch's classes (Fabric, ModLauncher, LaunchWrapper...), so their bytecode, and with it JaCoCo's
class IDs, differs from the build's and the data only matches the dumped copies. The agent names each copy
<Class>.<class id>.class, and a game can load a class more than once (one copy per class loader), so the copies are
split into sets with one copy of each class at most, one report per set: JaCoCo can't analyze two classes with one
name together. Prints the XML reports it wrote, one per line, for coverage_report.py's --run (repeat the same name to
union them: a line counts as covered if any game covered it). A multi-module build gives its source dirs comma
separated.

The same script is in minecraft-lunar, minecraft-essential, minecraft-dawn, minecraft-polyplus, prometheus-minecraft and
verity (its sample mod's verity-api): change it in all six.
Only the standard library, so it runs on any runner.
"""
import os
import re
import shutil
import subprocess
import sys

DUMPED = re.compile(r"^(.*)\.[0-9a-f]+\.class$")


def class_sets(folder):
    """[{relative class path: dumped file}], each set with one copy of each class."""
    sets = []
    for root, _, files in os.walk(folder):
        for name in sorted(files):
            match = DUMPED.match(name)
            if not match:
                continue
            relative = os.path.relpath(os.path.join(root, match.group(1)), folder) + ".class"
            for copies in sets:
                if relative not in copies:
                    copies[relative] = os.path.join(root, name)
                    break
            else:
                sets.append({relative: os.path.join(root, name)})
    return sets


def main(argv):
    if len(argv) < 4:
        raise SystemExit(__doc__)
    cli, sources, out = argv[0], argv[1], argv[2]
    os.makedirs(out, exist_ok=True)
    sourcefiles = [arg for root in sources.split(",") if root for arg in ("--sourcefiles", root)]
    for game in argv[3:]:
        name = os.path.basename(os.path.normpath(game))
        execs = sorted(os.path.join(root, f) for root, _, files in os.walk(game) for f in files if f.endswith(".exec"))
        sets = class_sets(game)
        if not execs or not sets:
            sys.stderr.write("::warning::%s: no %s\n" % (name, "coverage data" if not execs else "dumped classes"))
            continue
        for index, copies in enumerate(sets):
            classes = os.path.join(out, "%s-%d-classes" % (name, index))
            shutil.rmtree(classes, ignore_errors=True)
            for relative, source in copies.items():
                target = os.path.join(classes, relative)
                os.makedirs(os.path.dirname(target), exist_ok=True)
                shutil.copyfile(source, target)
            xml = os.path.join(out, "%s-%d.xml" % (name, index))
            result = subprocess.run(["java", "-jar", cli, "report"] + execs + [
                "--classfiles", classes, "--xml", xml] + sourcefiles,
                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, universal_newlines=True)
            if result.returncode != 0 or not os.path.isfile(xml):
                sys.stderr.write("::warning::%s: no report: %s\n" % (name, result.stdout.strip()[-500:]))
                continue
            print(xml)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
