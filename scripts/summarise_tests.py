#!/usr/bin/env python3
"""Prints the number of tests that actually ran, and the failures, from Maven's reports."""
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / "services"
total = failed = skipped = 0
for report in sorted([*ROOT.glob("*/target/surefire-reports/TEST-*.xml"),
                      *ROOT.glob("*/target/failsafe-reports/TEST-*.xml")]):
    suite = ElementTree.parse(report).getroot()
    tests = int(suite.get("tests"))
    bad = int(suite.get("failures")) + int(suite.get("errors"))
    total, failed, skipped = total + tests, failed + bad, skipped + int(suite.get("skipped"))
    print(f"{tests:4} tests, {bad} failed  {suite.get('name')}")
    for case in suite.iter("testcase"):
        for problem in [*case.findall("failure"), *case.findall("error")]:
            print(f"     FAILED {case.get('name')}: {(problem.get('message') or '')[:500]}")
print(f"TOTAL {total} tests, {failed} failed, {skipped} skipped")
sys.exit(1 if failed or total == 0 else 0)
