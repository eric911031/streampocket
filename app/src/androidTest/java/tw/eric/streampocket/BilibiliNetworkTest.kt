package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.io.File

/** Bounded public connectivity diagnostics; no cookies, proxies, or request identity spoofing. */
@RunWith(AndroidJUnit4::class)
class BilibiliNetworkTest {
    @Test fun nativeRequests() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LocalEngine(context).initialize()
        val base = File(context.noBackupFilesDir, "youtubedl-android")
        val python = File(base, "packages/python/usr")
        val code = """
import sys, json
from urllib.parse import urlparse
sys.path.insert(0, sys.argv[1])
from yt_dlp import YoutubeDL
from yt_dlp.networking import Request
results = []
for agent in [None, 'StreamPocket/0.1.2 (Android)']:
    row = {'agent': 'engine default' if agent is None else agent}
    try:
        with YoutubeDL({'quiet': True, 'socket_timeout': 15}) as ydl:
            headers = {'Referer': 'https://www.bilibili.com/'}
            if agent: headers['User-Agent'] = agent
            with ydl.urlopen(Request('https://api.bilibili.com/x/web-interface/view?bvid=BV1Syno6wE9U', headers=headers)) as response:
                data = json.load(response)
                row['status'] = response.status
                row['apiCode'] = data.get('code')
                cid = data.get('data', {}).get('cid')
                if cid:
                    row['stage'] = 'playback'
                    with ydl.urlopen(Request(f'https://api.bilibili.com/x/player/playurl?bvid=BV1Syno6wE9U&cid={cid}&qn=127&fnval=4048&fourk=1', headers=headers)) as play:
                        p = json.load(play)
                        row['playStatus'] = play.status
                        row['playCode'] = p.get('code')
                        row['videoCount'] = len(p.get('data', {}).get('dash', {}).get('video', []))
                        streams = p.get('data', {}).get('dash', {})
                        row['mediaRequests'] = []
                        for kind in ['video', 'audio']:
                            stream = streams.get(kind, [])[-1]
                            addresses = [stream.get('baseUrl') or stream.get('base_url')] + (stream.get('backupUrl') or stream.get('backup_url') or [])
                            for address in addresses[:3]:
                                u = urlparse(address)
                                check = {'kind': kind, 'scheme': u.scheme, 'host': u.hostname}
                                try:
                                    with ydl.urlopen(Request(address, headers={**headers, 'Range': 'bytes=0-1023'})) as media:
                                        check['status'] = media.status
                                        check['received'] = len(media.read(1024))
                                except Exception as e:
                                    check['error'] = type(e).__name__
                                    check['status'] = getattr(e, 'status', None)
                                row['mediaRequests'].append(check)
    except Exception as e:
        row['error'] = type(e).__name__
        row['httpStatus'] = getattr(e, 'status', None)
    results.append(row)
print(json.dumps({'results': results}))
""".trimIndent()
        val process = ProcessBuilder(File(context.applicationInfo.nativeLibraryDir, "libpython.so").path,
            "-c", code, File(base, "yt-dlp/yt-dlp").path).apply {
            environment().putAll(mapOf("LD_LIBRARY_PATH" to "$python/lib:${base}/packages/ffmpeg/usr/lib",
                "SSL_CERT_FILE" to "$python/etc/tls/cert.pem", "PYTHONHOME" to python.path,
                "HOME" to context.noBackupFilesDir.path, "TMPDIR" to context.cacheDir.path))
        }.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "Native diagnostic failed" }
        PlatformTest.save(context, "Bilibili-NativeNetwork", JSONObject(output))
    }
    @Test fun locateFailure() {
        val results = JSONArray()
        val urls = listOf("https://b23.tv/Wn2zqjO", "https://www.bilibili.com/video/BV13x41117TL", "https://api.bilibili.com/x/web-interface/view?bvid=BV13x41117TL")
        for (initial in urls) {
            var url = URL(initial)
            val result = JSONObject().put("initial", initial)
            val hops = JSONArray()
            try {
                for (i in 0..4) {
                    val connection = url.openConnection() as HttpURLConnection
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 15000; connection.readTimeout = 15000
                    try {
                        val status = connection.responseCode
                        val hop = JSONObject().put("host", url.host).put("path", url.path).put("status", status)
                        hops.put(hop)
                        if (status in 300..399) {
                            val next = URL(url, connection.getHeaderField("Location") ?: break)
                            if (next.protocol != "https") break
                            url = next
                        } else {
                            val body = (if (status >= 400) connection.errorStream else connection.inputStream)?.bufferedReader()?.use { it.readText().take(1000000) }.orEmpty()
                            hop.put("initialState", body.contains("__INITIAL_STATE__"))
                                .put("nextData", body.contains("__NEXT_DATA__"))
                                .put("securityPage", body.contains("security policy", true) || body.contains("请求被拦截"))
                            if (url.host == "api.bilibili.com") runCatching { JSONObject(body) }.getOrNull()?.let {
                                hop.put("apiCode", it.optInt("code", -999))
                                hop.put("hasData", it.optJSONObject("data") != null)
                            }
                            break
                        }
                    } finally { connection.disconnect() }
                }
            } catch (e: Exception) { result.put("error", e.javaClass.simpleName) }
            results.put(result.put("hops", hops))
        }
        PlatformTest.save(InstrumentationRegistry.getInstrumentation().targetContext, "Bilibili-Network", JSONObject().put("results", results))
    }
}
