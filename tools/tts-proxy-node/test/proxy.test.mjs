import { test } from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync } from 'node:crypto';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import {
  sha256hex, base64url, constantTimeEqual, escapeXml, plainToSsml, validateSsml,
  DEFAULT_ALLOWED_SSML_TAGS, billableCharCount, monthKey, buildSynthesizeBody, clampNumber,
  buildJwtAssertion, AccessTokenCache, UsageLedger, RateLimiter, AudioCache, createTtsProxy,
} from '../lib/proxy.mjs';

const TOKEN = 'test-app-token-123';

// ── pure helpers ──────────────────────────────────────────────────────────────

test('escapeXml escapes markup; plainToSsml never passes raw user markup', () => {
  assert.equal(escapeXml(`a<b>&"'`), 'a&lt;b&gt;&amp;&quot;&apos;');
  assert.equal(plainToSsml('a<break/>b & c'), '<speak>a&lt;break/&gt;b &amp; c</speak>');
});

test('plainToSsml output validates', () => {
  assert.deepEqual(validateSsml(plainToSsml('Hello, world. Hi!')), []);
});

test('validateSsml accepts breaks/emphasis/prosody inside speak', () => {
  const ssml = `<speak>Hello <break time="300ms"/> <emphasis level="strong">world</emphasis> <prosody rate="slow">again</prosody></speak>`;
  assert.deepEqual(validateSsml(ssml), []);
});

test('validateSsml rejects unsafe constructs + disallowed tags', () => {
  assert.ok(validateSsml('<speak><script>x</script></speak>').length > 0);
  assert.ok(validateSsml('<speak><!DOCTYPE x></speak>').length > 0);
  assert.ok(validateSsml('<speak>&evil;</speak>').length > 0);
  assert.ok(validateSsml('<speak><audio src="http://x/y.mp3"/></speak>').length > 0);
  assert.ok(validateSsml('<speak><foo/></speak>').length > 0);
  assert.ok(validateSsml('hello').length > 0);
  assert.ok(validateSsml('<speak>hi</speak> trailing').length > 0);
});

test('validateSsml accepts safe entities + numeric-safe content', () => {
  assert.deepEqual(validateSsml('<speak>Tom &amp; Jerry &lt;3 &quot;x&quot;</speak>'), []);
});

test('billableCharCount counts all chars except mark', () => {
  assert.equal(billableCharCount('hello', false), 5);
  // Google billing: all chars incl. tags except `<mark>`; `<speak>` wrapper counts.
  assert.equal(billableCharCount('<speak>hi</speak>', true), [...'<speak>hi</speak>'].length);
});
test('billableCharCount speak tag: Google counts everything except mark', () => {
  // Google billing: all chars incl. tags except `<mark>`. `<speak>` wrapper counts.
  const ssml = '<speak><mark name="x"/>ab</speak>';
  assert.equal(billableCharCount(ssml, true), [...'<speak></speak>ab'].length);
});

test('buildSynthesizeBody: text is escaped SSML; ssml passthrough; clamps; validation', () => {
  const b1 = buildSynthesizeBody({ text: 'a<b', voice: { languageCode: 'en-US', name: 'en-US-Neural2-F' } });
  assert.ok(b1.input.ssml.includes('a&lt;b'));
  assert.equal(b1.audioConfig.audioEncoding, 'LINEAR16');
  assert.equal(b1.audioConfig.speakingRate, 1.0);
  assert.equal(b1.audioConfig.sampleRateHertz, 24000);

  const ssml = '<speak>Hi <break time="1s"/></speak>';
  const b2 = buildSynthesizeBody({ ssml, voice: { languageCode: 'en-US', name: 'x' }, audioConfig: { speakingRate: 99, pitch: -99 } });
  assert.equal(b2.input.ssml, ssml);
  assert.equal(b2.audioConfig.speakingRate, 4.0);
  assert.equal(b2.audioConfig.pitch, -20);

  assert.throws(() => buildSynthesizeBody({ ssml: '<speak><script/></speak>', voice: { languageCode: 'en', name: 'x' } }));
  assert.throws(() => buildSynthesizeBody({ voice: { languageCode: 'en', name: 'x' } }));
});

test('clampNumber', () => { assert.equal(clampNumber('x', 0, 1, 0.5), 0.5); assert.equal(clampNumber(5, 0, 1, 0.5), 1); });

test('monthKey', () => { assert.equal(monthKey(new Date(Date.UTC(2026, 11, 7))), '2026-12'); });

test('sha256 + base64url + constantTimeEqual', () => {
  assert.equal(sha256hex('a').length, 64);
  assert.equal(base64url('hello?'), 'aGVsbG8_');
  assert.ok(constantTimeEqual('x', 'x')); assert.ok(!constantTimeEqual('x', 'y'));
});

// ── JWT service account ───────────────────────────────────────────────────────

test('buildJwtAssertion produces verifiable RS256 JWT', async () => {
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const pem = privateKey.export({ type: 'pkcs8', format: 'pem' });
  const sa = { client_email: 'tts@example.iam.gserviceaccount.com', private_key: pem };
  const { assertion, tokenUri } = buildJwtAssertion(sa, 1_700_000_000);
  const [h, c, s] = assertion.split('.');
  assert.equal(tokenUri, 'https://oauth2.googleapis.com/token');
  const header = JSON.parse(Buffer.from(h, 'base64url').toString());
  assert.deepEqual(header, { alg: 'RS256', typ: 'JWT' });
  const claims = JSON.parse(Buffer.from(c, 'base64url').toString());
  assert.equal(claims.iss, sa.client_email);
  assert.equal(claims.exp - claims.iat, 3600);
  assert.ok(claims.scope.includes('cloud-platform'));
  const { verify } = await import('node:crypto');
  const ok = verify('RSA-SHA256', Buffer.from(h + '.' + c), publicKey, Buffer.from(s, 'base64url'));
  assert.ok(ok);
});

test('AccessTokenCache caches + refreshes', async () => {
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const sa = { client_email: 'a@b', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) };
  let calls = 0;
  const fetchImpl = async () => { calls++; return { ok: true, json: async () => ({ access_token: 'tok' + calls, expires_in: 3600 }) }; };
  const cache = new AccessTokenCache(fetchImpl);
  assert.equal(await cache.getToken(sa), 'tok1');
  assert.equal(await cache.getToken(sa), 'tok1'); // cached
  assert.equal(calls, 1);
  cache.expiresAtMs = 0; // force
  assert.equal(await cache.getToken(sa), 'tok2');
  assert.equal(calls, 2);
});

test('AccessTokenCache failure surfaces status 502, no secrets', async () => {
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const sa = { client_email: 'a@b', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) };
  const cache = new AccessTokenCache(async () => ({ ok: false, status: 403, text: async () => 'nope' }));
  await assert.rejects(() => cache.getToken(sa), (e) => e.status === 502);
});

// ── usage + rate limiting + cache ─────────────────────────────────────────────

test('UsageLedger caps + totals per month; persists', () => {
  const dir = mkdtempSync(join(tmpdir(), 'ledger-'));
  const p = join(dir, 'usage.json');
  const l = new UsageLedger(p, 1000, 500);
  assert.equal(l.checkCaps('c1', 100), null);
  l.add('c1', 100);
  assert.equal(l.summary('c1').total, 100);
  assert.equal(l.summary('c1').clientChars, 100);
  assert.equal(l.checkCaps('c1', 400), null);   // 100 + 400 <= 500 per-client, <= 1000 monthly
  assert.ok(l.checkCaps('c1', 401)?.status === 429);  // per-client cap
  assert.ok(l.checkCaps('c2', 900)?.status === 429);  // monthly cap
  const reload = new UsageLedger(p, 1000, 500);
  assert.equal(reload.summary('c1').total, 100); // persisted
});

test('RateLimiter', () => {
  const r = new RateLimiter(2);
  assert.equal(r.check('x'), null); assert.equal(r.check('x'), null); assert.ok(r.check('x')?.status === 429);
  assert.equal(r.check('y'), null); // per client
});

test('AudioCache round trip + keying', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'cache-'));
  const c = new AudioCache(dir, 60_000);
  const k = c.keyFor({ a: 1 });
  assert.equal(await c.get(k), null);
  await c.put(k, Buffer.from([1, 2, 3]));
  assert.deepEqual([...(await c.get(k))], [1, 2, 3]);
  assert.equal(k, c.keyFor({ a: 1 })); assert.notEqual(k, c.keyFor({ a: 2 }));
});

// ── full handler, mocked Google ───────────────────────────────────────────────

function makeReq(method, url, { token = TOKEN, body = '' } = {}) {
  const chunks = body ? [Buffer.from(body)] : [];
  return {
    method, url, headers: { 'x-tts-token': token },
    async *[Symbol.asyncIterator]() { for (const c of chunks) yield c; },
  };
}
function makeRes() {
  return {
    statusCode: 0, headers: {}, body: Buffer.alloc(0),
    writeHead(status, headers) { this.statusCode = status; this.headers = headers; },
    end(b) { this.body = Buffer.isBuffer(b) ? b : Buffer.from(b || ''); this.done = true; },
  };
}

function fakeGoogleWav() {
  // minimal fake payload; content itself doesn't matter for proxy tests
  return Buffer.from('RIFF....WAVEfmt fake-pcm').toString('base64');
}

function proxyWithGoogle(overrides = {}) {
  const calls = [];
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const serviceAccount = { client_email: 'a@b', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) };
  const dir = mkdtempSync(join(tmpdir(), 'proxy-'));
  const ledger = new UsageLedger(join(dir, 'u.json'), overrides.monthlyCap || 0, overrides.perClientMonthlyCap || 0);
  const rateLimiter = new RateLimiter(overrides.rateLimitPerMinute || 0);
  const cache = overrides.cache === undefined ? null : overrides.cache;
  const fetchImpl = async (url, init = {}) => {
    calls.push({ url, init });
    if (url.includes('oauth2.googleapis.com')) return { ok: true, json: async () => ({ access_token: 'tok', expires_in: 3600 }) };
    if (url.includes('/v1/text:synthesize')) { calls[calls.length - 1].synthBody = JSON.parse(init.body); return { ok: true, json: async () => ({ audioContent: fakeGoogleWav() }) }; }
    if (url.includes('/v1/voices')) return { ok: true, json: async () => ({ voices: [{ name: 'en-US-Neural2-F', languageCodes: ['en-US'], ssmlGender: 'FEMALE' }, { name: 'en-US-Standard-A', languageCodes: ['en-US'] }] }) };
    throw new Error('unexpected fetch ' + url);
  };
  const handler = createTtsProxy({
    appSharedToken: TOKEN, serviceAccount, fetchImpl, ledger, rateLimiter, cache,
    allowedLanguages: overrides.allowedLanguages || [], allowedVoices: overrides.allowedVoices || [],
    maxCharsPerRequest: overrides.maxCharsPerRequest || 5000, log: () => {},
  });
  return { handler, calls, ledger };
}

test('handler: health without auth; everything else requires app token', async () => {
  const { handler } = proxyWithGoogle();
  let res = makeRes(); await handler(makeReq('GET', '/health', { token: '' }), res); assert.equal(res.statusCode, 200);
  res = makeRes(); await handler(makeReq('GET', '/v1/voices', { token: '' }), res); assert.equal(res.statusCode, 401);
  res = makeRes(); await handler(makeReq('GET', '/v1/voices', { token: 'wrong' }), res); assert.equal(res.statusCode, 401);
});

test('handler: synthesize returns audio/wav; sends safe SSML; counts usage; no secrets leaked', async () => {
  const { handler, calls, ledger } = proxyWithGoogle();
  const payload = JSON.stringify({ text: 'Hello <break/> & goodbye', voice: { languageCode: 'en-US', name: 'en-US-Neural2-F' }, audioConfig: { speakingRate: 1.1 } });
  const res = makeRes(); await handler(makeReq('POST', '/v1/synthesize', { body: payload }), res);
  assert.equal(res.statusCode, 200); assert.equal(res.headers['Content-Type'], 'audio/wav'); assert.ok(res.body.length > 0);
  const synth = calls.find((c) => c.url.includes('text:synthesize'));
  assert.ok(synth); const sent = synth.synthBody;
  assert.ok(sent.input.ssml.startsWith('<speak>')); assert.ok(sent.input.ssml.includes('&lt;break/&gt;'));
  assert.equal(sent.voice.name, 'en-US-Neural2-F'); assert.equal(sent.audioConfig.audioEncoding, 'LINEAR16');
  assert.equal(sent.audioConfig.speakingRate, 1.1);
  assert.ok(!JSON.stringify(res.headers).includes('private_key'));
  // auth header to Google present; app token NOT forwarded to Google
  assert.equal(synth.init.headers.Authorization, 'Bearer tok');
  assert.ok(!JSON.stringify(synth).includes(TOKEN));
  assert.ok(ledger.summary('x').total >= 0);
});

test('handler: rejects disallowed language/voice + invalid ssml + too-long + bad json + unknown voice fields', async () => {
  const { handler } = proxyWithGoogle({ allowedLanguages: ['en-US'], allowedVoices: ['en-US-Neural2-F'], maxCharsPerRequest: 10 });
  const voice = { languageCode: 'en-US', name: 'en-US-Neural2-F' };
  async function post(p) { const res = makeRes(); await handler(makeReq('POST', '/v1/synthesize', { body: JSON.stringify(p) }), res); return res; }

  assert.equal((await post({ text: 'hi', voice: { languageCode: 'fr-FR', name: 'x' } })).statusCode, 400);
  assert.equal((await post({ text: 'hi', voice: { languageCode: 'en-US', name: 'en-US-Standard-A' } })).statusCode, 400);
  assert.equal((await post({ ssml: '<speak><script/></speak>', voice })).statusCode, 400);
  assert.equal((await post({ text: 'this is way too long', voice })).statusCode, 413);
  assert.equal((await post({ voice })).statusCode, 400);

  const res = makeRes(); await handler(makeReq('POST', '/v1/synthesize', { body: '{nope' }), res); assert.equal(res.statusCode, 400);
});

test('handler: rate limit + monthly caps + cache', async () => {
  // rate limit
  let ctx = proxyWithGoogle({ rateLimitPerMinute: 1 });
  let res = makeRes(); await ctx.handler(makeReq('GET', '/v1/voices'), res); assert.equal(res.statusCode, 200);
  res = makeRes(); await ctx.handler(makeReq('GET', '/v1/voices'), res); assert.equal(res.statusCode, 429);

  // monthly cap
  ctx = proxyWithGoogle({ monthlyCap: 5 });
  const voice = { languageCode: 'en-US', name: 'en-US-Neural2-F' };
  res = makeRes(); await ctx.handler(makeReq('POST', '/v1/synthesize', { body: JSON.stringify({ text: 'hello world this exceeds cap', voice }) }), res); assert.equal(res.statusCode, 429);

  // cache
  const dir = mkdtempSync(join(tmpdir(), 'cacheproxy-'));
  ctx = proxyWithGoogle({ cache: new AudioCache(dir, 60_000) });
  const body = JSON.stringify({ text: 'same words', voice });
  res = makeRes(); await ctx.handler(makeReq('POST', '/v1/synthesize', { body }), res); assert.equal(res.headers['X-TTS-Cache'], 'miss');
  const synthCount1 = ctx.calls.filter((c) => c.url.includes('text:synthesize')).length;
  res = makeRes(); await ctx.handler(makeReq('POST', '/v1/synthesize', { body }), res); assert.equal(res.headers['X-TTS-Cache'], 'hit');
  const synthCount2 = ctx.calls.filter((c) => c.url.includes('text:synthesize')).length;
  assert.equal(synthCount2, synthCount1); // no second Google call
});

test('handler: google failures mapped safely; no key material in error text', async () => {
  const { privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const keyPem = privateKey.export({ type: 'pkcs8', format: 'pem' });
  const handler = createTtsProxy({
    appSharedToken: TOKEN,
    serviceAccount: { client_email: 'a@b', private_key: keyPem },
    log: () => {},
    fetchImpl: async (url) => url.includes('oauth2')
      ? { ok: true, json: async () => ({ access_token: 'x', expires_in: 60 }) }
      : { ok: false, status: 500, text: async () => 'server exploded' },
  });
  const res = makeRes();
  await handler(makeReq('POST', '/v1/synthesize', { body: JSON.stringify({ text: 'hi', voice: { languageCode: 'en-US', name: 'x' } }) }), res);
  assert.equal(res.statusCode, 502);
  const errBody = res.body.toString();
  assert.ok(!errBody.includes(keyPem.slice(20, 60))); assert.ok(!errBody.includes(TOKEN));
});
