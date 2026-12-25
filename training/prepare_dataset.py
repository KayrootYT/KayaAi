#!/usr/bin/env python3
"""Prepare a KayaAI exported dataset for training.

Input: a directory produced by the app's Dataset export (manifest.json + media/*),
or an extracted ZIP of it. Output: 16 kHz mono PCM16 WAVs (loudness-normalized,
optional gain/noise augmentation copies) split speaker-disjoint into
train/validation/test JSONL manifests + report.json.

Standard library only (ffmpeg used opportunistically for non-WAV sources).
Mirrors the Android KayaDatasetPolicy quality gates.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import random
import shutil
import struct
import subprocess
import sys
import wave
import zipfile
from array import array
from pathlib import Path

TARGET_RATE = 16_000
ALLOWED_LANGUAGES = {"hindi", "desi_hindi", "khadi_boli", "hinglish", "english", "other"}
MIN_DURATION_MS = 350
MAX_DURATION_MS = 1_800_000


def read_wav_pcm(path: Path) -> tuple[array, int, int]:
    with wave.open(str(path), "rb") as wf:
        channels = wf.getnchannels()
        rate = wf.getframerate()
        frames = wf.readframes(wf.getnframes())
        if wf.getsampwidth() != 2:
            raise ValueError("expected 16-bit PCM WAV")
    samples = array("h")
    samples.frombytes(frames)
    if sys.byteorder == "big":
        samples.byteswap()
    if channels > 1:
        mono = array("h", bytes(2 * (len(samples) // channels)))
        for i in range(len(mono)):
            mono[i] = int(sum(samples[i * channels + c] for c in range(channels)) / channels)
        samples = mono
    return samples, rate, channels


def decode_with_ffmpeg(source: Path, dest: Path) -> bool:
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        return False
    result = subprocess.run(
        [ffmpeg, "-y", "-i", str(source), "-ac", "1", "-ar", str(TARGET_RATE), "-sample_fmt", "s16", str(dest)],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=600,
    )
    return result.returncode == 0 and dest.is_file()


def resample_linear(samples: array, src_rate: int, dst_rate: int) -> array:
    if src_rate == dst_rate or not samples:
        return samples
    out_len = max(1, int(len(samples) * dst_rate / src_rate))
    out = array("h", bytes(2 * out_len))
    scale = src_rate / dst_rate
    last = len(samples) - 1
    for i in range(out_len):
        pos = i * scale
        lo = int(pos)
        if lo > last:
            lo = last
        hi = min(lo + 1, last)
        frac = pos - lo
        out[i] = int(samples[lo] * (1 - frac) + samples[hi] * frac)
    return out


def audio_stats(samples: array) -> dict:
    n = len(samples)
    if n == 0:
        return {"duration_ms": 0, "rms": 0.0, "peak": 0, "speech_ratio": 0.0, "clipped_ratio": 0.0}
    sum_sq = 0.0
    peak = 0
    clipped = 0
    for v in samples:
        av = abs(int(v))
        peak = max(peak, av)
        if av >= 32700:
            clipped += 1
        sum_sq += float(v) * float(v)
    frame = TARGET_RATE // 50
    active = 0
    total_frames = 0
    for start in range(0, n, frame):
        chunk = samples[start : start + frame]
        if not chunk:
            continue
        rms = math.sqrt(sum(float(v) * float(v) for v in chunk) / len(chunk))
        if rms >= 150:
            active += 1
        total_frames += 1
    return {
        "duration_ms": n * 1000 // TARGET_RATE,
        "rms": math.sqrt(sum_sq / n),
        "peak": peak,
        "speech_ratio": active / total_frames if total_frames else 0.0,
        "clipped_ratio": clipped / n,
    }


def validate(samples: array, transcript: str, speaker: str, language: str) -> str | None:
    if len(transcript.strip()) < 2:
        return "transcript too short"
    if not speaker.strip():
        return "speaker missing"
    if language.lower() not in ALLOWED_LANGUAGES:
        return f"unsupported language {language}"
    stats = audio_stats(samples)
    if stats["duration_ms"] < MIN_DURATION_MS:
        return "audio too short"
    if stats["duration_ms"] > MAX_DURATION_MS:
        return "audio too long (>30 min)"
    if stats["peak"] < 500 or stats["rms"] < 120:
        return "audio too quiet/empty"
    if stats["speech_ratio"] < 0.05:
        return "mostly silence/noise"
    if stats["clipped_ratio"] > 0.20:
        return "audio clipping"
    return None


def normalize_loudness(samples: array, target_rms: float = 1800.0) -> array:
    if not samples:
        return samples
    rms = math.sqrt(sum(float(v) * float(v) for v in samples) / len(samples))
    if rms < 1:
        return samples
    gain = target_rms / rms
    out = array("h", bytes(2 * len(samples)))
    for i, v in enumerate(samples):
        out[i] = max(-32768, min(32767, int(float(v) * gain)))
    return out


def augment(samples: array, rng: random.Random, gain_db: float, snr_db: float) -> array:
    gain = 10 ** (gain_db / 20.0)
    rms = math.sqrt(sum(float(v) * float(v) for v in samples) / max(1, len(samples))) or 1.0
    noise_std = rms * (10 ** (-snr_db / 20.0))
    out = array("h", bytes(2 * len(samples)))
    for i, v in enumerate(samples):
        noise = (rng.random() * 2.0 - 1.0) * noise_std * 1.7320508
        out[i] = max(-32768, min(32767, int(float(v) * gain + noise)))
    return out


def write_wav(path: Path, samples: array) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(TARGET_RATE)
        wf.writeframes(samples.tobytes() if sys.byteorder == "little" else samples.byteswap().tobytes())


def split_speakers(rows: list[dict], seed: int) -> tuple[set[str], set[str], set[str], str]:
    speakers = sorted({r["speaker"] for r in rows})
    if len(speakers) < 3:
        return set(), set(), set(), "utterance_split_single_or_dual_speaker"
    ranked = sorted(speakers, key=lambda s: hashlib.sha256(f"{seed}|{s.lower()}".encode()).hexdigest())
    n = len(ranked)
    test_n = max(1, int(n * 0.2))
    test_n = min(test_n, n - 2)
    val_n = max(1, int(n * 0.2))
    val_n = min(val_n, n - test_n - 1)
    train = set(ranked[: n - val_n - test_n])
    val = set(ranked[n - val_n - test_n : n - test_n])
    test = set(ranked[n - test_n :])
    return train, val, test, "speaker_disjoint"


def prepare(input_dir: Path, output_dir: Path, seed: int, augment_copies: int) -> dict:
    manifest_path = input_dir / "manifest.json"
    if not manifest_path.is_file():
        raise SystemExit(f"manifest.json not found in {input_dir}")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    entries = manifest.get("samples", [])
    rng = random.Random(seed)
    rows: list[dict] = []
    rejected: list[dict] = []
    tmp_wav = output_dir / ".tmp-decode.wav"
    output_dir.mkdir(parents=True, exist_ok=True)

    for idx, entry in enumerate(entries):
        transcript = " ".join(str(entry.get("transcript", "")).split()).strip()
        speaker = str(entry.get("speakerId", "")).strip()
        language = str(entry.get("language", "other")).strip().lower() or "other"
        media_rel = str(entry.get("file", ""))
        source = input_dir / media_rel
        name = f"{idx:05d}"
        try:
            if not source.is_file():
                raise ValueError("media file missing")
            try:
                samples, rate, _ = read_wav_pcm(source)
            except (wave.Error, EOFError, ValueError):
                if not decode_with_ffmpeg(source, tmp_wav):
                    raise ValueError("decode failed (non-WAV needs ffmpeg)")
                samples, rate, _ = read_wav_pcm(tmp_wav)
            samples = resample_linear(samples, rate, TARGET_RATE)
            reason = validate(samples, transcript, speaker, language)
            if reason:
                rejected.append({"file": media_rel, "reason": reason})
                continue
            normalized = normalize_loudness(samples)
            out_rel = Path("audio") / f"{name}.wav"
            write_wav(output_dir / out_rel, normalized)
            row = {
                "audio": str(out_rel),
                "transcript": transcript,
                "speaker": speaker,
                "language": language,
            }
            rows.append(row)
            for aug in range(augment_copies):
                aug_samples = augment(normalized, rng, gain_db=-2.0, snr_db=14.0)
                aug_rel = Path("audio") / f"{name}-aug{aug}.wav"
                write_wav(output_dir / aug_rel, aug_samples)
                rows.append({**row, "audio": str(aug_rel), "augmented_from": str(out_rel)})
        except Exception as exc:  # keep going, report every rejection honestly
            rejected.append({"file": media_rel, "reason": str(exc)})

    if tmp_wav.exists():
        tmp_wav.unlink()

    train_spk, val_spk, test_spk, split_mode = split_speakers(rows, seed)
    splits = {"train": [], "validation": [], "test": []}
    if split_mode == "speaker_disjoint":
        for row in rows:
            key = "train" if row["speaker"] in train_spk else "validation" if row["speaker"] in val_spk else "test"
            splits[key].append(row)
    else:
        originals = [r for r in rows if "augmented_from" not in r]
        augmented = [r for r in rows if "augmented_from" in r]
        ordered = sorted(originals, key=lambda r: hashlib.sha256(r["audio"].encode()).hexdigest())
        eval_n = max(1, len(ordered) // 6)
        splits["train"] = ordered[: max(0, len(ordered) - 2 * eval_n)] + augmented
        splits["validation"] = ordered[max(0, len(ordered) - 2 * eval_n) : len(ordered) - eval_n]
        splits["test"] = ordered[len(ordered) - eval_n :]

    for key, part in splits.items():
        with open(output_dir / f"{key}.jsonl", "w", encoding="utf-8") as fh:
            for row in part:
                fh.write(json.dumps(row, ensure_ascii=False) + "\n")

    report = {
        "input_samples": len(entries),
        "prepared_samples": len(rows),
        "rejected": rejected,
        "split_mode": split_mode,
        "counts": {k: len(v) for k, v in splits.items()},
        "speakers": {
            "train": len(train_spk),
            "validation": len(val_spk),
            "test": len(test_spk),
        },
        "augment_copies": augment_copies,
        "seed": seed,
        "note": "Speaker-disjoint split when >=3 speakers; otherwise deterministic utterance split (warned). No accuracy is claimed here.",
    }
    (output_dir / "report.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    return report


def main() -> int:
    parser = argparse.ArgumentParser(description="Prepare KayaAI export dataset for training")
    parser.add_argument("--input", required=True, help="Dir with manifest.json + media/ (or its parent)")
    parser.add_argument("--output", required=True)
    parser.add_argument("--seed", type=int, default=2026)
    parser.add_argument("--augment", type=int, default=1, help="Augmented copies per training file (applied before split lists are written per row origin)")
    args = parser.parse_args()
    input_dir = Path(args.input)
    if input_dir.is_file() and input_dir.suffix.lower() == ".zip":
        extracted = Path(args.output) / ".extracted"
        extracted.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(input_dir) as zf:
            zf.extractall(extracted)
        input_dir = extracted
    report = prepare(input_dir, Path(args.output), args.seed, max(0, args.augment))
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
