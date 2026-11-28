#!/usr/bin/env python3
"""Record the V25 baseline on the production host after verifying the rebuilt database."""
import difflib
import re
import sys

import ops


def normalized_dump(content):
    return '\n'.join(line for line in content.splitlines()
                     if line and not line.startswith(('--', '\\restrict ', '\\unrestrict ')))


def production_schema_dump():
    return ops.command(['docker', 'exec', ops.DATABASE, 'sh', '-c',
                        'exec pg_dump --schema-only --schema=lab --no-owner --no-privileges '
                        '--no-comments -U "$POSTGRES_USER" -d stlab'], capture=True)


def verify_schema(reference, actual):
    expected = normalized_dump(reference).splitlines()
    observed = normalized_dump(actual).splitlines()
    if not expected or expected != observed:
        difference = list(difflib.unified_diff(expected, observed, n=0))
        raise ops.OpsError(f'Production lab schema differs from the CI V25 reference ({len(difference)} diff lines); stop before baseline')


def verify_roles():
    result = ops.pg("""
SELECT current_database() = 'stlab'
   AND EXISTS (SELECT FROM pg_database d JOIN pg_roles r ON r.oid = d.datdba
               WHERE d.datname = 'stlab' AND r.rolname = 'stlab_owner')
   AND (SELECT count(*) FROM pg_roles WHERE rolname = 'stlab_owner' AND NOT rolcanlogin
          AND NOT rolsuper AND NOT rolcreatedb AND NOT rolcreaterole) = 1
   AND (SELECT count(*) FROM pg_roles WHERE rolname IN ('stlab_app', 'stlab_migrator')
          AND rolcanlogin AND NOT rolsuper AND NOT rolcreatedb AND NOT rolcreaterole) = 2
   AND pg_has_role('stlab_migrator', 'stlab_owner', 'SET')
   AND NOT pg_has_role('stlab_app', 'stlab_owner', 'MEMBER')
   AND NOT has_database_privilege('stlab_app', 'stlab', 'CREATE')
   AND NOT has_schema_privilege('stlab_app', 'lab', 'CREATE')
   AND NOT has_database_privilege('stlab_app', 'odyssey', 'CONNECT')
   AND NOT has_database_privilege('stlab_migrator', 'odyssey', 'CONNECT')
   AND EXISTS (SELECT FROM pg_namespace n JOIN pg_roles r ON r.oid = n.nspowner
               WHERE n.nspname = 'lab' AND r.rolname = 'stlab_owner')
   AND NOT EXISTS (
       SELECT FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
       JOIN pg_roles r ON r.oid = c.relowner
       WHERE n.nspname = 'lab' AND c.relkind IN ('r','p','S')
         AND (r.rolname <> 'stlab_owner'
          OR (c.relkind = 'S' AND NOT (has_sequence_privilege('stlab_app', c.oid, 'USAGE')
                                  AND has_sequence_privilege('stlab_app', c.oid, 'SELECT')))
          OR (c.relkind IN ('r','p') AND EXISTS (
               SELECT FROM unnest(ARRAY['SELECT','INSERT','UPDATE','DELETE']) AS grant_name(privilege)
               WHERE NOT has_table_privilege('stlab_app', c.oid, grant_name.privilege)
          )))
   );
""")
    if result != 't':
        raise ops.OpsError('Production database owner or role permissions do not match the expected configuration')


def baseline(run_id, sha):
    with ops.locked():
        if ops.read('current.json') or ops.read('transaction.json'):
            raise ops.OpsError('V25 baseline requires an unmanaged initial deployment')
        release = ops.select_release(run_id, sha)
        if release['db_schema']['target'] != ops.BASELINE:
            raise ops.OpsError('Choose a verified release whose migration target is V25')
        ops.database_container()
        ops.check_files(release)
        verify_roles()
        if ops.pg("SELECT to_regclass('lab.flyway_schema_history') IS NULL;") != 't':
            raise ops.OpsError('Unexpected existing History in lab; inspect before any change')
        reference = ops.release_asset(run_id, 'baseline-v25.sql').decode('utf-8')
        verify_schema(reference, production_schema_dump())
        if ops.pg((ops.ROOT / 'deploy/baseline-seeds.sql').read_text()) != 't':
            raise ops.OpsError('Required V25 reference data is missing')
        if ops.pg(f"SELECT to_regclass('{ops.SCHEMA}.flyway_schema_history') IS NOT NULL;") == 't':
            if ops.schema_version() != ops.BASELINE:
                raise ops.OpsError('Existing production History is beyond V25')
            print('V25 baseline already recorded and permissions verified')
            return
        # Keep the metadata outside lab so its table never inherits the application DML defaults.
        ops.pull(release, ('migration',))
        ops.pg(f'CREATE SCHEMA IF NOT EXISTS {ops.SCHEMA} AUTHORIZATION stlab_owner;', read_only=False)
        if ops.pg(f"SELECT nspowner = 'stlab_owner'::regrole AND "
                  f"NOT has_schema_privilege('stlab_app', oid, 'USAGE,CREATE') "
                  f"FROM pg_namespace WHERE nspname = '{ops.SCHEMA}';") != 't':
            raise ops.OpsError('Unexpected Flyway schema ownership or permissions')
        ops.run_migration(release, 'baseline')
        ops.run_migration(release, 'deploy')
        if ops.schema_version() != ops.BASELINE:
            raise ops.OpsError('V25 baseline verification failed')
        print('SUCCESS baseline: V25')


if __name__ == '__main__':
    try:
        if len(sys.argv) != 3 or not re.fullmatch(r'[1-9][0-9]*', sys.argv[1]):
            raise ops.OpsError('Usage: migrate-prod.py <successful main CI run ID> <commit SHA>')
        baseline(int(sys.argv[1]), sys.argv[2])
    except (ops.OpsError, OSError, ValueError, KeyError) as error:
        sys.exit(f'ERROR: {error}')
