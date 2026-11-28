#!/usr/bin/env bash
set -euo pipefail
postgres_id=$1
schema_asset=$2
scratch=$(mktemp -d)
cleanup() {
  docker network disconnect stlab-baseline-ci "$postgres_id" >/dev/null 2>&1 || true
  docker network rm stlab-baseline-ci >/dev/null 2>&1 || true
  rm -f "$scratch/migration-password"
  rmdir "$scratch"
}
trap cleanup EXIT
umask 077
printf '%s' 'ci-migrator-only' > "$scratch/migration-password"
admin() { docker exec -i "$postgres_id" psql -X -qAt -v ON_ERROR_STOP=1 -U postgres "$@"; }
admin -d postgres <<'SQL'
CREATE ROLE stlab_owner NOLOGIN;
CREATE ROLE stlab_migrator LOGIN PASSWORD 'ci-migrator-only';
CREATE ROLE stlab_app LOGIN PASSWORD 'ci-app-only';
GRANT stlab_owner TO stlab_migrator WITH INHERIT FALSE, SET TRUE;
CREATE DATABASE stlab OWNER stlab_owner;
SQL
admin -d stlab <<'SQL'
CREATE SCHEMA lab_flyway AUTHORIZATION stlab_owner;
SQL
{ printf "%s\n" "SET ROLE stlab_owner;"; cat "$schema_asset"; } | admin -d stlab
admin -d stlab <<'SQL'
SQL
PYTHONPATH=deploy python3 -B - "$postgres_id" <<'PY'
import sys
import ops

ops.DATABASE = sys.argv[1]
assert ops.pg("SELECT current_database() || '|' || current_user;") == 'stlab|postgres'
schema = ops.database_admin('pg_dump', '--schema-only', '--schema=lab', '--no-owner')
assert 'CREATE SCHEMA lab;' in schema
PY
docker network create stlab-baseline-ci >/dev/null
docker network connect --alias postgresql stlab-baseline-ci "$postgres_id"
migrate() {
  docker run --rm --network stlab-baseline-ci \
    --mount "type=bind,source=$scratch/migration-password,target=/run/secrets/stlab_migrator.password,readonly" \
    tech-lab-migration:ci "$@"
}
migrate baseline
[[ "$(admin -d stlab -c "SELECT version FROM lab_flyway.flyway_schema_history WHERE type = 'BASELINE' AND success")" == 25 ]]
[[ "$(admin -d stlab -c "SELECT has_table_privilege('stlab_app','lab_flyway.flyway_schema_history','SELECT,INSERT,UPDATE,DELETE')")" == f ]]
# Run real post-V25 migrations with ownership and the same role switch as production.
admin -d stlab <<'SQL'
GRANT USAGE ON SCHEMA lab TO stlab_app;
ALTER DEFAULT PRIVILEGES FOR ROLE stlab_owner IN SCHEMA lab GRANT SELECT,INSERT,UPDATE,DELETE ON TABLES TO stlab_app;
ALTER DEFAULT PRIVILEGES FOR ROLE stlab_owner IN SCHEMA lab GRANT USAGE,SELECT ON SEQUENCES TO stlab_app;
GRANT SELECT,INSERT,UPDATE,DELETE ON ALL TABLES IN SCHEMA lab TO stlab_app;
SQL
migrate deploy
