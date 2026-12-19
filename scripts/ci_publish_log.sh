#!/usr/bin/env bash
# 把构建失败日志推到 ci-logs 分支（公开仓库的 Actions 日志 API 需要 admin 权限，
# 匿名读不到；推到分支后用 raw.githubusercontent.com 就能直接看）。
# 用法: scripts/ci_publish_log.sh [日志文件]
set -uo pipefail

LOG="${1:-${RUNNER_TEMP:-/tmp}/ci.log}"
if [ ! -f "$LOG" ]; then
  echo "ci_publish_log: no log file at $LOG"
  exit 0
fi

tail -c 400000 "$LOG" > "$LOG.tail"
B64=$(base64 < "$LOG.tail" | tr -d '\n')

API="${GITHUB_API_URL:-https://api.github.com}/repos/${GITHUB_REPOSITORY}"
H="Authorization: Bearer ${GH_TOKEN:-${GITHUB_TOKEN:-}}"

# 确保 ci-logs 分支存在
if ! curl -sf -H "$H" "$API/git/ref/heads/ci-logs" >/dev/null; then
  curl -sf -X POST -H "$H" "$API/git/refs" \
    -d "{\"ref\":\"refs/heads/ci-logs\",\"sha\":\"${GITHUB_SHA}\"}" >/dev/null || true
  sleep 3
fi

PATH_IN_REPO="logs/${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT:-1}/${GITHUB_JOB}.log"
BODY="{\"message\":\"ci log ${GITHUB_RUN_ID} ${GITHUB_JOB}\",\"branch\":\"ci-logs\",\"content\":\"${B64}\"}"

for attempt in 1 2 3 4; do
  code=$(curl -s -o "$LOG.upload" -w '%{http_code}' -X PUT \
    -H "$H" -H "Content-Type: application/json" \
    "$API/contents/${PATH_IN_REPO}" -d "$BODY")
  echo "ci_publish_log: attempt $attempt -> HTTP $code"
  if [ "$code" = "201" ] || [ "$code" = "200" ]; then
    exit 0
  fi
  sleep $((attempt * 3))
done

echo "ci_publish_log: upload failed; last response:"
head -c 500 "$LOG.upload" || true
exit 0
