#!/usr/bin/env bash

set -euo pipefail

usage() {
  echo "Usage:" >&2
  echo "  $0 [--local] [--base-url <url>] [--environment <env>] status <booking-id> [booking-id ...]" >&2
  echo "  $0 [--local] [--base-url <url>] [--environment <env>] licence <booking-id>" >&2
  echo "Options:" >&2
  echo "  --local              Use local API base URL (default: http://localhost:8089)" >&2
  echo "  --base-url <url>     Override API base URL" >&2
  echo "  --environment <env>  Environment for auth/namespace lookup (default: dev)" >&2
  echo "Env overrides:" >&2
  echo "  HDC_API_TOKEN        If set, skip kubectl/token lookup and use this bearer token" >&2
  exit 2
}

if [[ "$#" -lt 2 ]]; then
  usage
fi

USE_LOCAL=false
BASE_URL_OVERRIDE=""
ENVIRONMENT="dev"

while [[ "$#" -gt 0 ]]; do
  case "$1" in
    --local)
      USE_LOCAL=true
      shift
      ;;
    --base-url)
      [[ "$#" -ge 2 ]] || usage
      BASE_URL_OVERRIDE="$2"
      shift 2
      ;;
    --environment)
      [[ "$#" -ge 2 ]] || usage
      ENVIRONMENT="$2"
      shift 2
      ;;
    status|licence)
      break
      ;;
    *)
      usage
      ;;
  esac
done

[[ "$#" -ge 2 ]] || usage

COMMAND="$1"
shift

if [[ -n "$BASE_URL_OVERRIDE" ]]; then
  BASE_URL="$BASE_URL_OVERRIDE"
elif [[ "$USE_LOCAL" == "true" ]]; then
  BASE_URL="${LOCAL_BASE_URL:-http://localhost:8089}"
else
  BASE_URL="https://hdc-api-$ENVIRONMENT.hmpps.service.justice.gov.uk"
fi

AUTH_URL="https://sign-in-$ENVIRONMENT.hmpps.service.justice.gov.uk/auth"
TOKEN_URL="$AUTH_URL/oauth/token"
NAMESPACE="licences-$ENVIRONMENT"

validate_booking_id() {
  local booking_id="$1"
  if [[ ! "$booking_id" =~ ^[0-9]+$ ]]; then
    echo "Booking IDs must be positive integers: $booking_id" >&2
    exit 2
  fi
}

get_token() {
  echo "Fetching API credentials from the $NAMESPACE namespace..." >&2
  local secrets
  secrets=$(kubectl -n "$NAMESPACE" get secret licences -o json)

  echo "Extracting admin API client credentials..." >&2
  local client_id
  client_id=$(jq -er '.data.ADMIN_API_CLIENT_ID | @base64d | select(length > 0)' <<< "$secrets")
  local client_secret
  client_secret=$(jq -er '.data.ADMIN_API_CLIENT_SECRET | @base64d | select(length > 0)' <<< "$secrets")

  echo "Requesting access token from $TOKEN_URL..." >&2
  curl --fail-with-body --silent --show-error --request POST \
    --user "$client_id:$client_secret" \
    --data 'grant_type=client_credentials' \
    "$TOKEN_URL" | jq -er '.access_token | select(type == "string" and length > 0)'
}

if [[ -n "${HDC_API_TOKEN:-}" ]]; then
  TOKEN="$HDC_API_TOKEN"
else
  TOKEN=$(get_token)
fi

call_api() {
  local method="$1"
  local url="$2"
  local body="${3:-}"
  local response_file
  response_file="$(mktemp)"

  local http_status
  if [[ -n "$body" ]]; then
    http_status=$(curl --silent --show-error --globoff \
      --output "$response_file" --write-out '%{http_code}' \
      "$url" \
      --request "$method" \
      --header "Authorization: Bearer $TOKEN" \
      --header "Accept: application/json" \
      --header "Content-Type: application/json" \
      --data "$body")
  else
    http_status=$(curl --silent --show-error --globoff \
      --output "$response_file" --write-out '%{http_code}' \
      "$url" \
      --request "$method" \
      --header "Authorization: Bearer $TOKEN" \
      --header "Accept: application/json")
  fi

  if [[ "$http_status" -ge 400 ]]; then
    echo "Request failed with HTTP $http_status" >&2
    if jq -e . < "$response_file" >/dev/null 2>&1; then
      jq . < "$response_file" >&2
    else
      cat "$response_file" >&2
    fi
    rm -f "$response_file"
    exit 1
  fi

  jq . < "$response_file"
  rm -f "$response_file"
}

case "$COMMAND" in
  status)
    if [[ "$#" -lt 1 ]]; then
      usage
    fi

    for booking_id in "$@"; do
      validate_booking_id "$booking_id"
    done

    booking_ids_json=$(printf '%s\n' "$@" | jq -Rsc 'split("\n") | map(select(length > 0) | tonumber)')
    echo "Requesting HDC v2 statuses for booking IDs: $*"
    call_api POST "$BASE_URL/licence/v2/hdc/status" "$booking_ids_json"
    ;;
  licence)
    if [[ "$#" -ne 1 ]]; then
      usage
    fi

    validate_booking_id "$1"

    echo "Requesting HDC v2 licence for booking ID: $1"
    call_api GET "$BASE_URL/licence/v2/hdc/$1"
    ;;
  *)
    usage
    ;;
esac
