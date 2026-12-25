#!/usr/bin/env python3
"""Train Kaya's Transformer/Conformer-lite CTC ASR and export Android JSON weights.

Architecture (mirrors app/.../voice/KayaConformerAsr.kt exactly):
  log-mel (40, FFT512, hop160, CMVN — same frontend as Android)
  -> pair-stacking subsample x2 -> Linear(80 -> d_model)
  -> sinusoidal positions -> N pre-norm Transformer encoder layers (MHSA + GELU FFN)
  -> final LayerNorm -> Linear(d_model -> vocab) -> CTC.

Requires PyTorch + NumPy (see requirements-training.txt). Without them this script
exits with a clear message — it never fabricates a model or metrics.

Export: JSON weights in the exact layout KayaConformerAsr.fromJson expects, plus
optional ONNX export (--onnx) for other runtimes. The JSON is what Android loads.
"""
from __future__ import annotations

import argparse
import json
import math
import sys
import time
import wave
from pathlib import Path

try:
    import numpy as np
    import torch
    import torch.nn as nn
except Exception as exc:  # honest, actionable failure
    print(
        "PyTorch/NumPy is required for ASR training.\n"
        "Install: pip install -r training/requirements-training.txt\n"
        f"Import error: {exc}",
        file=sys.stderr,
    )
    raise SystemExit(2)


# ---------------------------------------------------------------- frontend (matches Kotlin KayaLogMelFrontend)
def hz_to_mel(hz: float) -> float:
    return 2595.0 * math.log10(1.0 + hz / 700.0)


def mel_to_hz(mel: float) -> float:
    return 700.0 * (10 ** (mel / 2595.0) - 1.0)


def build_mel_filterbank() -> np.ndarray:
    n_mels, fft_size, sr = 40, 512, 16000
    low, high = hz_to_mel(60.0), hz_to_mel(sr / 2.0)
    points = [low + (high - low) * i / (n_mels + 1) for i in range(n_mels + 2)]
    bins = [min(fft_size // 2, max(0, int((fft_size + 1) * mel_to_hz(m) / sr))) for m in points]
    fb = np.zeros((n_mels, fft_size // 2 + 1), dtype=np.float32)
    for m in range(n_mels):
        left, center, right = bins[m], bins[m + 1], bins[m + 2]
        for k in range(left, center):
            if center > left:
                fb[m, k] = (k - left) / (center - left)
        for k in range(center, right + 1):
            if right > center:
                fb[m, k] = (right - k) / (right - center) if k < right else 0.0
                if k == center:
                    fb[m, k] = 1.0
    return fb


MEL_FILTERS = build_mel_filterbank()


def log_mel(samples: np.ndarray) -> np.ndarray:
    if len(samples) < 400:
        return np.zeros((0, 40), dtype=np.float32)
    emph = np.empty_like(samples, dtype=np.float32)
    emph[0] = samples[0]
    emph[1:] = samples[1:] - 0.97 * samples[:-1]
    window = np.hanning(400).astype(np.float32)
    frames = []
    for start in range(0, len(emph) - 399, 160):
        frame = emph[start : start + 400] * window
        spec = np.fft.rfft(frame, n=512)
        power = (spec.real ** 2 + spec.imag ** 2) / 512.0
        mel = MEL_FILTERS @ power.astype(np.float32) + 1e-7
        frames.append(np.log(mel))
    feats = np.stack(frames).astype(np.float32)
    mean = feats.mean(axis=0, keepdims=True)
    std = np.sqrt(np.maximum(feats.var(axis=0, keepdims=True), 1e-5))
    return (feats - mean) / std


def read_wav_float(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        raw = wf.readframes(wf.getnframes())
        channels = wf.getnchannels()
        width = wf.getsampwidth()
    if width != 2:
        raise ValueError(f"{path}: expected 16-bit PCM")
    data = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    if channels > 1:
        data = data[: len(data) // channels * channels].reshape(-1, channels).mean(axis=1)
    return data


# ---------------------------------------------------------------- tokenizer (matches Android defaultVocabulary)
def default_tokens() -> list[str]:
    tokens: list[str] = ["<blank>", " "]
    for c in "abcdefghijklmnopqrstuvwxyz0123456789":
        tokens.append(c)
    tokens += [".", ",", "?", "!", "'", "-", "।"]
    for cp in range(0x0901, 0x0950):
        ch = chr(cp)
        if ch not in tokens:
            tokens.append(ch)
    return tokens


def normalize_text(text: str) -> str:
    return " ".join(text.lower().split()).strip()


# ---------------------------------------------------------------- model (mirrors Kotlin)
class KayaConformerCTC(nn.Module):
    def __init__(self, vocab_size: int, d_model: int = 64, n_head: int = 4, ff_dim: int = 128, num_layers: int = 2):
        super().__init__()
        self.d_model = d_model
        stacked_dim = 80
        self.subsample_linear = nn.Linear(stacked_dim, d_model)
        layer = nn.TransformerEncoderLayer(
            d_model=d_model,
            nhead=n_head,
            dim_feedforward=ff_dim,
            activation="gelu",
            batch_first=True,
            norm_first=True,
            dropout=0.1,
        )
        self.encoder = nn.TransformerEncoder(layer, num_layers=num_layers)
        self.final_ln = nn.LayerNorm(d_model)
        self.head = nn.Linear(d_model, vocab_size)

    def forward(self, feats: torch.Tensor, lengths: torch.Tensor) -> torch.Tensor:
        # feats: (B, T, 40) -> pair-stack -> (B, ceil(T/2), 80)
        b, t, d = feats.shape
        if t % 2 == 1:
            feats = torch.nn.functional.pad(feats, (0, 0, 0, 1))
            t += 1
        x = feats.view(b, t // 2, d * 2 * 1) if False else feats.reshape(b, t // 2, d * 2)
        x = self.subsample_linear(x)
        positions = torch.arange(x.size(1), device=x.device).unsqueeze(1).float()
        div = torch.exp(torch.arange(0, self.d_model, 2, device=x.device).float() * (-math.log(10000.0) / self.d_model))
        pe = torch.zeros_like(x)
        pe[:, :, 0::2] = torch.sin(positions * div)
        pe[:, :, 1::2] = torch.cos(positions * div[: pe[:, :, 1::2].shape[2]])
        x = x + pe
        src_key_padding_mask = None
        max_len = x.size(1)
        arange = torch.arange(max_len, device=x.device).unsqueeze(0)
        out_lengths = ((lengths + 1) // 2)
        src_key_padding_mask = arange >= out_lengths.unsqueeze(1)
        x = self.encoder(x, src_key_padding_mask=src_key_padding_mask)
        x = self.final_ln(x)
        logits = self.head(x)
        return torch.log_softmax(logits, dim=-1)


def levenshtein(a: str, b: str) -> int:
    if a == b:
        return 0
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def evaluate(model, rows, token_to_id, id_to_token, dataset_dir, device_name, batch_size=16):
    model.eval()
    char_edits = chars = word_edits = words = 0
    with torch.no_grad():
        for start in range(0, len(rows), batch_size):
            batch = rows[start : start + batch_size]
            feats, lengths, _targets = collate(batch, dataset_dir, token_to_id, for_eval=True)
            feats, lengths = feats.to(device_name), lengths.to(device_name)
            log_probs = model(feats, lengths)  # (B,T,V)
            preds = log_probs.argmax(dim=-1).cpu().tolist()
            out_lengths = ((lengths.cpu() + 1) // 2).tolist()
            for row, pred, olen in zip(batch, preds, out_lengths):
                decoded = decode_ctc(pred[:olen], id_to_token)
                ref = normalize_text(row["transcript"])
                char_edits += levenshtein(ref, decoded)
                chars += len(ref)
                ref_words = ref.split()
                dec_words = decoded.split()
                # word-level levenshtein
                prev = list(range(len(dec_words) + 1))
                for i, rw in enumerate(ref_words, 1):
                    cur = [i]
                    for j, dw in enumerate(dec_words, 1):
                        cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (rw != dw)))
                    prev = cur
                word_edits += prev[-1] if ref_words else (1 if dec_words else 0)
                words += len(ref_words)
    cer = char_edits / chars if chars else 0.0
    wer = word_edits / words if words else 0.0
    return cer, wer


def decode_ctc(ids, id_to_token):
    out = []
    prev = -1
    for i in ids:
        if i != prev and i != 0:
            out.append(id_to_token[i])
        prev = i
    return " ".join("".join(out).split())


def load_rows(path: Path) -> list[dict]:
    return [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]


def collate(rows, dataset_dir: Path, token_to_id, for_eval=False):
    feats_list, targets, lengths = [], [], []
    for row in rows:
        samples = read_wav_float(dataset_dir / row["audio"])
        feats = log_mel(samples.astype(np.float32))
        if len(feats) == 0:
            continue
        text = normalize_text(row["transcript"])
        ids = [token_to_id[ch] for ch in text if ch in token_to_id]
        if not ids:
            continue
        feats_list.append(feats)
        targets.append(ids)
        lengths.append(len(feats))
    max_t = max(lengths) if lengths else 0
    batch = np.zeros((len(feats_list), max_t, 40), dtype=np.float32)
    for i, f in enumerate(feats_list):
        batch[i, : len(f)] = f
    return torch.from_numpy(batch), torch.tensor(lengths, dtype=torch.long), targets


def export_json(model: KayaConformerCTC, tokens: list[str], meta: dict, out_path: Path) -> None:
    def flat(t: torch.Tensor) -> list[float]:
        return [float(x) for x in t.detach().cpu().numpy().reshape(-1)]

    def mat_T(t: torch.Tensor) -> list[float]:
        # PyTorch Linear weight is [out, in]; Android matVec expects [in][out] row-major.
        return [float(x) for x in t.detach().cpu().t().contiguous().numpy().reshape(-1)]

    layers = []
    for layer in model.encoder.layers:
        mha = layer.self_attn
        qkv_w = mha.in_proj_weight.detach().cpu()
        d = mha.embed_dim
        layers.append(
            {
                "ln1W": flat(layer.norm1.weight), "ln1B": flat(layer.norm1.bias),
                "qW": mat_T(qkv_w[:d]), "qB": flat(mha.in_proj_bias[:d]),
                "kW": mat_T(qkv_w[d : 2 * d]), "kB": flat(mha.in_proj_bias[d : 2 * d]),
                "vW": mat_T(qkv_w[2 * d :]), "vB": flat(mha.in_proj_bias[2 * d :]),
                "outW": mat_T(mha.out_proj.weight), "outB": flat(mha.out_proj.bias),
                "ln2W": flat(layer.norm2.weight), "ln2B": flat(layer.norm2.bias),
                "ff1W": mat_T(layer.linear1.weight), "ff1B": flat(layer.linear1.bias),
                "ff2W": mat_T(layer.linear2.weight), "ff2B": flat(layer.linear2.bias),
            }
        )
    payload = {
        "format": "kaya-conformer-ctc",
        "schemaVersion": 1,
        "tokenizerTokens": tokens,
        "dModel": model.d_model,
        "nHead": model.encoder.layers[0].self_attn.num_heads,
        "ffDim": model.encoder.layers[0].linear1.out_features,
        "embedW": mat_T(model.subsample_linear.weight),
        "embedB": flat(model.subsample_linear.bias),
        "layers": layers,
        "finalLnW": flat(model.final_ln.weight),
        "finalLnB": flat(model.final_ln.bias),
        "headW": mat_T(model.head.weight),
        "headB": flat(model.head.bias),
        **meta,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(payload), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description="Train Kaya Conformer CTC ASR")
    parser.add_argument("--dataset", required=True, help="Prepared dir with train/validation/test.jsonl")
    parser.add_argument("--epochs", type=int, default=30)
    parser.add_argument("--lr", type=float, default=3e-4)
    parser.add_argument("--d-model", type=int, default=64)
    parser.add_argument("--layers", type=int, default=2)
    parser.add_argument("--out", required=True, help="Output JSON model path (Android format)")
    parser.add_argument("--onnx", default="", help="Optional ONNX export path")
    parser.add_argument("--seed", type=int, default=2026)
    args = parser.parse_args()

    torch.manual_seed(args.seed)
    np.random.seed(args.seed)
    dataset_dir = Path(args.dataset)
    train_rows = load_rows(dataset_dir / "train.jsonl")
    val_rows = load_rows(dataset_dir / "validation.jsonl")
    test_rows = load_rows(dataset_dir / "test.jsonl")
    if not train_rows:
        print("train.jsonl is empty — run prepare_dataset.py first.", file=sys.stderr)
        return 1

    tokens = default_tokens()
    token_to_id = {t: i for i, t in enumerate(tokens)}
    device_name = "cuda" if torch.cuda.is_available() else "cpu"
    print(f"device={device_name} train={len(train_rows)} val={len(val_rows)} test={len(test_rows)}")

    model = KayaConformerCTC(len(tokens), d_model=args.d_model, num_layers=args.layers).to(device_name)
    optimizer = torch.optim.AdamW(model.parameters(), lr=args.lr)
    loss_fn = nn.CTCLoss(blank=0, zero_infinity=True)
    lexicon = sorted({w for r in train_rows + val_rows + test_rows for w in normalize_text(r["transcript"]).split() if w})

    steps = 0
    started = int(time.time() * 1000)
    for epoch in range(1, args.epochs + 1):
        model.train()
        epoch_loss, batches = 0.0, 0
        order = np.random.permutation(len(train_rows))
        for start in range(0, len(train_rows), 16):
            batch_rows = [train_rows[i] for i in order[start : start + 16]]
            feats, lengths, targets = collate(batch_rows, dataset_dir, token_to_id)
            if feats.shape[0] == 0:
                continue
            feats, lengths = feats.to(device_name), lengths.to(device_name)
            log_probs = model(feats, lengths).transpose(0, 1)  # (T,B,V)
            input_lengths = ((lengths + 1) // 2).cpu()
            target_lengths = torch.tensor([len(t) for t in targets], dtype=torch.long)
            flat_targets = torch.tensor([i for t in targets for i in t], dtype=torch.long)
            loss = loss_fn(log_probs, flat_targets, input_lengths, target_lengths)
            optimizer.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 5.0)
            optimizer.step()
            steps += 1
            epoch_loss += float(loss.item())
            batches += 1
        val_cer, val_wer = evaluate(model, val_rows, token_to_id, tokens, dataset_dir, device_name) if val_rows else (1.0, 1.0)
        print(f"epoch {epoch}/{args.epochs} loss={epoch_loss / max(1, batches):.4f} valCER={val_cer:.3f} valWER={val_wer:.3f}")

    test_cer, test_wer = evaluate(model, test_rows, token_to_id, tokens, dataset_dir, device_name) if test_rows else (1.0, 1.0)
    print(f"FINAL val CER={val_cer:.3f} WER={val_wer:.3f} | test CER={test_cer:.3f} WER={test_wer:.3f}")

    meta = {
        "modelId": Path(args.out).stem,
        "createdAt": started,
        "trainingSteps": steps,
        "isTrained": steps > 0,
        "completed": True,
        "epochsCompleted": args.epochs,
        "totalEpochs": args.epochs,
        "validationCer": val_cer,
        "validationWer": val_wer,
        "testCer": test_cer,
        "testWer": test_wer,
        "testSamples": len(test_rows),
        "trainSamples": len(train_rows),
        "validationSamples": len(val_rows),
        "lexiconWords": lexicon[:4000],
    }
    export_json(model, tokens, meta, Path(args.out))
    print(f"Exported Android JSON model -> {args.out}")

    if args.onnx:
        dummy_feats = torch.zeros(1, 80, 40, device=device_name)
        dummy_lengths = torch.tensor([80], device=device_name)
        torch.onnx.export(
            model, (dummy_feats, dummy_lengths), args.onnx,
            input_names=["logmel"], output_names=["log_probs"], opset_version=14,
            dynamic_axes={"logmel": {0: "batch", 1: "time"}, "log_probs": {0: "batch", 1: "time"}},
        )
        print(f"Exported ONNX -> {args.onnx}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
