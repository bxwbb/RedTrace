#!/usr/bin/env python3
"""Build user-facing GitHub Release notes from the README changelog."""

from pathlib import Path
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
    zh = extract_section(root / "README.md", tag)
    en = extract_section(root / "README_EN.md", tag)
    if zh is None and en is None:
        print(
            f"CHANGELOG section '### {tag}' not found in README.md or README_EN.md; "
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
    sys.stdout.write("\n\n".join(parts) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
