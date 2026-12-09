# Working on EVA

## Read first

1. [README: design philosophy](README.org) — the product principles, including
   declarative, composable configuration and one user repo that restores every setting.
2. [Architecture](docs/architecture.md) — runtime ownership, configuration, current
   behavior, and implementation limits.
3. [Extension protocol](docs/extension-protocol.md) when changing capabilities,
   package formats, grants, or installed-provider interoperability.

[Operations](docs/operations.md) covers builds, device verification, signing, and
release infrastructure. Keep these documents current instead of creating new
implementation logs, dated plans, or duplicate specifications. Historical plans
and superseded reports remain in Git history. `CHANGELOG.md` owns release history;
experiment READMEs and third-party notices stay beside their code.

## Current priority: make it work

EVA is in active development; the job right now is to prove the concept. Optimize
for features that work end to end and an experience that feels like it always
works.

- Complete the user's request through whatever capability exists. Prefer a
  working path (screen control, an extension, a fallback) over refusing.
- Avoid brokenness footguns: hard caps, silent truncation, short timeouts,
  opt-in gates, extra permission checks, and security restrictions that make
  features fail or disappear. Add a restriction only to prevent a concrete,
  likely harm, not a hypothetical one.
- When a limit is unavoidable (a platform or provider constraint), make it
  visible to the user and the model, and degrade gracefully instead of
  breaking.
- Fail loudly and specifically: say what failed, why, and how to fix it.
  Never fail silently.
- Honest outcome reporting is part of working: keep receipts truthful, and
  never claim something happened without evidence.

Where this section is in tension with the invariants below, it wins, except
for truthful outcomes and keeping secrets out of shareable files and logs.

## Product and implementation invariants

- EVA is a working app under active development. Distinguish executable behavior,
  JVM verification, device verification, and future designs; do not call it a scaffold
  or imply that an untested platform integration works everywhere.
- Complete routine authorized actions with minimal friction. Reuse existing app
  interfaces; prefer declarative integrations when they avoid app/EVA code changes.
- All new settings must participate in the user-owned configuration and restore
  model. UI controls edit that same model. Preserve readable, deterministic files,
  composition, stable identities, and existing user choices during migration.
- Never put secrets in shareable configuration, logs, source, or tool results.
  Portable settings must retain credential references and identify provisioning
  needs. Android permissions and document grants require device-local authorization.
- Providers propose tools; the capability dispatcher validates, authorizes, journals,
  and executes them. Do not bypass it from UI or model-provider code.
- Keep completion, handoff, rejection, failure, and uncertainty distinct. Never
  retry an uncertain mutation merely to repair lost result delivery.
- Conversation and task ownership outlive a voice attachment. Preserve turn IDs,
  action provenance, and recovery behavior when changing provider or audio lifecycle.
- Soft content lives in repositories, not Kotlin. Model-facing wording (stock
  instructions, EVA's own tool and parameter descriptions and notes, declarative
  package wording) belongs in
  `colonelpanic8/eva-instructions` or `colonelpanic8/eva-extensions`, and tuning belongs
  in the portable configuration, so it can change without a release. Code keeps
  semantics, validation, and safety bounds; a shipped copy of instruction catalog
  data is byte-identical to the catalog and is only the offline baseline.
- Never put a package for a specific app in this repository: no app package JSON
  under `app/src/main/assets/packages/`, no new `DefaultPackages` entries. App packages
  live only in `colonelpanic8/eva-extensions`. The remaining shipped copies are legacy;
  remove, never add.
- An app that ships its own installed extension owns its EVA integration in that app's
  repository. EVA keeps no package, package query, signer pin, or code for it, and
  `eva-extensions` keeps no package for it; it appears in Extensions through generic
  discovery, where the user enables and configures it.
- Work on a locked phone wherever Android allows. Prefer routes that need no
  Activity (platform APIs from EVA's process, installed extension services) over
  intent handoffs, and name the locked-device limits honestly. See
  [background execution and locked devices](docs/architecture.md#background-execution-and-locked-devices)
  for the order of routes, why locked actions fail, and what helps.
- Keep stock Android useful without Shizuku. Do not add permissions, package queries,
  services, or SDKs ahead of the executable feature that needs them.

## Code map

Platform-neutral code is in `eva-core/src/main/kotlin/com/colonelpanic/eva/` (module
`:eva-core`, no Android APIs); Android code is in `app/src/main/java/com/colonelpanic/eva/`.
Both use the same package names. Paths below are relative to those roots:

| Work | Start here |
| --- | --- |
| Application wiring and shared state | `EvaApplication.kt` |
| Launch modes and assistant entry | `MainActivity.kt`, `Launch.kt`, `assist/` |
| Conversation and background turn work | `conversation/ThreadController.kt`, `Thread.kt`, `TurnWorkService.kt` |
| Provider contract and implementations | `providers/ConversationProvider.kt`, `providers/openai/`, `BrokerConversationProvider.kt` |
| Voice lifecycle, routing, WebRTC | `audio/`, `audio/webrtc/` |
| Registry, dispatch, journal semantics | `capability/CapabilityRegistry.kt`, `CapabilityDispatcher.kt`, `Invocation.kt` |
| Installed-extension discovery, grants, IPC | `capability/extensions/`, `adapters/android/AndroidExtensionConnector.kt` |
| Declarative package parsing/import/execution | `adapters/declarative/` |
| Native phone operations | `adapters/android/` |
| Messaging UI, reply access, remembered numbers | `ui/settings/MessagingScreen.kt`, `data/MessagingSettings.kt`, `data/ChosenNumbers.kt` |
| Delegated phone calls, call card, call engine and transports | `call/`, `ui/CallCard.kt`, `adapters/android/CallEngine.kt`, `EngineCallLeg.kt`, `HelperCallLeg.kt`, `InAppAudioPath.kt`, `CellularCallProvider.kt`, `WhatsAppCallProvider.kt`, `TwilioCallProvider.kt` |
| Media apps as per-app extensions | `adapters/android/MediaAdapter.kt`, `adapters/android/AndroidMediaApps.kt` |
| Portable configuration, composition, restore | `data/configuration/` |
| Managed Git checkout, validation, sync | `data/configuration/ManagedGitRepository.kt`, `EvaConfigurationManager.kt` |
| Persistence, settings, secrets | `data/` |
| Lifecycle trace, diagnostics export, redaction | `diagnostics/` |
| Prompt YAML, composition, following its source | `conversation/prompt/`, `data/PromptStore.kt` |
| Codex-format skills and the skill tool | `skills/`, `capability/SkillCapabilities.kt`, `data/SkillSettings.kt`, `ui/settings/SkillsScreen.kt` |
| App navigation and settings | `ui/EvaApp.kt`, `ui/settings/`, `ui/prompt/` |

- Declarative package catalog: `colonelpanic8/eva-extensions`, the only home for app
  packages. The legacy shipped copies under `app/src/main/assets/packages/`, listed in
  `adapters/declarative/DefaultPackages.kt`, may only shrink.
- Instruction catalog: `colonelpanic8/eva-instructions`. The shipped stock prompt and
  tool wording are byte-identical copies at `eva-core/src/main/resources/eva-prompt.yaml` and
  `eva-wording.yaml`; change wording in the catalog first, then `just prompt-sync`.
  A new native tool adds its description to `eva-wording.yaml`, not to Kotlin. Installations follow the catalog on their own,
  so wording-only changes need no release.
- Installed-provider ABI: `app/src/main/aidl/com/colonelpanic/eva/extension/`.
- HTTP/declarative and AIDL wire fixtures: `docs/examples/`; JSON Schemas for the
  package, tool, descriptor, and result shapes: `docs/schemas/`; canonical branding sources:
  `assets/branding/`.
- JVM tests mirror production packages in `eva-core/src/test/kotlin/` and `app/src/test/java/`;
  shared fakes are `:eva-core` test fixtures.
- Device/live tests: `app/src/androidTest/java/`; live providers require opt-in arguments.
- Voice broker experiment and evidence: `experiments/voice-poc/`.
- Isolated Shizuku probe/fixture: `experiments/device-control/`.
- External configuration sources: `colonelpanic8/eva-instructions` and
  `colonelpanic8/eva-extensions`. Following a source is the user's trust decision;
  it never grants actions, and publishing to either repository is an operator action.

## Commands and checks

Run through `direnv exec . <command>` or `nix develop .#android --command <command>`.
Use `just --list` for the supported command surface.

```sh
direnv exec . just format       # required after Kotlin edits
direnv exec . just check        # required before handoff
# Focused development loop:
direnv exec . ./gradlew :app:testDebugUnitTest --tests 'com.colonelpanic.eva.conversation.ThreadControllerTest'
```

`just check` includes formatting, fatal Android lint, JVM tests, and debug assembly.
Do not weaken lint or add tautological tests. Add focused behavior/regression tests
for migrations, lifecycle changes, and execution semantics. Device tests are
separate; do not claim device verification from a JVM pass.

Baseline: JDK 17, SDK 37.1, Gradle 9.9.3, AGP 9.5.3, Kotlin 2.5.0.
AGP built-in Kotlin replaces `kotlin-android`; update pins together.
Debug APK: `app/build/outputs/apk/debug/app-debug.apk`, ID
`com.colonelpanic.eva.debug`; production ID: `com.colonelpanic.eva`.
Select the device explicitly when using `adb` with multiple devices.

## Signing and Git hygiene

- Inspect `git status` first. Preserve concurrent edits and unknown untracked files;
  coordinate file ownership with active agents. Never stage unrelated work.
- Never commit keystores, credentials, local SDK paths, or generated build output.
- Production signing inputs are environment-only; missing inputs must fail closed.
  Verify release signatures with `apksigner`; never publish unsigned/debug-signed
  production artifacts.
- Preserve the original signing identity for production APKs and the self-hosted
  F-Droid index. The collector must not mix APK signers.
- Tags are `vMAJOR.MINOR.PATCH`; version codes are
  `major * 1,000,000 + minor * 1,000 + patch`.
- Publishing, enabling Pages, creating remotes, and uploading secrets are operator
  actions, not normal build steps. See [Operations](docs/operations.md).
