#!/usr/bin/env python3
"""Train Kaya's neural acoustic model (text -> log-mel + log-F0).

Honest scope: this trains the acoustic/prosody model. Final waveform generation still
needs a vocoder: either a licensed pretrained HiFiGAN/Piper voice used at deployment
(backend), or the on-device formant vocoder driven by predicted F0 (Android
KayaNeuralVoice path). This script does not claim a complete cloned voice by itself.

Requires PyTorch + NumPy (training/requirements-training.txt). Without them it exits
with a clear message. Dataset: output of prepare_dataset.py (train.jsonl with wav+text).
"""
from __future__ import annotations

import argparse
import json
import math
import sys
import wave
from pathlib import Path

try:
    import numpy as np
    import torch
    import torch.nn as nn
except Exception as exc:
    print(
        "PyTorch/NumPy is required for neural TTS training.\n"
        "Install: pip install -r training/requirements-training.txt\n"
        f"Import error: {exc}",
        file=sys.stderr,
    )
    raise SystemExit(2)

sys.path.insert(0, str(Path(__file__).parent))
from train_asr import default_tokens, log_mel, normalize_text  # noqa: E402


def extract_f0(samples: np.ndarray, sample_rate: int = 16000) -> np.ndarray:
    """Autocorrelation F0 per 10ms hop (mirrors Android KayaPitchEstimator ranges)."""
    frame, hop = 400, 160
    min_lag = int(sample_rate / 400)
    max_lag = int(sample_rate / 60)
    out = []
    for start in range(0, max(0, len(samples) - frame + 1), hop):
        chunk = samples[start : start + frame].astype(np.float64)
        rms = float(np.sqrt(np.mean(chunk * chunk))) if len(chunk) else 0.0
        if rms < 250 / 32768.0 or len(chunk) < frame:
            out.append(0.0)
            continue
        energy = float(chunk @ chunk)
        best_lag, best = -1, -1e18
        for lag in range(min_lag, min(max_lag, frame - 1)):
            corr = float(chunk[: frame - lag] @ chunk[lag:])
            if corr > best:
                best, best_lag = corr, lag
        out.append(sample_rate / best_lag if best_lag > 0 and energy > 0 and best / energy >= 0.55 else 0.0)
    return np.asarray(out, dtype=np.float32)


def read_wav(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        raw = wf.readframes(wf.getnframes())
        channels = wf.getnchannels()
    data = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    if channels > 1:
        data = data[: len(data) // channels * channels].reshape(-1, channels).mean(axis=1)
    return data


class AcousticModel(nn.Module):
    """Char embedding -> Transformer encoder -> mel + log-F0 heads (non-autoregressive).

    Duration handling: each training utterance's mel is time-aligned uniformly to its
    characters; at inference the same uniform expansion is used unless a duration
    predictor extension is enabled. This is a trainable baseline acoustic model,
    deliberately documented as such.
    """

    def __init__(self, vocab_size: int, d_model: int = 128, n_head: int = 4, ff_dim: int = 256, num_layers: int = 3, n_mel: int = 40):
        super().__init__()
        self.embedding = nn.Embedding(vocab_size, d_model, padding_idx=0)
        layer = nn.TransformerEncoderLayer(
            d_model=d_model, nhead=n_head, dim_feedforward=ff_dim,
            activation="gelu", batch_first=True, norm_first=True, dropout=0.1,
        )
        self.encoder = nn.TransformerEncoder(layer, num_layers=num_layers)
        self.mel_head = nn.Linear(d_model, n_mel)
        self.f0_head = nn.Linear(d_model, 1)

    def forward(self, chars: torch.Tensor, char_lengths: torch.Tensor, out_len: int) -> tuple[torch.Tensor, torch.Tensor]:
        mask = torch.arange(chars.size(1), device=chars.device).unsqueeze(0) >= char_lengths.unsqueeze(1)
        x = self.embedding(chars)
        x = self.encoder(x, src_key_padding_mask=mask)
        # Uniform time expansion: repeat/pool encoder states to out_len frames.
        x = torch.nn.functional.interpolate(x.transpose(1, 2), size=out_len, mode="linear", align_corners=False).transpose(1, 2)
        return self.mel_head(x), self.f0_head(x).squeeze(-1)


def load_rows(path: Path) -> list[dict]:
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def main() -> int:
    parser = argparse.ArgumentParser(description="Train Kaya neural acoustic model (text -> mel/F0)")
    parser.add_argument("--dataset", required=True)
    parser.add_argument("--epochs", type=int, default=30)
    parser.add_argument("--lr", type=float, default=3e-4)
    parser.add_argument("--out", required=True, help="Output .pt checkpoint path")
    parser.add_argument("--onnx", default="")
    args = parser.parse_args()

    torch.manual_seed(2026)
    dataset_dir = Path(args.dataset)
    rows = load_rows(dataset_dir / "train.jsonl")
    if not rows:
        print("train.jsonl is empty — run prepare_dataset.py first.", file=sys.stderr)
        return 1
    tokens = default_tokens()
    token_to_id = {t: i for i, t in enumerate(tokens)}
    device_name = "cuda" if torch.cuda.is_available() else "cpu"
    model = AcousticModel(len(tokens)).to(device_name)
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.lr)

    # Precompute utterance targets once.
    examples = []
    for row in rows:
        samples = read_wav(dataset_dir / row["audio"])
        mel = log_mel(samples)
        f0 = extract_f0(samples)
        n = min(len(mel), len(f0))
        if n < 5:
            continue
        text = normalize_text(row["transcript"])
        ids = [token_to_id[ch] for ch in text if ch in token_to_id]
        if not ids:
            continue
        log_f0 = np.where(f0[:n] > 0, np.log(np.maximum(f0[:n], 1.0)), 0.0).astype(np.float32)
        examples.append((ids, mel[:n], log_f0))
    if not examples:
        print("No usable utterances after feature extraction.", file=sys.stderr)
        return 1
    print(f"device={device_name} utterances={len(examples)}")

    for epoch in range(1, args.epochs + 1):
        model.train()
        total, batches = 0.0, 0
        for start in range(0, len(examples), 8):
            batch = examples[start : start + 8]
            max_chars = max(len(b[0]) for b in batch)
            max_len = max(len(b[1]) for b in batch)
            chars = torch.zeros(len(batch), max_chars, dtype=torch.long)
            lengths = torch.tensor([len(b[0]) for b in batch])
            mel_target = torch.zeros(len(batch), max_len, 40)
            f0_target = torch.zeros(len(batch), max_len)
            for i, (ids, mel, lf0) in enumerate(batch):
                chars[i, : len(ids)] = torch.tensor(ids)
                mel_target[i, : len(mel)] = torch.from_numpy(mel)
                f0_target[i, : len(lf0)] = torch.from_numpy(lf0)
            chars, lengths = chars.to(device_name), lengths.to(device_name)
            mel_target, f0_target = mel_target.to(device_name), f0_target.to(device_name)
            pred_mel, pred_f0 = model(chars, lengths, max_len)
            loss = nn.functional.mse_loss(pred_mel, mel_target) + 0.1 * nn.functional.mse_loss(pred_f0, f0_target)
            optimizer.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 5.0)
            optimizer.step()
            total += float(loss.item())
            batches += 1
        print(f"epoch {epoch}/{args.epochs} loss={total / max(1, batches):.4f}")

    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    torch.save(
        {
            "model_state": model.state_dict(),
            "tokens": tokens,
            "config": {"vocab_size": len(tokens)},
            "note": "Acoustic mel/F0 model only; waveform vocoder (licensed HiFiGAN/Piper or Android formant+F0) required for audio. No weights were pretrained.",
        },
        out_path,
    )
    print(f"Saved acoustic checkpoint -> {out_path}")
    if args.onnx:
        print("ONNX export for acoustic model is index-dependent; export manually from checkpoint shapes (see training/README.md).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
