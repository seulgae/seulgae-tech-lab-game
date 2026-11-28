import json
from pathlib import Path
import unittest
from unittest.mock import patch

import ops


SHA = 'a' * 40


def release(run_id=42, *, minimum=25, maximum=25, target=25):
    return {
        'format': 2, 'repository': ops.REPO, 'run_id': run_id, 'sha': SHA,
        'db_schema': {'min': minimum, 'max': maximum, 'target': target},
        'images': {name: f'ghcr.io/{ops.REPO}-{package}@sha256:' + 'b' * 64
                   for name, package in ops.IMAGE_PACKAGES.items()},
    }


class ReleaseTests(unittest.TestCase):
    def test_manifest_rejects_other_repositories_unpinned_images_and_older_format(self):
        for change in ({'repository': 'other/project'}, {'format': 1}, {'images': {'backend': 'backend:latest'}}):
            with self.subTest(change=change), self.assertRaises(ops.OpsError):
                ops.validate(dict(release(), **change), 42, SHA)
        self.assertEqual(ops.validate(release(), 42, SHA), release())

    def test_selects_exact_successful_main_push(self):
        run = {'id': 42, 'head_sha': SHA, 'head_branch': 'main', 'event': 'push', 'conclusion': 'success',
               'path': '.github/workflows/ci.yml', 'head_repository': {'full_name': ops.REPO}}
        with patch.object(ops, 'download', side_effect=[json.dumps(run), json.dumps(release())]):
            self.assertEqual(ops.select_release(42, SHA), release())
        for change in ({'head_branch': 'develop'}, {'event': 'pull_request'}, {'conclusion': 'failure'}):
            with self.subTest(change=change), patch.object(ops, 'download', return_value=json.dumps(dict(run, **change))):
                with self.assertRaisesRegex(ops.OpsError, 'successful main push'):
                    ops.select_release(42, SHA)

    def test_declared_range_includes_migrations_from_repository(self):
        target = max(int(path.name.split('__')[0][1:]) for path in
                     Path('backend/src/main/resources/db/migration').glob('V*.sql'))
        bounds = json.loads(Path('deploy/schema-compatibility.json').read_text())
        self.assertLessEqual(bounds['min'], target)
        self.assertGreaterEqual(bounds['max'], target)

    def test_old_application_must_support_the_new_database_before_pulling(self):
        with patch.object(ops, 'schema_version', return_value=25), patch.object(ops, 'pull') as pull:
            with self.assertRaisesRegex(ops.OpsError, 'outside release range'):
                ops.apply_release(release(minimum=26, maximum=26, target=26), release())
            pull.assert_not_called()
