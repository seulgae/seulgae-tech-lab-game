import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch

import ops


module = importlib.util.spec_from_file_location('migrate_prod', Path(__file__).with_name('migrate-prod.py'))
migrate_prod = importlib.util.module_from_spec(module)
module.loader.exec_module(migrate_prod)


class MigrationTests(unittest.TestCase):
    def test_pg_dump_session_markers_do_not_affect_schema_verification(self):
        expected = '-- PostgreSQL database dump\n\\restrict X\nCREATE SCHEMA lab;\n\\unrestrict X\n'
        observed = '-- Dumped by PostgreSQL\n\\restrict Y\nCREATE SCHEMA lab;\n\\unrestrict Y'
        migrate_prod.verify_schema(expected, observed)

    def test_different_schema_stops_before_baseline(self):
        with self.assertRaisesRegex(ops.OpsError, 'differs'):
            migrate_prod.verify_schema('CREATE SCHEMA lab;', 'CREATE SCHEMA wrong;')

    def test_history_requires_v25_baseline_and_no_application_privileges(self):
        with patch.object(ops, 'pg', side_effect=['f', '0', '1', 'f', '25\n26']):
            self.assertEqual(ops.schema_version(), 26)
        with patch.object(ops, 'pg', side_effect=['f', '0', '1', 't']):
            with self.assertRaisesRegex(ops.OpsError, 'metadata'):
                ops.schema_version()
        with patch.object(ops, 'pg', return_value='t'):
            with self.assertRaisesRegex(ops.OpsError, 'history missing'):
                ops.schema_version()
