#!/usr/bin/env python3
"""Unit tests for Telegram changelog rendering and HTML-safe chunking."""

from __future__ import annotations

import sys
import unittest
from html.parser import HTMLParser
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import changelog
import notify_telegram


class _StrictHtmlValidator(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=False)
        self.stack: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        self.stack.append(tag)

    def handle_endtag(self, tag: str) -> None:
        if not self.stack or self.stack[-1] != tag:
            raise AssertionError(f"Mismatched closing tag </{tag}>; stack={self.stack}")
        self.stack.pop()

    def assert_balanced(self, html_text: str) -> None:
        self.stack.clear()
        self.feed(html_text)
        self.close()
        if self.stack:
            raise AssertionError(f"Unclosed HTML tags: {self.stack}")


class TelegramChangelogTests(unittest.TestCase):
    def _assert_valid_chunks(self, chunks: list[str], limit: int) -> None:
        self.assertTrue(chunks)
        validator = _StrictHtmlValidator()
        for idx, chunk in enumerate(chunks):
            vis_len = changelog.telegram_visible_len(chunk)
            self.assertLessEqual(
                vis_len,
                limit,
                f"Chunk {idx} exceeded visible limit {limit}: {vis_len}",
            )
            validator.assert_balanced(chunk)

    def test_visible_len_counts_utf16_and_ignores_html_markup(self) -> None:
        # 👻 is 2 UTF-16 code units; <b> and &amp; count only as visible text (" & ")
        sample = "👻 <b>A &amp; B</b>"
        # "👻 " (3) + "A & B" (5) = 8 UTF-16 units
        self.assertEqual(8, changelog.telegram_visible_len(sample))

    def test_render_telegram_html_includes_more_than_12_commits_by_default(self) -> None:
        entries = [(f"{i:07x}", f"fix(core): resolve issue number {i}") for i in range(1, 26)]
        grouped = changelog.group_commits(entries)
        rendered = changelog.render_telegram_html(grouped)
        self.assertNotIn("more commits", rendered)
        for sha, _ in entries:
            self.assertIn(sha, rendered)

    def test_short_changelog_fits_single_caption(self) -> None:
        entries = [
            ("aaaa111", "feat(updater): add changelog translation"),
            ("bbbb222", "fix(ui): align RTL bullets"),
        ]
        grouped = changelog.group_commits(entries)
        messages, short_caption = notify_telegram.build_telegram_messages(
            "doandat943/TeleVip-Next-LSPosed", "v1.6.0", "tag", "bbbb222", "42", grouped
        )
        self.assertEqual(1, len(messages))
        self.assertLessEqual(
            changelog.telegram_visible_len(messages[0]),
            notify_telegram.TELEGRAM_CAPTION_LIMIT,
        )
        self._assert_valid_chunks(messages, notify_telegram.TELEGRAM_CAPTION_LIMIT)
        self._assert_valid_chunks([short_caption], notify_telegram.TELEGRAM_CAPTION_LIMIT)

    def test_long_changelog_splits_cleanly_without_losing_commits_or_breaking_html(self) -> None:
        entries = []
        for i in range(1, 65):
            entries.append(
                (
                    f"f{i:06x}",
                    f"feat(mod{i}): add <custom> & improved feature description number {i} with 🚀 details",
                )
            )
        for i in range(1, 46):
            entries.append(
                (
                    f"b{i:06x}",
                    f"fix(bug{i}): resolve edge case <alpha & beta> in component {i} cleanly",
                )
            )

        grouped = changelog.group_commits(entries)
        messages, short_caption = notify_telegram.build_telegram_messages(
            "doandat943/TeleVip-Next-LSPosed",
            "v1.6.0",
            "tag",
            "deadbee",
            "99999",
            grouped,
        )

        self.assertGreater(len(messages), 1)
        self._assert_valid_chunks(messages, notify_telegram.TELEGRAM_MESSAGE_LIMIT)
        self._assert_valid_chunks([short_caption], notify_telegram.TELEGRAM_CAPTION_LIMIT)

        combined = "\n".join(messages)
        for sha, _ in entries:
            self.assertIn(f"<code>{sha}</code>", combined)

        # Header only in first chunk; footer only in final chunk
        self.assertIn("TeleVip Next v1.6.0", messages[0])
        self.assertNotIn("TeleVip Next v1.6.0", messages[-1])
        self.assertIn("GitHub Actions Run", messages[-1])
        self.assertIn("Release", messages[-1])
        self.assertIn("(cont.)</b>", combined)

    def test_fresh_section_at_new_chunk_does_not_get_cont_suffix(self) -> None:
        # Force a small limit so Features fills chunk 1 and Bug Fixes starts chunk 2 fresh
        entries = [
            ("1111111", "feat(a): " + ("alpha " * 25).strip()),
            ("2222222", "fix(b): " + ("beta " * 25).strip()),
        ]
        grouped = changelog.group_commits(entries)
        messages, _ = notify_telegram.build_telegram_messages(
            "org/repo", "main", "branch", "2222222", "10", grouped, message_limit=260
        )
        self._assert_valid_chunks(messages, 260)
        self.assertGreaterEqual(len(messages), 2)
        self.assertIn("<b>Bug Fixes</b>", "\n".join(messages))
        self.assertNotIn("<b>Bug Fixes (cont.)</b>", "\n".join(messages))

    def test_oversized_single_commit_does_not_orphan_header_or_break_html(self) -> None:
        huge_desc = "fix <tag> & " + ("x🚀" * 2500)
        entries = [("abc1234", f"fix(huge): {huge_desc}")]
        grouped = changelog.group_commits(entries)
        messages, _ = notify_telegram.build_telegram_messages(
            "org/repo", "main", "branch", "abc1234", "1", grouped
        )
        self._assert_valid_chunks(messages, notify_telegram.TELEGRAM_MESSAGE_LIMIT)
        self.assertIn("<b>Bug Fixes</b>", messages[0])
        self.assertIn("<code>abc1234</code>", messages[0])


if __name__ == "__main__":
    unittest.main()
