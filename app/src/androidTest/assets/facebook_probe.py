import sys, json, re, html
from urllib.parse import urlparse
sys.path.insert(0, sys.argv[1])
from yt_dlp import YoutubeDL
from yt_dlp.networking import Request

results = []
for agent in [None, 'StreamPocket/0.1.3 (Android)']:
    for url in ['https://www.facebook.com/share/v/EXAMPLE/', 'https://www.facebook.com/watch/?v=100000000000001']:
        row = {'agent': agent or 'engine default', 'inputPath': urlparse(url).path}
        try:
            with YoutubeDL({'quiet': True, 'socket_timeout': 20}) as ydl:
                with ydl.urlopen(Request(url, headers={'User-Agent': agent} if agent else {})) as result:
                    body = result.read(8000000).decode('utf-8', 'replace')
                    row.update(status=result.status, finalHost=urlparse(result.url).hostname,
                               finalPath=urlparse(result.url).path, bytes=len(body))
                    row['markers'] = {key: body.count(key) for key in ['playable_url', 'browser_native', 'dash_manifest',
                        'videoDelivery', 'login_form', 'checkpoint', 'captcha', 'LoginAndRegistration', 'data-sjs']}
                    title = re.search(r'<title[^>]*>(.*?)</title>', body, re.S)
                    row['pageTitle'] = html.unescape(title[1])[:200] if title else None
                    found = []
                    def walk(value, path='root'):
                        if isinstance(value, dict):
                            if path.endswith('.__bbox.result.data'):
                                found.append({'path': path, 'dataKeys': list(value)})
                            if str(value.get('id', '')) == '100000000000001':
                                found.append({'path': path, 'keys': list(value)})
                            for key, child in value.items():
                                if key in ('group', 'node', 'story', 'video') and child is None:
                                    found.append({'path': path + '.' + key, 'type': 'null'})
                                if key in ('is_public', 'is_viewer_member', 'visibility', 'is_private'):
                                    found.append({'path': path + '.' + key, 'value': child if isinstance(child, bool) or child in ('OPEN', 'CLOSED', 'SECRET', 'PUBLIC', 'PRIVATE') else None})
                                if any(part in key.lower() for part in ['playable_url', 'dash_manifest', 'browser_native', 'videodelivery']):
                                    found.append({'path': path + '.' + key, 'type': type(child).__name__, 'nonempty': bool(child)})
                                walk(child, path + '.' + key)
                        elif isinstance(value, list):
                            for index, child in enumerate(value): walk(child, path + f'[{index}]')
                    for raw in re.findall(r'<script[^>]*\bdata-sjs[^>]*>(.*?)</script>', body, re.S):
                        try: walk(json.loads(raw))
                        except (ValueError, RecursionError): pass
                    row['mediaStructure'] = found[:80]
        except Exception as error:
            row.update(error=type(error).__name__, httpStatus=getattr(error, 'status', None))
        results.append(row)
print(json.dumps({'results': results}))
