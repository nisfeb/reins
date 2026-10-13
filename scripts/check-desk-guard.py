#!/usr/bin/env python3
"""check-desk-guard.py: the desk protocol guard (TESTING.md, "Desk guard").

Fails (exit 1) when:
  (a) a mark has no default-sample test: every desk/mar/reins/*.hoon, and
      any other file under desk/mar/ changed since the base, needs a test
      arm named `test-<mark>-mark-default-sample-validates` somewhere in
      desk/tests/ (<mark> is the file's name without .hoon). Clay builds a
      mark's dais by running grab:noun on its default sample; a mark that
      crashes there nacks every fact of that mark.
  (b) the protocol numbers disagree: ++protocol in desk/lib/reins.hoon,
      PROTOCOL in harness/src/version.ts and CLIENT_PROTOCOL in the
      client's Version.kt must be the same number. A bump in one without
      the others fails, whichever one moved.

The base for "changed" is the first argument, else $GUARD_BASE, else the
merge base with origin/master, else HEAD~1. Changes in the working tree
count too, so it can run before a commit. Standard library only.
"""
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LIB = ROOT / "desk/lib/reins.hoon"
HARNESS = ROOT / "harness/src/version.ts"
CLIENT = ROOT / "client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt"


def git(*args):
    r = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True)
    return r.stdout.strip() if r.returncode == 0 else None


def base_ref(argv):
    for cand in [argv[1] if len(argv) > 1 else None, os.environ.get("GUARD_BASE")]:
        if cand and not set(cand) <= {"0"} and git("rev-parse", "--verify", "-q", cand + "^{commit}"):
            return cand
    return git("merge-base", "origin/master", "HEAD") or git("rev-parse", "--verify", "-q", "HEAD~1")


def changed_files(base):
    if not base:
        return []
    out = git("diff", "--name-only", "--diff-filter=ACMR", base) or ""
    untracked = git("ls-files", "--others", "--exclude-standard") or ""
    return [p for p in (out + "\n" + untracked).splitlines() if p]


def mark_tests():
    names = set()
    for f in (ROOT / "desk/tests").rglob("*.hoon"):
        names |= set(re.findall(r"^\+\+\s+test-([a-z0-9-]+)-mark-default-sample-validates\b", f.read_text(), re.M))
    return names


def number(path, pattern):
    m = re.search(pattern, path.read_text(), re.M)
    return int(m.group(1)) if m else None


def main(argv):
    problems = []
    base = base_ref(argv)
    changed = changed_files(base)

    # (a) every reins mark, and any changed mark, has a default-sample test
    tested = mark_tests()
    marks = {p.stem: p.relative_to(ROOT) for p in (ROOT / "desk/mar/reins").glob("*.hoon")}
    for path in changed:
        if path.startswith("desk/mar/") and path.endswith(".hoon") and (ROOT / path).exists():
            marks.setdefault(Path(path).stem, Path(path))
    for mark, path in sorted(marks.items()):
        if mark not in tested:
            problems.append(f"{path}: no test arm `test-{mark}-mark-default-sample-validates` in desk/tests/")

    # (b) one protocol number everywhere
    nums = {
        "desk ++protocol (desk/lib/reins.hoon)": number(LIB, r"^\+\+\s+protocol\s+(\d+)"),
        "harness PROTOCOL (harness/src/version.ts)": number(HARNESS, r"^export const PROTOCOL\s*=\s*(\d+)"),
        "client CLIENT_PROTOCOL (Version.kt)": number(CLIENT, r"^const val CLIENT_PROTOCOL\s*=\s*(\d+)L?"),
    }
    if None in nums.values() or len(set(nums.values())) != 1:
        moved = [str(p.relative_to(ROOT)) for p in (LIB, HARNESS, CLIENT) if str(p.relative_to(ROOT)) in changed]
        problems.append("protocol numbers disagree: " + ", ".join(f"{k} = {v}" for k, v in nums.items())
                        + (f" (changed since {base[:12]}: {', '.join(moved)})" if moved and base else ""))

    for p in problems:
        print(f"FAIL {p}")
    if problems:
        print(f"desk guard: {len(problems)} problem(s); see TESTING.md, \"Desk guard\"")
        return 1
    print(f"PASS desk guard: {len(marks)} marks tested, protocol {next(iter(nums.values()))} everywhere"
          + (f" (base {base[:12]})" if base else ""))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
