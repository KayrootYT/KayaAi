# Voice Part 4 — opt-in transcript learning and active Voice Studio profile

## Automatic transcript collection
- The Voice Studio switch is explicit consent for automatic collection of recognized Live Voice text.
- After a successful local sherpa-onnx transcription, Live Voice checks the persisted opt-in setting and calls `LocalVoiceLearningStore.recordApprovedTranscript`.
- Only nonblank recognized text is stored, locally, with the existing bounded transcript retention. The switch does not store raw microphone audio and does not upload data.
- Turning the switch off prevents subsequent automatic transcript collection. Existing saved examples remain until the user clears them.
- Saving examples prepares local data; it does not train or modify model weights.

## Active personality and language settings
- Chat now calls `FeatureAiService.generateConversationResponse` rather than bypassing the shared conversation method.
- That method reads the Voice Studio mode, language and custom personality through `KayAiVoiceProfile` and adds the resulting instructions to the active conversation prompt.
- The configured provider model ID is retained when Chat uses the shared method.
- Live Voice offers an explicit “Ask KayAI about this transcript” action. It hands the recognized text to Chat, where the same Voice Studio profile is applied.

## Boundaries
- Live Voice remains offline utterance transcription after Stop; this does not add streaming speech, VAD, wake-word, TTS, or spoken assistant replies.
- Transcript examples are not model training. A separate training/fine-tuning pipeline and evaluation are still required.
- Auto-learning is off by default and can be disabled in Voice Studio at any time.
