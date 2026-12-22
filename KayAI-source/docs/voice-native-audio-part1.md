# Voice native audio — Part 1

## Status

This change removes the inactive Maya JNI declarations and connects Android's built-in acoustic echo cancellation (AEC) to the existing Voice Studio microphone-recording flow.

## What changed

- `SttSampleRecorder` now creates a 16 kHz mono PCM16 `AudioRecord` using `VOICE_COMMUNICATION`.
- After creating the recorder session, it attempts to attach `AcousticEchoCanceler` to that exact audio session and enables it when the device exposes the effect.
- The effect is released on stop, cancel, and recorder-start failure.
- Voice Studio reports whether Android AEC was enabled or unavailable for the current recording.
- The unused `HunterSttNative`, `Aec3Native`, and `MayaAec3Processor` declarations were removed. Their native libraries were not present in the repository, so retaining these wrappers implied an integration that could not load.

## Important limitations

- This is Android platform AEC, not WebRTC AEC3 and not a port or copy of Maya's implementation.
- AEC availability and quality depend on the phone's audio HAL. A status of enabled confirms the Android effect attached; it does not prove a measured echo-reduction score.
- The integration currently covers Voice Studio sample recording. Live Voice still has no STT inference model and therefore does not yet run a real-time duplex audio pipeline.
- No Hunter STT model, JNI implementation, or model weights are added in this part. ONNX Runtime alone is not a speech-recognition model.
- Device verification is still required on the target Android 16 / Dimensity 7300 phone, including a speaker-playback echo test.

## Verification required

1. Android release and debug compilation.
2. Unit tests and Python preprocessing tests.
3. On-device Voice Studio recording with AEC enabled, then repeat with the device effect unavailable if possible.
4. Confirm stop/cancel releases the effect and leaves no active microphone session.
