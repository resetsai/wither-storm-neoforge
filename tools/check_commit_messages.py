#!/usr/bin/env python3
"""Require Chinese commit subjects; gameplay commits also need an Issue number."""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys

CJK = re.compile(r"[\u4e00-\u9fff]")
ISSUE = re.compile(r"\(#\d+\)")
GAMEPLAY_PREFIXES = ("src/", "models/")


def git(*args: str) -> str:
    return subprocess.check_output(["git", *args], text=True)


def commits(base: str | None) -> list[str]:
    if base:
        rev = f"{base}..HEAD"
        return [line for line in git("rev-list", rev).splitlines() if line]
    return [git("rev-parse", "HEAD").strip()]


def check_commit(sha: str) -> None:
    subject = git("log", "-1", "--format=%s", sha).strip()
    if not CJK.search(subject):
        raise SystemExit(f"{sha[:7]} subject is not Chinese: {subject}")
    files = git("diff-tree", "--no-commit-id", "--name-only", "-r", sha).splitlines()
    gameplay = any(path.startswith(GAMEPLAY_PREFIXES) for path in files)
    if gameplay and not ISSUE.search(subject):
        raise SystemExit(f"{sha[:7]} touches gameplay without an Issue number: {subject}")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default=os.environ.get("GITHUB_BASE_REF"))
    args = parser.parse_args()
    base = args.base
    if base and not base.startswith("origin/") and "/" not in base:
        # GitHub gives the base branch name on pull_request.
        probe = subprocess.run(
            ["git", "rev-parse", "--verify", f"origin/{base}"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        if probe.returncode == 0:
            base = f"origin/{base}"
    for sha in commits(base):
        check_commit(sha)
    print("PASS commit messages")
    return 0


if __name__ == "__main__":
    sys.exit(main())
