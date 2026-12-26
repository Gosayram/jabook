#!/usr/bin/env python3
"""Prints the failed unit tests from the JUnit reports; on GitHub Actions as error annotations on the run page."""

import os
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

MAX_ANNOTATIONS = 10  # GitHub shows only the first 10 per step


def failed_tests(results_dir: Path) -> list[str]:
    failed = []
    for report in sorted(results_dir.rglob("TEST-*.xml")):
        for case in ET.parse(report).getroot().iter("testcase"):
            problem = case.find("failure")
            if problem is None:
                problem = case.find("error")
            if problem is not None:
                lines = (problem.get("message") or problem.text or "").strip().splitlines()
                name = f"{case.get('classname', '').rsplit('.', 1)[-1]} > {case.get('name')}"
                failed.append(f"{report.parent.name}: {name}: {lines[0][:200] if lines else 'no message'}")
    return failed


if __name__ == "__main__":
    failed = failed_tests(Path(sys.argv[1]))
    print(f"Failed tests: {len(failed)}")
    on_github = os.environ.get("GITHUB_ACTIONS") == "true"
    for i, line in enumerate(failed):
        print(f"::error::{line.replace('%', '%25')}" if on_github and i < MAX_ANNOTATIONS else f"  {line}")
