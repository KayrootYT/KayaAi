# Kaya Voice Engine — from-scratch training plan

## Non-negotiable constraints

- Do not download pretrained STT, TTS, or wake-word model weights.
- Keep imported user media and labeled transcripts on the device unless the user explicitly exports them.
- Train acoustic weights from randomly initialized Kaya-owned architecture; never silently substitute an external recognizer and call it Kaya training.
- Require the speaker's permission before adding another person's voice or recordings to the corpus.

## Current app milestone: corpus collection

The Android app can:
- Import audio and video files selected by the user.
- Record 16 kHz mono PCM16 WAV samples.
- Pair each sample with the exact human-corrected transcript, speaker ID, and language label.
- Keep source media and labels in app-private storage.
- Export a ZIP corpus and a readable word/phrase lexicon into Download/KayaAI/VoiceTraining.

The lexicon is a language-data artifact only. It is not an acoustic model and does not transcribe speech.

## From-scratch acoustic model work still required

1. Normalize source audio to mono 16 kHz PCM WAV. Video sources need their audio track decoded before acoustic training.
2. Build a character/subword tokenizer that supports Devanagari, Roman Hinglish, punctuation, numerals, and common English code-switching.
3. Implement a randomly initialized compact CTC acoustic model (log-mel frontend + encoder + CTC projection) with no pretrained weights.
4. Train on paired audio/transcript examples, split train/validation/test by speaker, and report WER/CER separately for Hindi, Hinglish, and English.
5. Add augmentation for background noise, room echo, speed variation, and microphone differences.
6. Export Kaya-owned model weights and tokenizer as a versioned local artifact; verify the artifact hash and run a held-out test set before enabling it in live recognition.
7. Only after measured accuracy is acceptable, wire the new model into live VAD and the assistant overlay.

## Important limitations

A folder of audio files and transcripts is training data, not a trained ASR engine. Training a useful multilingual speech recognizer from random initialization requires a large, diverse labeled corpus and substantial compute. The phone can collect, review, and export the corpus; a future training runtime must be implemented and benchmarked before claiming that the app has trained its own speech model.
