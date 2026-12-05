#!/usr/bin/env bash
# CI helper: post the errors and the tail of a failing log as a commit comment, so the failure can
# be read through the GitHub REST API (tools without access to the Actions log storage).
# Usage: scripts/ci-report.sh "<job title>" <log file>
set -uo pipefail
title="$1"
log="$2"
out="$(mktemp)"
{
  echo "### CI failure: ${title}"
  echo "Run: ${GITHUB_SERVER_URL}/${GITHUB_REPOSITORY}/actions/runs/${GITHUB_RUN_ID}"
  echo
  echo '```'
  if [ -f "$log" ]; then
    grep -n -E -A14 '^error(\[E[0-9]+\])?:|^e: |FAILURE:|What went wrong|FAILED|AndroidRuntime: FATAL|Caused by:' "$log" | head -n 260
    echo '----- tail -----'
    tail -n 80 "$log"
  else
    echo "(no log file: $log)"
  fi
  echo '```'
} > "$out"
body="$(head -c 60000 "$out")"
gh api "repos/${GITHUB_REPOSITORY}/commits/${GITHUB_SHA}/comments" -f body="$body" >/dev/null || echo "could not post the report"
