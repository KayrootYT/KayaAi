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


PIPER_VOICES: dict[str, dict[str, str]] = {
    "priyamvada": {
        "label": "Priyamvada",
        "filename": "hi_IN-priyamvada-medium.onnx",
        "url": "https://huggingface.co/rhasspy/piper-voices/resolve/main/hi/hi_IN/priyamvada/medium/hi_IN-priyamvada-medium.onnx",
        "license": "CC BY-NC-SA 4.0",
    },
    "pratham": {
        "label": "Pratham",
        "filename": "hi_IN-pratham-medium.onnx",
        "url": "https://huggingface.co/rhasspy/piper-voices/resolve/main/hi/hi_IN/pratham/medium/hi_IN-pratham-medium.onnx",
        "license": "CC BY-NC-SA 4.0",
    },
}


def piper_voice_catalog() -> dict[str, dict[str, str]]:
    """Public metadata only; model weights are deliberately never committed."""
    return {key: dict(value) for key, value in PIPER_VOICES.items()}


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
    """Real neural TTS via Piper with selectable Hindi voices."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._voices: dict[str, object] = {}
        self._load_errors: dict[str, str] = {}

    def _voice_path(self, voice: str | None = None) -> Path | None:
        configured = os.environ.get("KAYA_PIPER_VOICE", "").strip()
        if configured and not voice:
            return Path(configured)
        requested = (voice or os.environ.get("KAYA_PIPER_DEFAULT", "priyamvada")).strip().lower()
        if requested not in PIPER_VOICES:
            requested = os.environ.get("KAYA_PIPER_DEFAULT", "priyamvada").strip().lower()
        if requested in PIPER_VOICES:
            catalog_path = models_dir() / "tts-piper" / PIPER_VOICES[requested]["filename"]
            # An explicit voice must never silently become a different speaker.
            return catalog_path
        if configured and requested not in PIPER_VOICES:
            return Path(configured)
        candidates = sorted((models_dir() / "tts-piper").glob("*.onnx")) if (models_dir() / "tts-piper").is_dir() else []
        return candidates[0] if candidates else None

    def _voice_id_for_path(self, path: Path) -> str:
        for voice_id, metadata in PIPER_VOICES.items():
            if path.name == metadata["filename"]:
                return voice_id
        return path.stem

    def status(self, voice: str | None = None) -> EngineStatus:
        voice_path = self._voice_path(voice)
        if voice_path is None or not voice_path.is_file():
            return EngineStatus(False, "piper", "No Piper Hindi voice installed (download Priyamvada/Pratham into models/tts-piper/)")
        sidecar = Path(str(voice_path) + ".json")
        if not sidecar.is_file():
            return EngineStatus(False, "piper", f"Piper sidecar missing: {sidecar.name}", str(voice_path))
        try:
            import piper  # noqa: F401
        except Exception as exc:
            return EngineStatus(False, "piper", f"piper-tts not installed: {exc}")
        return EngineStatus(True, "piper", "ready", str(voice_path))

    def synthesize_wav(self, text: str, voice: str | None) -> bytes:
        voice_path = self._voice_path(voice)
        status = self.status(voice)
        if not status.available or voice_path is None:
            raise TtsUnavailable(status.reason)
        voice_id = self._voice_id_for_path(voice_path)
        with self._lock:
            if voice_id not in self._voices and voice_id not in self._load_errors:
                try:
                    from piper import PiperVoice
                    self._voices[voice_id] = PiperVoice.load(str(voice_path))
                except Exception as exc:
                    self._load_errors[voice_id] = f"Piper voice load failed: {exc}"
            loaded = self._voices.get(voice_id)
            if loaded is None:
                raise TtsUnavailable(self._load_errors.get(voice_id, "Piper voice unavailable"))
            import io
            buffer = io.BytesIO()
            with wave.open(buffer, "wb") as wav:
                wav.setnchannels(1)
                wav.setsampwidth(2)
                wav.setframerate(loaded.config.sample_rate)
                for chunk in loaded.synthesize(text):
                    wav.writeframes(chunk.audio_int16_bytes)
            return buffer.getvalue()


asr_engine = WhisperAsrEngine()
tts_engine = PiperTtsEngine()
