#!/usr/bin/env python3
"""Build user-facing GitHub Release notes from the CHANGELOG files."""

from pathlib import Path
import os
import re
import sys


def extract_section(path: Path, tag: str) -> str | None:
    """Return the Markdown body under the exact ``### <tag>`` heading."""
    if not path.is_file():
        return None
    lines = path.read_text(encoding="utf-8").splitlines()
    heading = f"### {tag}"
    start = None
    for index, line in enumerate(lines):
        if line.rstrip() == heading:
            start = index + 1
            break
    if start is None:
        return None
    end = start
    while end < len(lines) and not lines[end].startswith("### "):
        end += 1
    body = lines[start:end]
    while body and not body[0].strip():
        body.pop(0)
    while body and not body[-1].strip():
        body.pop()
    return "\n".join(body) if body else None


def version_tags(path: Path) -> list[str]:
    """Return ``v...`` changelog headings in README order (newest first)."""
    if not path.is_file():
        return []
    result: list[str] = []
    for line in path.read_text(encoding="utf-8").splitlines():
        match = re.fullmatch(r"###\s+(v\S+)", line.strip())
        if match:
            result.append(match.group(1))
    return result


def previous_tag(root: Path, tag: str) -> str | None:
    tags = version_tags(root / "CHANGELOG.md") or version_tags(root / "CHANGELOG_EN.md")
    try:
        index = tags.index(tag)
    except ValueError:
        return None
    return tags[index + 1] if index + 1 < len(tags) else None


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: release_notes.py <tag>", file=sys.stderr)
        return 2
    tag = sys.argv[1].strip()
    if not tag:
        print("release tag is empty", file=sys.stderr)
        return 2
    if not tag.startswith("v"):
        tag = "v" + tag
    root = Path(__file__).resolve().parents[2]
    zh = extract_section(root / "CHANGELOG.md", tag)
    en = extract_section(root / "CHANGELOG_EN.md", tag)
    if zh is None and en is None:
        print(
            f"CHANGELOG section '### {tag}' not found in CHANGELOG.md or CHANGELOG_EN.md; "
            "archive the Unreleased changelog as this version before tagging.",
            file=sys.stderr,
        )
        return 1
    parts: list[str] = []
    if zh is not None:
        parts.append("## 更新摘要\n\n" + zh)
    if en is not None:
        parts.append(
            "<details>\n<summary>English summary</summary>\n\n"
            + en
            + "\n\n</details>"
        )
    previous = previous_tag(root, tag)
    if previous is not None:
        repository = os.environ.get("GITHUB_REPOSITORY", "bxwbb/RedTrace")
        parts.append(
            f"**完整更新日志 / Full Changelog**: "
            f"https://github.com/{repository}/compare/{previous}...{tag}"
        )
    sys.stdout.write("\n\n".join(parts) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
