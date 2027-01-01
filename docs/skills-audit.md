# Phase 9 — Skills & Optional Agents Audit

## Existing runtime (verified)
- `LocalSkills` + Room `KayaSkillDatabase`: user can add, edit, enable/disable and delete skills from `MemoryScreen` / skill dialogs; no downloaded executable code.
- `KayaSkillSafety.skillIsRisky` + `KayaSkillConfirmationGate`: skills that mention call/message/send/delete/pay require explicit confirmation before executing non-advisory actions.
- `KayAiActionEngine`: skill action list is validated by action allowlist and `isAuthorizedByUser` before execution.
- `KayaAgentOrchestrator` (16 specialist personas) is a separate planning/discussion system and does not bypass `KayAiAccessibilityService` or the main coordinator.

## Phase 9 additions
- `core/KayaSkillManifest`: derives a structured manifest (inputs, outputs, declared permissions, network use, risk level, action types) from a skill, rejecting forbidden capabilities (`EXECUTE_SHELL`, `RUN_CODE`, `DOWNLOAD_EXECUTE`, `INSTALL_APK`, `BYPASS_CONFIRM`) and invalid/sensitive `[[KAYA_ACTION:...]]` tags.
- `LocalSkills.saveSkill` enforces manifest validation at save time with a clear error message.
- 3 unit tests covering safe skills, forbidden code execution and confirmation-required risk classification.

## Limitations
- Manifest fields are derived from the skill text rather than a separate YAML schema editor; adding a dedicated manifest editor UI is optional future work.
