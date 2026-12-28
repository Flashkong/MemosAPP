#!/usr/bin/env python3
"""Generate bilingual (English first, Chinese second) GitHub release notes."""

import html
import json
import os
import re
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

REPO_URL = f"https://github.com/{os.environ.get('GITHUB_REPOSITORY', 'Flashkong/MemosAPP')}"

CATEGORIES = [
    ("feat", "Features", "新功能"),
    ("fix", "Fixes", "问题修复"),
    ("improve", "Improvements", "体验优化"),
    ("docs", "Documentation", "文档更新"),
    ("maintenance", "Maintenance", "维护与构建"),
    ("other", "Other Changes", "其他更新"),
]

COMMIT_TYPES = {
    "feat": "feat",
    "fix": "fix",
    "perf": "improve",
    "refactor": "improve",
    "style": "improve",
    "docs": "docs",
    "chore": "maintenance",
    "ci": "maintenance",
    "build": "maintenance",
    "test": "maintenance",
    "revert": "maintenance",
}

_translation_cache = {}


def run_git(*args):
    return subprocess.check_output(
        ["git", *args], text=True, encoding="utf-8", errors="replace"
    )


def previous_tag(tag):
    try:
        return run_git(
            "describe", "--tags", "--abbrev=0", "--match", "v*", f"{tag}^"
        ).strip()
    except subprocess.CalledProcessError:
        return ""


def collect_commits(prev, tag):
    revision = f"{prev}..{tag}" if prev else tag
    output = run_git("log", "--no-merges", "--pretty=format:%s", revision)
    return [line.strip() for line in output.splitlines() if line.strip()]


def categorize(subjects):
    grouped = {key: [] for key, _, _ in CATEGORIES}
    for subject in subjects:
        match = re.match(r"^([A-Za-z]+)(?:\([^)]*\))?!?:\s*(.+)$", subject)
        if not match:
            grouped["other"].append(subject)
            continue
        commit_type = match.group(1).lower()
        description = match.group(2).strip()
        category = COMMIT_TYPES.get(commit_type, "other")
        if category == "maintenance" and re.search(
            r"版本号|version|release", description, re.IGNORECASE
        ):
            continue
        grouped[category].append(description)
    return grouped


def has_cjk(text):
    return any("\u4e00" <= char <= "\u9fff" for char in text)


def translate_to_chinese(text):
    if has_cjk(text):
        return text
    if text in _translation_cache:
        return _translation_cache[text]

    translated = text
    try:
        query = urllib.parse.urlencode({"q": text, "langpair": "en|zh-CN"})
        request = urllib.request.Request(
            f"https://api.mymemory.translated.net/get?{query}",
            headers={"User-Agent": "MemosAndroidReleaseNotes/1.0"},
        )
        with urllib.request.urlopen(request, timeout=10) as response:
            payload = json.load(response)
        candidate = (
            payload.get("responseData", {}).get("translatedText", "")
            if payload.get("responseStatus") == 200
            else ""
        )
        if isinstance(candidate, str):
            candidate = html.unescape(candidate)
            candidate = " ".join(candidate.split())
            if (
                candidate
                and "MYMEMORY WARNING" not in candidate.upper()
                and "PLEASE SELECT TWO DISTINCT LANGUAGES" not in candidate.upper()
            ):
                translated = candidate
    except Exception as exc:  # Keep release publishing running if translation is unavailable.
        print(f"warning: translation failed for {text!r}: {exc}", file=sys.stderr)
    else:
        time.sleep(0.15)

    _translation_cache[text] = translated
    return translated


def render_auto_notes(tag, prev, grouped):
    lines = [
        f"# Memos Android {tag}",
        "",
        "A lightweight third-party Android client for self-hosted [Memos](https://github.com/usememos/memos).",
        "",
    ]
    if prev:
        lines += [f"> Previous release: `{prev}` → `{tag}`", ""]

    lines += ["## What's Changed", ""]
    has_items = any(grouped.values())
    if has_items:
        for key, english_title, _ in CATEGORIES:
            items = grouped.get(key, [])
            if not items:
                continue
            lines += [f"### {english_title}", ""]
            lines += [f"- {item}" for item in items]
            lines.append("")
    else:
        lines += ["- Regular maintenance and build updates.", ""]

    lines += [
        "## Download & Installation",
        "",
        "- Requires Android 8.0 (API 26) or later.",
        f"- Download asset: `Memos-{tag}.apk`, a universal APK supporting both `arm64-v8a` and `armeabi-v7a`.",
        "- Checksums: `SHA256SUMS.txt`.",
        "- Upgrades must use an APK from the same source and signing key; uninstall the old local debug build once before switching to a release build.",
        "",
    ]
    if prev:
        lines += ["## Full Changelog", "", f"{REPO_URL}/compare/{prev}...{tag}", ""]

    lines += [
        "---",
        "",
        f"# Memos Android {tag}（简体中文）",
        "",
        "面向自托管 [Memos](https://github.com/usememos/memos) 的第三方 Android 客户端。",
        "",
    ]
    if prev:
        lines += [f"> 对比上一版本：`{prev}` → `{tag}`", ""]

    lines += ["## 本次更新", ""]
    if has_items:
        for key, _, chinese_title in CATEGORIES:
            items = grouped.get(key, [])
            if not items:
                continue
            lines += [f"### {chinese_title}", ""]
            lines += [f"- {translate_to_chinese(item)}" for item in items]
            lines.append("")
    else:
        lines += ["- 本次发布包含常规维护与构建更新。", ""]

    lines += [
        "## 下载与安装",
        "",
        "- 系统要求：Android 8.0（API 26）及以上",
        f"- 下载资产：`Memos-{tag}.apk`，通用 APK 同时支持 `arm64-v8a` 与 `armeabi-v7a`",
        "- 校验文件：`SHA256SUMS.txt`",
        "- 覆盖安装请使用同一来源、同一签名的 APK；首次从旧自测包切换时需先卸载旧版",
        "",
    ]
    if prev:
        lines += ["## 完整变更", "", f"{REPO_URL}/compare/{prev}...{tag}", ""]

    return "\n".join(lines).rstrip() + "\n"


def main():
    if len(sys.argv) < 2:
        raise SystemExit("usage: generate-release-notes.py <tag> [sha256sums-file]")
    tag = sys.argv[1].strip()
    sha_file = Path(sys.argv[2]) if len(sys.argv) > 2 and sys.argv[2] else None

    curated = Path(f".github/release-notes/{tag}.md")
    if curated.is_file() and curated.stat().st_size > 0:
        notes = curated.read_text(encoding="utf-8").rstrip() + "\n\n"
    else:
        prev = previous_tag(tag)
        notes = render_auto_notes(tag, prev, categorize(collect_commits(prev, tag)))

    if sha_file and sha_file.is_file() and sha_file.stat().st_size > 0:
        checksums = sha_file.read_text(encoding="utf-8").strip()
        notes += f"## Checksums / 校验信息\n\n```text\n{checksums}\n```\n"

    sys.stdout.write(notes)


if __name__ == "__main__":
    main()