#!/usr/bin/env bash
# Calls the scheduled jobs of the API in the order given (D-55, DI-101, DI-201).
# Usage: API_BASE_URL=https://... JOBS_SERVICE_TOKEN=... scripts/run-jobs.sh <job>...
# The first failure stops the run, so the later jobs do not run out of order and the caller sees it fail.
set -euo pipefail

readonly KNOWN_JOBS=(
  close-attendance
  apply-scheduled-withdrawals
  expire-counter-proposals
  expire-pending-requests
  expire-absences
  extend-rolling-window
  close-interrupted-ai-calls
)

if [ "$#" -eq 0 ]; then
  echo "Usage: $0 <job>..." >&2
  exit 2
fi
: "${API_BASE_URL:?API_BASE_URL is not set}"
: "${JOBS_SERVICE_TOKEN:?JOBS_SERVICE_TOKEN is not set}"

is_known_job() {
  local job
  for job in "${KNOWN_JOBS[@]}"; do
    [ "$job" = "$1" ] && return 0
  done
  return 1
}

for job in "$@"; do
  if ! is_known_job "$job"; then
    echo "Unknown job: $job. Known jobs: ${KNOWN_JOBS[*]}" >&2
    exit 2
  fi
done

# Wakes the API (Render) and the database (Supabase) before the first job.
curl --fail -sS --max-time 60 --retry 5 --retry-delay 15 --retry-all-errors -o /dev/null \
  "$API_BASE_URL/api/v1/health"

for job in "$@"; do
  printf '%s: ' "$job"
  # curl retries only timeouts, 429 and 5xx (503 service_busy included); a 401 fails at once.
  curl --fail-with-body -sS -X POST --max-time 60 --retry 2 --retry-delay 5 \
    -H "Authorization: Bearer $JOBS_SERVICE_TOKEN" \
    "$API_BASE_URL/api/v1/jobs/$job"
  echo
done
