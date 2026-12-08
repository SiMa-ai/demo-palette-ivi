import unittest
from unittest.mock import Mock, patch
from neatride_service.app import create_app
from neatride_service.config import Config
from neatride_service.coordinator import Turn
from test_neatride_service import FakeNeat


class SessionLifecycleTests(unittest.TestCase):
    def app(self, **kwargs):
        camera = Mock()
        camera.status.return_value = {}
        app = create_app(Config(max_sessions=32, idle_context_seconds=600), FakeNeat(), camera, **kwargs)
        self.addCleanup(app.extensions['neatride'].close)
        return app

    def test_expired_sessions_reclaimed_before_capacity_check(self):
        app = self.app()
        client = app.test_client()
        ids = [client.post('/api/sessions').json['session_id'] for _ in range(32)]
        self.assertEqual(client.post('/api/sessions').status_code, 429)
        store = app.extensions['neatride'].sessions
        for item in store.items.values():
            item.last_access -= 601
        for _ in range(64):
            response = client.post('/api/sessions')
            self.assertEqual(response.status_code, 201)
            store.items[response.json['session_id']].last_access -= 601
        self.assertEqual(client.get('/api/state', headers={'X-NeatRide-Session': ids[0]}).status_code, 404)

    def test_active_turn_and_recent_poll_are_not_evicted(self):
        app = self.app()
        service = app.extensions['neatride']
        client = app.test_client()
        a = client.post('/api/sessions').json['session_id']
        b = client.post('/api/sessions').json['session_id']
        for item in service.sessions.items.values():
            item.last_access -= 601
        service.active = Turn(a)
        try:
            client.get('/api/state', headers={'X-NeatRide-Session': b})
            self.assertEqual(client.post('/api/sessions').status_code, 201)
            self.assertIn(a, service.sessions.items)
            self.assertIn(b, service.sessions.items)
        finally:
            service.active = None

    def test_tts_capabilities_follow_selected_engine(self):
        for kokoro, piper, expected in [('http://localhost:8089', '', True), ('', '/tmp/voice.onnx', True), ('', '', False)]:
            with self.subTest(kokoro=kokoro, piper=piper), patch.dict('os.environ', {'NEATRIDE_KOKORO_URL': kokoro, 'NEATRIDE_DEVICE_AUDIO': ''}):
                app = create_app(Config(piper_model=piper), FakeNeat(), Mock())
                self.addCleanup(app.extensions['neatride'].close)
                app.extensions['neatride'].camera.status.return_value = {}
                client = app.test_client()
                sid = client.post('/api/sessions').json['session_id']
                state = client.get('/api/state', headers={'X-NeatRide-Session': sid}).json
                self.assertEqual(state['capabilities']['tts_enabled'], expected)
