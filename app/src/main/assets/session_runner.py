"""Load scoped credentials from an anonymous pipe; never write a cookie file or log them."""
import json
import sys
from http.cookiejar import Cookie

sys.path.insert(0, sys.argv[1])
import yt_dlp

session = json.loads(sys.stdin.buffer.read(32768))
domain = session['domain']
allowed = {
    'facebook.com': {'c_user', 'xs', 'datr', 'sb', 'fr', 'wd', 'locale', 'presence'},
    'instagram.com': {'sessionid', 'ds_user_id', 'csrftoken', 'mid', 'ig_did', 'ig_nrcb', 'rur', 'wd', 'dpr'},
    'bilibili.com': {'SESSDATA', 'DedeUserID', 'DedeUserID__ckMd5'},
}[domain]
OriginalYoutubeDL = yt_dlp.YoutubeDL


class SessionYoutubeDL(OriginalYoutubeDL):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        for name, value in session['cookies'].items():
            if name not in allowed:
                continue
            self.cookiejar.set_cookie(Cookie(0, name, value, None, False, '.' + domain, True, True,
                '/', True, True, None, True, None, None, {'HttpOnly': None}, False))

    def __exit__(self, *args):
        try:
            refreshed = {c.name: c.value for c in self.cookiejar if c.name in allowed
                         and c.domain.lstrip('.') == domain and not c.is_expired()}
            # The parent consumes this reserved frame before any output/progress/diagnostic buffer.
            sys.stdout.write('\nSPAUTH:' + json.dumps(refreshed, separators=(',', ':')) + '\n')
            sys.stdout.flush()
        except Exception:
            # A refresh failure must not erase the saved session or disclose its contents.
            pass
        return super().__exit__(*args)


yt_dlp.YoutubeDL = SessionYoutubeDL
yt_dlp.main(sys.argv[2:])
