"""Kaya Voice API — secure, model-agnostic inference gateway.

The service deliberately refuses inference until Kaya-owned model adapters are loaded.
It never silently forwards audio to a third-party speech provider.
"""
from __future__ import annotations

import os
import secrets
from typing import Protocol

from fastapi import FastAPI, File, Header, HTTPException, UploadFile
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field

MAX_AUDIO_BYTES = int(os.getenv("KAYA_MAX_AUDIO_BYTES", str(24 * 1024 * 1024)))
API_TOKEN = os.getenv("KAYA_API_TOKEN", "").strip()


class AsrEngine(Protocol):
    def transcribe(self, audio: bytes, mime_type: str, language: str) -> str: ...


class TtsEngine(Protocol):
    def synthesize(self, text: str, language: str, voice: str, style: str) -> tuple[bytes, str]: ...


app = FastAPI(title="Kaya Voice API", version="1.0.0")
app.state.asr_engine = None
app.state.tts_engine = None


def _install_real_engines() -> None:
    """Wire real local engines (faster-whisper / Piper) when packages+weights exist.

    Keeps the honest contract: engines stay None (endpoints return 503) unless a real
    model is installed and loadable. No fake inference is ever substituted.
    """
    try:
        from .engines import AsrUnavailable, TtsUnavailable, asr_engine, tts_engine
    except Exception:
        return

    class _WhisperAdapter:
        def transcribe(self, audio: bytes, mime_type: str, language: str) -> str:
            lang = (language or "").split("-")[0].lower() or None
            suffix = ".wav"
            if "mpeg" in mime_type or "mp3" in mime_type:
                suffix = ".mp3"
            elif "webm" in mime_type:
                suffix = ".webm"
            elif "ogg" in mime_type:
                suffix = ".ogg"
            elif "mp4" in mime_type or "m4a" in mime_type:
                suffix = ".m4a"
            try:
                result = asr_engine.transcribe(audio, f"audio{suffix}", lang)
            except AsrUnavailable as exc:
                raise RuntimeError(str(exc)) from exc
            return str(result.get("text", ""))

    class _PiperAdapter:
        def synthesize(self, text: str, language: str, voice: str, style: str) -> tuple[bytes, str]:
            try:
                return tts_engine.synthesize_wav(text, voice), "audio/wav"
            except TtsUnavailable as exc:
                raise RuntimeError(str(exc)) from exc

    try:
        if asr_engine.status().available:
            app.state.asr_engine = _WhisperAdapter()
    except Exception:
        pass
    try:
        if tts_engine.status().available:
            app.state.tts_engine = _PiperAdapter()
    except Exception:
        pass


_install_real_engines()


class SpeechRequest(BaseModel):
    text: str = Field(min_length=1, max_length=4000)
    language: str = Field(default="hi-IN", max_length=24)
    voice: str = Field(default="kaya-female", max_length=80)
    style: str = Field(default="natural", max_length=40)


def authorize(authorization: str | None) -> None:
    if not API_TOKEN:
        raise HTTPException(status_code=503, detail="Kaya API token is not configured on the server.")
    scheme, _, supplied = (authorization or "").partition(" ")
    if scheme.lower() != "bearer" or not supplied or not secrets.compare_digest(supplied, API_TOKEN):
        raise HTTPException(status_code=401, detail="Invalid API credentials.")


@app.get("/health")
def health():
    from .engines import piper_voice_catalog
    return {
        "service": "kaya-voice-api",
        "status": "ok",
        "asr_ready": app.state.asr_engine is not None,
        "tts_ready": app.state.tts_engine is not None,
        "third_party_fallback": False,
        "tts_voices": piper_voice_catalog(),
    }


@app.post("/v1/audio/transcriptions")
async def transcribe(
    file: UploadFile = File(...),
    language: str = "hi-IN",
    authorization: str | None = Header(default=None),
):
    authorize(authorization)
    engine: AsrEngine | None = app.state.asr_engine
    if engine is None:
        raise HTTPException(status_code=503, detail="Kaya-owned ASR model is not loaded.")
    mime = (file.content_type or "application/octet-stream").lower()
    if not (mime.startswith("audio/") or mime.startswith("video/") or mime == "application/octet-stream"):
        raise HTTPException(status_code=415, detail="Unsupported media type.")
    data = await file.read(MAX_AUDIO_BYTES + 1)
    if not data:
        raise HTTPException(status_code=400, detail="Uploaded media is empty.")
    if len(data) > MAX_AUDIO_BYTES:
        raise HTTPException(status_code=413, detail="Media exceeds the configured upload limit.")
    try:
        text = engine.transcribe(data, mime, language[:24]).strip()
    except Exception as exc:
        raise HTTPException(status_code=500, detail="Kaya ASR inference failed.") from exc
    if not text:
        raise HTTPException(status_code=422, detail="Kaya ASR returned an empty transcript.")
    return {"text": text, "language": language[:24], "engine": "kaya-owned"}


@app.post("/v1/audio/speech")
def synthesize(request: SpeechRequest, authorization: str | None = Header(default=None)):
    authorize(authorization)
    engine: TtsEngine | None = app.state.tts_engine
    if engine is None:
        raise HTTPException(status_code=503, detail="Kaya-owned neural TTS model is not loaded.")
    try:
        audio, mime = engine.synthesize(request.text, request.language, request.voice, request.style)
    except Exception as exc:
        raise HTTPException(status_code=500, detail="Kaya TTS inference failed.") from exc
    if not audio:
        raise HTTPException(status_code=422, detail="Kaya TTS returned empty audio.")
    from fastapi.responses import Response
    return Response(content=audio, media_type=mime, headers={"X-Kaya-Engine": "kaya-owned"})


@app.exception_handler(Exception)
async def unexpected_error_handler(_, exc: Exception):
    # Do not leak stack traces, credentials, or uploaded audio in API responses.
    return JSONResponse(status_code=500, content={"detail": "Internal Kaya API error."})
