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
        self.module.unlock(self.bus)

    def test_first_login_does_not_create_or_replace_a_collection(self):
        self.run_with(('/',))
        self.assertEqual(self.methods, ['ReadAlias'])

    def test_unlocked_keyring_stays_quiet(self):
        self.run_with(('/collection',), (False,))
        self.assertEqual(self.methods, ['ReadAlias', 'Get'])

    def test_native_prompt_is_requested_only_once(self):
        self.run_with(('/collection',), (True,), ([], '/prompt'), ())
        self.assertEqual(self.methods, ['ReadAlias', 'Get', 'Unlock', 'Prompt'])
        self.bus.signal_unsubscribe.assert_called_once()

    def test_immediate_unlock_needs_no_dialog(self):
        self.run_with(('/collection',), (True,), (['/collection'], '/'))
        self.assertEqual(self.methods, ['ReadAlias', 'Get', 'Unlock'])
        self.bus.signal_subscribe.assert_not_called()
