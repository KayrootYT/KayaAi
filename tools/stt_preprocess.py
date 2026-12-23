#!/usr/bin/env python3
"""Prepare KayAI's exported labeled STT ZIP for model training.

Supports uncompressed PCM16 WAV inputs. Other containers/codecs must first be
decoded to WAV (for example with FFmpeg); this script never silently skips them.
No transcript is generated or modified beyond whitespace normalization.
"""
from __future__ import annotations

import argparse
import json
import math
import struct
import wave
import random
import zipfile
from pathlib import Path


TARGET_RATE = 16_000
TARGET_CHANNELS = 1


def read_pcm16(path: Path) -> tuple[int, list[list[int]]]:
    with wave.open(str(path), "rb") as wav:
        channels = wav.getnchannels()
        rate = wav.getframerate()
        width = wav.getsampwidth()
        compression = wav.getcomptype()
        frames = wav.readframes(wav.getnframes())
    if width != 2 or compression != "NONE":
        raise ValueError(f"{path.name}: expected uncompressed PCM16 WAV")
    if channels < 1 or channels > 8 or rate < 8_000 or rate > 192_000:
        raise ValueError(f"{path.name}: unsupported channel count or sample rate")
    values = struct.unpack("<" + "h" * (len(frames) // 2), frames)
    return rate, [list(values[i:i + channels]) for i in range(0, len(values), channels)]


def convert_to_mono(samples: list[list[int]]) -> list[float]:
    return [sum(frame) / len(frame) / 32768.0 for frame in samples]


def resample_linear(samples: list[float], source_rate: int, target_rate: int) -> list[float]:
    if not samples:
        return []
    if source_rate == target_rate:
        return samples
    output_length = max(1, round(len(samples) * target_rate / source_rate))
    result: list[float] = []
    scale = source_rate / target_rate
    for index in range(output_length):
        position = index * scale
        left = min(int(position), len(samples) - 1)
        right = min(left + 1, len(samples) - 1)
        fraction = position - left
        result.append(samples[left] * (1.0 - fraction) + samples[right] * fraction)
    return result


def audio_quality(samples: list[float]) -> dict:
    if not samples:
        return {"peak": 0.0, "rms": 0.0, "silenceRatio": 1.0, "clippingRatio": 0.0}
    peak = max(abs(value) for value in samples)
    rms = math.sqrt(sum(value * value for value in samples) / len(samples))
    silence = sum(1 for value in samples if abs(value) < 0.005) / len(samples)
    clipping = sum(1 for value in samples if abs(value) >= 0.999) / len(samples)
    return {
        "peak": round(peak, 5),
        "rms": round(rms, 5),
        "silenceRatio": round(silence, 5),
        "clippingRatio": round(clipping, 5),
    }


def write_pcm16(path: Path, samples: list[float]) -> None:
    peak = max((abs(value) for value in samples), default=0.0)
    gain = min(0.95 / peak, 1.0) if peak > 0 else 1.0
    pcm = bytearray()
    for value in samples:
        scaled = max(-1.0, min(1.0, value * gain))
        integer = max(-32768, min(32767, round(scaled * 32767)))
        pcm.extend(struct.pack("<h", integer))
    path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(path), "wb") as wav:
        wav.setnchannels(TARGET_CHANNELS)
        wav.setsampwidth(2)
        wav.setframerate(TARGET_RATE)
        wav.writeframes(pcm)


def prepare(archive_path: Path, output_dir: Path, make_split: bool = False, split_seed: int = 42) -> dict:
    output_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive_path) as archive:
        try:
            manifest = json.loads(archive.read("manifest.json"))
        except (KeyError, json.JSONDecodeError) as exc:
            raise ValueError("Dataset ZIP must contain a valid manifest.json") from exc
        samples = manifest.get("samples")
        if not isinstance(samples, list) or not samples:
            raise ValueError("manifest.json has no labeled samples")

        prepared = []
        for index, item in enumerate(samples):
            transcript = " ".join(str(item.get("transcript", "")).split())
            source_name = item.get("file", "")
            if not transcript or not (source_name.startswith("audio/") or source_name.startswith("media/")):
                raise ValueError(f"Sample {index}: missing transcript or invalid audio path")
            try:
                raw = archive.read(source_name)
            except KeyError as exc:
                raise ValueError(f"Sample {index}: missing archive entry {source_name}") from exc
            temp = output_dir / ".working.wav"
            temp.write_bytes(raw)
            try:
                source_rate, frames = read_pcm16(temp)
            finally:
                temp.unlink(missing_ok=True)
            mono = convert_to_mono(frames)
            normalized = resample_linear(mono, source_rate, TARGET_RATE)
            if len(normalized) < TARGET_RATE // 10:
                raise ValueError(f"Sample {index}: audio is shorter than 100 ms")
            quality = audio_quality(normalized)
            if quality["rms"] < 0.0005:
                raise ValueError(f"Sample {index}: audio is effectively silent; record it again.")
            output_name = f"audio/{index:06d}.wav"
            write_pcm16(output_dir / output_name, normalized)
            prepared.append({
                "file": output_name,
                "transcript": transcript,
                "sampleRateHz": TARGET_RATE,
                "channels": TARGET_CHANNELS,
                "encoding": "pcm_s16le",
                "durationSeconds": round(len(normalized) / TARGET_RATE, 3),
                "speakerId": str(item.get("speakerId", "")).strip(),
                "language": str(item.get("language", "other")).strip().lower(),
                "quality": quality,
            })

    result = {
        "schemaVersion": 1,
        "dataset": "KayAI Hindi-English STT (prepared)",
        "audioProfile": "16000 Hz mono PCM16 little-endian",
        "sampleCount": len(prepared),
        "samples": prepared,
    }
    (output_dir / "manifest.prepared.json").write_text(
        json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )

    if make_split:
        if any(not sample["speakerId"] for sample in prepared):
            raise ValueError(
                "Speaker-safe split requires speakerId on every manifest sample. "
                "Add speakerId values to manifest.json before using --split."
            )
        speakers = sorted({sample["speakerId"] for sample in prepared})
        random.Random(split_seed).shuffle(speakers)
        if len(speakers) < 3:
            raise ValueError("At least 3 distinct speakers are required for train/validation/test split.")
        # Deterministic speaker-level partition; no speaker can cross a split.
        train_cut = min(max(1, math.floor(len(speakers) * 0.8)), len(speakers) - 2)
        valid_cut = min(max(train_cut + 1, math.floor(len(speakers) * 0.9)), len(speakers) - 1)
        assignments = {}
        for speaker in speakers[:train_cut]:
            assignments[speaker] = "train"
        for speaker in speakers[train_cut:valid_cut]:
            assignments[speaker] = "validation"
        for speaker in speakers[valid_cut:]:
            assignments[speaker] = "test"
        for sample in prepared:
            sample["split"] = assignments[sample["speakerId"]]
        result["samples"] = prepared
        result["speakerCounts"] = {
            split: sum(1 for value in assignments.values() if value == split)
            for split in ("train", "validation", "test")
        }
        (output_dir / "manifest.prepared.json").write_text(
            json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

    return result


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dataset_zip", type=Path)
    parser.add_argument("output_dir", type=Path)
    parser.add_argument("--split", action="store_true", help="create speaker-isolated train/validation/test labels")
    parser.add_argument("--seed", type=int, default=42, help="deterministic speaker split seed (default: 42)")
    args = parser.parse_args()
    result = prepare(args.dataset_zip, args.output_dir, args.split, args.seed)
    print(f"Prepared {result['sampleCount']} samples in {args.output_dir}")
    print("Audio: 16 kHz mono PCM16. Quality metrics are included in the manifest.")
    print("This is preprocessing, not model training.")


if __name__ == "__main__":
    main()
