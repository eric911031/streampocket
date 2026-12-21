"""APK-bundled public Bilibili parser for a page-schema regression.

Uses the site's public metadata/playback API. All public API authorization
errors are respected. Does not request previews. Without a saved login only
anonymous renditions are returned; with one, yt-dlp's cookie jar signs the same
API requests and Bilibili returns what that account may play. Cookies are scoped
to bilibili.com and never reach the media hosts. See docs/RESEARCH.md for the upstream regression reference.
"""
from urllib.parse import parse_qs, urlencode, urlparse
import re

from yt_dlp.extractor import bilibili as upstream
from yt_dlp.extractor.bilibili import BiliBiliIE as UpstreamBiliBiliIE
from yt_dlp.extractor.common import InfoExtractor
from yt_dlp.networking import Request
from yt_dlp.networking.exceptions import TransportError
from yt_dlp.utils import ExtractorError


# Owner decision 2026-12-07: some Bilibili media hosts answer 403 to this app's real name and serve the
# same public file to a browser. ONLY media-file requests (URLs returned by the public playback API) use
# this identity. Metadata/API and share-link requests keep StreamPocket's real name, signed in or not.
MEDIA_USER_AGENT = ('Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) '
                    'Chrome/142.0.0.0 Safari/537.36')


def media_headers(referer):
    return {'Referer': referer, 'User-Agent': MEDIA_USER_AGENT}


class BiliBiliIE(UpstreamBiliBiliIE, plugin_name='streampocket_public'):
    _VALID_URL = UpstreamBiliBiliIE._VALID_URL.replace(r'(?:www\.)?', r'(?:(?:www|m)\.)?')

    @staticmethod
    def _public_data(response, stage):
        code = response.get('code')
        if code in (-404, 62002):
            raise ExtractorError('Video not found or removed', expected=True)
        if code == -101:
            raise ExtractorError('Login required', expected=True)
        if code != 0:
            raise ExtractorError(f'Public {stage} access restricted: {code}', expected=True)
        if not isinstance(response.get('data'), dict):
            raise ExtractorError('Public response format changed', expected=True)
        return response['data']

    def _reachable_stream(self, stream, video_id, referer):
        # Only use complete URLs supplied by the successful public playback response.
        # Do not rewrite CDN hosts, signatures, access parameters, or authorization.
        candidates = [stream.get('baseUrl') or stream.get('base_url') or stream.get('url')]
        candidates += stream.get('backupUrl') or stream.get('backup_url') or []
        for address in dict.fromkeys(candidates):
            if not address or urlparse(address).scheme not in ('http', 'https'):
                continue
            response = self._request_webpage(Request(address, headers={
                **media_headers(referer), 'Range': 'bytes=0-0',
            }), video_id, note=False, errnote='Public media endpoint unavailable', fatal=False)
            if response is False:
                continue
            try:
                if response.status not in (200, 206):
                    continue
                content_type = response.headers.get('Content-Type', '').lower()
                if 'text/' in content_type or 'json' in content_type or not response.read(1):
                    continue
                return {**stream, 'baseUrl': address, 'base_url': address, 'url': address}
            except (TransportError, OSError):
                continue
            finally:
                response.close()
        return None

    def _reachable_playback(self, play, video_id, referer):
        dash = play.get('dash')
        if dash:
            dash = dict(dash)
            for key in ('video', 'audio'):
                dash[key] = [found for stream in dash.get(key) or []
                             if (found := self._reachable_stream(stream, video_id, referer))]
            if dash.get('dolby'):
                dash['dolby'] = {**dash['dolby'], 'audio': [found for stream in dash['dolby'].get('audio') or []
                    if (found := self._reachable_stream(stream, video_id, referer))]}
            if (dash.get('flac') or {}).get('audio'):
                dash['flac'] = {**dash['flac'], 'audio': self._reachable_stream(dash['flac']['audio'], video_id, referer)}
            # Do not offer video-only files when the source's audio endpoints fail.
            if play['dash'].get('audio') and not dash.get('audio'):
                raise ExtractorError('Public audio endpoints unavailable', expected=True)
            return {**play, 'dash': dash}
        if play.get('durl'):
            fragments = [self._reachable_stream(stream, video_id, referer) for stream in play['durl']]
            if not all(fragments):
                raise ExtractorError('Public media endpoints unavailable', expected=True)
            return {**play, 'durl': fragments}
        return play
    @staticmethod
    def _is_preview(play, expected):
        # The metadata API rounds to whole seconds, so short videos need an absolute tolerance.
        if play.get('is_preview'):
            return True
        duration = (play.get('timelength') or 0) / 1000
        return bool(expected) and duration < expected - max(2, expected * 0.03)

    def _real_extract(self, url):
        video_id, prefix = self._match_valid_url(url).group('id', 'prefix')
        query = {'bvid': 'BV' + video_id} if prefix.upper() == 'BV' else {'aid': video_id}
        response = self._download_json('https://api.bilibili.com/x/web-interface/view', video_id,
                                       headers=self._HEADERS, query=query)
        data = self._public_data(response, 'metadata')
        if data.get('is_upower_exclusive') or data.get('rights', {}).get('pay'):
            raise ExtractorError('Login or paid access required; unsupported', expected=True)
        if data.get('rights', {}).get('is_stein_gate'):
            raise ExtractorError('Interactive Bilibili video is not supported by the public fallback', expected=True)
        bvid = data['bvid']
        pages = data.get('pages') or [{'page': 1, 'cid': data['cid'], 'duration': data.get('duration')}]
        raw_part = parse_qs(urlparse(url).query).get('p', ['0'])[0]
        if not raw_part.isdigit():
            raise ExtractorError('Requested part not found', expected=True)
        part = int(raw_part)
        canonical = f'https://www.bilibili.com/video/{bvid}'
        if len(pages) > 1 and part == 0 and self._yes_playlist(bvid, bvid):
            return self.playlist_result([
                self.url_result(f'{canonical}?p={p["page"]}', BiliBiliIE,
                                video_title=f'{data["title"]} P{p["page"]} {p.get("part", "")}')
                for p in pages], bvid, data['title'])
        part = part or 1
        page = next((p for p in pages if p['page'] == part), None)
        if not page:
            raise ExtractorError('Requested part not found', expected=True)
        play = self._download_json('https://api.bilibili.com/x/player/playurl', bvid,
                                  headers={'Referer': canonical},
                                  query={'bvid': bvid, 'cid': page['cid'], 'qn': 127, 'fnval': 4048, 'fourk': 1})
        play = self._public_data(play, 'playback')
        duration = play.get('timelength', 0) / 1000
        expected = page.get('duration') or data.get('duration') or 0
        if self._is_preview(play, expected):
            raise ExtractorError('Only a restricted preview is available; login required', expected=True)
        formats = self.extract_formats(self._reachable_playback(play, bvid, canonical))
        if not formats:
            raise ExtractorError('No public audiovisual formats; login may be required', expected=True)
        for fmt in formats:
            fmt['http_headers'] = media_headers(canonical)
        return {
            'id': f'{bvid}_p{part}', 'title': data['title'] + (f' P{part} {page.get("part", "")}' if len(pages) > 1 else ''),
            'webpage_url': f'{canonical}?p={part}', 'thumbnail': data.get('pic'),
            'uploader': data.get('owner', {}).get('name'), 'duration': duration,
            'formats': formats, 'http_headers': {'Referer': canonical},
        }


class BilibiliMobileLinkIE(InfoExtractor):
    # A distinct extractor is required: yt-dlp's lazy upstream dispatch retains its desktop regex.
    _VALID_URL = r'https?://m\.bilibili\.com/video/(?P<id>(?:BV|av)[A-Za-z0-9]+)(?:[/?#]|$)'

    def _real_extract(self, url):
        canonical = f'https://www.bilibili.com/video/{self._match_id(url)}'
        part = parse_qs(urlparse(url).query).get('p', [''])[0]
        if part:
            if not part.isdigit() or int(part) < 1:
                raise ExtractorError('Requested part not found', expected=True)
            canonical += f'?p={part}'
        return self.url_result(canonical, BiliBiliIE)


def upstream_destination(target):
    """Canonical URL if a bundled Bilibili extractor supports this non-video page, otherwise None."""
    parsed = urlparse(target)
    host = (parsed.hostname or '').lower()
    if parsed.scheme not in ('http', 'https') or not (host == 'bilibili.com' or host.endswith('.bilibili.com')):
        return None
    if host in ('bilibili.com', 'm.bilibili.com'):
        host = 'www.bilibili.com'
    path = re.sub(r'^/[a-z]{2}(?:-[A-Za-z]{2,4})?(?=/(?:bangumi|cheese|festival|list|medialist)/)', '', parsed.path)
    # Keep only parameters that select content; drop share tracking and account identifiers.
    query = urlencode({k: v[0] for k, v in parse_qs(parsed.query).items() if k in ('bvid', 'oid', 'p', 'sid')})
    url = f'https://{host}{path}' + (f'?{query}' if query else '')
    # The plugin override replaces BiliBiliIE inside the upstream module, so do not filter by __module__.
    supported = any(isinstance(ie, type) and issubclass(ie, InfoExtractor)
                    and getattr(ie, '_VALID_URL', None) and ie.suitable(url) for ie in list(vars(upstream).values()))
    return url if supported else None


class BilibiliShortLinkIE(InfoExtractor):
    """Resolve ordinary public redirects before the generic HTML extractor sees the mobile page."""
    _VALID_URL = r'https?://(?:www\.)?b23\.tv/(?P<id>[a-zA-Z0-9]+)(?:[/?#]|$)'

    def _real_extract(self, url):
        response = self._request_webpage(url, self._match_id(url), note='Resolving Bilibili share link')
        try:
            target = response.url
        finally:
            response.close()
        parsed = urlparse(target)
        main_site = parsed.scheme in ('http', 'https') and parsed.hostname in ('www.bilibili.com', 'm.bilibili.com', 'bilibili.com')
        match = main_site and re.fullmatch(r'(?:/[a-z]{2}(?:-[A-Za-z]{2,4})?)?/video/((?:BV|av)[A-Za-z0-9]+)/?', parsed.path)
        if not match:
            other = upstream_destination(target)
            if other:
                return self.url_result(other)
            raise ExtractorError('Unsupported Bilibili share destination', expected=True)
        canonical = f'https://www.bilibili.com/video/{match[1]}'
        part = parse_qs(parsed.query).get('p', [''])[0]
        if part.isdigit() and int(part) > 0:
            canonical += f'?p={part}'
        return self.url_result(canonical, BiliBiliIE)


class BilibiliLocaleLinkIE(InfoExtractor):
    """Localized web paths such as /zh-Hans/video/BV... are not matched by the upstream regex."""
    _VALID_URL = r'https?://(?:(?:www|m)\.)?bilibili\.com/[a-z]{2}(?:-[A-Za-z]{2,4})?/video/(?P<id>(?:BV|av)[A-Za-z0-9]+)(?:[/?#]|$)'

    def _real_extract(self, url):
        canonical = f'https://www.bilibili.com/video/{self._match_id(url)}'
        part = parse_qs(urlparse(url).query).get('p', [''])[0]
        if part:
            if not part.isdigit() or int(part) < 1:
                raise ExtractorError('Requested part not found', expected=True)
            canonical += f'?p={part}'
        return self.url_result(canonical, BiliBiliIE)
