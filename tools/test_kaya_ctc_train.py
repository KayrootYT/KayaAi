import json
import math
import struct
import tempfile
import unittest
import wave
from pathlib import Path

from kaya_ctc_train import (
    KayaRandomCtcModel,
    KayaTokenizer,
    extract_energy_mel_proxy,
    train_from_prepared,
)


def _write_tone_wav(path: Path, seconds: float = 0.6, freq: float = 220.0) -> None:
    rate = 16_000
    n = int(rate * seconds)
    pcm = bytearray()
    for i in range(n):
        val = int(12000 * math.sin(2.0 * math.pi * freq * i / rate))
        pcm.extend(struct.pack("<h", val))
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(rate)
        wav.writeframes(pcm)


class KayaCtcTrainTest(unittest.TestCase):
    def test_tokenizer_handles_hindi_hinglish_and_ctc_collapse(self) -> None:
        tok = KayaTokenizer()
        ids = tok.encode("नमस्ते kaya 12")
        self.assertGreater(len(ids), 5)
        # Simulate CTC duplicates and blanks
        h = tok.encode("hi")
        collapsed = tok.decode_ctc([0, h[0], h[0], 0, h[1], 0])
        self.assertEqual(collapsed, "hi")

    def test_random_model_is_untrained_initially_and_trains_with_ctc(self) -> None:
        model = KayaRandomCtcModel(hidden_dim=24)
        self.assertFalse(model.is_trained)
        self.assertEqual(model.training_steps, 0)

        with tempfile.TemporaryDirectory() as tmp:
            wav_path = Path(tmp) / "sample.wav"
            _write_tone_wav(wav_path, seconds=0.5)
            feats = extract_energy_mel_proxy([0.1 * math.sin(i * 0.1) for i in range(8000)])
            targets = model.tokenizer.encode("namaste")
            loss = model.train_step(feats, targets, lr=0.01)
            self.assertIsNotNone(loss)
            self.assertTrue(model.is_trained)
            self.assertEqual(model.training_steps, 1)

    def test_end_to_end_train_and_export_with_sha256(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pdir = Path(tmp) / "prepared"
            (pdir / "audio").mkdir(parents=True)
            _write_tone_wav(pdir / "audio/000000.wav", seconds=0.6, freq=200.0)
            _write_tone_wav(pdir / "audio/000001.wav", seconds=0.6, freq=300.0)
            manifest = {
                "samples": [
                    {"file": "audio/000000.wav", "transcript": "namaste", "language": "hinglish", "split": "train"},
                    {"file": "audio/000001.wav", "transcript": "hello", "language": "english", "split": "validation"},
                ]
            }
            (pdir / "manifest.prepared.json").write_text(json.dumps(manifest), encoding="utf-8")
            out_model = Path(tmp) / "kaya-asr-test.json"
            res = train_from_prepared(pdir, out_model, epochs=1, lr=0.005)
            self.assertTrue(out_model.is_file())
            self.assertTrue(out_model.with_suffix(".sha256").is_file())
            self.assertGreaterEqual(res["steps"], 1)
            self.assertIn("english", res["cerByLanguage"])


if __name__ == "__main__":
    unittest.main()
