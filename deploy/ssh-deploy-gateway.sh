#!/usr/bin/env bash
set -euo pipefail
request=${SSH_ORIGINAL_COMMAND:-}
if [[ ! "$request" =~ ^deploy\ ([1-9][0-9]*)\ ([0-9a-f]{40})$ ]]; then
  echo 'Expected a deployment run ID and commit SHA' >&2
  exit 2
fi
exec sudo -n -- /usr/local/sbin/stlab-apply-release "${BASH_REMATCH[1]}" "${BASH_REMATCH[2]}"
