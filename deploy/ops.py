#!/usr/bin/env python3
"""Deploy a verified main release using only the new production app and network."""
import contextlib
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import tempfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
APP = Path('/opt/seulgae-lab/apps/seulgae-tech-lab')
STATE = APP / 'state'
REPO = 'seulgae/seulgae-tech-lab'
PROJECT = 'seulgae-tech-lab'
SERVICES = ('backend', 'frontend')
IMAGE_PACKAGES = {'backend': 'backend', 'frontend': 'frontend', 'migration': 'backend'}
IMAGES = tuple(IMAGE_PACKAGES)
BASELINE = 25
# Overlays added after the V25 baseline; older release SHAs do not contain them.
OPTIONAL_COMPOSE = ('deploy/compose.push.yml',)
DATABASE = 'postgresql'
NETWORK = 'lab-infra'
SCHEMA = 'lab_flyway'


class OpsError(RuntimeError):
    pass


def command(args, *, capture=False, input=None, env=None):
    result = subprocess.run(args, input=input, text=True, capture_output=capture, env=env)
    if result.returncode:
        detail = ''
        if capture and args[:2] == ['docker', 'exec']:
            detail = next((line for line in result.stderr.splitlines()
                           if line.startswith(('psql: error:', 'pg_dump: error:'))), '')
        suffix = f' — {detail}' if detail else ''
        raise OpsError(f'Command failed ({result.returncode}): {args[0]} {args[1]}{suffix}')
    return result.stdout.strip() if capture else None


def require_host():
    if socket.gethostname() != 'seulgae-lab':
        raise OpsError('This command requires the seulgae-lab production host')
    if os.geteuid() != 0:
        raise OpsError('Run through the production deploy gateway or as a local administrator')


def read(name):
    path = STATE / name
    return json.loads(path.read_text()) if path.exists() else None


def save(name, value):
    with tempfile.NamedTemporaryFile('w', dir=STATE, delete=False) as stream:
        json.dump(value, stream, indent=2)
    os.replace(stream.name, STATE / name)


@contextlib.contextmanager
def locked():
    require_host()
    import fcntl
    os.umask(0o077)
    STATE.mkdir(parents=True, exist_ok=True)
    with (STATE / 'deploy.lock').open('a') as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as error:
            raise OpsError('Another deployment or baseline is running') from error
        yield


def download(url):
    request = urllib.request.Request(url, headers={'User-Agent': PROJECT})
    with urllib.request.urlopen(request, timeout=30) as response:
        data = response.read(2_000_001)
    if len(data) > 2_000_000:
        raise OpsError('GitHub response exceeds the allowed size')
    return data


def validate(release, run_id, sha):
    if (not re.fullmatch(r'[0-9a-f]{40}', sha) or type(run_id) is not int or run_id <= 0
            or release.get('format') != 2 or release.get('repository') != REPO
            or release.get('run_id') != run_id or release.get('sha') != sha):
        raise OpsError('Wrong release identity or manifest format')
    for name, package in IMAGE_PACKAGES.items():
        ref = release.get('images', {}).get(name, '')
        if not re.fullmatch(rf'ghcr\.io/{REPO}-{package}@sha256:[0-9a-f]{{64}}', ref):
            raise OpsError(f'Invalid pinned image: {name}')
    bounds = release.get('db_schema', {})
    target = bounds.get('target')
    if (any(type(bounds.get(key)) is not int for key in ('min', 'max', 'target'))
            or not BASELINE <= bounds['min'] <= target <= bounds['max']):
        raise OpsError('Invalid schema compatibility range')
    return release


def release_asset(run_id, name):
    return download(f'https://github.com/{REPO}/releases/download/deploy-run-{run_id}/{name}')


def select_release(run_id, sha):
    run = json.loads(download(f'https://api.github.com/repos/{REPO}/actions/runs/{run_id}'))
    if (run.get('id') != run_id or run.get('head_sha') != sha or run.get('head_branch') != 'main'
            or run.get('event') != 'push' or run.get('conclusion') != 'success'
            or run.get('path') != '.github/workflows/ci.yml'
            or run.get('head_repository', {}).get('full_name') != REPO):
        raise OpsError('Release must come from the exact successful main push CI run')
    return validate(json.loads(release_asset(run_id, 'release.json')), run_id, sha)


def release_config(release):
    sha = release['sha']
    directory = STATE / 'releases' / sha
    if not directory.is_dir():
        command(['git', '-C', str(ROOT), 'fetch', '--quiet', 'origin', 'main'])
        command(['git', '-C', str(ROOT), 'merge-base', '--is-ancestor', sha, 'origin/main'])
        directory.parent.mkdir(exist_ok=True)
        with tempfile.TemporaryDirectory(dir=directory.parent) as staging:
            source = Path(staging) / 'compose'
            source.mkdir()
            for name in ('compose.yml', 'deploy/compose.release.yml', 'deploy/compose.auth.yml',
                         'deploy/compose.capacity.yml', *OPTIONAL_COMPOSE):
                if name in OPTIONAL_COMPOSE and subprocess.run(
                        ['git', '-C', str(ROOT), 'cat-file', '-e', f'{sha}:{name}'], capture_output=True).returncode != 0:
                    # Releases older than this overlay simply cannot enable it (rollback keeps working).
                    continue
                content = command(['git', '-C', str(ROOT), 'show', f'{sha}:{name}'], capture=True)
                (source / Path(name).name).write_text(content + '\n')
            source.rename(directory)
    return directory


def config_enabled(key):
    for line in (APP / '.env').read_text().splitlines():
        name, _, value = line.partition('=')
        if name.strip() == key:
            return value.strip().lower() == 'true'
    return False


def compose(release, *args, capture=False):
    directory = release_config(release)
    env = {
        **os.environ, 'STLAB_SECRETS_DIR': str(APP / 'secrets'),
        **{f'{name.upper()}_IMAGE': release['images'][name] for name in SERVICES},
    }
    prefix = ['docker', 'compose', '--project-name', PROJECT, '--env-file', str(APP / '.env'),
              '-f', str(directory / 'compose.yml'), '-f', str(directory / 'compose.release.yml')]
    for key, name in (('LAB_KAKAO_ENABLED', 'auth'), ('LAB_CAPACITY_ENABLED', 'capacity'), ('LAB_PUSH_ENABLED', 'push')):
        if config_enabled(key):
            overlay = directory / f'compose.{name}.yml'
            if not overlay.is_file():
                raise OpsError(f'{key}=true but this release has no compose.{name}.yml')
            prefix.extend(['-f', str(overlay)])
    return command([*prefix, *args], capture=capture, env=env)


def check_files(release):
    secrets = APP / 'secrets'
    if secrets.is_symlink() or secrets.stat().st_mode & 0o077:
        raise OpsError('Set the app secrets directory to 0700')
    filenames = {'stlab_app.password': (0o440, 1), 'stlab_migrator.password': (0o400, 1)}
    if config_enabled('LAB_KAKAO_ENABLED'):
        filenames.update({'kakao-client-secret': (0o440, 1), 'auth-session-secret': (0o440, 32)})
    if config_enabled('LAB_PUSH_ENABLED'):
        # Web push: the lab-only Kafka account password, the shared broker CA and this environment's Firebase key.
        filenames.update({'kafka-stlab-push.password': (0o440, 1), 'kafka-ca.crt': (0o440, 1),
                          'firebase-service-account.json': (0o440, 2)})
    for name, (mode, minimum) in filenames.items():
        path = secrets / name
        info = path.stat()
        if (path.is_symlink() or not path.is_file() or info.st_uid != 0
                or info.st_mode & 0o777 != mode or info.st_size < minimum
                or (mode == 0o440 and info.st_gid != 10001)):
            raise OpsError(f'Invalid owner, mode or size for {name}')
    config = json.loads(compose(release, 'config', '--format', 'json', capture=True))
    if (set(config['services']) != set(SERVICES) or config['networks']['database'].get('name') != NETWORK
            or not config['networks']['database'].get('external')):
        raise OpsError('Unexpected production Compose services or database network')
    backend = config['services']['backend']
    env = backend['environment']
    if (env['DB_USERNAME'] != 'stlab_app' or env['DB_URL'] !=
            'jdbc:postgresql://postgresql:5432/stlab?currentSchema=lab' or 'DB_PASSWORD' in env
            or backend.get('ports') or any('migrator' in item['source'] for item in backend['secrets'])
            or any('PASSWORD' in name for name in env if name.startswith('LAB_PUSH'))):
        raise OpsError('Unsafe backend database settings')


def database_container():
    state = json.loads(command(['docker', 'inspect', '--type', 'container', DATABASE], capture=True))[0]
    settings = state['NetworkSettings']
    bindings = settings['Ports'].get('5432/tcp') or []
    if (not state['State']['Running'] or NETWORK not in settings['Networks']
            or any(binding['HostIp'] not in ('127.0.0.1', '::1') for binding in bindings)):
        raise OpsError('PostgreSQL must be running on lab-infra with no public port binding')
    subnet = command(['docker', 'network', 'inspect', NETWORK, '--format',
                      '{{range .IPAM.Config}}{{.Subnet}}{{end}}'], capture=True)
    if subnet != '172.30.10.0/24':
        raise OpsError('Unexpected production network subnet')


def database_admin(program, *args, input=None):
    # Open TCP inside the database container using its configured administrator credential.
    # The credential never leaves the container or appears in a process argument.
    connect = (
        'if [ -n "$POSTGRES_PASSWORD_FILE" ]; then '
        'PGPASSWORD="$(cat "$POSTGRES_PASSWORD_FILE")"; '
        'else PGPASSWORD="$POSTGRES_PASSWORD"; fi; '
        'export PGPASSWORD; '
        'exec "$@" -h 127.0.0.1 -w -U "${POSTGRES_USER:-postgres}" -d stlab'
    )
    return command(['docker', 'exec', '-i', DATABASE, 'sh', '-ec', connect,
                    'stlab-db-admin', program, *args], capture=True, input=input)


def pg(sql, *, read_only=True):
    statement = ('BEGIN READ ONLY;\n' if read_only else 'BEGIN;\n') + sql + '\nCOMMIT;\n'
    return database_admin('psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1', input=statement)


def schema_version():
    if pg(f"SELECT to_regclass('{SCHEMA}.flyway_schema_history') IS NULL;") != 'f':
        raise OpsError('Production Flyway history missing; complete the approved V25 baseline first')
    if pg(f"SELECT count(*) FROM {SCHEMA}.flyway_schema_history WHERE NOT success;") != '0':
        raise OpsError('Failed migration entry in production history')
    if pg(f"SELECT count(*) FROM {SCHEMA}.flyway_schema_history WHERE type = 'BASELINE' AND version = '25' AND success;") != '1':
        raise OpsError('Expected exactly one successful V25 baseline')
    if pg(f"SELECT has_schema_privilege('stlab_app','{SCHEMA}','USAGE,CREATE') OR "
          f"has_table_privilege('stlab_app','{SCHEMA}.flyway_schema_history','SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER');") != 'f':
        raise OpsError('Application role can access migration metadata')
    versions = pg(f"SELECT version FROM {SCHEMA}.flyway_schema_history WHERE success AND version IS NOT NULL;").splitlines()
    if not versions or any(not re.fullmatch(r'\d+', version) for version in versions):
        raise OpsError('Unexpected production Flyway history versions')
    return max(map(int, versions))


def compatible(release, version):
    bounds = release['db_schema']
    if not bounds['min'] <= version <= bounds['max']:
        raise OpsError(f"Schema V{version} outside release range {bounds['min']}..{bounds['max']}")


def pull(release, images=IMAGES):
    for name in images:
        ref = release['images'][name]
        command(['docker', 'pull', ref])
        revision = command(['docker', 'image', 'inspect', '--format',
                            '{{index .Config.Labels "org.opencontainers.image.revision"}}', ref], capture=True)
        if revision != release['sha']:
            raise OpsError(f'Image revision mismatch: {name}')


def run_migration(release, action):
    command(['docker', 'run', '--rm', '--network', NETWORK, '--memory', '768m', '--cpus', '1',
             '--security-opt', 'no-new-privileges:true', '--cap-drop', 'ALL',
             '--mount', f'type=bind,source={APP}/secrets/stlab_migrator.password,'
                        'target=/run/secrets/stlab_migrator.password,readonly',
             release['images']['migration'], action])


def health(release):
    def endpoint(path):
        with urllib.request.urlopen(f'http://127.0.0.1:18082{path}', timeout=10) as response:
            return response.read(150_000)

    if json.loads(endpoint('/api/health')).get('status') != 'UP':
        raise OpsError('Application health check failed')
    if json.loads(endpoint('/api/lab/build')).get('commit') != release['sha'][:7]:
        raise OpsError('Running backend revision differs from the release')
    for service in SERVICES:
        container_id = compose(release, 'ps', '-q', service, capture=True)
        actual = command(['docker', 'inspect', '--format', '{{.Image}}', container_id], capture=True)
        expected = command(['docker', 'image', 'inspect', '--format', '{{.Id}}',
                            release['images'][service]], capture=True)
        if actual != expected:
            raise OpsError(f'Running image differs from the verified release: {service}')
    if b'<html' not in endpoint('/').lower():
        raise OpsError('Frontend HTML unavailable')


def activate(release):
    compatible(release, schema_version())
    compose(release, 'up', '-d', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '150', *SERVICES)
    health(release)


def apply_release(candidate, current):
    target = candidate['db_schema']['target']
    version = schema_version()
    if target < version:
        raise OpsError('Release migration target is older than production')
    if current:
        compatible(current, target)
    pull(candidate)
    save('transaction.json', {'candidate': candidate, 'previous': current, 'phase': 'migration'})
    # Migration failures retain the transaction and leave the existing containers in place.
    run_migration(candidate, 'deploy')
    if schema_version() != target:
        raise OpsError('Flyway completed without reaching the expected target')
    save('transaction.json', {'candidate': candidate, 'previous': current, 'phase': 'activation'})
    try:
        activate(candidate)
    except Exception:
        if current:
            activate(current)
        else:
            compose(candidate, 'rm', '--stop', '--force', *SERVICES)
        (STATE / 'transaction.json').unlink()
        raise
    save('previous.json', current)
    save('current.json', candidate)
    (STATE / 'transaction.json').unlink()


def main(argv):
    if not argv:
        raise OpsError('Expected an operation')
    action, *args = argv
    resume = action == 'deploy' and args[:1] == ['--resume']
    if resume:
        args = args[1:]
    with locked():
        current = read('current.json')
        transaction = read('transaction.json')
        if action == 'deploy' and len(args) == 2 and args[0].isdigit():
            if bool(transaction) != resume:
                raise OpsError('An interrupted operation needs review and an explicit --resume, or rollback')
            candidate = select_release(int(args[0]), args[1])
            if resume:
                if transaction['candidate'] != candidate:
                    raise OpsError('Resume requires the exact recorded candidate')
                current = transaction['previous']
            elif not current and command(['docker', 'ps', '-aq', '--filter',
                                           f'label=com.docker.compose.project={PROJECT}'], capture=True):
                raise OpsError('Existing application containers are unmanaged; inspect before deploying')
            watermark = read('latest-request.json')
            if ((watermark and candidate['run_id'] < watermark)
                    or (current and candidate['run_id'] < current['run_id'])):
                raise OpsError('Refusing an older deployment request')
            database_container()
            check_files(candidate)
            if current == candidate:
                health(current)
                return
            save('latest-request.json', candidate['run_id'])
            apply_release(candidate, current)
            print(f"SUCCESS deploy: {candidate['sha']}", flush=True)
        elif action == 'status' and not args:
            print(json.dumps({'current': current, 'transaction': transaction}, indent=2))
            if current:
                compose(current, 'ps', '--all')
        elif action == 'logs' and current and all(arg in (*SERVICES, '--follow') for arg in args):
            compose(current, 'logs', '--tail', '100', *args)
        elif action == 'rollback' and not args:
            previous = transaction['previous'] if transaction else read('previous.json')
            if not previous:
                raise OpsError('No previous deployment to restore')
            activate(previous)
            save('current.json', previous)
            if not transaction:
                save('previous.json', current)
            (STATE / 'transaction.json').unlink(missing_ok=True)
        elif action in ('start', 'stop', 'restart') and current and not args and not transaction:
            if action in ('stop', 'restart'):
                compose(current, action, *SERVICES)
            if action == 'start':
                activate(current)
            elif action == 'restart':
                compose(current, 'up', '-d', '--no-build', '--pull', 'never', '--wait', *SERVICES)
                health(current)
        else:
            raise OpsError('Operation or arguments invalid for the current deployment state')


if __name__ == '__main__':
    try:
        main(sys.argv[1:])
    except (OpsError, OSError, ValueError, KeyError, urllib.error.URLError) as error:
        sys.exit(f'ERROR: {error}')
