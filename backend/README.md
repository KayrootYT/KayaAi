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

## Piper voice (e.g. Hindi Priyamvada)

The Piper adapter (`app/engines.py`) loads a real Piper voice when one is
configured; until then TTS readiness stays `false` and `/v1` audio speech
returns an honest 503 (never a fake voice).

Priyamvada (`hi_IN-priyamvada-medium`, 22050 Hz, espeak phonemizer) example:

```bash
pip install piper-tts
mkdir -p models/tts-piper
# download the .onnx and .onnx.json side by side from
# https://huggingface.co/rhasspy/piper-voices/tree/main/hi/hi_IN/priyamvada/medium
curl -L -o models/tts-piper/hi_IN-priyamvada-medium.onnx \
  https://huggingface.co/rhasspy/piper-voices/resolve/main/hi/hi_IN/priyamvada/medium/hi_IN-priyamvada-medium.onnx
curl -L -o models/tts-piper/hi_IN-priyamvada-medium.onnx.json \
  https://huggingface.co/rhasspy/piper-voices/resolve/main/hi/hi_IN/priyamvada/medium/hi_IN-priyamvada-medium.onnx.json
export KAYA_PIPER_VOICE="$PWD/models/tts-piper/hi_IN-priyamvada-medium.onnx"
# or simply leave the voice in models/tts-piper/*.onnx (first sorted file wins)
curl -s http://localhost:8000/health   # tts_ready must become true
```

Notes: the Priyamvada model-card license is CC BY-NC-SA 4.0
(non-commercial) — keep it for personal/self-hosted use only. Piper voices
with `phoneme_type: espeak` (like Priyamvada) need the server-side
piper-tts phonemizer, which is why this voice runs on the Kaya Backend
server rather than inside the Android APK. In the app, select TTS backend
"Kaya API (Under Training)" once the server is deployed.
