import test from 'node:test';
import assert from 'node:assert/strict';
import worker, { deliver, validPage } from './worker.mjs';

const page = '/v2/pages';
const host = 'https://hentai-cosplay-xxx.com';
const image = 'static17.hentai-cosplay-xxx.com/upload/20261218/452/461891/1.webp';
const video = 'video17.videos-uploader.com/video/2026/1222/AbC/';
const request = (path, init) => new Request('https://android.example' + path, init);
const html = () => new Response('<p>test</p>', { headers: { 'content-type': 'text/html; charset=UTF-8', 'Set-Cookie': 'test=value' } });

test('health identifies the deployed commit and cannot be cached', async () => {
  const revision = 'a'.repeat(40);
  for (const method of ['GET', 'HEAD']) {
    const response = await worker.fetch(request('/health', { method }), { ANDROID_REVISION: revision });
    assert.equal(response.status, 204);
    assert.equal(response.headers.get('X-Android-Service'), '2');
    assert.equal(response.headers.get('X-Android-Revision'), revision);
    assert.equal(response.headers.get('Cache-Control'), 'no-store');
  }
  assert.equal((await worker.fetch(request('/health'))).headers.has('X-Android-Revision'), false);
});

test('supports every ranking, pagination, encoded queries and detail route', async () => {
  const paths = ['search', 'ranking', 'ranking-download', 'ranking-like', 'ranking-bookmark', 'recently',
    'recently-like', 'recently-bookmark', 'recently-download', 'search-video', 'ranking-video']
    .map(name => '/' + name + '/page/2/');
  paths.push('/image/test/', '/story/test/', '/video/test/', '/ranking-like/type/week/',
    '/ranking-download/type/year/page/5000/', '/search/keyword/%E6%98%A5+%26+tea+%2B+1%2F%3F%23/');
  for (const path of paths) {
    const response = await deliver(request(page + path, { headers: { Cookie: 'private', Authorization: 'secret' } }),
      async (url, init) => {
        assert.equal(url, host + path);
        assert.equal(init.redirect, 'manual');
        assert.equal(new Headers(init.headers).has('Cookie'), false);
        assert.equal(new Headers(init.headers).has('Authorization'), false);
        return html();
      });
    assert.equal(response.status, 200);
    assert.equal(response.headers.has('Set-Cookie'), false);
    assert.equal(await response.text(), '<p>test</p>');
  }
});

test('rejects arbitrary hosts, off-route requests, resizes and invalid ranges without a fetch', async () => {
  let count = 0;
  const load = async () => { count++; return html(); };
  for (const path of ['/https://example.org/', page + '/account/', page + '/search/?q=example',
    page + '/image/a%2Fb/', page + '/search/page/5001/', page + '/search/keyword/%00/',
    '/v1/' + image.replace('/1.webp', '/p=200/1.webp'), '/v1/' + image + '?size=30',
    '/v1/example.org/video/2026/1222/A/clip.ts', '/v1/' + video + 'index.html']) {
    assert.equal((await deliver(request(path), load)).status, 404);
  }
  assert.equal(validPage('/search/keyword/' + 'x'.repeat(81) + '/'), false);
  assert.equal((await deliver(request('/v1/' + image, { headers: { Range: 'bytes=0-5,18-' } }), load)).status, 416);
  assert.equal((await deliver(request(page + '/search/', { method: 'POST' }), load)).status, 405);
  assert.equal((await deliver(request('/health'), load)).status, 204);
  assert.equal(count, 0);
});

test('catalog redirects cannot send a phone or a Worker to another host', async () => {
  const start = request(page + '/search/');
  for (const target of ['https://evil.example/search/', 'http://hentai-cosplay-xxx.com/search/', '/account/']) {
    const result = await deliver(start, async () => Response.redirect(new URL(target, host), 302));
    assert.equal(result.status, 502);
    assert.equal(result.headers.has('Location'), false);
  }
  let calls = 0;
  const result = await deliver(start, async () => ++calls === 1
    ? Response.redirect(host + '/search/page/2/', 301) : html());
  assert.equal(result.status, 200);
  assert.equal(calls, 2);
});

test('retries transient service errors once and respects refusal and rate limits', async () => {
  const req = request(page + '/story/test/');
  let calls = 0;
  const result = await deliver(req, async () => ++calls === 1 ? new Response(null, { status: 502 }) : html());
  assert.equal(result.status, 200);
  assert.equal(calls, 2);
  for (const status of [403, 404, 429, 503]) {
    let attempts = 0;
    const failure = await deliver(req, async () => {
      attempts++;
      return new Response(null, { status, headers: { 'Retry-After': '60' } });
    });
    assert.equal(failure.status, status);
    assert.equal(attempts, 1);
    assert.equal(failure.headers.get('Retry-After'), '60');
  }
});

test('streams untouched image bytes and signed HLS segments with byte ranges', async () => {
  const bytes = new Uint8Array([0, 1, 2, 255]);
  for (const [path, type] of [[image, 'image/webp'], [video + 'clip.ts?sig=a%2Bb&ts=123', 'video/mp2t'],
    [video + 'stream.m3u8?signature=%2F', 'application/vnd.apple.mpegurl'],
    ['static03.videos-uploader.com/video/2026/1222/AbC/image-001.jpg', 'image/jpeg']]) {
    const response = await deliver(request('/v1/' + path, { headers: { Range: 'bytes=4-7', Cookie: 'private' } }),
      async (url, init) => {
        assert.equal(url, 'https://' + path);
        assert.equal(init.headers.get('Range'), 'bytes=4-7');
        assert.equal(init.headers.has('Cookie'), false);
        assert.equal(init.cf.polish, 'off');
        assert.equal(init.cf.mirage, false);
        return new Response(bytes, { status: 206, headers: { 'Content-Type': type, 'Content-Range': 'bytes 4-7/16' } });
      });
    assert.equal(response.status, 206);
    assert.equal(response.headers.get('Content-Range'), 'bytes 4-7/16');
    assert.match(response.headers.get('Cache-Control'), /no-transform/);
    assert.deepEqual(new Uint8Array(await response.arrayBuffer()), bytes);
  }
  assert.equal((await deliver(request('/v1/' + image), async () => html())).status, 502);
});
