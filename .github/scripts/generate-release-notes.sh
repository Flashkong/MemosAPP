#!/usr/bin/env bash
set -euo pipefail

TAG="${1:?usage: generate-release-notes.sh <tag> [sha256sums-file]}"
SHA_FILE="${2:-}"
REPO_URL="https://github.com/${GITHUB_REPOSITORY:-Flashkong/MemosAPP}"
CURATED_FILE=".github/release-notes/${TAG}.md"

if [[ -s "$CURATED_FILE" ]]; then
  cat "$CURATED_FILE"
  printf '\n\n'
else
  PREVIOUS_TAG="$(git describe --tags --abbrev=0 --match 'v*' "${TAG}^" 2>/dev/null || true)"

  FEATURES=()
  FIXES=()
  IMPROVEMENTS=()
  DOCS=()
  MAINTENANCE=()
  OTHER=()

  if [[ -n "$PREVIOUS_TAG" ]]; then
    COMMITS="$(git log --no-merges --pretty=format:'%s' "${PREVIOUS_TAG}..${TAG}")"
  else
    COMMITS="$(git log --no-merges --pretty=format:'%s' "${TAG}")"
  fi

  while IFS= read -r subject; do
    [[ -z "$subject" ]] && continue
    if [[ "$subject" =~ ^([A-Za-z]+)(\([^\)]*\))?!?:[[:space:]]*(.+)$ ]]; then
      type="$(printf '%s' "${BASH_REMATCH[1]}" | tr '[:upper:]' '[:lower:]')"
      desc="${BASH_REMATCH[3]}"
      case "$type" in
        feat)
          FEATURES+=("$desc")
          ;;
        fix)
          FIXES+=("$desc")
          ;;
        perf|refactor|style)
          IMPROVEMENTS+=("$desc")
          ;;
        docs)
          DOCS+=("$desc")
          ;;
        chore|ci|build|test|revert)
          # Keep maintenance notes short; skip pure version-number bookkeeping commits.
          if [[ "$desc" =~ (版本号|version|release) ]]; then
            continue
          fi
          MAINTENANCE+=("$desc")
          ;;
        *)
          OTHER+=("$desc")
          ;;
      esac
    else
      OTHER+=("$subject")
    fi
  done <<< "$COMMITS"

  printf '# Memos Android %s\n\n' "$TAG"
  printf '面向自托管 Memos 的第三方 Android 客户端。\n\n'

  if [[ -n "$PREVIOUS_TAG" ]]; then
    printf '> 对比上一版本：`%s` → `%s`\n\n' "$PREVIOUS_TAG" "$TAG"
  fi

  printf '## 本次更新\n\n'

  print_section() {
    local title="$1"
    shift
    if [[ "$#" -eq 0 ]]; then
      return
    fi
    printf '### %s\n\n' "$title"
    local item
    for item in "$@"; do
      printf -- '- %s\n' "$item"
    done
    printf '\n'
  }

  if [[ "${#FEATURES[@]}" -gt 0 || "${#FIXES[@]}" -gt 0 || "${#IMPROVEMENTS[@]}" -gt 0 || "${#DOCS[@]}" -gt 0 || "${#MAINTENANCE[@]}" -gt 0 || "${#OTHER[@]}" -gt 0 ]]; then
    if [[ "${#FEATURES[@]}" -gt 0 ]]; then print_section '新功能' "${FEATURES[@]}"; fi
    if [[ "${#FIXES[@]}" -gt 0 ]]; then print_section '问题修复' "${FIXES[@]}"; fi
    if [[ "${#IMPROVEMENTS[@]}" -gt 0 ]]; then print_section '体验优化' "${IMPROVEMENTS[@]}"; fi
    if [[ "${#DOCS[@]}" -gt 0 ]]; then print_section '文档更新' "${DOCS[@]}"; fi
    if [[ "${#MAINTENANCE[@]}" -gt 0 ]]; then print_section '维护与构建' "${MAINTENANCE[@]}"; fi
    if [[ "${#OTHER[@]}" -gt 0 ]]; then print_section '其他更新' "${OTHER[@]}"; fi
  else
    printf -- '- 本次发布包含常规维护与构建更新。\n\n'
  fi

  printf '## 下载与安装\n\n'
  printf -- '- 系统要求：Android 8.0（API 26）及以上\n'
  printf -- '- 下载资产：`Memos-%s.apk`，通用 APK 同时支持 `arm64-v8a` 与 `armeabi-v7a`\n' "$TAG"
  printf -- '- 校验文件：`SHA256SUMS.txt`\n'
  printf -- '- 覆盖安装请使用同一来源、同一签名的 APK；首次从旧自测包切换时需先卸载旧版\n\n'

  if [[ -n "$PREVIOUS_TAG" ]]; then
    printf '## 完整变更\n\n%s/compare/%s...%s\n\n' "$REPO_URL" "$PREVIOUS_TAG" "$TAG"
  fi
fi

if [[ -n "$SHA_FILE" && -s "$SHA_FILE" ]]; then
  printf '## 校验信息\n\n```text\n'
  cat "$SHA_FILE"
  printf '```\n'
fi