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
