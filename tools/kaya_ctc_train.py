#!/usr/bin/env python3
"""KayaAI from-scratch CTC acoustic trainer (no pretrained weights).

Trains a randomly initialized neural acoustic model on prepared 16 kHz mono WAV
examples from tools/stt_preprocess.py and exports a SHA-256 verified JSON model
compatible with KayaModelStore on Android.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import random
import struct
import time
import wave
from pathlib import Path


def default_vocabulary() -> list[str]:
    tokens = ["<blank>", " "]
    for code in range(ord("a"), ord("z") + 1):
        tokens.append(chr(code))
    for code in range(ord("0"), ord("9") + 1):
        tokens.append(chr(code))
    for ch in [".", ",", "?", "!", "'", "-", "।"]:
        tokens.append(ch)
    for cp in range(0x0901, 0x0950):
        tokens.append(chr(cp))
    for cp in range(0x0958, 0x0964):
        tokens.append(chr(cp))
    for cp in range(0x0966, 0x0970):
        tokens.append(chr(cp))
    seen: set[str] = set()
    return [t for t in tokens if not (t in seen or seen.add(t))]


class KayaTokenizer:
    def __init__(self, tokens: list[str] | None = None) -> None:
        self.tokens = tokens or default_vocabulary()
        self.blank_id = 0
        self.token_to_id = {t: i for i, t in enumerate(self.tokens)}

    def encode(self, text: str) -> list[int]:
        clean = " ".join(text.strip().lower().split())
        return [
            self.token_to_id[ch]
            for ch in clean
            if ch in self.token_to_id and self.token_to_id[ch] != self.blank_id
        ]

    def decode_ctc(self, frame_ids: list[int]) -> str:
        out: list[str] = []
        prev = -1
        for idx in frame_ids:
            if idx != prev and idx != self.blank_id and 0 <= idx < len(self.tokens):
                out.append(self.tokens[idx])
            prev = idx
        return " ".join("".join(out).split())


def read_wav_float(path: Path) -> list[float]:
    with wave.open(str(path), "rb") as wav:
        if wav.getnchannels() != 1 or wav.getsampwidth() != 2 or wav.getframerate() != 16_000:
            raise ValueError(f"{path}: expected 16 kHz mono PCM16 WAV")
        raw = wav.readframes(wav.getnframes())
    vals = struct.unpack("<" + "h" * (len(raw) // 2), raw)
    return [v / 32768.0 for v in vals]


def extract_energy_mel_proxy(samples: list[float], n_mels: int = 40) -> list[list[float]]:
    """Lightweight deterministic 40-bin spectral energy frontend for pure-Python CTC."""
    if len(samples) < 400:
        return []
    frame_len, hop = 400, 160
    num_frames = 1 + (len(samples) - frame_len) // hop
    feats: list[list[float]] = []
    for f in range(num_frames):
        off = f * hop
        frame = samples[off : off + frame_len]
        bins = []
        step = frame_len // n_mels
        for m in range(n_mels):
            seg = frame[m * step : (m + 1) * step]
            energy = sum(x * x for x in seg) / max(1, len(seg))
            bins.append(math.log(energy + 1e-7))
        feats.append(bins)
    for m in range(n_mels):
        mean = sum(row[m] for row in feats) / len(feats)
        var = sum((row[m] - mean) ** 2 for row in feats) / len(feats)
        std = math.sqrt(max(var, 1e-5))
        for row in feats:
            row[m] = (row[m] - mean) / std
    return feats


def levenshtein(a: str, b: str) -> int:
    if a == b:
        return 0
    if not a:
        return len(b)
    if not b:
        return len(a)
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        curr = [i]
        for j, cb in enumerate(b, 1):
            cost = 0 if ca == cb else 1
            curr.append(min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost))
        prev = curr
    return prev[-1]


class KayaRandomCtcModel:
    """Randomly initialized 2-layer CTC acoustic model (pure Python, zero external deps)."""

    def __init__(self, input_dim: int = 40, hidden_dim: int = 96, tokenizer: KayaTokenizer | None = None, seed: int = 2026) -> None:
        self.input_dim = input_dim
        self.hidden_dim = hidden_dim
        self.tokenizer = tokenizer or KayaTokenizer()
        self.vocab_size = len(self.tokenizer.tokens)
        rng = random.Random(seed)
        s1 = math.sqrt(2.0 / input_dim)
        s2 = math.sqrt(2.0 / hidden_dim)
        self.w1 = [(rng.random() * 2.0 - 1.0) * s1 for _ in range(input_dim * hidden_dim)]
        self.b1 = [0.0] * hidden_dim
        self.w2 = [(rng.random() * 2.0 - 1.0) * s2 for _ in range(hidden_dim * self.vocab_size)]
        self.b2 = [0.0] * self.vocab_size
        self.training_steps = 0
        self.last_loss = float("nan")
        self.is_trained = False

    def forward_log_probs(self, features: list[list[float]]) -> tuple[list[list[float]], list[list[float]]]:
        hidden_all: list[list[float]] = []
        log_probs: list[list[float]] = []
        for x in features:
            h_vec = [0.0] * self.hidden_dim
            for h in range(self.hidden_dim):
                s = self.b1[h]
                for d in range(self.input_dim):
                    s += x[d] * self.w1[d * self.hidden_dim + h]
                h_vec[h] = s if s > 0.0 else 0.0
            hidden_all.append(h_vec)

            logits = [0.0] * self.vocab_size
            for v in range(self.vocab_size):
                s = self.b2[v]
                for h in range(self.hidden_dim):
                    s += h_vec[h] * self.w2[h * self.vocab_size + v]
                logits[v] = s
            mx = max(logits)
            log_z = mx + math.log(max(sum(math.exp(z - mx) for z in logits), 1e-12))
            log_probs.append([z - log_z for z in logits])
        return hidden_all, log_probs

    def transcribe(self, features: list[list[float]]) -> str:
        if not features:
            return ""
        _, log_probs = self.forward_log_probs(features)
        ids = [max(range(self.vocab_size), key=lambda v, r=row: r[v]) for row in log_probs]
        return self.tokenizer.decode_ctc(ids)

    def train_step(self, features: list[list[float]], target_ids: list[int], lr: float = 0.004) -> float | None:
        t_len = len(features)
        if t_len == 0 or not target_ids or t_len < len(target_ids):
            return None
        s_len = len(target_ids) * 2 + 1
        ext = [self.tokenizer.blank_id if s % 2 == 0 else target_ids[s // 2] for s in range(s_len)]
        hidden_all, log_probs = self.forward_log_probs(features)

        neg_inf = -1e9
        def log_add(a: float, b: float) -> float:
            if a <= -1e8:
                return b
            if b <= -1e8:
                return a
            m = max(a, b)
            return m + math.log(1.0 + math.exp(-abs(a - b)))

        alpha = [[neg_inf] * s_len for _ in range(t_len)]
        alpha[0][0] = log_probs[0][ext[0]]
        if s_len > 1:
            alpha[0][1] = log_probs[0][ext[1]]
        for t in range(1, t_len):
            for s in range(s_len):
                val = alpha[t - 1][s]
                if s >= 1:
                    val = log_add(val, alpha[t - 1][s - 1])
                if s >= 2 and ext[s] != self.tokenizer.blank_id and ext[s] != ext[s - 2]:
                    val = log_add(val, alpha[t - 1][s - 2])
                alpha[t][s] = val + log_probs[t][ext[s]]
        ll = log_add(alpha[-1][-1], alpha[-1][-2]) if s_len >= 2 else alpha[-1][0]
        if not math.isfinite(ll) or ll <= -1e8:
            return None

        beta = [[neg_inf] * s_len for _ in range(t_len)]
        beta[-1][-1] = 0.0
        if s_len >= 2:
            beta[-1][-2] = 0.0
        for t in range(t_len - 2, -1, -1):
            for s in range(s_len):
                val = beta[t + 1][s] + log_probs[t + 1][ext[s]]
                if s + 1 < s_len:
                    val = log_add(val, beta[t + 1][s + 1] + log_probs[t + 1][ext[s + 1]])
                if s + 2 < s_len and ext[s] != self.tokenizer.blank_id and ext[s] != ext[s + 2]:
                    val = log_add(val, beta[t + 1][s + 2] + log_probs[t + 1][ext[s + 2]])
                beta[t][s] = val

        scale = lr / t_len
        for t in range(t_len):
            occ = [neg_inf] * self.vocab_size
            for s in range(s_len):
                tok = ext[s]
                occ[tok] = log_add(occ[tok], alpha[t][s] + beta[t][s])
            d_logit = [
                max(-5.0, min(5.0, math.exp(log_probs[t][v]) - math.exp(occ[v] - ll)))
                for v in range(self.vocab_size)
            ]
            h_vec = hidden_all[t]
            x = features[t]
            d_h = [0.0] * self.hidden_dim
            for h in range(self.hidden_dim):
                hv = h_vec[h]
                base = h * self.vocab_size
                dh = 0.0
                for v in range(self.vocab_size):
                    dl = d_logit[v]
                    self.w2[base + v] -= scale * max(-10.0, min(10.0, hv * dl))
                    dh += dl * self.w2[base + v]
                d_h[h] = dh if hv > 0.0 else 0.0
            for v in range(self.vocab_size):
                self.b2[v] -= scale * d_logit[v]
            for h in range(self.hidden_dim):
                dh = d_h[h]
                if dh == 0.0:
                    continue
                self.b1[h] -= scale * max(-10.0, min(10.0, dh))
                for d in range(self.input_dim):
                    self.w1[d * self.hidden_dim + h] -= scale * max(-10.0, min(10.0, x[d] * dh))

        self.training_steps += 1
        self.last_loss = -ll / len(target_ids)
        self.is_trained = True
        return self.last_loss

    def export_json(self, out_path: Path, model_id: str, sample_count: int, val_cer: float) -> str:
        payload = {
            "format": "kaya-ctc-asr",
            "schemaVersion": 1,
            "modelId": model_id,
            "createdAt": int(time.time() * 1000),
            "inputDim": self.input_dim,
            "hiddenDim": self.hidden_dim,
            "trainingSteps": self.training_steps,
            "isTrained": self.is_trained and self.training_steps > 0,
            "lastLoss": self.last_loss if math.isfinite(self.last_loss) else 0.0,
            "validationCer": val_cer,
            "sampleCount": sample_count,
            "tokenizer": {"version": 1, "tokens": self.tokenizer.tokens},
            "w1": self.w1,
            "b1": self.b1,
            "w2": self.w2,
            "b2": self.b2,
        }
        text = json.dumps(payload, ensure_ascii=False, indent=2)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(text, encoding="utf-8")
        sha = hashlib.sha256(text.encode("utf-8")).hexdigest()
        out_path.with_suffix(".sha256").write_text(f"{sha}  {out_path.name}\n", encoding="utf-8")
        return sha


def train_from_prepared(prepared_dir: Path, out_model: Path, epochs: int = 3, lr: float = 0.004) -> dict:
    manifest = json.loads((prepared_dir / "manifest.prepared.json").read_text(encoding="utf-8"))
    samples = manifest.get("samples", [])
    if len(samples) < 2:
        raise ValueError("At least 2 prepared samples are required for training.")
    model = KayaRandomCtcModel()
    train_items = [s for s in samples if s.get("split", "train") == "train"] or samples[:-1]
    val_items = [s for s in samples if s.get("split") in ("validation", "test")] or samples[-1:]

    for _ in range(epochs):
        for item in train_items:
            wav = prepared_dir / item["file"]
            feats = extract_energy_mel_proxy(read_wav_float(wav))
            targets = model.tokenizer.encode(item["transcript"])
            model.train_step(feats, targets, lr=lr)

    cer_by_lang: dict[str, list[float]] = {}
    for item in val_items:
        wav = prepared_dir / item["file"]
        feats = extract_energy_mel_proxy(read_wav_float(wav))
        hyp = model.transcribe(feats)
        ref = " ".join(item["transcript"].strip().lower().split())
        cer = levenshtein(ref, hyp) / max(1, len(ref))
        lang = item.get("language", "other")
        cer_by_lang.setdefault(lang, []).append(min(1.0, cer))

    overall_cer = sum(v for vals in cer_by_lang.values() for v in vals) / max(1, sum(len(v) for v in cer_by_lang.values()))
    sha = model.export_json(out_model, out_model.stem, len(samples), overall_cer)
    return {
        "model": str(out_model),
        "sha256": sha,
        "steps": model.training_steps,
        "lastLoss": model.last_loss,
        "overallCer": overall_cer,
        "cerByLanguage": {k: sum(v) / len(v) for k, v in cer_by_lang.items()},
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("prepared_dir", type=Path)
    parser.add_argument("out_model", type=Path)
    parser.add_argument("--epochs", type=int, default=3)
    parser.add_argument("--lr", type=float, default=0.004)
    args = parser.parse_args()
    res = train_from_prepared(args.prepared_dir, args.out_model, args.epochs, args.lr)
    print(json.dumps(res, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
