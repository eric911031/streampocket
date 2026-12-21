"""Exercise the credential pipe with synthetic values and a local yt-dlp stand-in; no network."""
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

RUNNER = Path(__file__).resolve().parents[1] / 'app/src/main/assets/session_runner.py'
STUB = '''
import json
from http.cookiejar import CookieJar
from urllib.request import Request
class YoutubeDL:
    def __init__(self): self.cookiejar = CookieJar()
    def __enter__(self): return self
    def __exit__(self, *args): pass
def main(args):
    with YoutubeDL() as client:
        result = {}
        for host in ['www.facebook.com', 'm.facebook.com', 'www.instagram.com', 'cdn.example.org', 'facebook.com.evil.org']:
            request = Request('https://' + host + '/')
            client.cookiejar.add_cookie_header(request)
            result[host] = bool(request.get_header('Cookie'))
        print(json.dumps(result))
'''


class SessionRunnerTest(unittest.TestCase):
    def invoke(self, domain, cookies):
        with tempfile.TemporaryDirectory() as folder:
            Path(folder, 'yt_dlp.py').write_text(STUB, encoding='utf-8')
            completed = subprocess.run([sys.executable, str(RUNNER), folder],
                input=json.dumps({'domain': domain, 'cookies': cookies}), text=True, capture_output=True, check=True)
        lines = completed.stdout.splitlines()
        public = json.loads(next(line for line in lines if line.startswith('{')))
        session = json.loads(next(line.removeprefix('SPAUTH:') for line in lines if line.startswith('SPAUTH:')))
        self.assertEqual('', completed.stderr)
        return public, session

    def test_facebook_cookies_never_reach_instagram_cdn_or_lookalike(self):
        public, session = self.invoke('facebook.com', {'c_user': 'synthetic', 'xs': 'synthetic-secret', 'sessionid': 'not-facebook'})
        self.assertEqual({'www.facebook.com': True, 'm.facebook.com': True, 'www.instagram.com': False,
                          'cdn.example.org': False, 'facebook.com.evil.org': False}, public)
        self.assertEqual({'c_user': 'synthetic', 'xs': 'synthetic-secret'}, session)

    def test_instagram_does_not_receive_facebook_credentials(self):
        public, session = self.invoke('instagram.com', {'sessionid': 'synthetic-secret', 'ds_user_id': 'synthetic', 'xs': 'wrong-site'})
        self.assertFalse(public['www.facebook.com'])
        self.assertTrue(public['www.instagram.com'])
        self.assertFalse(public['cdn.example.org'])
        self.assertNotIn('xs', session)


if __name__ == '__main__': unittest.main()
