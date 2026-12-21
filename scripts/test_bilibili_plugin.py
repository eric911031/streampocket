"""Offline failure-path regression against the exact bundled yt-dlp runtime."""
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock

ROOT = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT / 'app/src/main/res/raw/ytdlp'), str(ROOT / 'plugins')]
from yt_dlp_plugins.extractor.bilibili_public import BiliBiliIE, BilibiliShortLinkIE, BilibiliMobileLinkIE, BilibiliLocaleLinkIE, MEDIA_USER_AGENT
from yt_dlp.utils import ExtractorError


def response(url='https://m.bilibili.com/video/BV1Syno6wE9U?p=2&share_source=copy', content_type='video/mp4'):
    return Mock(url=url, status=206, headers={'Content-Type': content_type}, read=Mock(return_value=b'\0'))


class BilibiliPluginTest(unittest.TestCase):
    def test_mobile_url_uses_bilibili_extractor(self):
        self.assertTrue(BiliBiliIE.suitable('https://m.bilibili.com/video/BV1Syno6wE9U?p=2'))
        self.assertFalse(BiliBiliIE.suitable('https://bilibili.com.example.org/video/BV1Syno6wE9U'))

    def test_localized_web_path_dispatches_to_canonical_video(self):
        url = 'https://www.bilibili.com/zh-Hans/video/BV1KHymzzEVz/?share_source=copy_web&vd_source=027bd9ee68990602600799a746cb412e'
        self.assertTrue(BilibiliLocaleLinkIE.suitable(url))
        self.assertFalse(BilibiliLocaleLinkIE.suitable('https://bilibili.com.example.org/zh-Hans/video/BV1KHymzzEVz'))
        ie = BilibiliLocaleLinkIE()
        self.assertEqual(ie._real_extract(url)['url'], 'https://www.bilibili.com/video/BV1KHymzzEVz')
        self.assertEqual(ie._real_extract('https://www.bilibili.com/zh-Hant/video/BV1KHymzzEVz?p=3')['url'],
                         'https://www.bilibili.com/video/BV1KHymzzEVz?p=3')

    def test_short_link_to_localized_path_is_accepted(self):
        ie = BilibiliShortLinkIE()
        ie._request_webpage = Mock(return_value=response('https://www.bilibili.com/zh-Hans/video/BV1KHymzzEVz/?share_source=copy'))
        self.assertEqual(ie._real_extract('https://b23.tv/Wn2zqjO')['url'], 'https://www.bilibili.com/video/BV1KHymzzEVz')

    def test_mobile_dispatch_preserves_part(self):
        ie = BilibiliMobileLinkIE()
        self.assertEqual(ie._real_extract('https://m.bilibili.com/video/BV1Syno6wE9U?p=2')['url'],
                         'https://www.bilibili.com/video/BV1Syno6wE9U?p=2')
        with self.assertRaises(ExtractorError):
            ie._real_extract('https://m.bilibili.com/video/BV1Syno6wE9U?p=oops')

    def test_api_error_reason_is_preserved(self):
        for code, reason in [(-404, 'not found'), (-101, 'Login'), (-403, 'restricted')]:
            with self.assertRaisesRegex(ExtractorError, reason):
                BiliBiliIE._public_data({'code': code}, 'metadata')

    def test_null_optional_audio_does_not_break_regular_audio(self):
        ie = BiliBiliIE()
        ie._reachable_stream = Mock(side_effect=lambda stream, *_: stream)
        result = ie._reachable_playback({'dash': {'video': [{'id': 32}], 'audio': [{'id': 30232}],
                                                'flac': None, 'dolby': None}}, 'BV123', '')
        self.assertEqual(len(result['dash']['audio']), 1)

    def test_redirect_preserves_part_and_discards_tracking(self):
        ie = BilibiliShortLinkIE()
        result = response()
        ie._request_webpage = Mock(return_value=result)
        self.assertEqual(ie._real_extract('https://b23.tv/Wn2zqjO')['url'],
                         'https://www.bilibili.com/video/BV1Syno6wE9U?p=2')
        result.close.assert_called_once()

    def test_short_link_hands_other_supported_pages_to_upstream(self):
        ie = BilibiliShortLinkIE()
        for target, expected in [
            ('https://www.bilibili.com/bangumi/play/ep21495?share_source=copy&mid=1', 'https://www.bilibili.com/bangumi/play/ep21495'),
            ('https://m.bilibili.com/bangumi/play/ss26801?buvid=x', 'https://www.bilibili.com/bangumi/play/ss26801'),
            ('https://www.bilibili.com/zh-Hans/bangumi/play/ep21495', 'https://www.bilibili.com/bangumi/play/ep21495'),
            ('https://www.bilibili.com/festival/2023honkaiimpact3gala?bvid=BV1ay4y1d77f&mid=1', 'https://www.bilibili.com/festival/2023honkaiimpact3gala?bvid=BV1ay4y1d77f'),
            ('https://live.bilibili.com/196?share_source=copy', 'https://live.bilibili.com/196'),
        ]:
            ie._request_webpage = Mock(return_value=response(target))
            self.assertEqual(ie._real_extract('https://b23.tv/Wn2zqjO')['url'], expected)

    def test_short_link_still_rejects_unsupported_or_foreign_pages(self):
        ie = BilibiliShortLinkIE()
        for target in ('https://www.bilibili.com/blackboard/activity.html', 'https://bilibili.com.evil.org/bangumi/play/ep1',
                       'https://evil.org/?u=https://www.bilibili.com/bangumi/play/ep1', 'https://b23.tv/again'):
            ie._request_webpage = Mock(return_value=response(target))
            with self.assertRaises(ExtractorError):
                ie._real_extract('https://b23.tv/Wn2zqjO')

    def test_redirect_rejects_unrelated_destination(self):
        ie = BilibiliShortLinkIE()
        ie._request_webpage = Mock(return_value=response('https://bilibili.com.evil.org/video/BV123'))
        with self.assertRaises(ExtractorError):
            ie._real_extract('https://b23.tv/Wn2zqjO')

    def test_source_supplied_backup_keeps_signature_and_format(self):
        ie = BiliBiliIE()
        backup = 'https://backup.example.test/media?signature=unchanged'
        primary = 'https://primary.example.test/media?signature=original'
        ok = response()
        ie._request_webpage = Mock(side_effect=[False, ok])
        stream = {'id': 32, 'baseUrl': primary, 'backupUrl': [backup], 'height': 480}
        selected = ie._reachable_stream(stream, 'BV123', 'https://www.bilibili.com/')
        self.assertEqual(selected['baseUrl'], backup)
        self.assertEqual(selected['height'], 480)
        self.assertEqual(stream['baseUrl'], primary)
        self.assertEqual([call.args[0].url for call in ie._request_webpage.call_args_list], [primary, backup])
        ok.close.assert_called_once()

    def test_html_error_is_not_media(self):
        ie = BiliBiliIE()
        result = response(content_type='text/html')
        ie._request_webpage = Mock(return_value=result)
        self.assertIsNone(ie._reachable_stream({'baseUrl': 'https://cdn.example.test/a'}, 'BV123', 'https://www.bilibili.com/'))
        result.close.assert_called_once()

    def test_failed_audio_does_not_become_silent_video(self):
        ie = BiliBiliIE()
        ie._reachable_stream = Mock(side_effect=[{'id': 32}, None])
        with self.assertRaises(ExtractorError):
            ie._reachable_playback({'dash': {'video': [{'id': 32}], 'audio': [{'id': 30232}]}}, 'BV123', '')

    def test_failed_segment_rejects_incomplete_video(self):
        ie = BiliBiliIE()
        ie._reachable_stream = Mock(side_effect=[{'url': 'https://cdn.example.test/1'}, None])
        with self.assertRaises(ExtractorError):
            ie._reachable_playback({'durl': [{}, {}]}, 'BV123', '')

    def test_short_video_rounding_is_not_preview(self):
        self.assertFalse(BiliBiliIE._is_preview({'timelength': 21083, 'is_preview': None}, 22))
        self.assertFalse(BiliBiliIE._is_preview({'timelength': 595000}, 600))

    def test_genuine_preview_is_rejected(self):
        self.assertTrue(BiliBiliIE._is_preview({'timelength': 30000}, 600))
        self.assertTrue(BiliBiliIE._is_preview({'timelength': 600000, 'is_preview': 1}, 600))
        self.assertTrue(BiliBiliIE._is_preview({'timelength': 19000}, 22))

    def test_short_video_playback_reaches_formats(self):
        ie = BiliBiliIE()
        ie._download_json = Mock(side_effect=[
            {'code': 0, 'data': {'bvid': 'BV1KHymzzEVz', 'cid': 1, 'duration': 22, 'title': 'clip', 'rights': {}}},
            {'code': 0, 'data': {'timelength': 21083, 'is_preview': None, 'dash': {'video': [{'id': 64}], 'audio': [{'id': 30280}]}}},
        ])
        ie._reachable_playback = Mock(side_effect=lambda play, *_: play)
        ie.extract_formats = Mock(return_value=[{'format_id': '64'}])
        info = ie._real_extract('https://www.bilibili.com/video/BV1KHymzzEVz')
        self.assertEqual([f['format_id'] for f in info['formats']], ['64'])
        self.assertAlmostEqual(info['duration'], 21.083)

    def test_browser_identity_is_limited_to_media_files(self):
        ie = BiliBiliIE()
        ie._download_json = Mock(side_effect=[
            {'code': 0, 'data': {'bvid': 'BV1z6NPzgEsj', 'cid': 1, 'duration': 105, 'title': 'clip', 'rights': {}}},
            {'code': 0, 'data': {'timelength': 104170, 'dash': {
                'video': [{'id': 32, 'baseUrl': 'https://media.example.test/v'}],
                'audio': [{'id': 30216, 'baseUrl': 'https://media.example.test/a'}]}}},
        ])
        ie._request_webpage = Mock(side_effect=lambda *a, **k: response())
        ie.extract_formats = Mock(return_value=[{'format_id': '32'}, {'format_id': '30216'}])
        info = ie._real_extract('https://www.bilibili.com/video/BV1z6NPzgEsj')
        # API calls never override the User-Agent, so the app's real name from --user-agent applies.
        self.assertEqual(ie._download_json.call_count, 2)
        for call in ie._download_json.call_args_list:
            self.assertNotIn('user-agent', {k.lower() for k in call.kwargs['headers']})
        self.assertNotIn('User-Agent', info['http_headers'])
        self.assertEqual(ie._request_webpage.call_count, 2)
        for call in ie._request_webpage.call_args_list:
            self.assertEqual(call.args[0].headers['User-Agent'], MEDIA_USER_AGENT)
        for fmt in info['formats']:
            self.assertEqual(fmt['http_headers'], {'Referer': 'https://www.bilibili.com/video/BV1z6NPzgEsj', 'User-Agent': MEDIA_USER_AGENT})

    def test_share_link_resolution_keeps_app_identity(self):
        ie = BilibiliShortLinkIE()
        ie._request_webpage = Mock(return_value=response())
        ie._real_extract('https://b23.tv/Wn2zqjO')
        self.assertNotIn('headers', ie._request_webpage.call_args.kwargs)

    def test_engine_cookie_allowlist_matches_app(self):
        import ast, re
        kotlin = (ROOT / 'app/src/main/java/tw/eric/streampocket/Sessions.kt').read_text(encoding='utf-8')
        runner = (ROOT / 'app/src/main/assets/session_runner.py').read_text(encoding='utf-8')
        engine = ast.literal_eval(re.search(r'allowed = (\{.*?\n\})\[domain\]', runner, re.S)[1])
        app = {m[1]: set(re.findall(r'"([^"]+)"', m[2])) for m in re.finditer(
            r'[A-Z]+\("[^"]+", "([^"]+)", "https://[^"]+", setOf\([^)]*\),\s*setOf\(([^)]*)\)', kotlin)}
        self.assertEqual(set(engine), {'facebook.com', 'instagram.com', 'bilibili.com'})
        self.assertEqual(engine, app)
        self.assertNotIn('bili_jct', engine['bilibili.com'])

    def test_denied_metadata_never_requests_playback(self):
        ie = BiliBiliIE()
        ie._download_json = Mock(return_value={'code': -403})
        with self.assertRaises(ExtractorError):
            ie._real_extract('https://www.bilibili.com/video/BV1Syno6wE9U')
        ie._download_json.assert_called_once()


if __name__ == '__main__':
    unittest.main()
