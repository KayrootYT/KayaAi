# Kaya Voice Backend

Real inference API for KayaAI speech:
- `GET /health` — public liveness.
- `GET /ready` — auth required; reports per-engine availability (ASR/TTS) and loaded model info.
- `GET /v1/models` — model registry scan of `KAYA_MODELS_DIR`.
- `POST /v1/asr/transcribe` — multipart `audio` upload (+ optional `language`) → transcript + segments (Whisper via faster-whisper).
- `POST /v1/tts/synthesize` — JSON `{text, voice?, language?}` → streamed `audio/wav` (Piper voice).

## Honesty contract
When engine packages or weights are missing, ASR/TTS return **503 with a precise reason**.
The backend never invents a transcription or synthesizes fake audio.

## Auth
Set `KAYA_API_TOKEN` on the server. Clients send it as `X-API-Key` or `Authorization: Bearer …`.
If no token is configured, `/v1/*` refuses requests (503 `auth_not_configured`) unless
`KAYA_ALLOW_OPEN_LOCAL=1` is explicitly set for local development.

## Run (no weights — readiness/degraded mode)
```bash
pip install -r backend/requirements.txt
KAYA_API_TOKEN=your-secret-token uvicorn app.main:app --app-dir backend --port 8000
curl -H "X-API-Key: your-secret-token" localhost:8000/ready
```

## Run with real weights
```bash
pip install -r backend/requirements-inference.txt   # faster-whisper + piper-tts, needs ffmpeg for whisper decode
mkdir -p backend/models/asr-whisper backend/models/tts-piper
# place Whisper model files in backend/models/asr-whisper (or set KAYA_WHISPER_MODEL=base|small|...)
# place a licensed Piper voice (.onnx + .onnx.json) in backend/models/tts-piper (or set KAYA_PIPER_VOICE=/path/voice.onnx)
KAYA_API_TOKEN=your-secret-token KAYA_DEVICE=cpu uvicorn app.main:app --app-dir backend --port 8000
```

## Tests
```bash
pip install pytest httpx
python -m pytest backend/tests -v
```
Tests pin the no-weights behaviour (401/503 honesty). Inference tests with real weights are
marked by the environment: when weights are present, `/ready` flips to available and the
ASR/TTS endpoints perform real inference — run them manually against a dev server.

## Licensing notes
- faster-whisper / Whisper model weights: MIT (Whisper) — see upstream licenses.
- Piper voices: each voice's license is stated by its publisher (check the `.onnx.json`/source); only bundle voices you may redistribute.
- This backend code: project license of KayaAI repository.
