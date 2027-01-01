#!/usr/bin/env python3
"""Fail a release when its tag, source versions, changelog and JAR names disagree."""

from pathlib import Path
import re
import sys


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def has_changelog_section(path: Path, tag: str) -> bool:
    lines = read(path).splitlines()
    heading = f"### {tag}"
    for index, line in enumerate(lines):
        if line.strip() != heading:
            continue
        return any(line.strip() for line in lines[index + 1:index + 6]
                   if not line.startswith("### "))
    return False


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: check_release.py <tag> <artifact-dir>", file=sys.stderr)
        return 2
    tag = sys.argv[1].strip()
    artifact_dir = Path(sys.argv[2])
    root = Path(__file__).resolve().parents[2]
    failures: list[str] = []

    if not re.fullmatch(r"v\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?", tag):
        failures.append(f"tag is not vMAJOR.MINOR.PATCH[-prerelease]: {tag}")
    version = tag[1:]
    gradle = read(root / "build.gradle.kts")
    match = re.search(r'(?m)^\s*version\s*=\s*"([^"]+)"', gradle)
    gradle_version = match.group(1) if match else None
    if gradle_version != version:
        failures.append(f"build.gradle.kts version={gradle_version!r}, tag requires {version!r}")
    batch = read(root / "src/main/java/io/github/bxwbb/cli/BatchMain.java")
    match = re.search(r'VERSION\s*=\s*"([^"]+)"', batch)
    batch_version = match.group(1) if match else None
    if batch_version != version:
        failures.append(f"BatchMain.VERSION={batch_version!r}, tag requires {version!r}")

    for changelog in ("CHANGELOG.md", "CHANGELOG_EN.md"):
        if not has_changelog_section(root / changelog, tag):
            failures.append(f"{changelog} has no non-empty '### {tag}' changelog section")

    expected = {
        f"RedTrace-{version}-cli-all.jar",
        f"RedTrace-{version}-api.jar",
    }
    actual = {path.name for path in artifact_dir.glob("*.jar")}
    if actual != expected:
        failures.append(f"release JARs are {sorted(actual)!r}, expected {sorted(expected)!r}")
    for name in expected:
        path = artifact_dir / name
        if not path.is_file() or path.stat().st_size == 0:
            failures.append(f"missing or empty release artifact: {name}")

    notes = root / "release-notes.md"
    if not notes.is_file() or tag not in read(notes):
        failures.append("release-notes.md is missing or does not mention the tag")
    if failures:
        for failure in failures:
            print(f"release check failed: {failure}", file=sys.stderr)
        return 1
    print(f"Release metadata check passed: {tag} ({version}), artifacts={sorted(expected)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
