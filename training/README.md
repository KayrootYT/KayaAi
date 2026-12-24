# Kaya training pipeline

Reproducible, honest training for Kaya's own models. Nothing in this folder fabricates
weights or metrics: scripts fail clearly when PyTorch/data are absent.

## 1. Export a dataset from the app
Voice Studio → Dataset → **Export Dataset ZIP** (manifest.json + media/). The ZIP keeps
originals; long recordings are split by the Android trainer, and by `prepare_dataset.py`
here for offline training.

## 2. Prepare (stdlib only, ffmpeg optional for non-WAV)
```bash
python3 training/prepare_dataset.py --input path/to/exported --output training/prepared --augment 1
```
Validates transcript/speaker/language/audio quality (same gates as Android), resamples to
16 kHz mono, loudness-normalizes, adds gain/noise augmentation copies, and writes
speaker-disjoint train/validation/test JSONL + `report.json` (rejections are listed, not hidden).
With fewer than 3 speakers it falls back to a deterministic utterance split and says so in the report.

## 3. Train ASR (Conformer-lite Transformer + CTC, exports Android JSON)
```bash
pip install -r training/requirements-training.txt
python3 training/train_asr.py --dataset training/prepared --epochs 30 --out kaya-conformer.json --onnx kaya-conformer.onnx
```
The exported JSON (`format: kaya-conformer-ctc`) is loaded by Android
`KayaConformerAsr` when that file is the active model in My Models. No pretrained weights
are bundled in this repo; quality depends entirely on your training data.

## 4. Train neural TTS acoustic model
```bash
python3 training/train_tts.py --dataset training/prepared --epochs 30 --out kaya-acoustic.pt
```
This trains text → log-mel + log-F0. Waveform audio additionally needs a vocoder:
a licensed pretrained HiFiGAN/Piper voice at the backend, or Android's formant vocoder
driven by predicted F0. The repo does not claim a cloned voice from the acoustic model alone.

## Licenses / datasets
Use only datasets you have the right to train on (your own recordings, or public corpora
under their stated licenses — e.g. Mozilla Common Voice (CC0), IndicSTT/Kathbath datasets
under their terms). Record each dataset's license in your training notes; this repo bundles none.
