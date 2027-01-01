# Phase 8 — Memory & Personalization Audit

## Separation of stores (verified)
- **Conversation history**: `ChatStore` (30-message bounded windows, Keystore-backed `SecureSecretStore`, ChatGPT-style history sheet, per-chat/chat-history ON-OFF switch).
- **Long-term user memory**: `MemoryStore` (`memory.notes.v1`, Keystore-backed, bounded 200 notes) with `MemoryScreen` inspect / edit / delete / clear.
- **Preferences & skills**: `LocalSkills` + `SharedPreferences` (voice profile, theme, Screen Agent toggles, favourite cities).
- **Task state**: `KayaScreenTaskState` (persisted status/step/audit/committed signatures, never persists raw screen frames).
- No cloud sync; no cached second copy of memories — `KayAiAgentRuntime.buildSystemContext` reads `MemoryStore.all()` fresh, so deleted notes are not reintroduced.

## Phase 8 additions
- `core/KayaMemoryPolicy.isSafe` blocks storing OTPs, passwords, card/long numbers, API keys or screen-text dumps in long-term memory; enforced by `MemoryStore.add` and handled gracefully by `KayAiActionEngine.REMEMBER`.
- Unit tests for safe/unsafe memory notes.

## Limitations
- Memory review UI is in `MemoryScreen`; a separate dedicated "Memory Review" wizard with category filters remains optional (Phase 11 UI completion).
