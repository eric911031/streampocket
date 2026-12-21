(() => {
    // Only media elements and the page's own media JSON. No inputs, cookies, storage or JS bridge.
    // TARGET_ID (digits or null) is a parameter supplied by BrowserMedia.scriptCall from the first video URL
    // the page landed on. Evaluated repeatedly in the same page; must not declare globals.
    const target = (typeof TARGET_ID === 'string' && /^[0-9]{5,25}$/.test(TARGET_ID)) ? TARGET_ID : null;
    const out = value => JSON.stringify(value);
    if (location.search.includes('show_story_unavailable')) return out({error: 'STORY_UNAVAILABLE'});
    const path = location.pathname;
    if (/^\/(checkpoint|two_step_verification)(\/|$)/.test(path)) return out({waiting: true, reason: 'verification'});
    if (/^\/(login|login\.php|accounts\/login)(\/|$)/.test(path)) return out({waiting: true, reason: 'login'});

    const idFromUrl = value => {
        try {
            const u = new URL(value, location.href);
            const m = u.pathname.match(/\/(?:reel|reels)\/([0-9]{5,25})(?:\/|$)/) ||
                u.pathname.match(/\/videos\/(?:[^/]+\/)?([0-9]{5,25})(?:\/|$)/);
            if (m) return m[1];
            if (/^\/(watch\/?|video\.php|watch\/live\/?)$/.test(u.pathname)) {
                const v = u.searchParams.get('v');
                if (v && /^[0-9]{5,25}$/.test(v)) return v;
            }
        } catch (_) {}
        return null;
    };
    const https = value => typeof value === 'string' && /^https:\/\//.test(value);
    const origin = value => { try { const u = new URL(value); return u.origin + u.pathname; } catch (_) { return ''; } };

    // Pick the video actually shown: at least half inside the viewport, playing first, then largest.
    const vw = window.innerWidth, vh = window.innerHeight;
    const shown = Array.from(document.querySelectorAll('video')).map(v => {
        const r = v.getBoundingClientRect();
        const w = Math.max(0, Math.min(r.right, vw) - Math.max(r.left, 0));
        const h = Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
        const full = r.width * r.height;
        return {v, area: w * h, ratio: full > 0 ? (w * h) / full : 0, playing: !v.paused && v.currentTime > 0};
    }).filter(x => x.ratio >= 0.5 && x.v.readyState >= 1)
        .sort((a, b) => (b.playing - a.playing) || (b.area - a.area));
    const video = shown.length ? shown[0].v : null;
    if (video && video.mediaKeys) return out({error: 'DRM'});
    const current = video ? (video.currentSrc || '') : '';
    const pageId = idFromUrl(location.href);
    // When the Reels viewer has scrolled to a neighbour, the shown <video> is not the requested one.
    const shownIsTarget = !target || pageId === target;

    // ---- Page JSON ----
    const roots = [];
    for (const script of document.querySelectorAll('script[type="application/json"]')) {
        const text = script.textContent;
        if (!text || text.length > 4000000) continue;
        if (!/playable_url|browser_native_|progressive_url|manifest_xml|dash_manifest/.test(text)) continue;
        try { roots.push(JSON.parse(text)); } catch (_) {}
    }
    const idOf = o => {
        for (const k of ['videoId', 'video_id', 'id']) {
            const value = o[k];
            if ((typeof value === 'string' || typeof value === 'number') && /^[0-9]{5,25}$/.test(String(value))) return String(value);
        }
        return null;
    };
    const mediaKeys = ['browser_native_hd_url', 'browser_native_sd_url', 'playable_url_quality_hd', 'playable_url'];
    const hasMedia = o => mediaKeys.some(k => https(o[k])) || Array.isArray(o.progressive_urls) ||
        Array.isArray(o.dash_manifests) || typeof o.dash_manifest === 'string' || typeof o.manifest_xml === 'string';

    // Group media-bearing objects by the nearest enclosing video id.
    const byId = new Map();
    let visited = 0;
    function walk(o, owner, depth) {
        if (!o || typeof o !== 'object' || depth > 60 || ++visited > 200000) return;
        const id = Array.isArray(o) ? null : idOf(o);
        const here = id || owner;
        if (!Array.isArray(o) && here && hasMedia(o)) {
            if (!byId.has(here)) byId.set(here, []);
            byId.get(here).push(o);
        }
        for (const v of Object.values(o)) if (v && typeof v === 'object') walk(v, here, depth + 1);
    }
    roots.forEach(r => walk(r, null, 0));

    let chosenId = target;
    if (!chosenId && https(current)) {
        // Legacy path (no id in URL, e.g. group permalink): the JSON entry that holds the playing source.
        for (const [id, list] of byId) if (list.some(o => mediaKeys.some(k => origin(o[k]) === origin(current)))) { chosenId = id; break; }
    }
    if (!chosenId && video) {
        const holder = video.closest('[data-video-id]');
        const value = holder && holder.getAttribute('data-video-id');
        if (value && byId.has(value)) chosenId = value;
    }
    if (!chosenId && byId.size === 1) chosenId = byId.keys().next().value;

    const formats = [];
    const seen = new Set();
    const add = f => {
        if (!https(f.url) || seen.has(origin(f.url)) || formats.length >= 14) return;
        seen.add(origin(f.url)); formats.push(f);
    };
    let duration = null;
    const parseIso = text => {
        const m = /^PT(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(\d+(?:\.\d+)?)S)?$/.exec(text || '');
        return m ? (+(m[1] || 0)) * 3600 + (+(m[2] || 0)) * 60 + (+(m[3] || 0)) : null;
    };
    const num = value => { const n = Number(value); return Number.isFinite(n) && n > 0 ? n : null; };
    const dash = {video: [], audio: []};
    function parseManifest(xml) {
        if (typeof xml !== 'string' || xml.length > 2000000) return;
        if (/^%3C/i.test(xml)) { try { xml = decodeURIComponent(xml.replace(/\+/g, ' ')); } catch (_) { return; } }
        const doc = new DOMParser().parseFromString(xml, 'application/xml');
        if (doc.getElementsByTagName('parsererror').length) return;
        const mpd = doc.documentElement;
        const total = parseIso(mpd.getAttribute('mediaPresentationDuration'));
        if (total && !duration) duration = total;
        for (const set of mpd.getElementsByTagName('AdaptationSet')) {
            for (const rep of set.getElementsByTagName('Representation')) {
                const attr = k => rep.getAttribute(k) || set.getAttribute(k) || '';
                const base = rep.getElementsByTagName('BaseURL')[0];
                const url = base ? base.textContent.trim() : '';
                // Only single-file representations; segment templates are not supported here.
                if (!https(url) || rep.getElementsByTagName('SegmentTemplate').length || set.getElementsByTagName('SegmentTemplate').length) continue;
                const mime = attr('mimeType'), codecs = attr('codecs');
                const entry = {url, codecs, bandwidth: num(attr('bandwidth')), width: num(attr('width')),
                    height: num(attr('height')), fps: num(eval0(attr('frameRate'))), label: attr('FBQualityLabel')};
                if (/^video\//.test(mime) && entry.height) dash.video.push(entry);
                else if (/^audio\//.test(mime)) dash.audio.push(entry);
            }
        }
    }
    function eval0(rate) {
        const m = /^(\d+)(?:\/(\d+))?$/.exec(rate || '');
        return m ? (+m[1]) / (+(m[2] || 1)) : null;
    }
    function harvest(o) {
        const legacy = [['browser_native_hd_url', 'browser-hd'], ['playable_url_quality_hd', 'browser-hd'],
            ['browser_native_sd_url', 'browser-sd'], ['playable_url', 'browser-sd']];
        for (const [k, id] of legacy) if (https(o[k]) && !/\.mpd(\?|$)/.test(o[k]))
            add({format_id: id + '-' + formats.length, url: o[k], ext: 'mp4', format_note: '登入網頁提供的來源'});
        for (const p of (Array.isArray(o.progressive_urls) ? o.progressive_urls : [])) {
            if (!p || !https(p.progressive_url)) continue;
            const q = String((p.metadata && p.metadata.quality) || 'p').toLowerCase().replace(/[^a-z0-9]/g, '');
            add({format_id: 'browser-' + q + '-' + formats.length, url: p.progressive_url, ext: 'mp4', format_note: '登入網頁提供的來源'});
        }
        if (Array.isArray(o.dash_manifests)) o.dash_manifests.forEach(m => m && parseManifest(m.manifest_xml));
        parseManifest(o.dash_manifest || o.manifest_xml);
        if (!duration) duration = num(o.playable_duration_in_ms) ? o.playable_duration_in_ms / 1000 : num(o.length_in_second);
    }
    if (chosenId && byId.has(chosenId)) byId.get(chosenId).forEach(harvest);

    // DASH: video-only + audio-only; the engine merges them with ffmpeg and validates audio/duration.
    const videos = dash.video.filter((v, i, all) => all.findIndex(x => x.url === v.url) === i)
        .sort((a, b) => (b.height - a.height) || ((b.bandwidth || 0) - (a.bandwidth || 0))).slice(0, 6);
    const audios = dash.audio.filter((v, i, all) => all.findIndex(x => x.url === v.url) === i)
        .sort((a, b) => (b.bandwidth || 0) - (a.bandwidth || 0)).slice(0, 2);
    if (audios.length) {
        videos.forEach((v, i) => add({format_id: 'browser-dash-v' + i, url: v.url, ext: 'mp4', vcodec: v.codecs || 'unknown',
            acodec: 'none', width: v.width, height: v.height, fps: v.fps, tbr: v.bandwidth ? v.bandwidth / 1000 : null,
            format_note: 'DASH 影像' + (v.label ? ' ' + v.label : '')}));
        audios.forEach((a, i) => add({format_id: 'browser-dash-a' + i, url: a.url, ext: 'm4a', vcodec: 'none',
            acodec: a.codecs || 'mp4a', tbr: a.bandwidth ? a.bandwidth / 1000 : null, format_note: 'DASH 音訊'}));
    }

    // The direct source actually playing, when it is the requested video.
    if (video && shownIsTarget && https(current) && (!chosenId || !target || chosenId === target))
        add({format_id: 'browser-current', url: current, ext: 'mp4', format_note: '登入網頁目前提供的來源'});
    if (!duration && video && shownIsTarget && Number.isFinite(video.duration)) duration = video.duration;

    if (formats.length) return out({page: location.href, id: chosenId || pageId || null, title: document.title,
        duration, thumbnail: video && shownIsTarget ? video.poster : '', formats});

    if (!video) return out({waiting: true, reason: 'no_video'});
    if (!shownIsTarget) return out({waiting: true, reason: 'other_reel'});
    // Streaming-only (MSE) playback without a downloadable address. LoginActivity stops early
    // when this state persists, instead of waiting for the full timeout.
    if (/^blob:/.test(current)) return out({waiting: true, reason: chosenId ? 'blob_no_json' : 'blob_unknown_target'});
    return out({waiting: true, reason: 'no_source'});
})()
