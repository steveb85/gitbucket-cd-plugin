#!/usr/bin/env bash
# Small helper for the GitBucket CD plugin reporting API (/api/cd/v1).
#
# Connection:
#   CD_URL           GitBucket base URL (default: http://localhost:8080)
#   CD_SERVICE_TOKEN repository-scoped CD service token (sent as "X-CD-Token")
#     or CD_TOKEN GitBucket access token (sent as "Authorization: token ...")
#     or CD_USER / CD_PASS for basic authentication (default: root / root)
# Target:
#   CD_REPO  owner/repository (required)
#   CD_TARGET target key (required)
#
# Commands:
#   artifact      register an artifact (ARTIFACT_ID, SOURCE_SHA, optional RELEASE_LABEL, BUILD_ID, BUILD_URL, AVAILABLE)
#   verification  record verification evidence (ARTIFACT_ID, VERIFICATION_ID, STATUS, SOURCE_SHA, optional SUITE, SUMMARY, BUILD_ID, BUILD_URL, COMPLETED_AT)
#   state         report observed environment state (ENVIRONMENT, STATUS, optional ARTIFACT_ID, OBSERVED_SHA, HEALTH_STATUS, PREVIOUS_ARTIFACT_ID, CHECKED_SHA, OBSERVED_AT, NOTE)
#   operation     record/update an operation (OPERATION_ID, ENVIRONMENT, KIND, STATUS, optional REQUESTED_ARTIFACT_ID, PRIOR_ARTIFACT_ID, REASON, LOG_URL, REQUESTED_AT, STARTED_AT, FINISHED_AT)
#   show          fetch the target detail JSON
#
# Example:
#   CD_REPO=root/smoke CD_TARGET=core-be ARTIFACT_ID=sha256:abc SOURCE_SHA=$(git rev-parse HEAD) ./scripts/cd-report.sh artifact

set -euo pipefail

CD_URL="${CD_URL:-http://localhost:8080}"
CD_REPO="${CD_REPO:?CD_REPO must be set to owner/repository}"
CD_TARGET="${CD_TARGET:?CD_TARGET must be set}"

command -v curl >/dev/null || { echo "curl is required" >&2; exit 1; }
command -v jq >/dev/null || { echo "jq is required" >&2; exit 1; }

api() {
  local method="$1" path="$2" body="${3:-}"
  local auth=()
  if [ -n "${CD_SERVICE_TOKEN:-}" ]; then
    auth=(-H "X-CD-Token: ${CD_SERVICE_TOKEN}")
  elif [ -n "${CD_TOKEN:-}" ]; then
    auth=(-H "Authorization: token ${CD_TOKEN}")
  else
    auth=(-u "${CD_USER:-root}:${CD_PASS:-root}")
  fi
  local tmp
  tmp="$(mktemp)"
  local status
  if [ -n "$body" ]; then
    status="$(curl -sS -o "$tmp" -w '%{http_code}' -X "$method" \
      -H 'Content-Type: application/json' "${auth[@]}" --data "$body" \
      "${CD_URL%/}/api/cd/v1/repos/${CD_REPO}${path}")"
  else
    status="$(curl -sS -o "$tmp" -w '%{http_code}' -X "$method" \
      "${auth[@]}" "${CD_URL%/}/api/cd/v1/repos/${CD_REPO}${path}")"
  fi
  cat "$tmp"
  echo
  rm -f "$tmp"
  if [ "$status" -lt 200 ] || [ "$status" -ge 300 ]; then
    echo "HTTP $status" >&2
    exit 1
  fi
}

encode() {
  jq -rn --arg v "$1" '$v|@uri'
}

target_path="/targets/$(encode "$CD_TARGET")"

case "${1:-}" in
  artifact)
    : "${ARTIFACT_ID:?ARTIFACT_ID required}"
    : "${SOURCE_SHA:?SOURCE_SHA required}"
    body="$(jq -n \
      --arg artifactId "$ARTIFACT_ID" \
      --arg sourceSha "$SOURCE_SHA" \
      --arg releaseLabel "${RELEASE_LABEL:-}" \
      --arg buildId "${BUILD_ID:-}" \
      --arg buildUrl "${BUILD_URL:-}" \
      --arg available "${AVAILABLE:-}" '
      {artifactId:$artifactId, sourceSha:$sourceSha}
      + (if $releaseLabel == "" then {} else {releaseLabel:$releaseLabel} end)
      + (if $buildId == "" then {} else {buildId:$buildId} end)
      + (if $buildUrl == "" then {} else {buildUrl:$buildUrl} end)
      + (if $available == "" then {} else {available:($available|test("^(true|1|yes)$";"i"))} end)
    ')"
    api POST "${target_path}/artifacts" "$body"
    ;;
  verification)
    : "${ARTIFACT_ID:?ARTIFACT_ID required}"
    : "${VERIFICATION_ID:?VERIFICATION_ID required}"
    : "${STATUS:?STATUS required}"
    : "${SOURCE_SHA:?SOURCE_SHA required}"
    body="$(jq -n \
      --arg artifactId "$ARTIFACT_ID" \
      --arg verificationId "$VERIFICATION_ID" \
      --arg status "$STATUS" \
      --arg sourceSha "$SOURCE_SHA" \
      --arg suite "${SUITE:-}" \
      --arg summary "${SUMMARY:-}" \
      --arg buildId "${BUILD_ID:-}" \
      --arg buildUrl "${BUILD_URL:-}" \
      --arg completedAt "${COMPLETED_AT:-}" '
      {artifactId:$artifactId, verificationId:$verificationId, status:$status, sourceSha:$sourceSha}
      + (if $suite == "" then {} else {suite:$suite} end)
      + (if $summary == "" then {} else {summary:$summary} end)
      + (if $buildId == "" then {} else {buildId:$buildId} end)
      + (if $buildUrl == "" then {} else {buildUrl:$buildUrl} end)
      + (if $completedAt == "" then {} else {completedAt:$completedAt} end)
    ')"
    api POST "${target_path}/verifications" "$body"
    ;;
  state)
    : "${ENVIRONMENT:?ENVIRONMENT required}"
    : "${STATUS:?STATUS required}"
    body="$(jq -n \
      --arg status "$STATUS" \
      --arg artifactId "${ARTIFACT_ID:-}" \
      --arg observedSha "${OBSERVED_SHA:-}" \
      --arg healthStatus "${HEALTH_STATUS:-}" \
      --arg previousArtifactId "${PREVIOUS_ARTIFACT_ID:-}" \
      --arg checkedSha "${CHECKED_SHA:-}" \
      --arg observedAt "${OBSERVED_AT:-}" \
      --arg note "${NOTE:-}" '
      {status:$status}
      + (if $artifactId == "" then {} else {artifactId:$artifactId} end)
      + (if $observedSha == "" then {} else {observedSha:$observedSha} end)
      + (if $healthStatus == "" then {} else {healthStatus:$healthStatus} end)
      + (if $previousArtifactId == "" then {} else {previousArtifactId:$previousArtifactId} end)
      + (if $checkedSha == "" then {} else {checkedSha:$checkedSha} end)
      + (if $observedAt == "" then {} else {observedAt:$observedAt} end)
      + (if $note == "" then {} else {note:$note} end)
    ')"
    api PUT "${target_path}/environments/$(encode "$ENVIRONMENT")/state" "$body"
    ;;
  operation)
    : "${OPERATION_ID:?OPERATION_ID required}"
    : "${ENVIRONMENT:?ENVIRONMENT required}"
    : "${KIND:?KIND required}"
    : "${STATUS:?STATUS required}"
    body="$(jq -n \
      --arg operationId "$OPERATION_ID" \
      --arg environment "$ENVIRONMENT" \
      --arg kind "$KIND" \
      --arg status "$STATUS" \
      --arg requestedArtifactId "${REQUESTED_ARTIFACT_ID:-}" \
      --arg priorArtifactId "${PRIOR_ARTIFACT_ID:-}" \
      --arg reason "${REASON:-}" \
      --arg logUrl "${LOG_URL:-}" \
      --arg requestedAt "${REQUESTED_AT:-}" \
      --arg startedAt "${STARTED_AT:-}" \
      --arg finishedAt "${FINISHED_AT:-}" '
      {operationId:$operationId, environment:$environment, kind:$kind, status:$status}
      + (if $requestedArtifactId == "" then {} else {requestedArtifactId:$requestedArtifactId} end)
      + (if $priorArtifactId == "" then {} else {priorArtifactId:$priorArtifactId} end)
      + (if $reason == "" then {} else {reason:$reason} end)
      + (if $logUrl == "" then {} else {logUrl:$logUrl} end)
      + (if $requestedAt == "" then {} else {requestedAt:$requestedAt} end)
      + (if $startedAt == "" then {} else {startedAt:$startedAt} end)
      + (if $finishedAt == "" then {} else {finishedAt:$finishedAt} end)
    ')"
    api POST "${target_path}/operations" "$body"
    ;;
  show)
    api GET "$target_path"
    ;;
  *)
    echo "Usage: $0 {artifact|verification|state|operation|show}" >&2
    exit 2
    ;;
esac
