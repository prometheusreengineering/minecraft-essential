#!/usr/bin/env python3
"""Puts a finished test run where GitHub shows it: check runs on the commit, an issue for a failing daily run, a badge.

  pr_report.py checks --sha <sha> --details <url> [--coverage <dir>] [--baseline <coverage.json>] [--games <dir>]
  pr_report.py issue --workflow <name> --conclusion <conclusion> --details <url>
  pr_report.py status-badges --results <dir> --games-label <label> --out <dir>
  pr_report.py badge --file <badge.json> [--branch badges] [--path coverage.json]
  pr_report.py missing-games --junit <junit.xml> --games <game>[,<game>...] [--label <label>]
  pr_report.py discord --workflow <name> --conclusion <conclusion> --event <event> --branch <branch> --sha <sha>
                       --message <commit message> --details <url> [--run-id <id>] [--results <dir>]
                       [--coverage <dir>] [--baseline <coverage.json>] [--dry-run]

checks creates two check runs on <sha>, the commit the run tested:
  - "Coverage", from coverage_report.py's output in <dir> (coverage.json, coverage.md, annotations.json): the
    combined total and its change from <baseline> (the default branch's last run) in the title, the table in the
    summary, and one annotation per uncovered changed range, sent 50 at a time (the API's limit per request);
  - "Games", from the JUnit XML files under <dir>/games-*: one row per game (test suite), one column per OS (the
    artifact name's last part), failing if any game failed.
It never comments on pull requests.

issue keeps one open issue for a failing scheduled run: opened on the first failure, commented on by later ones,
closed by the next success.

status-badges writes two shields.io endpoints to <out>: unit-tests.json, from the JUnit XML files under
<results>/unit-* (a test counts once, failed if it failed in any run), and games.json, labelled <label>, from the
game runs under <results>/games-*, as the Games check counts them. A repository without games gets no games.json.

badge writes <badge.json> (a shields.io endpoint) to <path> on <branch>, an orphan branch made on first use.

missing-games adds a failing test suite to <junit.xml> (made if needed) for each of a game job's games that has none,
named "<game> <label>" with a label: a game whose job failed before it ran (a failed download, a runner problem)
leaves no result, and would otherwise be left out of the counts in the Games check, the badges, the site and Discord.
The game jobs run it last, with the games they were given.

discord posts one embed for the run to the Discord webhook in DISCORD_WEBHOOK (nothing without it): the result, the
unit tests and games passed with the first failures by name, the jobs of run <id> that failed and at which step (a
game that fails before it starts, such as a failed download, leaves no results to count), and coverage with its
change from <baseline>. The
commit message is the pull request author's text, so the embed mentions no one. --dry-run prints it instead.

Run by .github/workflows/pr-report.yml (on workflow_run), which only reads the test run's artifacts: no code from the
pull request runs here. GITHUB_TOKEN, GITHUB_REPOSITORY and GITHUB_API_URL come from Actions. The same script is in
minecraft-lunar, minecraft-essential, minecraft-dawn, minecraft-polyplus, prometheus-minecraft, minecraft-lib,
jsonproxy, verity, assetviewer and prometheusreengineer.ing: change it in all ten.
Only the standard library.
"""
import argparse
import base64
import glob
import json
import os
import re
import sys
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

ANNOTATIONS_PER_REQUEST = 50
# A check run's summary is capped at 65535 characters.
SUMMARY_LIMIT = 60000


def api(method, path, body=None, accept="application/vnd.github+json"):
    url = os.environ.get("GITHUB_API_URL", "https://api.github.com") + path
    data = None if body is None else json.dumps(body).encode("utf-8")
    request = urllib.request.Request(url, data=data, method=method, headers={
        "Authorization": "Bearer " + os.environ["GITHUB_TOKEN"],
        "Accept": accept,
        "X-GitHub-Api-Version": "2022-11-28",
        "Content-Type": "application/json",
        "User-Agent": "prometheus-pr-report",
    })
    try:
        with urllib.request.urlopen(request) as response:
            text = response.read().decode("utf-8")
            return json.loads(text) if text else None
    except urllib.error.HTTPError as e:
        if e.code == 404 and method == "GET":
            return None
        raise SystemExit("%s %s: %d %s" % (method, path, e.code, e.read().decode("utf-8", "replace")[:500]))


def repo():
    return "/repos/" + os.environ["GITHUB_REPOSITORY"]


def read(path, default=None):
    try:
        with open(path, encoding="utf-8") as source:
            return source.read()
    except OSError:
        return default


def clip(text):
    return text if len(text) <= SUMMARY_LIMIT else text[:SUMMARY_LIMIT] + "\n\n_(cut: see the run's job summary)_"


def create_check(sha, name, conclusion, title, summary, details, annotations=()):
    annotations = list(annotations)
    output = {"title": title, "summary": clip(summary), "annotations": annotations[:ANNOTATIONS_PER_REQUEST]}
    check = api("POST", repo() + "/check-runs", {
        "name": name, "head_sha": sha, "status": "completed", "conclusion": conclusion,
        "details_url": details, "output": output,
    })
    for start in range(ANNOTATIONS_PER_REQUEST, len(annotations), ANNOTATIONS_PER_REQUEST):
        output = {"title": title, "summary": clip(summary),
                  "annotations": annotations[start:start + ANNOTATIONS_PER_REQUEST]}
        api("PATCH", repo() + "/check-runs/%d" % check["id"], {"output": output})
    print("%s: %s (%s), %d annotation(s)" % (name, title, conclusion, len(annotations)))


def coverage_check(args):
    current = json.loads(read(os.path.join(args.coverage, "coverage.json"), "null") or "null")
    if not current:
        print("No coverage.json: no Coverage check")
        return
    total = current["runs"]["combined"]
    title = "%.1f%% of %d lines" % (total["percent"], total["lines"])
    baseline = json.loads(read(args.baseline, "null") or "null") if args.baseline else None
    summary = read(os.path.join(args.coverage, "coverage.md"), "")
    if baseline:
        before = baseline["runs"]["combined"]["percent"]
        title += " (%+.1f)" % (total["percent"] - before)
        summary = "Default branch's last run: %.1f%%.\n\n" % before + summary
    annotations = json.loads(read(os.path.join(args.coverage, "annotations.json"), "[]") or "[]")
    summary += "\nThe HTML report is the run's `coverage-report` artifact: %s\n" % args.details
    # Report only: coverage never fails the pull request.
    create_check(args.sha, "Coverage", "success", "Coverage " + title, summary, args.details, annotations)


def game_rows(results):
    """{game: {os: state}} from the JUnit XML files under results/games-*, and the OSes in order."""
    rows = {}
    systems = []
    for folder in sorted(glob.glob(os.path.join(results, "games-*"))):
        system = os.path.basename(folder).rsplit("-", 1)[-1]
        if system not in systems:
            systems.append(system)
        for path in glob.glob(os.path.join(folder, "**", "*.xml"), recursive=True):
            try:
                root = ET.parse(path).getroot()
            except ET.ParseError as e:
                print("::warning::%s: %s" % (path, e))
                continue
            suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
            for suite in suites:
                failed = any(case.find("failure") is not None or case.find("error") is not None
                             for case in suite.findall("testcase"))
                skipped = not failed and any(case.find("skipped") is not None for case in suite.findall("testcase"))
                state = "❌ failed" if failed else "⏭️ skipped" if skipped else "✅ passed"
                game = suite_name(suite.get("name", "?"))
                rows.setdefault(game, {})[system] = state
    return rows, systems


def games_check(args):
    rows, systems = game_rows(args.games)
    if not rows:
        print("No game results: no Games check")
        return
    failed = sum(1 for states in rows.values() for state in states.values() if state.startswith("❌"))
    total = sum(len(states) for states in rows.values())
    lines = ["| Game | " + " | ".join(systems) + " |", "|---|" + "---|" * len(systems)]
    for game in sorted(rows, key=version_key):
        lines.append("| %s | %s |" % (game, " | ".join(rows[game].get(system, "–") for system in systems)))
    title = "%d of %d game runs passed" % (total - failed, total)
    summary = "Each game's checks are test cases in the Tests check.\n\n" + "\n".join(lines) + "\n"
    create_check(args.sha, "Games", "failure" if failed else "success", title, summary, args.details)


def version_key(game):
    """1.8.9 before 1.21.11, numbers compared as numbers."""
    # (0, n, "") for numbers, (1, 0, word) for words: never an int compared with a str
    return [(0, int(part), "") if part.isdigit() else (1, 0, part) for part in re.split(r"[.\s-]", game)]


def shield(label, passed, total):
    color = "brightgreen" if passed == total else "red"
    return {"schemaVersion": 1, "label": label, "message": "%d/%d passed" % (passed, total), "color": color}


def unit_tests(results):
    """{(class, name): failed} from the JUnit XML files under results/unit-*: a test failed if it failed in any run."""
    tests = {}
    for path in glob.glob(os.path.join(results, "unit-*", "**", "*.xml"), recursive=True):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError as e:
            print("::warning::%s: %s" % (path, e))
            continue
        for case in root.iter("testcase"):
            key = (case.get("classname", ""), case.get("name", ""))
            failed = case.find("failure") is not None or case.find("error") is not None
            tests[key] = tests.get(key, False) or failed
    return tests


def status_badges(args):
    tests = unit_tests(args.results)
    os.makedirs(args.out, exist_ok=True)
    if tests:
        badge = shield("unit tests", sum(1 for failed in tests.values() if not failed), len(tests))
        with open(os.path.join(args.out, "unit-tests.json"), "w", encoding="utf-8") as out:
            json.dump(badge, out)
        print("unit tests: " + badge["message"])
    rows, _ = game_rows(args.results)
    if rows:
        states = [state for row in rows.values() for state in row.values()]
        badge = shield(args.games_label.lower(), sum(1 for state in states if not state.startswith("❌")), len(states))
        with open(os.path.join(args.out, "games.json"), "w", encoding="utf-8") as out:
            json.dump(badge, out)
        print("games: " + badge["message"])


def suite_name(name):
    """A test suite's game, without the OS some jobs add: '1.8.9 forge (Linux)' -> '1.8.9 forge'."""
    return re.sub(r"\s*\((Linux|Windows|macOS)\)$", "", name.strip())


def missing_games(args):
    games = [game.strip() + (" " + args.label if args.label else "") for game in args.games.split(",") if game.strip()]
    root = None
    if os.path.isfile(args.junit):
        try:
            root = ET.parse(args.junit).getroot()
        except ET.ParseError as e:
            print("::warning::%s: %s, starting a new one" % (args.junit, e))
    if root is None:
        root = ET.Element("testsuites")
    elif root.tag == "testsuite":
        wrapper = ET.Element("testsuites")
        wrapper.append(root)
        root = wrapper
    present = {suite_name(suite.get("name", "")) for suite in root.iter("testsuite")}
    added = []
    for game in games:
        if suite_name(game) in present:
            continue
        suite = ET.SubElement(root, "testsuite", name=game, tests="1", failures="1", errors="0", skipped="0")
        case = ET.SubElement(suite, "testcase", classname=game, name="the game ran")
        failure = ET.SubElement(case, "failure", message="no result: the job failed before this game ran")
        failure.text = "The job failed before this game ran or wrote its result (a download, the runner): see its log."
        added.append(game)
    if not added:
        print("Every game has a result")
        return
    os.makedirs(os.path.dirname(os.path.abspath(args.junit)), exist_ok=True)
    ET.ElementTree(root).write(args.junit, encoding="utf-8", xml_declaration=True)
    print("::warning::No result, counted as failed: " + ", ".join(added))


def issue(args):
    title = "Daily %s run failing" % args.workflow
    found = None
    for page in range(1, 6):
        issues = api("GET", repo() + "/issues?state=open&per_page=100&page=%d" % page) or []
        found = next((i for i in issues if i.get("title") == title and "pull_request" not in i), None)
        if found or len(issues) < 100:
            break
    if args.conclusion == "success":
        if found:
            api("POST", repo() + "/issues/%d/comments" % found["number"],
                {"body": "Passing again: %s" % args.details})
            api("PATCH", repo() + "/issues/%d" % found["number"], {"state": "closed", "state_reason": "completed"})
            print("Closed #%d" % found["number"])
        return
    body = ("The scheduled %s run ended with **%s**: %s\n\nA new upstream build (the client the patch targets) can "
            "break the patch with no change in this repository. This issue closes itself when a scheduled run "
            "passes again." % (args.workflow, args.conclusion, args.details))
    if found:
        api("POST", repo() + "/issues/%d/comments" % found["number"],
            {"body": "Still failing (%s): %s" % (args.conclusion, args.details)})
        print("Commented on #%d" % found["number"])
    else:
        created = api("POST", repo() + "/issues", {"title": title, "body": body})
        print("Opened #%d" % created["number"])


def badge(args):
    content = read(args.file)
    if content is None:
        raise SystemExit("no " + args.file)
    encoded = base64.b64encode(content.encode("utf-8")).decode("ascii")
    ref = api("GET", repo() + "/git/ref/heads/" + args.branch)
    if ref is None:
        # An orphan branch holding only the badge: nothing else is ever on it.
        blob = api("POST", repo() + "/git/blobs", {"content": encoded, "encoding": "base64"})
        tree = api("POST", repo() + "/git/trees",
                   {"tree": [{"path": args.path, "mode": "100644", "type": "blob", "sha": blob["sha"]}]})
        commit = api("POST", repo() + "/git/commits",
                     {"message": "ci: " + args.path, "tree": tree["sha"], "parents": []})
        api("POST", repo() + "/git/refs", {"ref": "refs/heads/" + args.branch, "sha": commit["sha"]})
        print("Created %s with %s" % (args.branch, args.path))
        return
    existing = api("GET", repo() + "/contents/%s?ref=%s" % (args.path, args.branch))
    if existing and base64.b64decode(existing.get("content", "")).decode("utf-8") == content:
        print("Badge unchanged")
        return
    body = {"message": "ci: " + args.path, "content": encoded, "branch": args.branch}
    if existing:
        body["sha"] = existing["sha"]
    api("PUT", repo() + "/contents/" + args.path, body)
    print("Updated %s on %s" % (args.path, args.branch))


# The embed's color: GitHub's green and red, grey for anything else (skipped, timed out, ...).
COLORS = {"success": 0x2EA043, "failure": 0xCF222E}
NAMES_SHOWN = 5


def failures(names):
    """': a, b, c and 4 more' for the first NAMES_SHOWN names, '' for none."""
    if not names:
        return ""
    shown = ", ".join(names[:NAMES_SHOWN])
    more = len(names) - NAMES_SHOWN
    return ": " + shown + (" and %d more" % more if more > 0 else "")


def failed_jobs(run_id):
    """["<job> at <step>"] for the run's failed jobs, from the API; [] without a run or a token."""
    if not run_id or not os.environ.get("GITHUB_TOKEN"):
        return []
    jobs = []
    for page in range(1, 11):
        found = (api("GET", repo() + "/actions/runs/%s/jobs?per_page=100&page=%d" % (run_id, page)) or {}).get("jobs", [])
        jobs += found
        if len(found) < 100:
            break
    failed = []
    for job in jobs:
        if job.get("conclusion") not in ("failure", "timed_out"):
            continue
        steps = [step["name"] for step in job.get("steps", []) if step.get("conclusion") in ("failure", "timed_out")]
        failed.append(job["name"] + (" at %s" % steps[0] if steps else ""))
    return failed


def discord_embed(args):
    lines = []
    results = args.results or ""
    tests = unit_tests(results) if results else {}
    if tests:
        failed = sorted("%s.%s" % (cls.rsplit(".", 1)[-1], name) for (cls, name), bad in tests.items() if bad)
        lines.append("**Tests** %d/%d passed%s" % (len(tests) - len(failed), len(tests), failures(failed)))
    rows, _ = game_rows(results) if results else ({}, [])
    if rows:
        runs = [(game, system, state) for game in sorted(rows, key=version_key) for system, state in rows[game].items()]
        failed = ["%s (%s)" % (game, system) for game, system, state in runs if state.startswith("❌")]
        lines.append("**Games** %d/%d passed%s" % (len(runs) - len(failed), len(runs), failures(failed)))
    current = json.loads(read(os.path.join(args.coverage, "coverage.json"), "null") or "null") if args.coverage else None
    if current:
        total = current["runs"]["combined"]
        line = "**Coverage** %.1f%% of %d lines" % (total["percent"], total["lines"])
        baseline = json.loads(read(args.baseline, "null") or "null") if args.baseline else None
        if baseline:
            line += " (%+.1f)" % (total["percent"] - baseline["runs"]["combined"]["percent"])
        lines.append(line)
    jobs = failed_jobs(args.run_id)
    if jobs:
        lines.append("**Failed jobs** %d%s" % (len(jobs), failures(jobs)))
    if not lines:
        lines.append("No results: every job was skipped, as when a pull request already tested this code.")
    verdict = {"success": "passed", "failure": "failed"}.get(args.conclusion, args.conclusion.replace("_", " "))
    title = args.message.strip().split("\n")[0][:200]
    return {
        # The commit message is the pull request author's text: let it mention no one.
        "allowed_mentions": {"parse": []},
        "embeds": [{
            "title": "%s: %s %s" % (os.environ.get("GITHUB_REPOSITORY", "").split("/")[-1], args.workflow, verdict),
            "url": args.details,
            "color": COLORS.get(args.conclusion, 0x8C959F),
            "description": "\n".join(lines),
            "footer": {"text": "%s on %s · %s · %s" % (args.event.replace("_", " "), args.branch, args.sha[:7], title)},
        }],
    }


def discord(args):
    payload = discord_embed(args)
    if args.dry_run:
        print(json.dumps(payload, indent=2, ensure_ascii=False))
        return
    webhook = os.environ.get("DISCORD_WEBHOOK", "")
    if not webhook:
        print("No DISCORD_WEBHOOK: nothing posted")
        return
    request = urllib.request.Request(webhook, data=json.dumps(payload).encode("utf-8"), method="POST",
                                     headers={"Content-Type": "application/json", "User-Agent": "prometheus-pr-report"})
    try:
        with urllib.request.urlopen(request) as response:
            response.read()
    except urllib.error.HTTPError as e:
        # Report only: a Discord outage never fails the run.
        print("::warning::Discord answered %d: %s" % (e.code, e.read().decode("utf-8", "replace")[:300]))
        return
    except urllib.error.URLError as e:
        print("::warning::Discord unreachable: %s" % e.reason)
        return
    print("Posted to Discord: " + payload["embeds"][0]["title"])


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    checks = commands.add_parser("checks")
    checks.add_argument("--sha", required=True)
    checks.add_argument("--details", required=True)
    checks.add_argument("--coverage")
    checks.add_argument("--baseline")
    checks.add_argument("--games")
    failing = commands.add_parser("issue")
    failing.add_argument("--workflow", required=True)
    failing.add_argument("--conclusion", required=True)
    failing.add_argument("--details", required=True)
    statuses = commands.add_parser("status-badges")
    statuses.add_argument("--results", required=True)
    statuses.add_argument("--games-label", required=True)
    statuses.add_argument("--out", required=True)
    endpoint = commands.add_parser("badge")
    endpoint.add_argument("--file", required=True)
    endpoint.add_argument("--branch", default="badges")
    endpoint.add_argument("--path", default="coverage.json")
    missing = commands.add_parser("missing-games")
    missing.add_argument("--junit", required=True)
    missing.add_argument("--games", required=True)
    missing.add_argument("--label")
    post = commands.add_parser("discord")
    for name in ("--workflow", "--conclusion", "--event", "--branch", "--sha", "--details"):
        post.add_argument(name, required=True)
    post.add_argument("--message", default="")
    post.add_argument("--run-id")
    post.add_argument("--results")
    post.add_argument("--coverage")
    post.add_argument("--baseline")
    post.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)
    if args.command == "checks":
        if args.coverage:
            coverage_check(args)
        if args.games:
            games_check(args)
    elif args.command == "issue":
        issue(args)
    elif args.command == "status-badges":
        status_badges(args)
    elif args.command == "missing-games":
        missing_games(args)
    elif args.command == "discord":
        discord(args)
    else:
        badge(args)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
