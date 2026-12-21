"""Offline fixtures for app/src/main/assets/browser_media.js in headless Chrome.

Serves synthetic pages from 127.0.0.1 only (no network, no real site data) and checks how the
script picks the requested video in a Reels viewer with preloaded neighbours, blob (MSE) playback,
DASH manifests, progressive URLs and the legacy direct-source path.
Usage: python scripts/test_browser_media.py [path-to-chrome]
"""
import functools
import http.server
import json
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / 'app/src/main/assets/browser_media.js').read_text(encoding='utf-8')
CHROME = next((p for p in (sys.argv[1:2] + [
    r'C:\Program Files\Google\Chrome\Application\chrome.exe',
    r'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
    '/opt/pw-browsers/chromium', shutil.which('chromium') or '', shutil.which('google-chrome') or '']) if p and os.path.exists(p)), None)

T, N1, N2 = '100000000000003', '2233445566778899', '9988776655443322'
CDN = 'https://video.xx.fbcdn.net/v/t42/'


def manifest(prefix, duration='PT21.4S'):
    return (f'<?xml version="1.0"?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" mediaPresentationDuration="{duration}">'
            '<Period><AdaptationSet mimeType="video/mp4">'
            f'<Representation id="1" codecs="avc1.64001F" width="540" height="960" bandwidth="700000" frameRate="30" FBQualityLabel="540p"><BaseURL>{CDN}{prefix}-540.mp4?oh=a&amp;oe=b</BaseURL><SegmentBase indexRange="800-900"/></Representation>'
            f'<Representation id="2" codecs="avc1.640028" width="720" height="1280" bandwidth="1500000" frameRate="30" FBQualityLabel="720p"><BaseURL>{CDN}{prefix}-720.mp4?oh=c</BaseURL><SegmentBase indexRange="800-900"/></Representation>'
            '</AdaptationSet><AdaptationSet mimeType="audio/mp4">'
            f'<Representation id="3" codecs="mp4a.40.5" bandwidth="64000"><BaseURL>{CDN}{prefix}-audio.mp4?oh=d</BaseURL><SegmentBase indexRange="700-800"/></Representation>'
            '</AdaptationSet></Period></MPD>')


def reel_json(video_id, xml=None, progressive=None):
    video = {'__typename': 'Video', 'id': video_id, 'videoDeliveryLegacyFields': {'id': video_id}}
    if xml:
        video['videoDeliveryResponseFragment'] = {'videoDeliveryResponseResult': {'dash_manifests': [{'manifest_xml': xml}]}}
    if progressive:
        video['videoDeliveryResponseFragment'] = {'videoDeliveryResponseResult': {'progressive_urls': progressive}}
    return {'require': [['RelayPrefetchedStreamCache', 'next', [], [{'__bbox': {'result': {'data': {
        'video': {'creation_story': {'short_form_video_context': {'playback_video': video}}}}}}}]]]}


def page(videos, scripts, target):
    blocks = ''.join(f'<script type="application/json" data-sjs>{json.dumps(s).replace("</", "<\\/")}</script>' for s in scripts)
    fakes = json.dumps(videos)
    return f'''<!doctype html><html><head><title>Reel fixture</title></head><body>{blocks}<pre id="out"></pre>
<div id="host"></div><script>
for (const o of {fakes}) {{
  const v = document.createElement('video');
  if (o.holder) {{ const d = document.createElement('div'); d.setAttribute('data-video-id', o.holder); d.appendChild(v); host.appendChild(d); }} else host.appendChild(v);
  const vals = {{currentSrc: o.src, readyState: o.ready ?? 4, paused: !o.playing, currentTime: o.playing ? 3 : 0, duration: o.duration ?? NaN, mediaKeys: null, poster: ''}};
  for (const [k, val] of Object.entries(vals)) Object.defineProperty(v, k, {{get: () => val}});
  v.getBoundingClientRect = () => ({{left: 0, top: o.top, right: o.w ?? 400, bottom: o.top + (o.h ?? 700), width: o.w ?? 400, height: o.h ?? 700}});
}}
// Same call shape as BrowserMedia.scriptCall, run as classic scripts in the same page several times,
// like WebView.evaluateJavascript on each poll (top-level const/let would persist between runs).
window.__results = []; window.__errors = [];
window.addEventListener('error', e => window.__errors.push(String(e.message)));
const call = {json.dumps(script_call(target))};
const split = call.startsWith('const ') ? call.indexOf(';\\n') + 2 : 0;  // a leading declaration stays top-level
for (let i = 0; i < 3; i++) {{
  const s = document.createElement('script');
  s.textContent = call.slice(0, split) + 'window.__results.push(' + call.slice(split) + ');';
  document.body.appendChild(s);
}}
const r = window.__results;
document.getElementById('out').textContent = (r.length === 3 && r.every(x => x === r[0]) && !window.__errors.length) ? r[0] :
  JSON.stringify({{inconsistent: r.length, errors: window.__errors}});
</script></body></html>'''


def script_call(target):
    """Mirror of BrowserMedia.scriptCall (Kotlin)."""
    body = SCRIPT.strip()
    if body.endswith(';'):
        body = body[:-1]
    arg = f'"{target}"' if target and target.isdigit() and 5 <= len(target) <= 25 else 'null'
    return f'((TARGET_ID) => {body})({arg})'


class Fixtures:
    def __init__(self):
        self.dir = Path(tempfile.mkdtemp(prefix='browser-media-'))
        class Quiet(http.server.SimpleHTTPRequestHandler):
            def log_message(self, *args): pass
        handler = functools.partial(Quiet, directory=str(self.dir))
        self.server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def run(self, path, html):
        target = self.dir / path.strip('/') / 'index.html'
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(html, encoding='utf-8')
        url = f'http://127.0.0.1:{self.server.server_port}/{path.strip("/")}/'
        profile = tempfile.mkdtemp(prefix='chrome-profile-')
        try:
            dom = subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--no-first-run', f'--user-data-dir={profile}',
                                  '--window-size=412,915', '--virtual-time-budget=3000', '--dump-dom', url],
                                 capture_output=True, text=True, encoding='utf-8', timeout=90).stdout
        finally:
            shutil.rmtree(profile, ignore_errors=True)
        start = dom.index('<pre id="out">') + len('<pre id="out">')
        import html as h
        return json.loads(h.unescape(dom[start:dom.index('</pre>', start)]))

    def close(self):
        self.server.shutdown(); shutil.rmtree(self.dir, ignore_errors=True)


@unittest.skipIf(CHROME is None, 'Chrome/Chromium not found')
class BrowserMediaScriptTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls): cls.f = Fixtures()

    @classmethod
    def tearDownClass(cls): cls.f.close()

    viewer = [{'src': 'blob:https://www.facebook.com/aaaa', 'top': 100, 'playing': True},
              {'src': 'blob:https://www.facebook.com/bbbb', 'top': 2000},   # preloaded below the viewport
              {'src': 'blob:https://www.facebook.com/cccc', 'top': 2800}]

    def test_reel_blob_uses_target_dash_not_neighbours(self):
        r = self.f.run(f'reel/{T}', page(self.viewer, [reel_json(N1, progressive=[{'progressive_url': CDN + 'n1.mp4', 'metadata': {'quality': 'HD'}}]),
                                                      reel_json(T, xml=manifest('t')), reel_json(N2, xml=manifest('n2'))], T))
        self.assertEqual(r['id'], T)
        ids = [f['format_id'] for f in r['formats']]
        self.assertEqual(ids, ['browser-dash-v0', 'browser-dash-v1', 'browser-dash-a0'])
        self.assertTrue(all('/t-' in f['url'] for f in r['formats']))
        self.assertEqual((r['formats'][0]['height'], r['formats'][0]['acodec'], r['formats'][0]['vcodec']), (1280, 'none', 'avc1.640028'))
        self.assertEqual((r['formats'][2]['ext'], r['formats'][2]['vcodec']), ('m4a', 'none'))
        self.assertAlmostEqual(r['duration'], 21.4)
        self.assertNotIn('&amp;', r['formats'][1]['url'])

    def test_reel_progressive_urls_for_target(self):
        r = self.f.run(f'reel/{T}/p', page(self.viewer, [reel_json(T, progressive=[
            {'progressive_url': CDN + 't-hd.mp4', 'metadata': {'quality': 'HD'}}, {'progressive_url': CDN + 't-sd.mp4', 'metadata': {'quality': 'SD'}}])], T))
        self.assertEqual([f['format_id'] for f in r['formats']], ['browser-hd-0', 'browser-sd-1'])

    def test_blob_without_target_data_waits_with_reason(self):
        r = self.f.run(f'reel/{T}/nodata', page(self.viewer, [reel_json(N1, xml=manifest('n1'))], T))
        self.assertEqual(r, {'waiting': True, 'reason': 'blob_no_json'})

    def test_scrolled_to_neighbour_is_not_accepted(self):
        r = self.f.run(f'reel/{N1}', page([{'src': CDN + 'n1-direct.mp4', 'top': 100, 'playing': True}], [], T))
        self.assertEqual(r, {'waiting': True, 'reason': 'other_reel'})

    def test_legacy_direct_source_with_matching_json(self):
        legacy = {'video': {'id': '3141592653589', 'browser_native_hd_url': CDN + 'cur.mp4?x=1', 'browser_native_sd_url': CDN + 'sd.mp4'}}
        other = {'video': {'id': '2718281828459', 'browser_native_hd_url': CDN + 'other.mp4'}}
        r = self.f.run('groups/1/permalink/2', page([{'src': CDN + 'cur.mp4?x=2', 'top': 50, 'playing': True, 'duration': 23.6}], [other, legacy], None))
        self.assertEqual([f['url'] for f in r['formats']], [CDN + 'cur.mp4?x=1', CDN + 'sd.mp4'])
        self.assertEqual(r['id'], '3141592653589'); self.assertAlmostEqual(r['duration'], 23.6)

    def test_direct_source_without_json_still_works(self):
        r = self.f.run('stories/someone/123456789', page([{'src': CDN + 'story.mp4', 'top': 0, 'playing': True, 'duration': 5}], [], None))
        self.assertEqual([f['format_id'] for f in r['formats']], ['browser-current'])

    def test_only_offscreen_videos_wait(self):
        r = self.f.run(f'reel/{T}/offscreen', page([{'src': CDN + 'x.mp4', 'top': 1500}], [], T))
        self.assertEqual(r, {'waiting': True, 'reason': 'no_video'})

    def test_login_and_verification_pages_report_reason(self):
        self.assertEqual(self.f.run('login', page([], [], None)), {'waiting': True, 'reason': 'login'})
        self.assertEqual(self.f.run('checkpoint/1', page([], [], None)), {'waiting': True, 'reason': 'verification'})

    def test_blob_unknown_target_uses_data_video_id(self):
        videos = [{'src': 'blob:https://www.facebook.com/dddd', 'top': 100, 'playing': True, 'holder': N2}]
        r = self.f.run('groups/9/permalink/8', page(videos, [reel_json(N1, xml=manifest('n1')), reel_json(N2, xml=manifest('n2'))], None))
        self.assertEqual(r['id'], N2); self.assertTrue(all('/n2-' in f['url'] for f in r['formats']))

    def test_url_encoded_manifest_is_parsed(self):
        from urllib.parse import quote_plus
        r = self.f.run(f'reel/{T}/enc', page(self.viewer, [reel_json(T, xml=quote_plus(manifest('t')))], T))
        self.assertEqual(len(r['formats']), 3)


if __name__ == '__main__':
    unittest.main(argv=sys.argv[:1])
