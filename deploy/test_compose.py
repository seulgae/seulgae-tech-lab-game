import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


@unittest.skipUnless(shutil.which('docker'), 'Docker Compose CLI is checked on Ubuntu CI')
class ComposeTests(unittest.TestCase):
    def config(self, auth=False):
        root = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory() as directory:
            env = dict(os.environ, STLAB_SECRETS_DIR=directory,
                       BACKEND_IMAGE='ghcr.io/seulgae/seulgae-tech-lab-backend@sha256:' + 'a' * 64,
                       FRONTEND_IMAGE='ghcr.io/seulgae/seulgae-tech-lab-frontend@sha256:' + 'b' * 64,
                       LAB_AUTH_KAKAO_CLIENT_ID='ci-public-client',
                       LAB_AUTH_KAKAO_REDIRECT_URI='https://example.test/api/auth/kakao/callback')
            args = ['docker', 'compose', '-f', str(root / 'compose.yml'),
                    '-f', str(root / 'deploy/compose.release.yml')]
            if auth:
                args.extend(['-f', str(root / 'deploy/compose.auth.yml')])
            result = subprocess.run([*args, 'config', '--format', 'json'], env=env,
                                    capture_output=True, text=True, check=True)
        return json.loads(result.stdout)

    def test_release_mounts_only_the_app_secret_and_never_publishes_backend(self):
        config = self.config()
        self.assertEqual(set(config['services']), {'backend', 'frontend'})
        self.assertEqual(config['networks']['database']['name'], 'lab-infra')
        self.assertTrue(config['networks']['database']['external'])
        backend = config['services']['backend']
        self.assertEqual(backend['environment']['DB_URL'], 'jdbc:postgresql://postgresql:5432/stlab?currentSchema=lab')
        self.assertEqual(backend['environment']['DB_USERNAME'], 'stlab_app')
        self.assertEqual(backend['environment']['SPRING_FLYWAY_ENABLED'], 'false')
        self.assertEqual(backend['environment']['SPRING_SQL_INIT_MODE'], 'never')
        self.assertNotIn('DB_PASSWORD', backend['environment'])
        self.assertNotIn('ports', backend)
        self.assertEqual(backend['secrets'], [{'source': 'app_db_password', 'target': 'DB_PASSWORD'}])
        self.assertEqual(config['services']['frontend']['ports'][0]['host_ip'], '127.0.0.1')

    def test_optional_kakao_files_are_mounted_without_secret_environment_variables(self):
        backend = self.config(auth=True)['services']['backend']
        self.assertEqual(backend['environment']['LAB_AUTH_COOKIE_SECURE'], 'true')
        self.assertEqual({item['target'] for item in backend['secrets']},
                         {'DB_PASSWORD', 'lab.auth.kakao.client-secret', 'lab.auth.session-secret'})
        self.assertNotIn('LAB_AUTH_SESSION_SECRET', backend['environment'])
