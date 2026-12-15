#!/usr/bin/env python3
"""Turn Gradle/JUnit failures into GitHub Actions annotations.

Job logs of public repositories need authentication to download, annotations don't, so
failures stay diagnosable from the public check-runs API.

Usage: annotate-failures.py <gradle-output.log> [<test-results-glob> ...]
"""
import glob
import html
import re
import sys


def escape(s: str) -> str:
    return s.replace("%", "%25").replace("\r", "").replace("\n", "%0A")


def main() -> None:
    log_path, patterns = sys.argv[1], sys.argv[2:] or ["**/build/test-results/**/*.xml", "**/build/outputs/androidTest-results/**/*.xml"]
    emitted = 0
    for pattern in patterns:
        for path in glob.glob(pattern, recursive=True):
            text = open(path, encoding="utf-8", errors="replace").read()
            for m in re.finditer(r'<testcase name="([^"]+)" classname="([^"]+)"[^>]*>\s*<failure(?: message="([^"]*)")?[^>]*>(.*?)</failure>', text, re.S):
                if emitted >= 8:
                    break
                body = html.unescape(m.group(4)).splitlines()
                head = html.unescape(m.group(3) or "")[:600] or "\n".join(body[:12])[:1500]
                stack = [l.strip() for l in body if "dev.antiskydive" in l][:4]
                msg = head + "\n" + "\n".join(stack)
                print(f"::error title={escape(m.group(2).split('.')[-1] + ' > ' + m.group(1))}::{escape(msg)}")
                emitted += 1
    try:
        lines = open(log_path, encoding="utf-8", errors="replace").read().splitlines()
    except OSError:
        lines = []
    interesting = [l for l in lines if re.search(r"^e: |FAILED|What went wrong|Exception|Error|error:|> ", l)][-25:]
    tail = interesting or lines[-25:]
    print(f"::error title=Gradle output (filtered tail)::{escape(chr(10).join(tail)[-3500:])}")


if __name__ == "__main__":
    main()
