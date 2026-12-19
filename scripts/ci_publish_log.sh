#!/usr/bin/env bash
# 把构建失败日志推到 ci-logs-<job> 分支（公开仓库的 Actions 日志 API 需要 admin 权限，
# 匿名读不到；推到分支后用 raw.githubusercontent.com 就能直接看）。
# 每个 job 一个分支 → 同一 run 的多个 job 不会互相 409 冲突；
# 内容 gzip+base64 压缩 → 几百 KB 的 Gradle 日志压完只有几十 KB，避免超出 Contents API 体积上限。
# 用法: scripts/ci_publish_log.sh [日志文件]
set -uo pipefail

LOG="${1:-${RUNNER_TEMP:-/tmp}/ci.log}"
if [ ! -f "$LOG" ]; then
  echo "ci_publish_log: no log file at $LOG"
  exit 0
fi

# 保留尾部 600KB（失败信息通常在末尾）
if [ "$(wc -c < "$LOG")" -gt 600000 ]; then
  tail -c 600000 "$LOG" > "$LOG.tail"
else
  cp "$LOG" "$LOG.tail"
fi
B64=$(gzip -9c "$LOG.tail" | base64 | tr -d '\n')
echo "ci_publish_log: raw=$(wc -c < "$LOG.tail") bytes, compressed b64=${#B64} chars"

API="${GITHUB_API_URL:-https://api.github.com}/repos/${GITHUB_REPOSITORY}"
H="Authorization: Bearer ${GH_TOKEN}"
BRANCH="ci-logs-${GITHUB_JOB}"
PATH_IN_REPO="logs/${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT:-1}.log.gz.b64"

# 确保分支存在（每个 job 独立分支，避免并发写同一分支）
if ! curl -sf -H "$H" "$API/git/ref/heads/$BRANCH" >/dev/null; then
  curl -sf -X POST -H "$H" "$API/git/refs" \
    -d "{\"ref\":\"refs/heads/$BRANCH\",\"sha\":\"${GITHUB_SHA}\"}" >/dev/null || true
  sleep 2
fi

ok=0
for attempt in 1 2 3 4 5 6; do
  SHA=$(curl -sf -H "$H" "$API/contents/${PATH_IN_REPO}?ref=${BRANCH}" \
    | python3 -c 'import json,sys; print(json.load(sys.stdin).get("sha",""))' 2>/dev/null || true)
  if [ -n "$SHA" ]; then
    BODY="{\"message\":\"ci log ${GITHUB_RUN_ID} ${GITHUB_JOB}\",\"branch\":\"${BRANCH}\",\"content\":\"${B64}\",\"sha\":\"${SHA}\"}"
  else
    BODY="{\"message\":\"ci log ${GITHUB_RUN_ID} ${GITHUB_JOB}\",\"branch\":\"${BRANCH}\",\"content\":\"${B64}\"}"
  fi
  code=$(curl -s -o "$LOG.upload" -w '%{http_code}' -X PUT \
    -H "$H" -H "Content-Type: application/json" \
    "$API/contents/${PATH_IN_REPO}" -d "$BODY")
  echo "ci_publish_log: attempt $attempt -> HTTP $code"
  if [ "$code" = "201" ] || [ "$code" = "200" ]; then ok=1; break; fi
  echo "ci_publish_log: body: $(head -c 300 "$LOG.upload" || true)"
  sleep $((attempt * 3 + RANDOM % 5))
done

if [ "$ok" = "1" ]; then
  echo "ci_publish_log: pushed to ${BRANCH}:${PATH_IN_REPO}"
else
  echo "ci_publish_log: upload failed after retries"
fi
exit 0
