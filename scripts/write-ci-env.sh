#!/usr/bin/env bash
# Writes the gitignored .env that android/app/build.gradle.kts requires at configuration time.
# CI passes the values from repository variables (Settings → Secrets and variables → Actions → Variables).
set -euo pipefail

: >.env
for key in RUTRACKER_DEFAULT_MIRRORS RUTRACKER_BASE_URL RUTRACKER_COVER_CDN; do
  value="${!key:-}"
  if [ -z "$value" ]; then
    echo "::error::Repository variable $key is not set (Settings → Secrets and variables → Actions → Variables)"
    exit 1
  fi
  printf '%s=%s\n' "$key" "$value" >>.env
done
# One mirror builds, but the app then has nothing to switch to, and the tests that need two fail far from the cause.
mirrors=$(tr ',' '\n' <<<"$RUTRACKER_DEFAULT_MIRRORS" | grep -c '[^[:space:]]' || true)
if [ "$mirrors" -lt 2 ]; then
  echo "::error::RUTRACKER_DEFAULT_MIRRORS must list at least 2 mirrors, comma separated (got $mirrors)"
  exit 1
fi
echo "✅ .env written ($mirrors mirrors)"
