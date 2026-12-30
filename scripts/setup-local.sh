#!/usr/bin/env bash
set -Eeuo pipefail
source "$(dirname "$0")/_common.sh"

if [[ -n "${ANDROID_HOME:-}" && ! -f "$ROOT_DIR/local.properties" ]]; then
  printf 'sdk.dir=%s\n' "${ANDROID_HOME//\\/\\\\}" > "$ROOT_DIR/local.properties"
  note "Created local.properties."
fi
