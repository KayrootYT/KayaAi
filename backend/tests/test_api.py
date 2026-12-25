import importlib

from fastapi.testclient import TestClient

from app import main


class FakeAsr:
    def transcribe(self, audio: bytes, mime_type: str, language: str) -> str:
        assert audio == b"audio-bytes"
        assert mime_type == "audio/wav"
        assert language == "hi-IN"
        return "नमस्ते Kaya"


class FakeTts:
    def synthesize(self, text: str, language: str, voice: str, style: str):
        return b"fake-audio", "audio/wav"


def setup_function():
    main.API_TOKEN = "test-token-with-at-least-24-characters"
    main.app.state.asr_engine = None
    main.app.state.tts_engine = None


def auth():
    return {"Authorization": f"Bearer {main.API_TOKEN}"}


def test_health_reports_models_not_ready_without_fallback():
    response = TestClient(main.app).get("/health")
    assert response.status_code == 200
    assert response.json()["asr_ready"] is False
    assert response.json()["tts_ready"] is False
    assert response.json()["third_party_fallback"] is False
    assert set(response.json()["tts_voices"]) == {"priyamvada", "pratham"}


def test_transcription_rejects_missing_or_invalid_token():
    client = TestClient(main.app)
    response = client.post(
        "/v1/audio/transcriptions",
        files={"file": ("sample.wav", b"audio-bytes", "audio/wav")},
    )
    assert response.status_code == 401


def test_transcription_returns_503_until_kaya_asr_is_loaded():
    client = TestClient(main.app)
    response = client.post(
        "/v1/audio/transcriptions",
        headers=auth(),
        files={"file": ("sample.wav", b"audio-bytes", "audio/wav")},
    )
    assert response.status_code == 503


def test_transcription_uses_loaded_kaya_asr():
    main.app.state.asr_engine = FakeAsr()
    response = TestClient(main.app).post(
        "/v1/audio/transcriptions",
        headers=auth(),
        params={"language": "hi-IN"},
        files={"file": ("sample.wav", b"audio-bytes", "audio/wav")},
    )
    assert response.status_code == 200
    assert response.json()["text"] == "नमस्ते Kaya"
    assert response.json()["engine"] == "kaya-owned"


def test_transcription_rejects_unsupported_media():
    main.app.state.asr_engine = FakeAsr()
    response = TestClient(main.app).post(
        "/v1/audio/transcriptions",
        headers=auth(),
        files={"file": ("sample.txt", b"not-audio", "text/plain")},
    )
    assert response.status_code == 415


def test_speech_returns_503_until_kaya_tts_is_loaded():
    response = TestClient(main.app).post(
        "/v1/audio/speech",
        headers=auth(),
        json={"text": "Hello Kaya"},
    )
    assert response.status_code == 503


def test_speech_uses_loaded_kaya_tts():
    main.app.state.tts_engine = FakeTts()
    response = TestClient(main.app).post(
        "/v1/audio/speech",
        headers=auth(),
        json={"text": "Hello Kaya"},
    )
    assert response.status_code == 200
    assert response.content == b"fake-audio"
    assert response.headers["content-type"] == "audio/wav"
    assert response.headers["x-kaya-engine"] == "kaya-owned"


def test_speech_passes_selected_hindi_voice_to_engine():
    calls = []

    class VoiceRecordingTts(FakeTts):
        def synthesize(self, text, language, voice, style):
            calls.append(voice)
            return b"fake-pratham-audio", "audio/wav"

    main.app.state.tts_engine = VoiceRecordingTts()
    response = TestClient(main.app).post(
        "/v1/audio/speech",
        headers=auth(),
        json={"text": "नमस्ते", "language": "hi-IN", "voice": "pratham"},
    )
    assert response.status_code == 200
    assert response.content == b"fake-pratham-audio"
    assert calls == ["pratham"]
