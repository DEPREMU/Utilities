#!/bin/sh
set -e

if [ -z "${JWT_SECRET:-}" ]; then
  echo "ERROR: JWT_SECRET environment variable is required." >&2
  exit 1
fi

if [ -z "${SECRET_KEY_TO_ENCRYPTION:-}" ]; then
  echo "ERROR: SECRET_KEY_TO_ENCRYPTION environment variable is required." >&2
  exit 1
fi

if [ -z "${UPLOAD_TOKEN:-}" ]; then
  echo "ERROR: UPLOAD_TOKEN environment variable is required." >&2
  exit 1
fi

echo "Running production database migrations..."
yarn run db-migrate:prod

echo "Starting server..."
exec node ./index.mjs
