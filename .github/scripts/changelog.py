#!/usr/bin/env python3
"""Collect and group Conventional Commits for GitHub Releases, Xposed Repo, and Telegram."""

from __future__ import annotations

import argparse
import html
import os
import re
import subprocess
from dataclasses import dataclass, field
from pathlib import Path

CONVENTIONAL_RE = re.compile(r"^([a-zA-Z]+)(?:\(([^)]+)\))?(!)?:\s*(.+)$")
HTML_TAG_RE = re.compile(r"<[^>]+>")


@dataclass
class CommitItem:
    sha: str
    scope: str
    description: str
    raw_subject: str


@dataclass
class GroupedChangelog:
    features: list[CommitItem] = field(default_factory=list)
    fixes: list[CommitItem] = field(default_factory=list)
    other: list[CommitItem] = field(default_factory=list)

    def is_empty(self) -> bool:
        return not (self.features or self.fixes or self.other)


def find_previous_tag() -> str:
    res = subprocess.run(
        ["git", "describe", "--tags", "--abbrev=0", "HEAD^"],
        capture_output=True,
        text=True,
    )
    return res.stdout.strip() if res.returncode == 0 else ""


def collect_commits(rev_range: str = "", fallback_limit: int = 1) -> list[tuple[str, str]]:
    if rev_range:
        res = subprocess.run(
            ["git", "log", "--first-parent", "--pretty=format:%h%x1f%s", rev_range],
            capture_output=True,
            text=True,
        )
        entries = _parse_log_lines(res.stdout) if res.returncode == 0 else []
        if entries:
            return entries

    res = subprocess.run(
        ["git", "log", "--first-parent", "-n", str(fallback_limit), "--pretty=format:%h%x1f%s"],
        capture_output=True,
        text=True,
    )
    return _parse_log_lines(res.stdout) if res.returncode == 0 else []


def _parse_log_lines(stdout: str) -> list[tuple[str, str]]:
    items: list[tuple[str, str]] = []
    for line in stdout.splitlines():
        if "\x1f" not in line:
            continue
        sha, subject = line.split("\x1f", 1)
        sha = sha.strip()
        subject = subject.strip()
        if sha and subject:
            items.append((sha, subject))
    return items


def collect_release_commits() -> tuple[str, list[tuple[str, str]]]:
    prev_tag = find_previous_tag()
    rev_range = f"{prev_tag}..HEAD" if prev_tag else ""
    return prev_tag, collect_commits(rev_range=rev_range, fallback_limit=20)


def collect_push_commits(before: str, ref_type: str) -> tuple[str, list[tuple[str, str]]]:
    if ref_type == "tag":
        return collect_release_commits()
    rev_range = f"{before}..HEAD" if before and set(before) != {"0"} else ""
    return "", collect_commits(rev_range=rev_range, fallback_limit=1)


def group_commits(entries: list[tuple[str, str]]) -> GroupedChangelog:
    grouped = GroupedChangelog()
    fallback_other: list[CommitItem] = []

    for sha, subject in entries:
        m = CONVENTIONAL_RE.match(subject)
        if not m:
            item = CommitItem(sha=sha, scope="", description=subject, raw_subject=subject)
            grouped.other.append(item)
            fallback_other.append(item)
            continue

        c_type = m.group(1).lower()
        scope = (m.group(2) or "").strip()
        desc = m.group(4).strip()
        item = CommitItem(sha=sha, scope=scope, description=desc, raw_subject=subject)
        fallback_other.append(item)

        if (c_type == "chore" and scope.lower() == "release") or c_type == "release":
            continue
        if c_type == "feat":
            grouped.features.append(item)
        elif c_type == "fix":
            grouped.fixes.append(item)
        else:
            grouped.other.append(item)

    if grouped.is_empty() and fallback_other:
        grouped.other.extend(fallback_other)
    return grouped


def render_markdown(
    grouped: GroupedChangelog,
    repo: str = "",
    prev_tag: str = "",
    current_tag: str = "",
) -> str:
    sections: list[str] = []
    for title, items in (
        ("### Features", grouped.features),
        ("### Bug Fixes", grouped.fixes),
        ("### Other Changes", grouped.other),
    ):
        if not items:
            continue
        lines = [title]
        for item in items:
            if item.scope:
                lines.append(f"- **{item.scope}:** {item.description} (`{item.sha}`)")
            else:
                lines.append(f"- {item.description} (`{item.sha}`)")
        sections.append("\n".join(lines))

    body = "\n\n".join(sections) if sections else "- Release build"
    if repo and prev_tag and current_tag:
        compare_url = f"https://github.com/{repo}/compare/{prev_tag}...{current_tag}"
        body += f"\n\n**Full Changelog**: {compare_url}"
    return body


def telegram_visible_len(html_text: str) -> int:
    """Return length as counted by Telegram Bot API (UTF-16 code units of visible text)."""
    plain = html.unescape(HTML_TAG_RE.sub("", html_text))
    return len(plain.encode("utf-16-le")) // 2


def _utf16_len(text: str) -> int:
    return len(text.encode("utf-16-le")) // 2


def _truncate_utf16(text: str, max_units: int) -> str:
    if max_units <= 0:
        return ""
    if _utf16_len(text) <= max_units:
        return text
    if max_units == 1:
        return "…"
    budget = max_units - 1
    out: list[str] = []
    used = 0
    for ch in text:
        ch_units = _utf16_len(ch)
        if used + ch_units > budget:
            break
        out.append(ch)
        used += ch_units
    return "".join(out).rstrip() + "…"


def format_telegram_item(item: CommitItem, max_visible_len: int | None = None) -> str:
    sha_esc = html.escape(item.sha)
    desc = item.description
    if item.scope:
        scope_esc = html.escape(item.scope)
        rendered = f"• <b>{scope_esc}:</b> {html.escape(desc)} (<code>{sha_esc}</code>)"
        if max_visible_len is not None and telegram_visible_len(rendered) > max_visible_len:
            overhead = telegram_visible_len(f"• <b>{scope_esc}:</b>  (<code>{sha_esc}</code>)")
            trimmed_desc = _truncate_utf16(desc, max(1, max_visible_len - overhead))
            rendered = f"• <b>{scope_esc}:</b> {html.escape(trimmed_desc)} (<code>{sha_esc}</code>)"
        return rendered

    rendered = f"• {html.escape(desc)} (<code>{sha_esc}</code>)"
    if max_visible_len is not None and telegram_visible_len(rendered) > max_visible_len:
        overhead = telegram_visible_len(f"•  (<code>{sha_esc}</code>)")
        trimmed_desc = _truncate_utf16(desc, max(1, max_visible_len - overhead))
        rendered = f"• {html.escape(trimmed_desc)} (<code>{sha_esc}</code>)"
    return rendered


def telegram_sections(
    grouped: GroupedChangelog,
    max_items: int | None = None,
) -> tuple[list[tuple[str, list[CommitItem]]], int]:
    total = len(grouped.features) + len(grouped.fixes) + len(grouped.other)
    if total == 0:
        return [], 0

    remaining = max_items
    shown = 0
    sections: list[tuple[str, list[CommitItem]]] = []

    for title, items in (
        ("<b>Features</b>", grouped.features),
        ("<b>Bug Fixes</b>", grouped.fixes),
        ("<b>Other Changes</b>", grouped.other),
    ):
        if not items:
            continue
        if remaining is not None:
            if remaining <= 0:
                continue
            take = items[:remaining]
            remaining -= len(take)
        else:
            take = list(items)
        shown += len(take)
        sections.append((title, take))

    return sections, max(0, total - shown)


def render_telegram_html(grouped: GroupedChangelog, max_items: int | None = None) -> str:
    sections, omitted = telegram_sections(grouped, max_items=max_items)
    if not sections:
        return "• Build completed"

    rendered_sections: list[str] = []
    for title, items in sections:
        lines = [title]
        for item in items:
            lines.append(format_telegram_item(item))
        rendered_sections.append("\n".join(lines))

    result = "\n\n".join(rendered_sections)
    if omitted > 0:
        result += f"\n\n• ... (+{omitted} more commits)"
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate grouped release changelog.")
    parser.add_argument("--output", help="Path to write generated Markdown notes")
    args = parser.parse_args()

    prev_tag, entries = collect_release_commits()
    grouped = group_commits(entries)
    md = render_markdown(
        grouped,
        repo=os.environ.get("GITHUB_REPOSITORY", "").strip(),
        prev_tag=prev_tag,
        current_tag=os.environ.get("GITHUB_REF_NAME", "").strip(),
    )

    if args.output:
        Path(args.output).write_text(md + "\n", encoding="utf-8")
    else:
        print(md)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
