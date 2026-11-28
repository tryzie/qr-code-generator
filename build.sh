#!/usr/bin/env bash
# Builds the React portal and the Java backend into backend/target/eventdrop.jar,
# with the portal copied next to it in backend/portal.
set -euo pipefail
cd "$(dirname "$0")"

echo "==> Building portal (React)"
(cd frontend && npm ci --no-audit --no-fund && npm run build)
rm -rf backend/portal && cp -r frontend/dist backend/portal

echo "==> Building backend (Java)"
(cd backend && mvn -B -q package "$@")

echo
echo "Done. To run:"
echo "  cd backend && java -jar target/eventdrop.jar conf.xml"
