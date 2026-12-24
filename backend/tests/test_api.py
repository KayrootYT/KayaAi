from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)
AUTH = {"X-API-Key": "test-token"}


def test_health_is_public():
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json()["status"] == "ok"


def test_ready_requires_token():
    assert client.get("/ready").status_code == 401
    assert client.get("/ready", headers={"X-API-Key": "wrong"}).status_code == 401


def test_ready_reports_missing_weights_honestly():
    response = client.get("/ready", headers=AUTH)
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "degraded"
    assert body["asr"]["available"] is False
    assert body["tts"]["available"] is False
    assert body["asr"]["reason"]


def test_asr_without_weights_is_503_never_fake_text():
    response = client.post(
        "/v1/asr/transcribe",
        headers=AUTH,
        files={"audio": ("clip.wav", b"RIFFfake", "audio/wav")},
    )
    assert response.status_code == 503
    assert "asr_unavailable" in response.json()["detail"]


def test_tts_without_weights_is_503_never_fake_audio():
    response = client.post("/v1/tts/synthesize", headers=AUTH, json={"text": "Namaste Kaya"})
    assert response.status_code == 503
    assert "tts_unavailable" in response.json()["detail"]


def test_models_empty_when_no_weights():
    response = client.get("/v1/models", headers=AUTH)
    assert response.status_code == 200
    assert response.json()["models"] == []


def test_tts_rejects_empty_text():
    response = client.post("/v1/tts/synthesize", headers=AUTH, json={"text": "   "})
    # Pydantic strips nothing; whitespace-only fails synthesis path as empty after strip.
    assert response.status_code in (400, 422)
