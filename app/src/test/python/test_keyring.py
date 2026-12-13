import importlib.util
from pathlib import Path
import sys
import unittest
from unittest.mock import Mock, patch


class KeyringTest(unittest.TestCase):
    def setUp(self):
        path = Path(__file__).parents[2] / 'main/assets/runtime/unlock-keyring.py'
        spec = importlib.util.spec_from_file_location('unlock_keyring', path)
        self.module = importlib.util.module_from_spec(spec)
        with patch.dict(sys.modules, {'gi.repository': Mock()}):
            spec.loader.exec_module(self.module)
        self.bus = Mock()
        self.methods = []

    def run_with(self, *responses):
        answers = iter(responses)

        def call(service, path, interface, method, *args):
            self.methods.append(method)
            reply = Mock()
            reply.unpack.return_value = next(answers)
            return reply

        self.bus.call_sync.side_effect = call
        return self.module.unlock(self.bus, b'test credential')

    def test_first_login_does_not_create_or_replace_a_collection(self):
        self.run_with(('/',))
        self.assertEqual(self.methods, ['ReadAlias'])

    def test_unlocked_keyring_stays_quiet(self):
        self.run_with(('/collection',), (False,))
        self.assertEqual(self.methods, ['ReadAlias', 'Get'])

    def test_saved_secret_unlocks_without_a_prompt(self):
        self.assertTrue(self.run_with(('/collection',), (True,), ('', '/session'), (), (False,), ()))
        self.assertEqual(self.methods, ['ReadAlias', 'Get', 'OpenSession', 'UnlockWithMasterPassword', 'Get', 'Close'])

    def test_no_stored_secret_never_requests_unlock(self):
        self.assertFalse(self.module.unlock(self.bus, b''))
        self.bus.call_sync.assert_not_called()

    def test_failed_unlock_closes_session(self):
        self.assertFalse(self.run_with(('/collection',), (True,), ('', '/session'), (), (True,), ()))
        self.assertEqual(self.methods[-1], 'Close')
