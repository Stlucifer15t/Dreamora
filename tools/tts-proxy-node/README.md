# NoveLA TTS Proxy (Google Cloud Text-to-Speech, self-hosted)

A **free, open-source, zero-dependency** secure backend for NoveLA's optional *Google Cloud*
narration engine. **You create + run it yourself; nothing here is deployed; no paid hosting
tier is required.** Run it on anything with Node 18+: a VPS, a Raspberry Pi, a home server,
a container on your own infra. The Android app only ever talks to *your* proxy; **Google API
keys / service-account keys never ship inside the app.**

```bash
npm test                       # 22 tests, no network
cp .env.example .env           # fill in
node --env-file=.env server.mjs
# or plain `PORT=8787 APP_SHARED_TOKEN=… node server.mjs`
```

## Why a backend at all

Google Cloud TTS must not be called straight from a phone app: you'd have to embed a secret
in a distributed APK, anyone could extract it and spend your Google credit, and you couldn't
apply rate limits or usage caps. This proxy holds `GOOGLE_TTS_SERVICE_ACCOUNT_JSON`
server-side, requires `x-tts-token` from the app (a separate shared token you choose, *not*
your Google key), validates requests, applies **monthly character caps + per-client caps +
rate limiting**, caches generated audio, and meters usage.

## Google Cloud setup (what only you can do — no keys are included)

1. **Google Cloud project** + enable **Cloud Text-to-Speech API**. No key, project name, or
   credentials are shipped in this repo.
2. **Billing must be enabled** on the Google Cloud project, even inside the free allowance.
3. **Service account** with minimal permission to call Cloud TTS (e.g. `roles/cloudtts.user`
   if it fits your project); create a key; put the one-line JSON in
   `GOOGLE_TTS_SERVICE_ACCOUNT_JSON`, or mount the key file + `GOOGLE_APPLICATION_CREDENTIALS`.
   Keep it out of git. (Workload identity / OIDC instead of a static key is preferable where
   your host supports it; this proxy accepts pre-authenticated `fetch` in tests but the
   built-in server uses service-account JWT.)
4. Check **current pricing + SKU** for the voices you allow; set `MONTHLY_CHAR_CAP`; set a
   **Google Cloud budget alert**; consider `ALLOWED_VOICES` to restrict expensive voices.
5. Google bills **per character** (all input incl. spaces/newlines + SSML tags except
   `<mark>`). Cache keyed by content+voice+settings avoids *this proxy* re-billing repeated
   identical requests; it cannot refund Google charges already made.

**Free usage, honestly:** hosting this backend is free; your server costs are yours; Google
Cloud TTS has monthly free character allowances (per current Google pricing, e.g. Standard/
WaveNet vs Neural2 vs Chirp3-HD vs Studio have different caps) *then* per-character charges;
nothing here can guarantee you stay inside a free tier. Check Google's live pricing.

## API

All except `/health` need header `x-tts-token: <APP_SHARED_TOKEN>` (or `Authorization: Bearer …`).

- `GET /health` → `{ ok, googleConfigured }`
- `GET /v1/voices?languageCode=en-US`
- `POST /v1/synthesize`
  ```json
  {
    "text": "plain text"                     // OR
    "ssml": "<speak>Hi <break time=\"300ms\"/></speak>",
    "voice": { "languageCode": "en-US", "name": "en-US-Neural2-F", "ssmlGender": "FEMALE" },
    "audioConfig": { "speakingRate": 1.0, "pitch": 0, "volumeGainDb": 0, "sampleRateHertz": 24000 }
  }
  ```
  → `audio/wav` (PCM16 `LINEAR16`, mono). `X-TTS-Cache: hit|miss`. Errors `{ error }`.
  `speakingRate` 0.25–4; `pitch` -20..20; `volumeGainDb` -96..16. Plain text is
  XML-escaped; raw SSML must be a single `<speak>…</speak>`; only
  `break emphasis prosody say-as sub phoneme p s paragraph sentence audio mark describe`
  (or `ALLOWED_SSML_TAGS`) + safe entities; `<script>`, `<!DOCTYPE>`, external `src/href`,
  unsafe entities rejected. Nothing is added or rewritten silently.
- `GET /v1/usage` → `{ month, total, requests, clientChars, monthlyCap, perClientMonthlyCap }`

## What this is NOT

- Not a paid cloud. Google Cloud TTS voice quality (Neural2 / WaveNet / Chirp 3 HD /
  Studio / Gemini voices per your account) needs **your** Google project + billing.
- Not a Supertonic server. NoveLA's Supertonic 2 / Supertonic 3 engines are on-device.
- Not an Android-TTS improver; it is the secure Google Cloud path only.
- Audio cache + usage files live under `DATA_DIR`; delete to reset.
