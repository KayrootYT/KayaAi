"""Kaya backend inference engines.

Honesty contract: when no real engine/weights are installed, every function reports
unavailability with a precise reason and the API layer returns HTTP 503. This module
NEVER fabricates transcriptions or audio.
"""
from __future__ import annotations

import os
import threading
import wave
from dataclasses import dataclass
from pathlib import Path


@dataclass
class EngineStatus:
    available: bool
    engine: str
    reason: str
    model: str | None = None


class AsrUnavailable(RuntimeError):
    pass


class TtsUnavailable(RuntimeError):
    pass


def models_dir() -> Path:
    path = Path(os.environ.get("KAYA_MODELS_DIR", str(Path(__file__).resolve().parent.parent / "models")))
    path.mkdir(parents=True, exist_ok=True)
    return path


def device() -> str:
    return os.environ.get("KAYA_DEVICE", "cpu").lower()


class WhisperAsrEngine:
    """Real ASR via faster-whisper (Whisper models, MIT). Lazy-loads once per process."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._model = None
        self._load_error: str | None = None

    def status(self) -> EngineStatus:
        model_dir = os.environ.get("KAYA_WHISPER_MODEL", "").strip()
        weight_dir = models_dir() / "asr-whisper"
        if not model_dir and not weight_dir.is_dir():
            return EngineStatus(False, "faster-whisper", "No whisper model configured (set KAYA_WHISPER_MODEL or place models/asr-whisper/)")
        try:
            import faster_whisper  # noqa: F401
        except Exception as exc:  # ImportError and friends
            return EngineStatus(False, "faster-whisper", f"faster-whisper not installed: {exc}")
        return EngineStatus(True, "faster-whisper", "ready", model_dir or str(weight_dir))

    def transcribe(self, audio_bytes: bytes, filename: str, language: str | None) -> dict:
        status = self.status()
        if not status.available:
            raise AsrUnavailable(status.reason)
        with self._lock:
            if self._model is None and self._load_error is None:
                try:
                    from faster_whisper import WhisperModel

                    model_ref = os.environ.get("KAYA_WHISPER_MODEL", "").strip() or str(models_dir() / "asr-whisper")
                    compute = os.environ.get("KAYA_WHISPER_COMPUTE", "int8")
                    self._model = WhisperModel(model_ref, device=device(), compute_type=compute)
                except Exception as exc:
                    self._load_error = f"Whisper model load failed: {exc}"
            if self._model is None:
                raise AsrUnavailable(self._load_error or "Whisper model unavailable")
            import tempfile

            suffix = Path(filename).suffix or ".wav"
            with tempfile.NamedTemporaryFile(suffix=suffix, delete=False) as tmp:
                tmp.write(audio_bytes)
                tmp_path = tmp.name
            try:
                segments, info = self._model.transcribe(
                    tmp_path,
                    beam_size=1,
                    language=language or None,
                    vad_filter=True,
                )
                parts = []
                for seg in segments:
                    parts.append(
                        {
                            "start": round(float(seg.start), 3),
                            "end": round(float(seg.end), 3),
                            "text": seg.text.strip(),
                        }
                    )
                text = " ".join(p["text"] for p in parts).strip()
                return {
                    "text": text,
                    "language": getattr(info, "language", language),
                    "duration_seconds": round(float(getattr(info, "duration", 0.0) or 0.0), 3),
                    "segments": parts,
                    "engine": "faster-whisper",
                }
            finally:
                try:
                    os.unlink(tmp_path)
                except OSError:
                    pass


class PiperTtsEngine:
    """Real neural TTS via Piper (MIT). Requires piper-tts + a licensed voice .onnx."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._voice = None
        self._load_error: str | None = None

    def _voice_path(self) -> Path | None:
        configured = os.environ.get("KAYA_PIPER_VOICE", "").strip()
        if configured:
            return Path(configured)
        candidates = sorted((models_dir() / "tts-piper").glob("*.onnx")) if (models_dir() / "tts-piper").is_dir() else []
        return candidates[0] if candidates else None

    def status(self) -> EngineStatus:
        voice = self._voice_path()
        if voice is None or not voice.is_file():
            return EngineStatus(False, "piper", "No Piper voice .onnx configured (set KAYA_PIPER_VOICE or place models/tts-piper/*.onnx)")
        try:
            import piper  # noqa: F401
        except Exception as exc:
            return EngineStatus(False, "piper", f"piper-tts not installed: {exc}")
        return EngineStatus(True, "piper", "ready", str(voice))

    def synthesize_wav(self, text: str, voice: str | None) -> bytes:
        status = self.status()
        if not status.available:
            raise TtsUnavailable(status.reason)
        with self._lock:
            if self._voice is None and self._load_error is None:
                try:
                    from piper import PiperVoice

                    self._voice = PiperVoice.load(str(self._voice_path()))
                except Exception as exc:
                    self._load_error = f"Piper voice load failed: {exc}"
            if self._voice is None:
                raise TtsUnavailable(self._load_error or "Piper voice unavailable")
            import io

            buffer = io.BytesIO()
            with wave.open(buffer, "wb") as wav:
                wav.setnchannels(1)
                wav.setsampwidth(2)
                wav.setframerate(self._voice.config.sample_rate)
                for chunk in self._voice.synthesize(text):
                    wav.writeframes(chunk.audio_int16_bytes)
            return buffer.getvalue()


asr_engine = WhisperAsrEngine()
tts_engine = PiperTtsEngine()
