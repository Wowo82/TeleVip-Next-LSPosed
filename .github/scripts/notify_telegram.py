#!/usr/bin/env python3
"""Send GitHub Actions build / release APK notifications to a Telegram channel."""

from __future__ import annotations

import html
import json
import os
import shutil
import subprocess
import tempfile
import time
from pathlib import Path

import changelog

RELEASE_APK = Path("app/build/outputs/apk/release/app-release.apk")
DEBUG_APK = Path("app/build/outputs/apk/debug/app-debug.apk")

TELEGRAM_CAPTION_LIMIT = 1024
TELEGRAM_MESSAGE_LIMIT = 4096


def _continuation_title(title: str) -> str:
    if title.endswith("</b>"):
        return f"{title[:-4]} (cont.)</b>"
    return f"{title} (cont.)"


def _build_header_and_footer(
    repo: str,
    ref_name: str,
    ref_type: str,
    sha: str,
    run_id: str,
) -> tuple[str, str]:
    run_url = f"https://github.com/{repo}/actions/runs/{run_id}"
    release_url = f"https://github.com/{repo}/releases/tag/{ref_name}" if ref_type == "tag" else ""

    if ref_type == "tag":
        header = f"👻 <b>TeleVip Next {html.escape(ref_name)}</b> (<code>{html.escape(sha)}</code>)"
    else:
        header = f"👻 <b>TeleVip Next Build</b> (<code>{html.escape(ref_name)}</code> @ <code>{html.escape(sha)}</code>)"

    footer = f'\n\n<a href="{html.escape(run_url)}">GitHub Actions Run</a>'
    if release_url:
        footer += f'  |  <a href="{html.escape(release_url)}">Release</a>'
    return header, footer


def build_telegram_messages(
    repo: str,
    ref_name: str,
    ref_type: str,
    sha: str,
    run_id: str,
    grouped: changelog.GroupedChangelog,
    message_limit: int = TELEGRAM_MESSAGE_LIMIT,
) -> tuple[list[str], str]:
    header, footer = _build_header_and_footer(repo, ref_name, ref_type, sha, run_id)
    short_caption = f"{header}{footer}"

    sections, _ = changelog.telegram_sections(grouped, max_items=None)
    if not sections:
        return [f"{header}\n\n• Build completed{footer}"], short_caption

    full_body = changelog.render_telegram_html(grouped, max_items=None)
    full_text = f"{header}\n\n{full_body}{footer}"
    if changelog.telegram_visible_len(full_text) <= message_limit:
        return [full_text], short_caption

    chunks: list[str] = []
    current = header

    for title, items in sections:
        section_started_in_current = False
        section_had_output = False

        for item in items:
            heading = title if not section_had_output else _continuation_title(title)
            if not section_started_in_current:
                sep = "\n\n" if current else ""
                prefix = f"{sep}{heading}\n"
            else:
                prefix = "\n"

            line = changelog.format_telegram_item(item)
            candidate = current + prefix + line

            if changelog.telegram_visible_len(candidate) <= message_limit:
                current = candidate
                section_started_in_current = True
                section_had_output = True
                continue

            if current == header and not chunks:
                prefix_budget = changelog.telegram_visible_len(current + prefix)
                safe_line = changelog.format_telegram_item(
                    item,
                    max_visible_len=max(16, message_limit - prefix_budget),
                )
                current = current + prefix + safe_line
                section_started_in_current = True
                section_had_output = True
                continue

            if current:
                chunks.append(current)
                current = ""
                section_started_in_current = False

            fresh_heading = title if not section_had_output else _continuation_title(title)
            heading_budget = changelog.telegram_visible_len(fresh_heading + "\n")
            safe_line = changelog.format_telegram_item(
                item,
                max_visible_len=max(16, message_limit - heading_budget),
            )
            current = f"{fresh_heading}\n{safe_line}"
            section_started_in_current = True
            section_had_output = True

    if current and changelog.telegram_visible_len(current + footer) <= message_limit:
        chunks.append(current + footer)
    else:
        if current:
            chunks.append(current)
        chunks.append(footer.lstrip("\n"))

    return chunks, short_caption


def tg_curl_post(token: str, chat_id: str, endpoint: str, form_args: list[str], max_time: int = 120) -> None:
    res = subprocess.run(
        [
            "curl", "-sS", "-f",
            "-4", "--http1.1",
            "--connect-timeout", "15",
            "--max-time", str(max_time),
            "--retry", "4",
            "--retry-all-errors",
            "--retry-delay", "3",
            "--form-string", f"chat_id={chat_id}",
            "--form-string", "parse_mode=HTML",
            *form_args,
            f"https://api.telegram.org/bot{token}/{endpoint}",
        ],
        capture_output=True,
        text=True,
    )
    if res.returncode != 0:
        raise RuntimeError(f"curl {endpoint} failed: {res.stderr}")
    data = json.loads(res.stdout)
    if not data.get("ok"):
        raise RuntimeError(f"Telegram {endpoint} failed: {data}")
    print(f"Telegram {endpoint} ok:", data["result"].get("message_id"))


def tg_post_message(token: str, chat_id: str, text: str) -> None:
    tg_curl_post(
        token,
        chat_id,
        "sendMessage",
        [
            "--form-string", f"text={text}",
            "--form-string", "disable_web_page_preview=true",
        ],
        max_time=60,
    )


def send_messages(token: str, chat_id: str, messages: list[str]) -> None:
    for idx, msg in enumerate(messages):
        if idx > 0:
            time.sleep(0.3)
        tg_post_message(token, chat_id, msg)


def main() -> int:
    token = os.environ.get("TELEGRAM_BOT_TOKEN", "").strip()
    chat_id = os.environ.get("TELEGRAM_CHAT_ID", "").strip()
    if not token or not chat_id:
        print("Telegram secrets not configured; skipping notification.")
        return 0

    repo = os.environ.get("GITHUB_REPOSITORY", "")
    ref_name = os.environ.get("GITHUB_REF_NAME", "main")
    ref_type = os.environ.get("GITHUB_REF_TYPE", "branch")
    sha = os.environ.get("GITHUB_SHA", "")[:7]
    run_id = os.environ.get("GITHUB_RUN_ID", "")
    before = os.environ.get("EVENT_BEFORE", "").strip()

    _, entries = changelog.collect_push_commits(before, ref_type)
    grouped = changelog.group_commits(entries)
    messages, short_caption = build_telegram_messages(
        repo, ref_name, ref_type, sha, run_id, grouped
    )

    has_signed = os.environ.get("HAS_RELEASE_SIGNING", "false") == "true"
    apk_src = RELEASE_APK if (has_signed and RELEASE_APK.is_file()) else DEBUG_APK
    if not apk_src.is_file():
        send_messages(token, chat_id, messages)
        return 0

    safe_ref = "".join(ch if ch.isalnum() or ch in "._-" else "-" for ch in ref_name)
    with tempfile.TemporaryDirectory() as tmp:
        apk_upload = Path(tmp) / f"TeleVip-Next-{safe_ref}-{sha}.apk"
        shutil.copy2(apk_src, apk_upload)

        if (
            len(messages) == 1
            and changelog.telegram_visible_len(messages[0]) <= TELEGRAM_CAPTION_LIMIT
        ):
            doc_caption = messages[0]
        else:
            send_messages(token, chat_id, messages)
            doc_caption = short_caption

        tg_curl_post(
            token,
            chat_id,
            "sendDocument",
            [
                "--form-string", f"caption={doc_caption}",
                "-F", f"document=@{apk_upload}",
            ],
            max_time=120,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
