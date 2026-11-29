#!/usr/bin/env bash
set -euo pipefail

export BUILD_PROFILE="${BUILD_PROFILE:-development}"

ROOT_DIR="/utilities"
APP_DIR="${ROOT_DIR}/app"
LOCK_FILE="${ROOT_DIR}/yarn.lock"
NODE_MODULES_DIR="${ROOT_DIR}/node_modules"
HASH_FILE="${NODE_MODULES_DIR}/.yarn-lock-sha256"
GOOGLE_SERVICES_FILE="${APP_DIR}/google-services.json"

CREATED_GOOGLE_SERVICES=0

cleanup() {
  if [[ "${CREATED_GOOGLE_SERVICES}" -eq 1 && -f "${GOOGLE_SERVICES_FILE}" ]]; then
    rm -f "${GOOGLE_SERVICES_FILE}"
  fi

  if [[ -n "${HOST_UID:-}" && -n "${HOST_GID:-}" && -d "${APP_DIR}/android" ]]; then
    chown -R "${HOST_UID}:${HOST_GID}" "${APP_DIR}/android" 2>/dev/null || true
  fi
}

trap cleanup EXIT

ensure_dependencies() {
  cd "${ROOT_DIR}"

  local current_hash=""
  current_hash="$(sha256sum "${LOCK_FILE}" | awk '{print $1}')"

  local saved_hash=""
  if [[ -f "${HASH_FILE}" ]]; then
    saved_hash="$(cat "${HASH_FILE}")"
  fi

  if [[ ! -d "${NODE_MODULES_DIR}/.bin" || "${current_hash}" != "${saved_hash}" ]]; then
    echo "[docker] Installing workspace dependencies..."
    yarn install --frozen-lockfile
    printf '%s' "${current_hash}" > "${HASH_FILE}"
  fi
}

ensure_google_services() {
  if [[ -f "${GOOGLE_SERVICES_FILE}" ]]; then
    if grep -q '"utilities-dummy"' "${GOOGLE_SERVICES_FILE}" 2>/dev/null; then
      CREATED_GOOGLE_SERVICES=1
    fi
    return
  fi

  if [[ -n "${GOOGLE_SERVICES_JSON:-}" ]]; then
    echo "[docker] Writing temporary app/google-services.json from GOOGLE_SERVICES_JSON..."
    printf '%s' "${GOOGLE_SERVICES_JSON}" | base64 --decode > "${GOOGLE_SERVICES_FILE}"
    CREATED_GOOGLE_SERVICES=1
    return
  fi

  echo "[docker] Writing temporary dummy app/google-services.json for BUILD_PROFILE=${BUILD_PROFILE}..."
  node -e '
    const fs = require("node:fs");
    const profile = process.env.BUILD_PROFILE || "development";
    const packages = Array.from(
      new Set([
        "com.utilities.depremu",
        "com.utilities.depremu.development",
        profile === "production"
          ? "com.utilities.depremu"
          : `com.utilities.depremu.${profile}`,
      ]),
    );
    const payload = {
      project_info: {
        project_number: "000000000000",
        project_id: "utilities-dummy",
        storage_bucket: "utilities-dummy.appspot.com",
      },
      client: packages.map((packageName) => ({
        client_info: {
          mobilesdk_app_id: "1:000000000000:android:0000000000000000000000",
          android_client_info: { package_name: packageName },
        },
        oauth_client: [],
        api_key: [{ current_key: "dummy-api-key-for-compile-and-unit-tests" }],
        services: {
          appinvite_service: { other_platform_oauth_client: [] },
        },
      })),
      configuration_version: "1",
    };
    fs.writeFileSync(process.argv[1], JSON.stringify(payload, null, 2));
  ' "${GOOGLE_SERVICES_FILE}"
  CREATED_GOOGLE_SERVICES=1
}

MODE="${1:-compile-check}"

ensure_dependencies
ensure_google_services

case "${MODE}" in
  compile-check)
    yarn run app-compile-check
    ;;
  test-android)
    yarn run app-test-android
    ;;
  check-android)
    yarn run app-check-android
    ;;
  *)
    echo "Unknown mode: ${MODE}. Expected one of: compile-check, test-android, check-android" >&2
    exit 1
    ;;
esac
