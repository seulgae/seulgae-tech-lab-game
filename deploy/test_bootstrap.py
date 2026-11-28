from contextlib import ExitStack
from pathlib import Path
import tempfile
import unittest
from unittest.mock import call, patch

import ops
from test_ops import release


class ApplicationDeploymentTests(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        self.state = Path(stack.enter_context(tempfile.TemporaryDirectory()))
        stack.enter_context(patch.object(ops, 'STATE', self.state))
        stack.enter_context(patch.object(ops, 'schema_version', return_value=25))
        self.pull = stack.enter_context(patch.object(ops, 'pull'))
        self.migrate = stack.enter_context(patch.object(ops, 'run_migration'))
        self.activate = stack.enter_context(patch.object(ops, 'activate'))
        self.compose = stack.enter_context(patch.object(ops, 'compose'))

    def test_first_deploy_activates_only_after_migration(self):
        candidate = release()
        self.migrate.side_effect = lambda *_: self.activate.assert_not_called()
        ops.apply_release(candidate, None)
        self.migrate.assert_called_once_with(candidate, 'deploy')
        self.activate.assert_called_once_with(candidate)
        self.assertEqual(ops.read('current.json'), candidate)
        self.assertIsNone(ops.read('transaction.json'))

    def test_migration_failure_never_changes_containers(self):
        self.migrate.side_effect = ops.OpsError('migration failed')
        with self.assertRaisesRegex(ops.OpsError, 'migration failed'):
            ops.apply_release(release(), None)
        self.activate.assert_not_called()
        self.compose.assert_not_called()
        self.assertEqual(ops.read('transaction.json')['phase'], 'migration')

    def test_activation_failure_restores_previous_release(self):
        current, candidate = release(41), release(42)
        self.activate.side_effect = [ops.OpsError('unhealthy'), None]
        with self.assertRaisesRegex(ops.OpsError, 'unhealthy'):
            ops.apply_release(candidate, current)
        self.assertEqual(self.activate.call_args_list, [call(candidate), call(current)])
        self.assertIsNone(ops.read('transaction.json'))

    def test_failed_rollback_preserves_recovery_state(self):
        self.activate.side_effect = ops.OpsError('unhealthy')
        with self.assertRaises(ops.OpsError):
            ops.apply_release(release(42), release(41))
        self.assertEqual(ops.read('transaction.json')['phase'], 'activation')

    def test_first_activation_failure_removes_only_application_containers(self):
        candidate = release()
        self.activate.side_effect = ops.OpsError('unhealthy')
        with self.assertRaises(ops.OpsError):
            ops.apply_release(candidate, None)
        self.compose.assert_called_once_with(candidate, 'rm', '--stop', '--force', 'backend', 'frontend')
