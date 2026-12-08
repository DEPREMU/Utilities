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

if [ "$(id -u)" = "0" ]; then
  mkdir -p /server/uploads /server/backups /server/.temp/whatsapp-shared-session /home/node
  chown -R node:node /server/uploads /server/backups /server/.temp /home/node
  export HOME=/home/node

  echo "Running production database migrations..."
  gosu node yarn run db-migrate:prod

  echo "Starting server..."
  exec gosu node node ./index.mjs
fi

echo "Running production database migrations..."
yarn run db-migrate:prod

echo "Starting server..."
exec node ./index.mjs
