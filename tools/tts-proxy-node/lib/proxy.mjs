/**
 * NoveLA TTS proxy — Google Cloud Text-to-Speech behind a secure self-hosted backend.
 *
 * Zero npm dependencies. Node 18+. Secrets live only here, never in the Android app.
 *
 *   APP_SHARED_TOKEN=...                 app auth (x-tts-token); required
 *   GOOGLE_TTS_SERVICE_ACCOUNT_JSON=...  Google service account key JSON; required for synthesis
 *   PORT=8787
 *   DATA_DIR=./data                      cache + usage ledger
 *   MONTHLY_CHAR_CAP=100000              app-wide characters per calendar month (0 = none)
 *   PER_CLIENT_MONTHLY_CAP=50000         per app-token characters per month (0 = none)
 *   RATE_LIMIT_PER_MINUTE=60             per client per minute (0 = none)
 *   MAX_CHARS_PER_REQUEST=5000
 *   ALLOWED_LANGUAGES=en-US,en-GB,...    empty = all
 *   ALLOWED_VOICES=en-US-Neural2-F,...   empty = all
 *   ALLOWED_SSML_TAGS=break,emphasis,prosody,say-as,phoneme,audio?  empty = defaults
 *   CACHE_TTL_MS=2592000000
 *
 * Endpoints:
 *   GET  /health
 *   GET  /v1/voices?languageCode=...
 *   POST /v1/synthesize       → audio/wav (LINEAR16 PCM WAV); 4xx/5xx JSON {error}
 *   GET  /v1/usage
 */

import { createServer } from 'node:http';
import { createHash, createSign, timingSafeEqual, randomBytes } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync, existsSync, statSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';

// ── pure helpers (tested) ─────────────────────────────────────────────────────

export function sha256hex(s) {
  return createHash('sha256').update(s, 'utf8').digest('hex');
}

export function base64url(input) {
  const buf = Buffer.isBuffer(input) ? input : Buffer.from(input, 'utf8');
  return buf.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

export function constantTimeEqual(a, b) {
  const ha = createHash('sha256').update(String(a)).digest();
  const hb = createHash('sha256').update(String(b)).digest();
  return timingSafeEqual(ha, hb);
}

export function escapeXml(s) {
  return String(s)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

/** Plain text → minimal safe SSML. Source text is escaped; nothing invented. */
export function plainToSsml(text) {
  return `<speak>${escapeXml(text)}</speak>`;
}

export const DEFAULT_ALLOWED_SSML_TAGS = [
  'speak', 'break', 'emphasis', 'prosody', 'say-as', 'sub', 'phoneme',
  'p', 's', 'paragraph', 'sentence', 'audio', 'mark', 'describe',
];

const FORBIDDEN_PATTERNS = [
  /<!DOCTYPE/i, /<!ENTITY/i, /<script/i, /<style/i, /<iframe/i,
  /&[a-zA-Z][a-zA-Z0-9]*;/, // only numeric + amp/lt/gt/quot/apos entities are safe
  /&#x[0-9a-f]+;/i, /&#[0-9]+;/, // numeric entities rejected conservatively
];
const SAFE_ENTITIES = ['&amp;', '&lt;', '&gt;', '&quot;', '&apos;'];

/**
 * Conservative SSML check. Rejects dangerous constructs rather than silently rewriting;
 * caller gets a clear error. Keeps SSML tags only from `allowedTags`.
 */
export function validateSsml(ssml, allowedTags = DEFAULT_ALLOWED_SSML_TAGS) {
  const errors = [];
  if (typeof ssml !== 'string' || ssml.length === 0) { errors.push('empty ssml'); return errors; }
  if (!/^\s*<speak[\s>]/i.test(ssml) || !/<\/speak>\s*$/i.test(ssml)) {
    errors.push('ssml must be a single <speak>…</speak> document');
  }
  for (const re of FORBIDDEN_PATTERNS) {
    const m = ssml.match(re);
    if (m && !SAFE_ENTITIES.includes(m[0])) { errors.push('forbidden construct: ' + m[0].slice(0, 40)); }
  }
  // entity check: &...; sequences must be safe; no bare `&`
  const entityRe = /&[a-zA-Z#][a-zA-Z0-9]*;/g;
  for (const e of ssml.match(entityRe) || []) {
    if (!SAFE_ENTITIES.includes(e) && !e.startsWith('&#')) errors.push('unsafe entity: ' + e);
  }
  if (/&(?!(amp;|lt;|gt;|quot;|apos;))/.test(ssml)) errors.push('unescaped & in ssml');
  // tags
  const tagRe = /<\s*\/?\s*([a-zA-Z][a-zA-Z0-9-]*)/g;
  const allowed = new Set(allowedTags.map((t) => t.toLowerCase()));
  for (const m of ssml.matchAll(tagRe)) {
    const tag = m[1].toLowerCase();
    if (!allowed.has(tag)) errors.push('disallowed tag: <' + tag + '>');
  }
  // external references
  if (/src\s*=\s*["']\s*(https?:|file:|data:)/i.test(ssml)) errors.push('external src in <audio>');
  if (/href\s*=\s*["']\s*(https?:|file:|data:|javascript:)/i.test(ssml)) errors.push('external href');
  return errors;
}

/** Count characters Google would bill: all chars except `<mark>` tag contents. */
export function billableCharCount(ssmlOrText, isSsml) {
  if (!isSsml) return [...ssmlOrText].length;
  // remove <mark .../> tags (Google does not count `<mark>`)
  const stripped = ssmlOrText.replace(/<mark\b[^>]*\/?>/gi, '').replace(/<\/mark>/gi, '');
  return [...stripped].length;
}

export function monthKey(date = new Date()) {
  const y = date.getUTCFullYear();
  const m = String(date.getUTCMonth() + 1).padStart(2, '0');
  return `${y}-${m}`;
}

export function buildSynthesizeBody(payload, allowedSsmlTags) {
  const voice = payload.voice || {};
  const languageCode = String(voice.languageCode || '').trim();
  const name = String(voice.name || '').trim();
  const audioConfig = payload.audioConfig || {};
  const audioEncoding = audioConfig.audioEncoding || 'LINEAR16';

  const body = {
    voice: { languageCode, name, ssmlGender: voice.ssmlGender || undefined },
    audioConfig: {
      audioEncoding,
      speakingRate: clampNumber(audioConfig.speakingRate, 0.25, 4.0, 1.0),
      pitch: clampNumber(audioConfig.pitch, -20, 20, 0.0),
      volumeGainDb: clampNumber(audioConfig.volumeGainDb, -96, 16, 0.0),
      sampleRateHertz: audioConfig.sampleRateHertz === undefined ? 24000 : clampNumber(audioConfig.sampleRateHertz, 8000, 48000, 24000),
    },
    input: {},
  };

  const ssml = typeof payload.ssml === 'string' ? payload.ssml : null;
  const text = typeof payload.text === 'string' ? payload.text : null;
  if (ssml != null && ssml.length > 0) {
    const errs = validateSsml(ssml, allowedSsmlTags);
    if (errs.length) { const e = new Error('invalid ssml: ' + errs.join('; ')); e.status = 400; throw e; }
    body.input.ssml = ssml;
  } else if (text != null) {
    body.input.ssml = plainToSsml(text); // send SSML-escaped; never raw user markup
  } else {
    const e = new Error('provide `text` or `ssml`'); e.status = 400; throw e;
  }
  return body;
}

export function clampNumber(v, min, max, dflt) {
  const n = Number(v);
  if (!Number.isFinite(n)) return dflt;
  return Math.min(max, Math.max(min, n));
}

export function cacheKeyFor(body, voiceName) {
  return sha256hex(JSON.stringify({ body, voiceName }));
}

// ── OAuth2 service account (RS256 JWT bearer) ─────────────────────────────────

export function buildJwtAssertion(serviceAccount, nowSec = Math.floor(Date.now() / 1000), scope = 'https://www.googleapis.com/auth/cloud-platform') {
  if (!serviceAccount?.client_email) throw new Error('service account missing client_email');
  if (!serviceAccount?.private_key) throw new Error('service account missing private_key');
  const tokenUri = serviceAccount.token_uri || 'https://oauth2.googleapis.com/token';
  const header = { alg: 'RS256', typ: 'JWT' };
  const claims = { iss: serviceAccount.client_email, scope, aud: tokenUri, iat: nowSec, exp: nowSec + 3600 };
  const signingInput = base64url(JSON.stringify(header)) + '.' + base64url(JSON.stringify(claims));
  const signer = createSign('RSA-SHA256');
  signer.update(signingInput);
  signer.end();
  const signature = signer.sign(serviceAccount.private_key);
  return { assertion: signingInput + '.' + base64url(signature), tokenUri };
}

// ── token cache ───────────────────────────────────────────────────────────────

export class AccessTokenCache {
  constructor(fetchImpl = fetch) { this.fetchImpl = fetchImpl; this.token = null; this.expiresAtMs = 0; this.inflight = null; }
  async getToken(serviceAccount) {
    if (this.token && Date.now() < this.expiresAtMs - 60_000) return this.token;
    if (this.inflight) return this.inflight;
    this.inflight = this.refresh(serviceAccount).finally(() => { this.inflight = null; });
    return this.inflight;
  }
  async refresh(serviceAccount) {
    const { assertion, tokenUri } = buildJwtAssertion(serviceAccount);
    const res = await this.fetchImpl(tokenUri, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion }).toString(),
    });
    if (!res.ok) { const t = await safeText(res); throw err(`oauth token failed: HTTP ${res.status} ${t}`, 502); }
    const json = await res.json();
    if (!json.access_token) throw err('oauth token response missing access_token', 502);
    this.token = json.access_token;
    this.expiresAtMs = Date.now() + (Number(json.expires_in) || 3600) * 1000;
    return this.token;
  }
}

function err(message, status = 400) { const e = new Error(message); e.status = status; return e; }
async function safeText(res) { try { return (await res.text()).slice(0, 500); } catch { return ''; } }

// ── usage ledger + rate limiting ──────────────────────────────────────────────

export class UsageLedger {
  constructor(filePath, monthlyCap = 0, perClientMonthlyCap = 0) {
    this.filePath = filePath; this.monthlyCap = monthlyCap; this.perClientMonthlyCap = perClientMonthlyCap;
    this.data = { months: {} };
    try { if (existsSync(filePath)) this.data = JSON.parse(readFileSync(filePath, 'utf8')); } catch { /* corrupt → reset in-memory */ }
    if (!this.data.months) this.data.months = {};
  }
  _m() { const k = monthKey(); return this.data.months[k] || (this.data.months[k] = { total: 0, clients: {}, requests: 0 }); }
  checkCaps(clientId, chars) {
    const m = this._m();
    if (this.monthlyCap > 0 && m.total + chars > this.monthlyCap) return err('monthly character cap reached', 429);
    if (this.perClientMonthlyCap > 0 && (m.clients[clientId] || 0) + chars > this.perClientMonthlyCap) return err('per-client monthly cap reached', 429);
    return null;
  }
  add(clientId, chars) {
    const m = this._m(); m.total += chars; m.requests += 1; m.clients[clientId] = (m.clients[clientId] || 0) + chars; this._save(); return m;
  }
  _save() { try { mkdirSync(join(this.filePath, '..'), { recursive: true }); writeFileSync(this.filePath, JSON.stringify(this.data, null, 2)); } catch { /* best effort */ } }
  summary(clientId) { const m = this._m(); return { month: monthKey(), total: m.total, requests: m.requests, clientChars: m.clients[clientId] || 0, monthlyCap: this.monthlyCap || null, perClientMonthlyCap: this.perClientMonthlyCap || null }; }
}

export class RateLimiter {
  constructor(perMinute = 0) { this.perMinute = perMinute; this.hits = new Map(); }
  check(clientId) {
    if (this.perMinute <= 0) return null;
    const now = Date.now(); const windowStart = now - 60_000;
    const arr = (this.hits.get(clientId) || []).filter((t) => t > windowStart);
    if (arr.length >= this.perMinute) return err('rate limit exceeded', 429);
    arr.push(now); this.hits.set(clientId, arr); return null;
  }
}

// ── disk cache ────────────────────────────────────────────────────────────────

export class AudioCache {
  constructor(dir, ttlMs = 30 * 24 * 3600 * 1000) { this.dir = dir; this.ttlMs = ttlMs; try { mkdirSync(dir, { recursive: true }); } catch { /* */ } }
  pathFor(key) { return join(this.dir, key + '.wav'); }
  async get(key) {
    const p = this.pathFor(key);
    try {
      if (!existsSync(p)) return null;
      if (this.ttlMs > 0 && Date.now() - statSync(p).mtimeMs > this.ttlMs) return null;
      return await readFile(p);
    } catch { return null; }
  }
  async put(key, bytes) { try { writeFileSync(this.pathFor(key), bytes); } catch { /* best effort */ } }
  keyFor(body) { return sha256hex(JSON.stringify(body)); }
}

// ── server ────────────────────────────────────────────────────────────────────

export function createTtsProxy(config) {
  const {
    appSharedToken,
    serviceAccount,               // parsed service-account JSON or null
    allowedLanguages = [],        // e.g. ['en-US','en-GB']
    allowedVoices = [],
    allowedSsmlTags = DEFAULT_ALLOWED_SSML_TAGS,
    maxCharsPerRequest = 5000,
    googleApiBase = 'https://texttospeech.googleapis.com',
    fetchImpl = fetch,
    tokenCache = new AccessTokenCache(fetchImpl),
    ledger = new UsageLedger(config.ledgerPath || 'usage.json', config.monthlyCap || 0, config.perClientMonthlyCap || 0),
    rateLimiter = new RateLimiter(config.rateLimitPerMinute || 0),
    cache = null,                 // AudioCache or null
    log = (msg, meta) => console.log(msg, meta ? JSON.stringify(meta) : ''),
  } = config;

  if (!appSharedToken || appSharedToken.length < 8) throw new Error('APP_SHARED_TOKEN (min 8 chars) is required');

  const langAllow = new Set((allowedLanguages || []).map((s) => s.trim()).filter(Boolean));
  const voiceAllow = new Set((allowedVoices || []).map((s) => s.trim()).filter(Boolean));

  async function handleSynthesize(reqBody, clientId) {
    if (!serviceAccount) throw err('google cloud TTS not configured on server (GOOGLE_TTS_SERVICE_ACCOUNT_JSON)', 503);

    const payload = reqBody || {};
    const voice = payload.voice || {};
    const languageCode = String(voice.languageCode || '').trim();
    const name = String(voice.name || '').trim();
    if (!languageCode) throw err('voice.languageCode required');
    if (!name) throw err('voice.name required');
    if (langAllow.size && !langAllow.has(languageCode)) throw err('unsupported language: ' + languageCode, 400);
    if (voiceAllow.size && !voiceAllow.has(name)) throw err('voice not allowed: ' + name, 400);

    const ssmlOrText = payload.ssml != null ? payload.ssml : payload.text;
    if (typeof ssmlOrText !== 'string') throw err('provide `text` or `ssml`');
    if (ssmlOrText.length > maxCharsPerRequest * 4 + 1000) throw err('payload too large', 413);
    if (ssmlOrText.trim().length === 0) throw err('empty input');

    // request-shape + SSML validation FIRST (throws 400); safety must not be masked by length
    const googleBody = buildSynthesizeBody(payload, allowedSsmlTags);

    // Billable characters: count what will actually be sent (all chars except `<mark>`).
    const billable = billableCharCount(googleBody.input.ssml, true);
    if (billable === 0) throw err('empty input');
    if (billable > maxCharsPerRequest) throw err(`too many characters: ${billable} > ${maxCharsPerRequest}`, 413);

    // rate + quota
    const rl = rateLimiter.check(clientId); if (rl) throw rl;
    const cap = ledger.checkCaps(clientId, billable); if (cap) throw cap;

    // cache
    let cacheKey = null;
    if (cache) { cacheKey = cache.keyFor(googleBody); const hit = await cache.get(cacheKey); if (hit) { log('cache hit', { clientId, billable }); return { wav: hit, cached: true, billable }; } }

    const accessToken = await tokenCache.getToken(serviceAccount);
    const res = await fetchImpl(`${googleApiBase}/v1/text:synthesize`, {
      method: 'POST',
      headers: { Authorization: 'Bearer ' + accessToken, 'Content-Type': 'application/json' },
      body: JSON.stringify(googleBody),
    });
    if (res.status === 401 || res.status === 403) throw err('google authentication failed: ' + (await safeText(res)).slice(0, 300), 502);
    if (res.status === 429) throw err('google rate limit / quota exhausted', 429);
    if (!res.ok) throw err('google synthesis failed: HTTP ' + res.status + ' ' + (await safeText(res)).slice(0, 300), 502);

    const json = await res.json();
    if (!json.audioContent) throw err('google response missing audioContent', 502);
    const wav = Buffer.from(json.audioContent, 'base64');
    if (wav.length === 0) throw err('empty audio', 502);

    ledger.add(clientId, billable);
    if (cache && cacheKey) await cache.put(cacheKey, wav);
    log('synthesized', { clientId, billable, bytes: wav.length });
    return { wav, cached: false, billable };
  }

  async function handleVoices(languageCode, clientId) {
    if (!serviceAccount) throw err('google cloud TTS not configured', 503);
    const rl = rateLimiter.check(clientId); if (rl) throw rl;
    const accessToken = await tokenCache.getToken(serviceAccount);
    const url = `${googleApiBase}/v1/voices` + (languageCode ? `?languageCode=${encodeURIComponent(languageCode)}` : '');
    const res = await fetchImpl(url, { headers: { Authorization: 'Bearer ' + accessToken } });
    if (!res.ok) throw err('google voices failed: HTTP ' + res.status, 502);
    const json = await res.json();
    let voices = json.voices || [];
    if (langAllow.size) voices = voices.filter((v) => (v.languageCodes || []).some((l) => langAllow.has(l)));
    if (voiceAllow.size) voices = voices.filter((v) => voiceAllow.has(v.name));
    return voices;
  }

  return async function handler(req, res) {   // node:http
    const url = new URL(req.url, 'http://localhost');
    const clientId = sha256hex(extractAuth(req) || 'anon').slice(0, 16);
    try {
      if (url.pathname === '/health') return sendJson(res, 200, { ok: true, googleConfigured: !!serviceAccount });

      // auth on everything except /health
      if (!checkAuth(req, appSharedToken)) return sendJson(res, 401, { error: 'unauthorized' });

      if (url.pathname === '/v1/usage' && req.method === 'GET') return sendJson(res, 200, ledger.summary(clientId));

      if (url.pathname === '/v1/voices' && req.method === 'GET') {
        const voices = await handleVoices(url.searchParams.get('languageCode') || '', clientId);
        return sendJson(res, 200, { voices });
      }

      if (url.pathname === '/v1/synthesize' && req.method === 'POST') {
        const raw = await readBody(req, 1_000_000);
        let payload; try { payload = JSON.parse(raw); } catch { return sendJson(res, 400, { error: 'invalid JSON' }); }
        const { wav, cached } = await handleSynthesize(payload, clientId);
        res.writeHead(200, { 'Content-Type': 'audio/wav', 'X-TTS-Cache': cached ? 'hit' : 'miss', 'Content-Length': wav.length });
        return res.end(wav);
      }

      return sendJson(res, 404, { error: 'not found' });
    } catch (e) {
      const status = e.status || 500;
      // No secrets in errors. Log safe metadata only.
      log('error', { path: url.pathname, status, message: String(e.message || e).slice(0, 200) });
      return sendJson(res, status, { error: String(e.message || e).slice(0, 500) });
    }
  };
}

function extractAuth(req) { const h = req.headers['x-tts-token'] || req.headers['authorization'] || ''; return h.startsWith('Bearer ') ? h.slice(7) : h; }
function checkAuth(req, appSharedToken) { const provided = extractAuth(req); return provided.length > 0 && constantTimeEqual(provided, appSharedToken); }
function sendJson(res, status, obj) { const b = Buffer.from(JSON.stringify(obj)); res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': b.length }); res.end(b); }
async function readBody(req, max) { const chunks = []; let n = 0; for await (const c of req) { n += c.length; if (n > max) throw err('payload too large', 413); chunks.push(c); } return Buffer.concat(chunks).toString('utf8'); }

// ── standalone server ─────────────────────────────────────────────────────────

export function configFromEnv(env = process.env) {
  let serviceAccount = null;
  if (env.GOOGLE_TTS_SERVICE_ACCOUNT_JSON) {
    try { serviceAccount = JSON.parse(env.GOOGLE_TTS_SERVICE_ACCOUNT_JSON); } catch { throw new Error('GOOGLE_TTS_SERVICE_ACCOUNT_JSON is not valid JSON'); }
  } else if (env.GOOGLE_APPLICATION_CREDENTIALS && existsSync(env.GOOGLE_APPLICATION_CREDENTIALS)) {
    try { serviceAccount = JSON.parse(readFileSync(env.GOOGLE_APPLICATION_CREDENTIALS, 'utf8')); } catch { throw new Error('cannot read GOOGLE_APPLICATION_CREDENTIALS'); }
  }
  const list = (v) => (v || '').split(',').map((s) => s.trim()).filter(Boolean);
  const dataDir = env.DATA_DIR || '.tts-proxy-data';
  return {
    appSharedToken: env.APP_SHARED_TOKEN || randomBytes(24).toString('hex'),
    serviceAccount,
    allowedLanguages: list(env.ALLOWED_LANGUAGES),
    allowedVoices: list(env.ALLOWED_VOICES),
    allowedSsmlTags: list(env.ALLOWED_SSML_TAGS).length ? list(env.ALLOWED_SSML_TAGS) : DEFAULT_ALLOWED_SSML_TAGS,
    maxCharsPerRequest: Number(env.MAX_CHARS_PER_REQUEST) || 5000,
    monthlyCap: Number(env.MONTHLY_CHAR_CAP) || 0,
    perClientMonthlyCap: Number(env.PER_CLIENT_MONTHLY_CAP) || 0,
    rateLimitPerMinute: Number(env.RATE_LIMIT_PER_MINUTE) || 0,
    ledgerPath: join(dataDir, 'usage.json'),
    cache: env.DISABLE_CACHE === '1' ? null : new AudioCache(join(dataDir, 'audio'), Number(env.CACHE_TTL_MS) || 30 * 24 * 3600 * 1000),
  };
}

export function startServer(env = process.env) {
  const generated = !env.APP_SHARED_TOKEN;
  const config = configFromEnv(env);
  const server = createServer(createTtsProxy(config));
  const port = Number(env.PORT) || 8787;
  server.listen(port, () => {
    console.log(`tts-proxy listening on :${port}`);
    if (generated) console.log('APP_SHARED_TOKEN not set; generated for this run. Set it explicitly for the app.');
    if (!config.serviceAccount) console.log('Google TTS not configured. Set GOOGLE_TTS_SERVICE_ACCOUNT_JSON or GOOGLE_APPLICATION_CREDENTIALS.');
  });
  return server;
}
