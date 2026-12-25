# Kaya Voice API

A first-party inference gateway for Kaya-owned speech models. It is intentionally not a proxy to Gemini, Android Speech Services, or another hosted speech provider.

## Run locally

```bash
python -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
export KAYA_API_TOKEN="$(python -c 'import secrets; print(secrets.token_urlsafe(32))')"
uvicorn app.main:app --host 0.0.0.0 --port 8000
```

Deploy only behind HTTPS. Keep `KAYA_API_TOKEN` in the server secret manager; never commit it or embed it in the APK.

## API

- `GET /health`: readiness flags; does not expose secrets.
- `POST /v1/audio/transcriptions`: multipart `file` plus `language`; Bearer auth required.
- `POST /v1/audio/speech`: JSON `text`, `language`, `voice`, `style`; returns audio bytes.

The inference adapters are deliberately unset in this foundation commit. Until Kaya's trained ASR and neural TTS runtimes are integrated, inference routes return HTTP 503 instead of pretending to work or silently calling a third-party model.

Set `KAYA_MAX_AUDIO_BYTES` to adjust the upload ceiling (default 24 MiB). Add rate limiting, TLS termination, request tracing with redacted metadata, and a managed secret store before public deployment.

## Hindi Piper voices: Priyamvada and Pratham

The Piper adapter (`app/engines.py`) loads a real Piper voice when one is
configured; until then TTS readiness stays `false` and `/v1` audio speech
returns an honest 503 (never a fake voice).

The backend supports two selectable Hindi voices:

- `priyamvada` → `hi_IN-priyamvada-medium.onnx`
- `pratham` → `hi_IN-pratham-medium.onnx`

Both are 22,050 Hz Piper voices and require the matching `.onnx.json`
sidecar. Their model-card license is CC BY-NC-SA 4.0 (non-commercial).

```bash
pip install piper-tts
python backend/scripts/download_piper_hindi.py
# Or download just one:
# python backend/scripts/download_piper_hindi.py priyamvada
# python backend/scripts/download_piper_hindi.py pratham
export KAYA_PIPER_DEFAULT=priyamvada
curl -s http://localhost:8000/health   # tts_ready must become true
```

Pass `"voice": "priyamvada"` or `"voice": "pratham"` to
`POST /v1/audio/speech`. The health response lists both voice IDs and
metadata. Piper voices with `phoneme_type: espeak` need the server-side
piper-tts phonemizer, which is why this voice runs on the Kaya Backend
server rather than inside the Android APK. In the app, select TTS backend
"Kaya API (Under Training)" once the server is deployed.
