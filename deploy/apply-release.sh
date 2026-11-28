#!/usr/bin/env bash
set -euo pipefail
if [[ $# != 2 || ! "$1" =~ ^[1-9][0-9]*$ || ! "$2" =~ ^[0-9a-f]{40}$ ]]; then
  echo 'Expected a deployment run ID and commit SHA' >&2
  exit 2
fi
cd /opt/seulgae-lab/apps/seulgae-tech-lab/control
exec /usr/bin/env -i HOME=/root PATH=/usr/bin:/bin \
  /usr/bin/python3 deploy/ops.py deploy "$1" "$2"
