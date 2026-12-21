"""On-device diagnostics: never emit response bodies, cookies, account IDs or signed URLs."""
import json, sys, re, urllib.parse
import html
from http.cookiejar import Cookie
sys.path.insert(0, sys.argv[1])
import yt_dlp
from yt_dlp.networking import Request

session = json.loads(sys.stdin.buffer.read(32768))
domain = session['domain']
def page_indicators(body):
    title = re.search(r'<title[^>]*>(.*?)</title>', body, re.S|re.I)
    return {'title':html.unescape(re.sub('<[^>]+>', '', title[1])).strip()[:150] if title else '',
            'markers':[word for word in ['unsupported browser', 'browser is not supported', 'automated',
                'temporarily blocked', 'temporarily unavailable', 'something went wrong', 'javascript',
                'checkpoint', 'consent', 'login_form', 'DTSGInitialData', 'ServerJS', '__bbox',
                'Your account', 'suspended', 'not available', 'log in', 'security check'] if word.lower() in body.lower()]}
class Quiet:
    def debug(self, *args): pass
    def warning(self, *args): pass
    def error(self, *args): pass

def route(url):
    p = urllib.parse.urlparse(url)
    path = re.sub(r'/\d+', '/{id}', p.path)
    if domain == 'instagram.com':
        path = re.sub(r'(/stories/)[^/]+', r'\1{user}', path)
    return {'host': p.hostname, 'path': path, 'queryKeys': sorted(urllib.parse.parse_qs(p.query).keys())}

with yt_dlp.YoutubeDL({'quiet': True, 'no_warnings': True, 'logger': Quiet(), 'socket_timeout': 25,
                      'http_headers': {'User-Agent': session['userAgent']}}) as ydl:
    for name, value in session['cookies'].items():
        ydl.cookiejar.set_cookie(Cookie(0,name,value,None,False,'.'+domain,True,True,'/',True,True,None,True,None,None,{},False))
    def fetch(url, api=False):
        headers = {'User-Agent':session['userAgent']}
        if api:
            headers.update({'X-IG-App-ID':'936619743392459','X-ASBD-ID':'359341','X-IG-WWW-Claim':'0',
                            'Origin':'https://www.instagram.com','Referer':'https://www.instagram.com/'})
        try:
            response = ydl.urlopen(Request(url, headers=headers))
            body = response.read(6_000_000).decode('utf-8', 'replace')
            info = {'status': response.status, 'route': route(response.url), 'bytes':len(body)}
            return info, body
        except Exception as exc:
            return {'errorType':type(exc).__name__, 'status':getattr(exc,'status',None)}, ''
    report = {}
    if domain == 'facebook.com':
        info, body = fetch('https://www.facebook.com/share/v/EXAMPLE/')
        info.update({'videoData':bool(re.search(r'"(?:playable_url|browser_native_hd_url|browser_native_sd_url|dash_manifest)"',body)),
                     'loginForm': 'name="pass"' in body, 'checkpoint': '/checkpoint/' in body})
        info.update(page_indicators(body))
        report['share'] = info
        # Only the canonical destination already observed for this exact user-provided share.
        info, body = fetch('https://www.facebook.com/groups/200000000000002/permalink/100000000000001/')
        info.update({'videoData':bool(re.search(r'"(?:playable_url|browser_native_hd_url|browser_native_sd_url|dash_manifest)"',body)),
                     'loginForm': 'name="pass"' in body})
        info.update(page_indicators(body))
        report['canonical'] = info
    else:
        target = '3000000000000000003'
        info, body = fetch('https://www.instagram.com/stories/example_user/'+target+'/')
        info.update({'userJson':bool(re.search(r'"user":',body)), 'targetIdInHtml':target in body,
                     'loginForm':'name="password"' in body})
        report['storyPage'] = info
        info, body = fetch('https://www.instagram.com/api/v1/users/web_profile_info/?username=example_user', True)
        try: data = json.loads(body)
        except Exception: data = {}
        user = (data.get('data') or {}).get('user') or {}
        info['hasRequestedProfile'] = str(user.get('username','')).lower() == 'example_user'
        report['profile'] = info
        if info['hasRequestedProfile'] and str(user.get('id','')).isdigit():
            owner = str(user['id'])
            info, body = fetch('https://www.instagram.com/api/v1/feed/reels_media/?reel_ids='+owner, True)
            try: data = json.loads(body)
            except Exception: data = {}
            items = ((data.get('reels') or {}).get(owner) or {}).get('items') or []
            target_items = [v for v in items if str(v.get('pk') or v.get('id','')).split('_')[0] == target]
            info.update({'itemCount':len(items), 'targetPresent':bool(target_items),
                         'targetHasVideo':any(v.get('video_versions') for v in target_items)})
            report['stories'] = info
    print(json.dumps(report))
