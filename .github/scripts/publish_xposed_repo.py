#!/usr/bin/env python3
"""Publish tagged releases and synced docs to Xposed-Modules-Repo."""

import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

TARGET_REPO = "Xposed-Modules-Repo/com.magiii.televipnext"
BOT_NAME = "github-actions[bot]"
BOT_EMAIL = "41898282+github-actions[bot]@users.noreply.github.com"
SIGNED_APK_PATH = Path("app/build/outputs/apk/release/app-release.apk")
GRADLE_PATH = Path("app/build.gradle")


def parse_gradle_version(gradle_path: Path = GRADLE_PATH) -> tuple[str, str, str]:
    text = Path(gradle_path).read_text(encoding="utf-8")
    vc = re.search(r"\bversionCode\s+(\d+)", text)
    vn = re.search(r'\bversionName\s+["\']([^"\']+)["\']', text)
    if not vc or not vn:
        raise RuntimeError(f"Failed to parse versionCode/versionName from {gradle_path}")
    vcode = vc.group(1)
    vname = vn.group(1)
    xtag = f"{vcode}-{vname.replace(' ', '_')}"
    return vcode, vname, xtag


def collect_changelog() -> str:
    prev = subprocess.run(
        ["git", "describe", "--tags", "--abbrev=0", "HEAD^"],
        capture_output=True,
        text=True,
    )
    prev_tag = prev.stdout.strip() if prev.returncode == 0 else ""
    if prev_tag:
        cmd = ["git", "log", "--pretty=format:- %s (%h)", f"{prev_tag}..HEAD"]
    else:
        cmd = ["git", "log", "-n", "10", "--pretty=format:- %s (%h)"]
    res = subprocess.run(cmd, capture_output=True, text=True, check=True)
    return res.stdout.strip()


def run_git(
    repo_dir: Path, *args: str, check: bool = True, quiet: bool = False
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", "-C", str(repo_dir), *args],
        check=check,
        capture_output=quiet,
        text=True,
    )


def main() -> int:
    token = os.environ.get("XPOSED_REPO_TOKEN", "").strip()
    if not token:
        print("XPOSED_REPO_TOKEN not configured; skipping Xposed Modules Repo publish.")
        return 0

    if not SIGNED_APK_PATH.is_file():
        print("Signed release APK missing; skipping Xposed Modules Repo publish.")
        return 0

    vcode, vname, xtag = parse_gradle_version()
    source_repo = os.environ.get("GITHUB_REPOSITORY", "")

    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        clone_dir = tmp_dir / "xposed-repo"
        clone_url = f"https://x-access-token:{token}@github.com/{TARGET_REPO}.git"
        subprocess.run(["git", "clone", clone_url, str(clone_dir)], check=True)

        shutil.copy2("README.md", clone_dir / "README.md")
        shutil.copy2("SUMMARY", clone_dir / "SUMMARY")
        run_git(clone_dir, "config", "user.name", BOT_NAME)
        run_git(clone_dir, "config", "user.email", BOT_EMAIL)
        run_git(clone_dir, "add", "README.md", "SUMMARY")

        diff = run_git(clone_dir, "diff", "--cached", "--quiet", check=False, quiet=True)
        if diff.returncode != 0:
            run_git(clone_dir, "commit", "-m", f"docs: update README and SUMMARY for {vname}")
            run_git(clone_dir, "push")
        else:
            print("README.md and SUMMARY unchanged in Xposed Modules Repo.")

        gh_env = os.environ.copy()
        gh_env["GH_TOKEN"] = token
        view = subprocess.run(
            ["gh", "release", "view", xtag, "--repo", TARGET_REPO],
            env=gh_env,
            capture_output=True,
            text=True,
        )
        if view.returncode == 0:
            print(f"Release {xtag} already exists on {TARGET_REPO}; skipping.")
            return 0

        changelog = collect_changelog()
        notes = (
            f"Release **{vname}** (versionCode {vcode})\n\n"
            f"### Changes\n{changelog}\n\n"
            f"Full repository & source: https://github.com/{source_repo}"
        )

        upload_apk = tmp_dir / f"TeleVip-Next-{xtag}.apk"
        shutil.copy2(SIGNED_APK_PATH, upload_apk)
        subprocess.run(
            [
                "gh",
                "release",
                "create",
                xtag,
                str(upload_apk),
                "--repo",
                TARGET_REPO,
                "--title",
                vname,
                "--notes",
                notes,
            ],
            env=gh_env,
            check=True,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
