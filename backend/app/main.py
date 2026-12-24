"""Kaya Backend — real ASR/TTS inference API.

Security model:
- If KAYA_API_TOKEN is set, every /v1/* endpoint requires it (X-API-Key or Bearer).
- If it is NOT set, endpoints refuse requests (503 auth_not_configured) unless
  KAYA_ALLOW_OPEN_LOCAL=1 (explicit local-dev opt-in). No silent open API.
- Tokens/keys are never logged.

Honesty model:
- /v1/asr and /v1/tts return 503 with a precise reason when real weights/engines are
  missing. They never fabricate transcription text or audio.
"""
from __future__ import annotations

import json
import logging
import os
import time
from pathlib import Path

from fastapi import Depends, FastAPI, File, Form, HTTPException, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse, StreamingResponse
from pydantic import BaseModel, Field

from .engines import AsrUnavailable, TtsUnavailable, asr_engine, device, models_dir, tts_engine

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
log = logging.getLogger("kaya-backend")

MAX_UPLOAD_BYTES = int(os.environ.get("KAYA_MAX_UPLOAD_MB", "25")) * 1024 * 1024
MAX_TEXT_CHARS = 2000


def _expected_token() -> str:
    return os.environ.get("KAYA_API_TOKEN", "").strip()


def _open_local_allowed() -> bool:
    return os.environ.get("KAYA_ALLOW_OPEN_LOCAL", "0") == "1"


async def require_token(request: Request) -> None:
    expected = _expected_token()
    if not expected:
        if _open_local_allowed():
            return
        raise HTTPException(status_code=503, detail="auth_not_configured: set KAYA_API_TOKEN on the server")
    provided = request.headers.get("x-api-key", "").strip()
    authorization = request.headers.get("authorization", "")
    if authorization.lower().startswith("bearer "):
        provided = authorization[7:].strip()
    if provided != expected:
        raise HTTPException(status_code=401, detail="unauthorized")


class TtsRequest(BaseModel):
    text: str = Field(min_length=1, max_length=MAX_TEXT_CHARS)
    voice: str | None = None
    language: str | None = None


def _model_registry() -> list[dict]:
    root = models_dir()
    entries: list[dict] = []
    if not root.is_dir():
        return entries
    for path in sorted(root.rglob("*")):
        if path.is_file() and path.suffix.lower() in {".onnx", ".pt", ".pth", ".bin", ".json", ".tflite"}:
            meta = {}
            meta_path = path.with_suffix(path.suffix + ".json")
            if meta_path.is_file():
                try:
                    meta = json.loads(meta_path.read_text(encoding="utf-8"))
                except Exception:
                    meta = {}
            entries.append(
                {
                    "name": path.name,
                    "path": str(path.relative_to(root)),
                    "size_bytes": path.stat().st_size,
                    "version": meta.get("version") or meta.get("model_version") or "unknown",
                    "kind": meta.get("kind") or ("tts" if "tts" in str(path) else "asr" if "asr" in str(path) else "unknown"),
                }
            )
    return entries


app = FastAPI(
    title="Kaya Voice Backend",
    version="0.1.0",
    description="Real ASR/TTS inference for KayaAI. Returns 503 with a precise reason when weights are missing — never fake output.",
)

_cors = [o.strip() for o in os.environ.get("KAYA_CORS_ORIGINS", "*").split(",") if o.strip()]
app.add_middleware(
    CORSMiddleware,
    allow_origins=_cors or ["*"],
    allow_methods=["GET", "POST"],
    allow_headers=["Content-Type", "X-API-Key", "Authorization"],
)


@app.middleware("http")
async def log_requests(request: Request, call_next):
    started = time.perf_counter()
    response = await call_next(request)
    log.info("%s %s -> %s (%.0f ms)", request.method, request.url.path, response.status_code, (time.perf_counter() - started) * 1000)
    return response


@app.get("/health")
def health() -> dict:
    return {"status": "ok", "service": "kaya-backend", "version": app.version}


@app.get("/ready", dependencies=[Depends(require_token)])
def ready() -> dict:
    asr = asr_engine.status()
    tts = tts_engine.status()
    ready_flag = asr.available and tts.available
    return {
        "status": "ready" if ready_flag else "degraded",
        "device": device(),
        "auth_configured": bool(_expected_token()) or _open_local_allowed(),
        "asr": {"available": asr.available, "engine": asr.engine, "reason": asr.reason, "model": asr.model},
        "tts": {"available": tts.available, "engine": tts.engine, "reason": tts.reason, "model": tts.model},
        "models": _model_registry(),
    }


@app.get("/v1/models", dependencies=[Depends(require_token)])
def list_models() -> dict:
    return {"models": _model_registry()}


@app.post("/v1/asr/transcribe", dependencies=[Depends(require_token)])
async def transcribe(
    audio: UploadFile = File(...),
    language: str | None = Form(default=None),
) -> dict:
    data = await audio.read()
    if len(data) == 0:
        raise HTTPException(status_code=400, detail="empty audio upload")
    if len(data) > MAX_UPLOAD_BYTES:
        raise HTTPException(status_code=413, detail=f"audio too large (max {MAX_UPLOAD_BYTES // (1024 * 1024)} MB)")
    try:
        return asr_engine.transcribe(data, audio.filename or "audio.wav", language)
    except AsrUnavailable as exc:
        raise HTTPException(status_code=503, detail=f"asr_unavailable: {exc}") from exc
    except Exception as exc:  # decode/engine failures must surface, never fake text
        log.warning("ASR failed: %s", type(exc).__name__)
        raise HTTPException(status_code=422, detail=f"asr_failed: {type(exc).__name__}: {exc}") from exc


@app.post("/v1/tts/synthesize", dependencies=[Depends(require_token)])
def synthesize(request: TtsRequest):
    text = request.text.strip()
    if not text:
        raise HTTPException(status_code=400, detail="text is empty")
    try:
        wav_bytes = tts_engine.synthesize_wav(text, request.voice)
    except TtsUnavailable as exc:
        raise HTTPException(status_code=503, detail=f"tts_unavailable: {exc}") from exc

    def stream():
        view = memoryview(wav_bytes)
        step = 64 * 1024
        for i in range(0, len(view), step):
            yield view[i : i + step]

    return StreamingResponse(stream(), media_type="audio/wav", headers={"Content-Length": str(len(wav_bytes))})
