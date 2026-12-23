// The app parses catalog HTML locally. Only this Worker contacts the source.
// Only original CDN files in a recognized release directory can be requested.
// Pass through bytes and byte ranges. Never render, resize or transcode.
const source = 'https://hentai-cosplay-xxx.com';
const identity = 'Cosplay/2.3 (Android; dev.trinitymoin.cosplay.app)';
const album = /^static\d{0,3}\.hentai-cosplay-xxx\.com\/upload\/\d{8}\/\d+\/\d+\/\d+\.(?:jpe?g|png|webp|avif|gif)$/i;
const poster = /^static\d{0,3}\.videos-uploader\.com\/video\/\d{4}\/\d{4}\/[a-z0-9]+\/image-\d+\.(?:jpe?g|png|webp|avif)$/i;
const clip = /^video\d{0,3}\.videos-uploader\.com\/video\/\d{4}\/\d{4}\/[a-z0-9]+\/(?:[a-z0-9_-]+\/){0,4}[a-z0-9_-]+(?:\.[a-z0-9_-]+)*\.(?:m3u8|ts|m4s|mp4|aac|m4a|vtt|key)$/i;
const range = /^bytes=(?:\d{1,16}-\d{0,16}|-\d{1,16})$/;
const accept = {
  image: 'image/avif,image/webp,image/*,*/*;q=0.8',
  playlist: 'application/vnd.apple.mpegurl,application/x-mpegURL,*/*',
  media: 'video/*,audio/*,application/octet-stream,*/*',
};
const common = {
  'X-Content-Type-Options': 'nosniff',
  'X-Robots-Tag': 'noindex, nofollow',
  'Cross-Origin-Resource-Policy': 'same-origin',
  'Referrer-Policy': 'no-referrer',
  'Content-Security-Policy': "default-src 'none'; sandbox",
};

export function original(url) {
  if (!url.pathname.startsWith('/v1/') || url.href.length > 4096) return null;
  const path = url.pathname.slice(4);
  if (album.test(path) || poster.test(path)) {
    if (url.search) return null;
    return { kind: 'image', href: 'https://' + path };
  }
  if (!clip.test(path)) return null;
  return { kind: /\.m3u8$/i.test(path) ? 'playlist' : 'media', href: 'https://' + path + url.search };
}

function refuse(status, reason, extra = {}) {
  return new Response(null, {
    status, headers: { ...common, 'Cache-Control': 'no-store', 'X-Media-Status': reason, ...extra },
  });
}

function expected(kind, type) {
  const mime = type.split(';')[0].trim().toLowerCase();
  if (kind === 'image') return /^image\/(?:jpe?g|png|gif|webp|avif)$/.test(mime);
  if (mime === 'application/octet-stream') return true;
  if (kind === 'playlist') return /^(?:application|audio)\/(?:vnd\.apple\.mpegurl|x-mpegurl|mpegurl)$/.test(mime)
    || mime === 'text/plain';
  return /^(?:video|audio)\//.test(mime) || mime === 'text/vtt' || mime === 'application/mp4';
}

// No caller-supplied origin, URL or generic redirect target is accepted.
// Keep encoded search terms intact. Plus denotes a space, %2B a literal plus.
const item = /^\/(?:image|story|video)\/[a-z0-9_-]{1,320}\/$/;
const list = /^\/(?:search|search-video|ranking|ranking-video|recently(?:-download|-like|-bookmark)?|ranking-(?:download|like|bookmark)(?:\/type\/(?:day|week|month|year))?|search\/keyword\/(?:[a-zA-Z0-9*._+-]|%[a-fA-F0-9]{2}){1,720})(?:\/page\/([1-9]\d{0,3}))?\/$/;

export function validPage(path) {
  if (item.test(path)) return true;
  const match = list.exec(path);
  if (!match || Number(match[1]) > 5000) return false;
  if (!path.startsWith('/search/keyword/')) return true;
  try {
    const query = decodeURIComponent(path.split('/')[3].replaceAll('+', ' '));
    return query.length <= 80 && query.trim().length > 0 && !/[\u0000-\u001f\u007f]/.test(query);
  } catch { return false; }
}

async function catalog(request, path, load) {
  if (!validPage(path)) return refuse(404, 'path');
  const refresh = /no-cache|max-age=0/i.test(request.headers.get('Cache-Control') || '');
  const headers = {
    'User-Agent': identity, Accept: 'text/html,application/xhtml+xml',
    'Accept-Language': 'en-US,en;q=0.8', 'Accept-Encoding': 'identity',
  };
  const timeout = AbortSignal.timeout(16000);
  let retried = false;
  for (let hop = 0; hop <= 3;) {
    const url = source + path;
    let response;
    try {
      response = await load(url, {
        headers, redirect: 'manual', signal: timeout, method: request.method,
        ...(refresh ? { cache: 'no-store' } : {}),
      });
    } catch {
      if (!retried && !timeout.aborted) { retried = true; continue; }
      return refuse(timeout.aborted ? 504 : 502, 'connection');
    }
    const { status } = response;
    if (status !== 200) {
      await response.body?.cancel();
      if ([301, 302, 303, 307, 308].includes(status)) {
        const next = URL.parse(response.headers.get('Location') || 'about:blank', url);
        if (!next || next.origin !== source || next.username || next.password ||
            next.search || next.hash || !validPage(next.pathname)) return refuse(502, 'redirect');
        path = next.pathname;
        hop++;
        continue;
      }
      if (!retried && [502, 503, 504].includes(status) && !response.headers.has('Retry-After')) {
        retried = true;
        continue;
      }
      const wait = response.headers.get('Retry-After');
      return refuse(status >= 400 ? status : 502, 'source', wait ? { 'Retry-After': wait } : {});
    }
    const type = response.headers.get('Content-Type') || '';
    if (!/^(?:text\/html|application\/xhtml\+xml)(?:;|$)/i.test(type) ||
        Number(response.headers.get('Content-Length')) > 8 * 1024 * 1024) {
      await response.body?.cancel();
      return refuse(502, 'type');
    }
    // Strip cookies, redirects and preload hints. The response is data for jsoup.
    // Attachment disposition and a sandbox prevent rendering it as a web page.
    const output = new Headers(common);
    output.set('Content-Type', type);
    output.set('Content-Disposition', 'attachment');
    if (response.headers.has('Content-Encoding')) {
      output.set('Content-Encoding', response.headers.get('Content-Encoding'));
    }
    const lifetime = path.startsWith('/video/') || path.startsWith('/search/keyword/') ? 0
      : item.test(path) ? 3600 : 90;
    output.set('Cache-Control', lifetime ? 'private, max-age=' + lifetime : 'private, no-store');
    return new Response(request.method === 'HEAD' ? null : response.body, { headers: output });
  }
  return refuse(502, 'redirect');
}

export async function deliver(request, load = fetch, revision) {
  const url = new URL(request.url);
  if (!['GET', 'HEAD'].includes(request.method)) return refuse(405, 'method', { Allow: 'GET, HEAD' });
  if (url.pathname === '/health' && !url.search) {
    const headers = { ...common, 'X-Android-Service': '2', 'Cache-Control': 'no-store' };
    if (revision) headers['X-Android-Revision'] = revision;
    return new Response(null, { status: 204, headers });
  }
  if (url.pathname.startsWith('/v2/pages/') && !url.search) {
    return catalog(request, url.pathname.slice('/v2/pages'.length), load);
  }
  const file = original(url);
  if (!file) return refuse(404, 'path');
  const requested = request.headers.get('Range');
  if (requested && !range.test(requested)) return refuse(416, 'range');
  const headers = new Headers({
    'User-Agent': identity,
    Referer: source + '/',
    Accept: accept[file.kind],
    'Accept-Encoding': 'identity',
  });
  for (const name of ['Range', 'If-Range', 'If-Modified-Since', 'If-None-Match']) {
    const value = request.headers.get(name);
    if (value) headers.set(name, value);
  }
  let upstream;
  try {
    upstream = await load(file.href, {
      method: request.method, redirect: 'manual', headers,
      cf: { polish: 'off', mirage: false },
      ...(url.search || file.kind === 'playlist' ? { cache: 'no-store' } : {}),
    });
  } catch {
    return refuse(502, 'connection');
  }
  const status = upstream.status;
  if (![200, 206, 304].includes(status)) {
    await upstream.body?.cancel();
    const extra = {};
    for (const key of ['Retry-After', 'Content-Range']) {
      if (upstream.headers.has(key)) extra[key] = upstream.headers.get(key);
    }
    return refuse(status >= 400 ? status : 502, 'source', extra);
  }
  if (status !== 304 && !expected(file.kind, upstream.headers.get('Content-Type') ?? '')) {
    await upstream.body?.cancel();
    return refuse(502, 'type');
  }
  const output = new Headers(common);
  for (const key of ['Content-Type', 'Content-Length', 'Content-Range', 'Accept-Ranges',
    'ETag', 'Last-Modified', 'Content-Encoding']) {
    if (upstream.headers.has(key)) output.set(key, upstream.headers.get(key));
  }
  const policy = upstream.headers.get('Cache-Control') ?? 'private, max-age=3600';
  output.set('Cache-Control', (url.search || file.kind === 'playlist' ? 'private, no-store' : policy) + ', no-transform');
  if (file.kind === 'playlist') output.set('Content-Type', 'application/vnd.apple.mpegurl');
  return new Response(status === 304 || request.method === 'HEAD' ? null : upstream.body, { status, headers: output });
}

export default { fetch: (request, env) => deliver(request, fetch, env?.ANDROID_REVISION) };
