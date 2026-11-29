#!/usr/bin/env python3
"""Send GitHub Actions build / release APK notifications to a Telegram channel."""

import html
import json
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

RELEASE_APK = Path("app/build/outputs/apk/release/app-release.apk")
DEBUG_APK = Path("app/build/outputs/apk/debug/app-debug.apk")


def collect_commits(before: str, ref_type: str) -> list[str]:
    rev_range = ""
    if ref_type == "tag":
        prev = subprocess.run(
            ["git", "describe", "--tags", "--abbrev=0", "HEAD^"],
            capture_output=True,
            text=True,
        )
        prev_tag = prev.stdout.strip() if prev.returncode == 0 else ""
        if prev_tag:
            rev_range = f"{prev_tag}..HEAD"
    elif before and set(before) != {"0"}:
        rev_range = f"{before}..HEAD"

    if rev_range:
        res = subprocess.run(
            ["git", "log", "--pretty=format:%h %s", rev_range],
            capture_output=True,
            text=True,
        )
        if res.returncode == 0 and res.stdout.strip():
            return [line.strip() for line in res.stdout.splitlines() if line.strip()]

    res = subprocess.run(
        ["git", "log", "-n", "1", "--pretty=format:%h %s"],
        capture_output=True,
        text=True,
    )
    if res.returncode == 0 and res.stdout.strip():
        return [res.stdout.strip()]
    return []


def build_caption(
    repo: str,
    ref_name: str,
    ref_type: str,
    sha: str,
    run_id: str,
    commits: list[str],
    max_items: int = 8,
) -> tuple[str, str]:
    bullet_lines = []
    for commit in commits[:max_items]:
        parts = commit.split(" ", 1)
        c_hash = html.escape(parts[0])
        c_msg = html.escape(parts[1]) if len(parts) > 1 else ""
        bullet_lines.append(f"• <code>{c_hash}</code> {c_msg}")
    if len(commits) > max_items:
        bullet_lines.append(f"• ... (+{len(commits) - max_items} more commits)")
    changes_text = "\n".join(bullet_lines) if bullet_lines else "• Build completed"

    run_url = f"https://github.com/{repo}/actions/runs/{run_id}"
    release_url = f"https://github.com/{repo}/releases/tag/{ref_name}" if ref_type == "tag" else ""

    header = f"🚀 <b>TeleVip Next Build</b> (<code>{html.escape(ref_name)}</code> @ <code>{html.escape(sha)}</code>)"
    footer = f'\n\n🔗 <a href="{html.escape(run_url)}">GitHub Actions Run</a>'
    if release_url:
        footer += f'  |  <a href="{html.escape(release_url)}">Release</a>'

    full_caption = f"{header}\n\n<b>Changes:</b>\n{changes_text}{footer}"
    short_caption = f"{header}{footer}"
    return full_caption, short_caption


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

    commits = collect_commits(before, ref_type)
    caption, short_caption = build_caption(repo, ref_name, ref_type, sha, run_id, commits)

    has_signed = os.environ.get("HAS_RELEASE_SIGNING", "false") == "true"
    apk_src = RELEASE_APK if (has_signed and RELEASE_APK.is_file()) else DEBUG_APK
    if not apk_src.is_file():
        tg_post_message(token, chat_id, caption[:4096])
        return 0

    safe_ref = "".join(ch if ch.isalnum() or ch in "._-" else "-" for ch in ref_name)
    with tempfile.TemporaryDirectory() as tmp:
        apk_upload = Path(tmp) / f"TeleVip-Next-{safe_ref}-{sha}.apk"
        shutil.copy2(apk_src, apk_upload)

        doc_caption = caption
        if len(caption) > 1024:
            tg_post_message(token, chat_id, caption[:4096])
            doc_caption = short_caption

        tg_curl_post(
            token,
            chat_id,
            "sendDocument",
            [
                "--form-string", f"caption={doc_caption[:1024]}",
                "-F", f"document=@{apk_upload}",
            ],
            max_time=120,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
