# Changelog

All notable changes to EVA will be documented here.

## [Unreleased]

## [0.77.0] - 2026-12-21

### Added

- GPT-Live 1.2, OpenAI's newest voice model, is now the default voice model
  and the GPT-Live entry in the picker. ChatGPT sign-in uses
  `gpt-live-1.2-codex` and an API key uses `gpt-live-1.2`. A voice model you
  already chose, including `gpt-realtime-2.1` or an earlier GPT-Live, is kept
  and stays selectable. Delegated phone calls still use `gpt-realtime-2.1`.

## [0.76.2] - 2026-12-15

### Changed

- Choose the live microphone and set up on-screen replies directly in
  Skydive. Return to EVA to copy the latest reply, review phone actions,
  resume the same session or end it.

### Fixed

- Skydive looks for space near each label so replies are less likely to
  cover numbers, buttons and other text in the app.
- If OpenAI blocks an action, EVA briefly shows why Skydive stopped.

## [0.76.1] - 2026-12-15

### Fixed

- Skydive wraps replies at a readable size and keeps labels inside the
  screen. Missing coordinates and a refused tap no longer hide an answer.
- Return to EVA during a live session to read or copy the latest reply,
  even without overlay permission. Replies disappear when the session ends.
- The listening indicator shows microphone activity and stays visible
  when Skydive clears its drawings. Empty sessions report missing replies
  or known stream problems.

## [0.76.0] - 2026-12-14

### Added

- Tap **Start listening** in Skydive and keep speaking to give new requests.
  Skydive answers on screen. Turn off live audio in **Settings → Screen
  control → Talk to Skydive** to use typed requests only.

### Fixed

- Finishing a request no longer closes Skydive. Use **End Skydive** in the
  notification to stop.
- More labels and outlines render correctly. Skydive tolerates a missed
  Portal screenshot and explains skipped drawings in the receipt.

## [0.75.0] - 2026-12-14

### Added

- Skydive streams the unlocked Android screen to an experimental ChatGPT
  subscription service. Ask it to navigate and operate the phone through
  Shizuku or Portal from the disconnected conversation screen. Return to
  EVA to pause or steer the task, or stop it from the notification.
- **Settings → Screen control → Skydive reasoning effort** chooses how long
  Skydive thinks before each input, from `none` to `high`.
- Skydive can draw outlines and labels over the shared app on Android 8 or
  later. Enable EVA's display-over-other-apps permission under Screen control.
  Touches pass through the overlay to the app underneath.

## [0.74.0] - 2026-12-09

### Added

- GPT-Live 1.1, OpenAI's newer voice model, is now the GPT-Live entry in the voice
  model picker. ChatGPT sign-in uses `gpt-live-1.1-codex` and an API key uses
  `gpt-live-1.1`. A saved `gpt-live-1` choice keeps working.

### Fixed

- Choosing any GPT-Live model other than `gpt-live-1` sent it to the Realtime API,
  which does not serve Live models, so the call failed.

## [0.73.0] - 2026-12-09

### Added

- Gemini for text and voice. Add a Gemini API key in Settings → Account and choose a `gemini-` text or voice model, such as `gemini-4-hydrogen` or `gemini-4-live`. Google AI Pro and Ultra include monthly credits for a paid key; claim them in AI Studio. A subscription sign-in is not used, because Google suspends accounts that reuse Gemini CLI or Antigravity logins in other apps.
- Claude for typed conversations. Add a Claude API key in Settings → Account and choose a `claude-` text model, such as `claude-opus-5-5`. Claude Max and Ultra include monthly API credits: link a Claude Console organization under claude.ai Settings → Billing → API credits, then use a key from that organization. Claude has no live voice API, so voice stays on OpenAI or Gemini.

### Changed

- EVA now requires Android 7.0 or later. The current Compose libraries dropped Android 6.
- Two actions for the same extension, or a fifth action while four run, no longer fail
  at once with "Extension is busy". The later one waits its turn within its own wait
  budget and runs; it is refused, with nothing submitted, only if that budget runs out
  first.

### Removed

- EVA no longer ships or auto-installs a T3 Code package, and no longer enables T3 Code's
  own extension without asking. T3 Code's extension still appears under Extensions,
  where you turn it on and configure it. Remove an installed T3 Code package there to
  drop its link-based actions.
- Soundcore Actions' extension no longer starts enabled without asking; turn it on under
  Extensions. Its own extension already covers the Soundcore package's wind reduction
  action, so remove that package there too.

### Fixed

- A call that carried `_stated` or `_confirm`, including the confirmed follow-up to a
  readback, was refused as not matching the action's schema, so actions that ask for
  confirmation (T3 Code's start-thread) could never run. Schema refusals now name the
  argument that failed.

## [0.72.1] - 2026-11-07

### Fixed

- EVA's status bar icon is now a clear EVA profile instead of a clipped white blob. All
  EVA notifications share one purpose-built small icon, so Android's grouped summary
  shows it too instead of falling back to the cropped launcher icon.

## [0.72.0] - 2026-11-05

### Added

- Actions can list the details you settle before they run. When one you did not state is
  missing from your saved defaults, EVA reads the call back (host, model, effort, workspace)
  and lets you confirm or change it in the same conversation, so you can describe the work
  first and fill in the details after. T3 Code's start-thread action uses it.
- Ask EVA to keep a choice for next time ("use Opus at high effort by default") and it
  saves it as that action's default in your portable configuration, under `tools`, along
  with how often the action is read back (`never`, `unresolved`, `always`).

## [0.71.3] - 2026-10-22

### Added

- Choose the phone call agent's voice in Settings. The selection is included in portable configuration and applies when the next call agent connects.

### Changed

- The call agent is instructed to open with the purpose of the call, without an unsolicited introduction as an assistant or as calling on someone else's behalf. It must answer identity questions truthfully and must not claim to be the account holder.
- Update OkHttp to 5.5.1 to satisfy the required dependency lint check.

### Known limitations

- These voice and introduction changes do not resolve the conversational verification and incomplete call outcomes reported in 0.71.2. Completing a card product change remains unverified.

## [0.71.2] - 2026-10-20

### Added

- A delegated call can enter a card or account number that a password manager returned in the same conversation, such as Password Store (EVA), on the phone menu's keypad. The model and the call transcript see only the secret's handle and label, never the digits.

- Saving a credential an installed extension declares, such as Password Store's PGP key passphrase, now has the extension check it right away when it supports the new `credential-check` protocol feature. The credential's row says whether the extension accepted it, rejected it and why, or could not check it, and a Check button asks again. A value an extension rejects during a task shows "Rejected on use" with the time and the extension's reason on the same row, until the value is checked again, replaced, or cleared.

### Fixed

- Redact common punctuated and spoken-digit credential read-backs from delegated-call records.
- Keep hang-up state with the call coordinator so concurrent finish/hang-up tools and replacement brains do not produce extra replies.
- Preserve typed call controls as attributed actions, route rejected instructions to the main conversation, and show the call destination in the composer.
- After recording a call's outcome while connected, prompt the call agent to finish the conversation and hang up. A queued hang-up waits for the outcome and any speech already playing.
- Typing in a conversation while its delegated call is on the line now reaches the call agent as an instruction, instead of waiting for the call to end.

- A failed action no longer stops EVA from making later phone changes in the same conversation. Examples are a device task that only read the screen and a call that ended without accomplishing its goal. Only an action with an unknown outcome holds anything back, and it holds back only a repeat of that same kind of action. The refusal names that action, with its call ID and time. EVA can repeat the action once any read-only check has run, including when you ask it to.

### Known limitations

- Delegated calls remain unreliable at conversational verification. A recorded synthetic card-services call delivered the card number correctly, but narrated an intention to provide the name and ZIP instead of saying them, and omitted the fee amount and alternative card from its outcome. SSN verification and completing a product change have not been verified.

## [0.71.1] - 2026-10-20

### Fixed

- Device tasks no longer stop at 30 steps, five minutes, or two minutes of model inference. Removed screenshot quotas and automatic cutoffs for repeated actions, unchanged screens, refusals, missing tool calls, and scroll reversals. Tasks can continue until completion or cancellation, and old configuration files automatically drop the obsolete limits.

### Changed

- Updated Gradle to 9.8.2, Kotlin serialization to 1.12.0, and Twilio Voice Android to 6.10.5 to satisfy release lint checks.

## [0.71.0] - 2026-10-19

### Added

- T3 Code Assembly's own EVA extension starts enabled with every action, pinned to its
  production signer, so EVA can start, steer, stop, organize, rename, configure, and fork
  T3 Code threads, and answer their approvals and questions, without opening T3 Code,
  even locked.
- The T3 Code package is installed and enabled by default once T3 Code Assembly is
  present, for environment, project, thread, message, and model lookups, live thread
  status and queues, and every approval and question waiting on you across machines,
  with links to open threads and draft or send prompts.

## [0.70.3] - 2026-10-18

### Fixed

- Opening the keyboard no longer pushes the message field far above it or scrolls the
  top bar off screen.

## [0.70.2] - 2026-10-18

### Fixed

- Dictated and typed background requests no longer say "Finish the request after the
  call ended" when no call took place.

## [0.70.1] - 2026-10-18

### Fixed

- Typing a request no longer requires **Connect for text** first. Send was disabled
  until a text session was open; without one, a typed request now runs as a background
  task in the shown conversation, as dictation does.

## [0.70.0] - 2026-10-16

### Added

- Sign in with passwords from a password-manager extension without revealing them:
  EVA keeps returned passwords and one-time codes in memory and gives the model only
  handles, which screen control types into fields with every receipt and readback
  redacted. The first provider is Password Store (EVA).
- Installed extensions can declare credentials, such as a PGP key passphrase, that you
  enter under **Extensions > Installed**. EVA stores them encrypted on the phone, sends
  them only to that extension's signer, and works while the phone is locked after first
  unlock. Your configuration lists the requirement without the value.

## [0.69.0] - 2026-10-15

### Added

- Dictate a task on the phone with system speech recognition: **Dictate task** on
  Conversations, a launcher shortcut, or the composer microphone for a follow-up or
  answer. The work runs in the background without connecting and continues after you
  leave EVA.
- Dictate a new text-agent task with system speech recognition on Wear OS; browse
  conversations, dictate follow-ups or answers, and stop a selected conversation's work.
- Keep accepted watch tasks running independently of new requests, navigation, and
  voice attachments. Restore a Conversations list with explicit New conversation
  controls on the phone; preserve history for continuation.

## [0.68.1] - 2026-10-15

### Fixed

- GPT-Live now works through ChatGPT sign-in using the Codex Live model and Cove voice, without requiring API credits. The subscription adapter handles its distinct delegation and spoken-result protocol. API-key access remains available when signed out; connection failures never silently switch to paid usage.

## [0.68.0] - 2026-10-15

### Added

- **Settings → Phone call agent → Check phone calls** checks the call agent and every call route, says why any is unavailable, and opens a test call to the NIST time announcement over each ready route for you to send.

### Changed

- EVA's tool descriptions now tell it when to hand a call to the call agent (anything to be said, done or found out on the call) and when to just dial a call you talk on yourself, and what to give the call agent. Installations following the instruction catalog already have this wording.

### Fixed

- A delegated phone call is refused before dialing when the call agent has no OpenAI access, instead of connecting a call the agent cannot speak on.
- Voice connection readiness now requires an OpenAI API key when GPT-Live is selected for a direct connection. ChatGPT sign-in still enables text and Realtime; paired-host and Grok credentials retain their independent behavior.

## [0.67.0] - 2026-10-15

### Added

- Choose GPT-Live-1 or Grok Voice 3 for assistant conversations, alongside the existing OpenAI Realtime default. Both require their provider’s funded API key.
- GPT-Live-1 assistant voice with client delegation to EVA's configured text worker. Tasks retain their identity and keep running after voice disconnects; questions, cancellation, and results use the existing capability dispatcher and journal. Select it under Models with a funded OpenAI API key. Realtime remains the default, and delegated phone calls retain their Realtime model.
- Grok Voice 3 assistant provider with native PCM audio, interruption handling, playback-aware delivery, portable model/voice/reasoning settings, and encrypted xAI credential provisioning. Select Grok under Models and add its key under Account. Protocol and JVM checks pass; live xAI/device audio remains unverified because no xAI key was available.
- GPT-Live protocol and controller regression tests plus an opt-in Android synthetic-speech test. Live WebRTC audio, delegation, and spoken-result output passed on a Pixel. Automatic after-reply hangup and typed input during a Live call remain unavailable; end the call by asking or tapping Hang up.
- Delegate phone calls to a realtime voice agent over cellular (Shizuku) or Twilio Voice, with a shared provider interface, live call cards and captions, private instructions, takeover, optional listen-in, and transcript-backed outcomes. Twilio also runs on an emulator without a physical phone.
- Send keypad sequences with waits and encrypted saved-credential references. Call tuning, provider settings, credential references and listen-in preferences participate in configuration restore.
- Experimental WhatsApp calling uses the same engine and is disabled by default, visibly marked unverified. Reusable phone/emulator test tools collect transcripts, far-end verification and recorded demos.

### Fixed

- Call cancellation remains responsive while the voice session connects. Shared admission prevents overlapping provider calls, and lost call observation attempts hang-up while preserving an explicit uncertain outcome.
- Call agents answer direct questions instead of silently waiting, avoid narrating internal steps, read back critical values, and preserve outcomes when the other party hangs up. Listen-in defaults off to preserve interruption; cellular listen-in temporarily suppresses incoming audio while the agent speaks to prevent echo.

## [0.66.0] - 2026-10-14

### Changed

- Past conversations now live in a separate **Conversation archive** instead of appearing individually in the navigation menu. Open a conversation from the archive to continue it.
- **Archive conversation** in the conversation's options menu preserves its history and starts fresh. Existing background work continues; an attached voice call ends so it cannot keep using the old context.

## [0.65.0] - 2026-10-14

### Changed

- Portable configuration now references catalog extensions by repository, full commit SHA, path, and stable installation identity. Definitions stay in the extension repository; settings and grants remain in the user configuration. Exact definitions are validated before restore and cached for offline use.
- Opening Extensions keeps the configured catalog pin. **Update** and **Update all** advance it explicitly; a failed package update retains that package's previous revision. File and raw-URL imports still carry their own definitions. Configuration format 4 requires EVA 0.65.0 or newer.

## [0.64.0] - 2026-10-14

### Fixed

- Wrist gestures now require two complete out-and-back twists by default, preventing a single twist-and-return from starting voice. Portable `wearGesture.requiredPulses` selects an even pulse count (minimum 2); the whole-gesture default is now 1100 ms. Near-miss diagnostics retain the accepted pulse count and every pulse's features.

### Added

- Signed watch APK (`eva-wear.apk`) published beside the phone APK in each GitHub release, with matching package, version, and release certificate verification. The phone F-Droid repository excludes watch APKs; Wear Updater provides watch installation and updates.
- Wear OS companion for two quick full wrist twists (out, back, out, back; four alternating pulses) to request EVA voice on the paired phone through its system assistant role, with screen-off sensing, an ongoing activity, haptic detection/error feedback, and phone-owned portable detector settings. Gesture candidates and likely false-positive calls join the existing diagnostics export. Synthetic gesture and configuration tests cover the initial conservative defaults; Pixel Watch 3 battery, lock-screen startup, and real walking/cycling reliability remain unverified.

## [0.63.0] - 2026-10-14

### Added

- **Instructions → Preapprove requested actions** lets you opt into standing authorization for checkout, orders, bookings, messages, account changes, and password entry within your requested tasks. It is off by default, supports editable limits, survives configuration restore, and applies to new conversations and screen-control tasks. Provider restrictions and Android permissions still apply.

### Changed

- Tapping a Portal status that is not ready tries harder before giving up. If Portal stays silent after its accessibility service is turned back on, or answers but cannot read the screen, EVA restarts the service through Shizuku. If that does not fix it, the tap opens Portal and says what to check, instead of only showing a message.

## [0.62.0] - 2026-10-13

### Added

- Soundcore Actions, the modified Soundcore app, starts enabled as a default extension, so EVA can check wind reduction on Liberty 5 Pro earbuds and turn it on, off, or toggle it without a settings visit. It is pinned to its release signer like Mova and Paseo.

## [0.61.1] - 2026-10-11

### Fixed

- Linking a configuration repository no longer fails with "Saved configuration did not resolve to the current settings" when EVA holds lists (device authorizations, installed packages, grants, credentials, skills) in a different order than `eva.yaml` writes them. Saving a later settings change no longer reports a conflict for the same reason.

## [0.61.0] - 2026-10-09

### Added

- Managed Git can use an SSH remote (`git@github.com:owner/repo.git` or `ssh://git@host/path`) instead of an HTTPS token. EVA creates an SSH key on the phone and shows its public key to copy or share; add it to the repository as a deploy key with write access. **Import key file** uses an existing private key instead, including passphrase-protected ones. GitHub's host keys are pinned, other hosts are trusted on first use, and a changed host key stops the connection with both fingerprints.

### Changed

- When a first configuration snapshot does not read back as the current settings, the error names the settings groups that differ.

## [0.60.0] - 2026-10-07

### Added

- Typing while EVA works steers the running request. EVA reads the message at its next step, or right after the answer it was writing, and answers it in the same turn.
- A message the running request can no longer take is listed above the composer and sent as the next request when the current one finishes. Messages still waiting when the session ends are named instead of dropped.

### Fixed

- Messages added to a running turn, including typed device-task corrections, show in the conversation instead of being hidden behind the turn's first request.

## [0.59.1] - 2026-10-05

### Fixed

- Portal no longer stays broken after Play Store force-stops it. Play Store force-stops sideloaded Portal every few days, and Android then removes Portal's accessibility service from the enabled list. When EVA checks Portal and finds its service missing, it now puts it back through Shizuku without a tap, at most once a minute. This happens before a device task or screen action, and while EVA is open.

## [0.59.0] - 2026-10-05

### Added

- Tap a Portal or Shizuku status on the conversation bar, or **Reconnect** in Screen control settings, to repair a backend that is not ready. With Shizuku allowed, EVA turns Portal's accessibility service back on (or restarts it) itself; without it, EVA opens Accessibility settings. For Shizuku, EVA restarts its helper, asks for access, or opens Shizuku when it is stopped. A repair counts as fixed only after a real screen read through that backend.

### Fixed

- EVA now notices when Shizuku comes back after a restart. Shizuku only resends its connection when EVA returns to the front, so the stopped-Shizuku status tells you to start it and come back.

## [0.58.0] - 2026-10-05

### Added

- Background text agents can ask questions and receive answers on the same leg. Voice and typed answers identify the exact question; pending questions are presented in order, with exchanges retained in thread history.
- Pending questions appear in the voice-call notification and composer as well as background work. Cancelling a task or recovering after a restart makes unanswered questions unavailable without replaying its actions.

## [0.57.0] - 2026-10-04

### Fixed

- When a device task asks a question during a voice call, EVA now passes the question to the voice assistant, which asks you and relays your answer. Before, the question only appeared on screen, and whatever you said next went to the task as its answer. That still happens if the voice assistant can't be given the question.
- While a device task waits for your answer, the background-work notification shows its question when no call is active, and a one-request call stays open instead of hanging up after a pause.

## [0.56.0] - 2026-10-04

### Fixed

- The start and end chimes of a voice call play again when the phone is on silent or vibrate. The start chime plays at call volume and the end chime at media volume.
- The voice session notification keeps its status bar icon during a call.

## [0.55.0] - 2026-10-04

### Added

- Skills can live in the configuration repository as Codex-format folders, `.agents/skills/<name>/SKILL.md` or `skills/<name>/SKILL.md`. They load and update with the repository, and the Skills screen can switch them off.
- A skill folder that cannot be read is skipped and named on the Skills screen; the rest of the configuration still loads.

## [0.54.0] - 2026-10-04

### Changed

- Extensions has Installed, Sources, and Settings tabs. Each extension row shows how many of its actions are on; tapping it opens its actions, setup, and options on one panel.
- Each action shows a label for what it does (reads, changes data, hands off) and a two-line description. Tapping it shows its parameters and return values with types, required fields, allowed values, and bounds, plus whether a call ends after it.
- An imported package's review lists the apps and servers it reaches, and each of its actions opens to show its types and destination.
- Settings, Extensions, and Messaging use the same row, note, and panel styles. Git sync, API key, paired host, Portal token, Spotify Client ID, and messaging-bridge forms stay collapsed until opened, and wait times are edited in place.

## [0.53.0] - 2026-10-04

### Added

- A device task lists every step it takes under its row in the conversation: each screen read, tap, text entry, scroll and app launch, with the backend (Portal or Shizuku) that ran it. Steps appear live while the task runs and stay in the thread afterward; tap the row to see why the worker took each one.

### Changed

- A running action is labeled "Running" instead of "Opening app".

## [0.52.0] - 2026-10-02

### Upgrade

- A configuration repository that contains skills does not load on 0.51.x; update every device before adding one.

### Added

- Skills in the Codex format: a `SKILL.md` and optional `agents/openai.yaml`, installed from the Skills screen by pasting or from an HTTPS or GitHub address.
- Voice and text see each enabled skill's name and description and load its instructions when a request matches. Skills marked for explicit use run only when you name them.
- Skills are portable settings: they sync and restore with the configuration repository, and a shared base's skill can be switched off per device.

## [0.51.0] - 2026-10-01

### Changed

- Voice offers every admitted tool regardless of metadata size; the 224 KiB voice budget is gone. A configuration too large for the data channel's echo is confirmed over a sideband connection.
- If the sideband is unreachable, the call continues with an "unconfirmed configuration" notice. A confirmation naming the wrong tools still ends the call.
- Prompt-hidden tools are removed before catalog admission, so they take no capacity and Settings → Extensions matches what sessions offer.
- Excluded tools are named: the session notice lists the first few and opens Extensions; the model's note lists up to 20.
- Screen-control health is failure-driven: a backend turns unhealthy with its reason and age when a real read or input fails, and recovers on the next success.
- Settings shows "Not checked yet." for a screen-control backend that was never checked.
- Typed requests, voice handoff tasks, and device-task goals and corrections no longer have EVA length limits; receipts keep the full request.
- A request too long for the model's context now says so plainly instead of showing a generic provider error.
- The experimental voice broker accepts long requests and full prompts.

### Fixed

- Direct screen tools fall back to the next backend when one cannot read the screen, before any input is sent. Inputs are never repeated.
- Truncated results now say what was cut, across status, history, screen reads, messages, device tasks, extension replies, web sources, contacts, and memory review.
- A bridge search trimmed for size no longer reports a false "no match", and an oversized read-only reply fails instead of reporting an unknown outcome.

## [0.50.0] - 2026-10-01

### Upgrade

- Update every device: configuration repositories written by this release do not load on 0.49.x, and the action journal cannot be downgraded.

### Added

- Voice and text can research the web and answer with sources without opening the browser.
- Web research uses your existing OpenAI access; API-key search fees and token billing are shown in settings and recorded in receipts.
- Web research model, reasoning, enablement, and timeout are portable settings. Unsupported saved efforts load at low with a notice.
- Running work lists active tasks across threads with Stop, Force stop, Stop all, device ownership, progress, and coverage. Open it from the drawer, Settings, or the work notification.
- Settings → Background work sets a portable inactivity warning. Tasks that look stuck are flagged, never killed.
- Extensions shows tool-budget meters and lists actions excluded from a session.
- Voice says once that it is still working when a lookup runs longer than eight seconds.
- Share a conversation's diagnostics as one JSON file from its ⋮ menu, Running work, or Settings → Diagnostics. Credentials are redacted.
- Settings → Diagnostics exports recent logs and toggles portable verbose logging. Lifecycle events log under `EvaTrace` without message text or arguments.
- The action journal moves to version 9 to record the tools each session was offered.

### Changed

- The 64-tool catalog cap is gone; 512 tools is now only a safety bound. Extension and package tool groups are admitted whole, installed services first.
- A session that excludes tools says "N tools unavailable — see Extensions".
- Voice fails within 8 seconds with a clear error if OpenAI does not acknowledge its configuration.
- A turn no longer stops after 32 actions or 24 lookups.
- Typed requests may be up to 4,000 characters (1,000 with the voice broker); a longer one is refused with its length and the limit.
- A call shows one notification instead of a separate work notification that refreshed every second.
- The work notification's Stop background work leaves a live call's turn running, and short typed requests no longer flash the notification.
- Accepted tasks keep long-running foreground coverage after voice ends, through final journal writes. If Android refuses, a visible short-service fallback runs first.

### Fixed

- Voice no longer refuses every action when OpenAI omits EVA's request ID from a reply.
- A screen action waiting for a device task no longer blocks SMS or extension actions in the same conversation.
- A handoff to text starts without waiting for a sibling device task.
- Hanging up after another request's slow action now waits until its result is spoken.
- Accepting work right after a stop no longer leaves it without background coverage.
- After a force stop, a new action in the same conversation waits for the abandoned one instead of running beside it.
- A provider error while returning an action result no longer moves a live call's turn to a background text agent.
- Brief waits between actions stay quiet; a mutation queued behind earlier work announces it after three seconds. Device-lease waits still report at once.
- Speaking over EVA cancels active and pending replies, so late replies cannot talk over you or run interrupted calls.
- Tool follow-ups keep their turn and resume after new speech. Long dictation keeps queued replies silent.
- Hardware and numpad Enter send the composer request. Silent turns no longer add "Response completed." bubbles.
- Creating or selecting a conversation reattaches text to the shown thread. Voice stays with its original conversation.
- Voice response ownership uses speech-item metadata, so abandoned speech cannot strand or close a tool follow-up.
- Interrupted calls return not-executed results, and duplicate call IDs get one answer.
- Background findings enter voice context as attributed external data. Notifications stay until the announcement is spoken.
- Device tasks let separate SMS and HTTP actions proceed; screen actions report when they queue.
- Realtime captions survive missing IDs, and errors tied to EVA requests leave the call connected with a notice.
- Opening a newer action journal refuses clearly and preserves its data.
- Force stop waits for device input to unwind, requires a fresh screen read after an uncertain release, and a second press escapes receipt draining.
- Work coverage lasts the whole voice session. Short-service expiry stops promptly if long-running promotion fails; opening EVA retries an upgrade.
- Task snapshots distinguish waits from inactivity and keep notification navigation across recreation.
- Subscription Responses streams must complete before EVA publishes text or tool calls, so dropped replies never run partial actions.
- Late Realtime calls and transcripts keep the response that produced them. Unknown-origin calls get a recorded refusal.
- Voice accepts new requests while delegated text work continues. Handoffs return a task ID for status and cancellation.
- Background answers return to an idle attached call, with a notification fallback. Stop targets the shown thread.
- Lifecycle announcements cannot run tools. Concurrent turns serialize mutations and can check recent background receipts first.
- Stop prioritizes the shown thread's device task. Background status keeps active work and a bounded recent history.
- Text and delegated turns keep work coverage during a call. A refused renewal interrupts only dependent turns and keeps partial findings.

## [0.49.1] - 2026-10-01

### Fixed

- Voice starts again when the tool catalog is full. Voice now reserves slots for the device-task revise and stop controls; before, a full catalog offered too many tools and voice failed with only "Failed requirement." Tool-limit and request-length errors now say what the limit is.

## [0.49.0] - 2026-10-01

### Changed

- The voice and text assistant can scroll, press Back or Home, open notifications, and press Enter in a field itself, alongside tapping and typing, so a short screen request no longer needs a multi-step device task.
- Direct screen actions now work with Portal as well as Shizuku. They use the first ready backend in the device-task list and share its target rechecks and text read-back.
- A direct tap or text entry that was delivered but did not take effect, such as text that did not read back, is reported as failed instead of done.

## [0.48.2] - 2026-10-01

### Added

- The conversation bar always shows whether each screen control backend is ready, and a spinner while a device task runs. Tap it to open Screen control settings, which show each backend's problem.
- Device tasks take an ordered list of backends instead of one. EVA uses the first ready backend and falls back to the next if one cannot read the screen, as long as no action has run. Reorder or disable backends in Screen control settings, or set `capabilities.deviceTask.backends`, which replaces `backend`.

### Fixed

- A device task that cannot run now says why. Examples: Portal is not running, Portal rejected the token, or the real error behind a failure. Before, it reported only `worker_error`.
- The red phase label, such as "THINKING", no longer stays after a device task ends. Task progress now appears in the working row.

## [0.48.1] - 2026-10-01

### Fixed

- Shizuku screen control keeps working after a pause. Once the helper sat idle for 20 seconds, every later screen read or action failed until EVA restarted.

## [0.48.0] - 2026-10-01

### Changed

- Typed conversations default to `gpt-6.1-sol` instead of `gpt-6-sol`. It was verified live on the ChatGPT subscription backend at the `low` through `max` text reasoning efforts, including tool calls. It rejects `none`, so pick another effort or keep `gpt-6-sol` if you rely on it. An installation or configuration that already names a text model keeps it; choose the new one under Settings or set `models.text` in the configuration. Device tasks still use `gpt-6-sol`.

## [0.47.0] - 2026-09-30

### Changed

- Screen actions no longer refuse to overlap. A request made while a device task runs waits its turn and runs after it, and lookups are answered right away. In voice, EVA decides whether what you say corrects or stops the running task or is a new request.
- A simple tap or text entry on something you named can finish without a spoken reply, and single visible targets use the direct screen tools instead of the slower multi-step task.

## [0.46.0] - 2026-09-29

### Changed

- When voice hands a request to the text model, the conversation shows that handoff as its own block inside the turn: what the text model was asked, the actions it ran, and on request the full prompt it was given. The block stays open while the text model works and collapses when it finishes. The same block marks a request that finished in text after a call ended.
- When another app takes the audio, such as a phone call or music EVA started, the voice call ends instead of sitting paused until the audio comes back. Notification sounds do not end it.

## [0.45.0] - 2026-09-28

### Changed

- The assistant panel is now a small floating card at the bottom of the screen instead of a sheet over a dimmed app. It shows only the current request, its actions, and the answer, above one row of icon controls, so the app you were in stays visible.

## [0.44.0] - 2026-09-28

### Changed

- Screen tasks no longer need the Portal app. With Shizuku running, turning off **Use Portal for device tasks** gives EVA every action Portal offers: launching apps, tapping, long pressing, typing, scrolling, swiping, back, home, notifications, links and screenshots. Screen control settings show whether Shizuku has allowed EVA and can ask for access up front, so voice requests do not stop to say "open EVA once".

## [0.43.0] - 2026-09-28

### Added

- EVA can operate other apps on the screen for you. Ask it to do something in an app, such as "turn off Wi-Fi scanning in Settings", and it works through the screen step by step until the task is done, asking you when the request is ambiguous. Tapping Stop halts it right away, and a correction while it runs changes that task instead of starting another. It needs the Mobilerun Portal app with its accessibility service on and Portal's token saved in EVA's settings; with Shizuku it can do a smaller set of actions.

## [0.42.0] - 2026-09-28

### Changed

- Every action EVA runs stays in the conversation as one compact line under your request, showing what ran and whether it worked. Tap it to see the details the model sent and the full result.

### Fixed

- Actions and answers in older requests no longer vanish once a conversation gets long.
- An action the voice model asked for while an earlier request was finishing in text used to disappear without a trace, and the model was left waiting for it. It now shows as not run, and the model is told nothing happened.

## [0.41.1] - 2026-09-28

### Fixed

- Longer text messages with characters such as an em dash, curly quotes, or emoji send again. On some SIMs Android refused to split such a message for EVA, so nothing was sent, EVA reported the outcome as unknown, and it then blocked further messages in the same request. EVA now splits the message itself when Android refuses.
- Saving only a new token for an existing messaging service now clears the Messaging screen's request for a token.

## [0.41.0] - 2026-09-26

### Added

- Messaging services behind a self-hosted bridge, such as WhatsApp on the multidevice bridge. Under Messaging → Messaging services, add the bridge's name, label, HTTPS origin, and token; the token stays on the phone while the rest travels in your configuration and asks to be provisioned on another device. The usual conversation, history, and send actions then work with `service: whatsapp`: search covers the account's chats and contacts and returns durable references, history shows recent messages with delivery status and attachments, and sending can start a new chat by number. Sends report exactly what the bridge saw: accepted by the service, refused, queued for later, or unknown, and a repeated request never sends twice.
- Waze navigation, installed automatically once Waze is on the phone. EVA asks Waze to drive to a place's exact coordinates when a place search found them, so Waze starts the route instead of showing search results, and can drive to the Home or Work saved in Waze. It can also avoid tolls or freeways when asked. Like Google Maps, it asks for the unlock first on a locked phone.

## [0.40.1] - 2026-09-25

### Changed

- Contacts search and conversation search compare whole phone numbers instead of their last seven digits, so a number abroad that happens to end the same way no longer counts as someone you text. Numbers remembered before this change are forgotten once.

## [0.40.0] - 2026-09-25

### Changed

- EVA finds an existing text conversation more reliably. Conversation search takes the phone numbers of everyone in it and returns the thread with exactly those people, even an older one, ahead of group chats that also include others. A name search accepts several people separated by commas, puts a one-to-one chat ahead of groups, and shows each person's number.

## [0.39.0] - 2026-09-25

### Added

- Placing a phone call or starting music now ends the voice call, so the call or song gets the phone's audio. EVA says its closing line first, and if the action fails the call stays open so you hear why.
- Under Settings → Device assistant, and beside each extension action, you can choose whether a voice call stays open, ends after EVA confirms, or ends right away once that action succeeds. The choice is saved in your configuration (`voice.endCallAfter`).
- Extensions can declare `endsVoiceCall` for actions that hand the phone to another app. Google Maps navigation and Google Translate's listening screens now use it.

## [0.38.0] - 2026-09-24

### Added

- Ask "where am I?" and EVA answers with the phone's location and nearest address. It asks for the Location permission when the app opens.
- A new OpenStreetMap places extension, on by default, finds places near you with addresses and hours, and hands the one you pick to Google Maps. It sends your area to OpenStreetMap; turn it off to stop.

## [0.37.1] - 2026-09-24

### Fixed

- Mova no longer appears twice under Extensions when both Mova's own extension and the catalog's Mova package are installed. Mova's extension handles the actions both offer, so the model sees each once; the package's remaining link actions are listed inside Mova's row.

## [0.37.0] - 2026-09-24

### Added

- Extensions for HTTPS services can sign in with a Bearer token (API key), not only a username and password. The token stays in EVA's encrypted storage; portable configuration keeps only a reference.
- A Dawarich extension in the catalog lets EVA answer location-history questions from your own Dawarich server: where you were at a time, visits in a date range, and when you last visited a place.

## [0.36.0] - 2026-09-23

### Changed

- With your Spotify account connected in EVA, asking Spotify to play something starts it through Spotify's own service, with no screen, including on a locked phone. Spotify Premium is required; without it EVA falls back to opening Spotify.
- Navigation and map searches on a locked phone now ask for the unlock first and open Maps once you unlock, instead of leaving Maps waiting behind the lock screen. Declining opens nothing.

## [0.35.0] - 2026-09-23

### Changed

- Asking EVA to call a number now places the call, including on a locked phone, once EVA has the Phone permission. EVA asks for it with its other permissions when it opens. Without it, or for emergency numbers, the dialer still opens with the number.

## [0.34.1] - 2026-09-23

### Fixed

- EVA no longer asks you to authorize Mova's READ_TODOS permission, carried over from an earlier configuration, when the installed Mova (7.2.1 or later) does not require it.

## [0.34.0] - 2026-09-23

### Added

- EVA can search, save, and forget notes across conversations. Notes it learns on its own wait on a new Memory screen, where you keep or dismiss them.

### Changed

- Mova's and Paseo's own EVA extensions start enabled with every action, so their locked-phone actions need no setup. EVA pins them by production signer; turning one, or one action, off is remembered.
- The Paseo package is installed and enabled by default once Paseo is present, for project, agent, and message lookups.
- EVA lists an app's read permission as a needed device authorization only when that app's provider declares one.

## [0.33.1] - 2026-09-23

### Fixed

- Release builds pass lint again after updating androidx.core to 1.19.1. 0.33.0 was tagged but never published because its release build failed on that check.

## [0.33.0] - 2026-09-23

### Added

- Installed extension providers receive a stable invocation ID derived from EVA's action journal. They can use it to replay a request without repeating it and to answer later status questions. When EVA stops waiting, the unknown result includes the ID so the model can check the provider's own status action.
- The extension protocol documents how installed providers run writes on a locked phone and report receipt states: completed, accepted, uncertain, or needs unlock or setup. Mova 7.2.0 implements it; Paseo implements it on a development branch.

### Changed

- The Mova and Paseo catalog packages point at those apps' background extensions, and keep their links as the foreground fallback. Paseo adds project lookup and allows 20 seconds for message reads from a cold app.

## [0.32.0] - 2026-09-23

### Changed

- A followed extension repository can enable newly added actions on package update without another in-app grant. Previously disabled actions stay disabled, and each extension's auto-enable switch can opt out.

## [0.31.0] - 2026-09-23

### Changed

- Clear, already-granted requests can proceed through message composition, screen taps, and multiple voice tool calls without a separate confirmation turn. EVA still asks when the target or intended result is unclear.
- Mova's package now requests native todo actions without a confirmation sheet on Mova 7.1.1 or later. EVA still reports an Android intent as a handoff, not verified completion.

## [0.30.0] - 2026-09-23

### Added

- EVA can use lookup results and run multiple granted extension actions in one request, up to a bounded limit, while preserving action receipts and stopping further changes after an uncertain result.
- Assistant-launched intent handoffs can start from the background when Android permits, and actions that require an unlocked or foreground screen explain how to finish them.

### Fixed

- Local configuration, extension grants, and installed providers finish loading before a background turn offers actions. A denied foreground-service start reports a recoverable result instead of silently losing the turn.
- Extension guidance no longer tells the model to ask for another turn after a lookup solely because the next action changes something.

## [0.29.0] - 2026-09-22

### Added

- Extensions have an "Enable all actions" control. It enables the extension and grants all actions in its current descriptor in one step; individual action switches remain available.

## [0.28.0] - 2026-09-22

### Added

- Extensions can explain how their tools fit together. A package's optional `guidance` is added to a session's instructions while any of its tools is offered, labeled as coming from the extension, and EVA's own header says that an extension action cannot run after another lookup in the same turn, so the model reports what it found and acts on your reply instead of being refused. Paseo, Mova, and Google Maps publish guidance for finding the agent, todo, or destination first.

### Changed

- What EVA tells the model about its own tools and parameters, and the notes it sends mid-call, come from `eva-wording.yaml` in the instruction repository and are followed with the instructions, so they can be refined without an app update. The wording is unchanged for now.

## [0.27.0] - 2026-09-22

### Changed

- Instructions follow their source. When EVA opens, at most every 15 minutes, it takes new wording from the instruction repository (by default `colonelpanic8/eva-instructions`), so the stock prompt improves without an app update. Instructions you edited or added, ones you deleted, and every on/off choice are kept; updating from the Instructions screen no longer overwrites your edits.
- The quiet-line delay before a one-request call hangs up on its own is `voice.quietHangUpSeconds` in the configuration (default 5; 0 turns it off).

## [0.26.1] - 2026-09-22

### Changed

- A one-request call counts the whole request, including clarifying questions, choices, and confirmations, instead of ending after the first reply that sounds finished. The stock wording is upgraded unless you edited it.
- After a one-request call's phone action is reported, EVA waits for the line to go quiet for five seconds before hanging up on its own, so you can still answer or add to the request. The closing note says when this is why the call ended.

## [0.26.0] - 2026-09-22

### Added

- The shipped Settings extension reaches 48 settings screens instead of 11, covering notifications, the special-access screens (notification access, usage access, battery optimization, overlay and write-settings access), VPN, mobile data, accessibility, language, accounts, and the rest.
- Settings can open one of Android's floating quick panels for internet, wifi, NFC, or volume, where the user changes the setting without leaving what they were doing, and can open one installed app's own settings page or its notification settings by exact package name.
- An existing installation keeps the `open` action it already had and gets the wider screen list with it; the three new actions arrive switched off, to be enabled under Extensions like any other update.
- The note at the end of each call says why it ended: you ended it, EVA hung up with its end-call tool, EVA hung up after finishing the request, or the connection failed.

### Changed

- One setting, "End calls after one request", now decides how every voice call ends. Previously it applied only to assistant and headset launches, and "Start voice" followed the prompt screen instead. An existing choice to keep external launches open carries over.
- In one-request mode EVA hangs up once the request's phone action is done and its result has been spoken, even if the model forgets to.
- Open conversations stay up until you say goodbye or ask EVA to hang up; a finished request or a "thanks" no longer ends the call.
- Typed conversations default to `gpt-6-sol` instead of `gpt-5.6-sol`. GPT-6 Sol and Luna appear in the text model picker whenever the account lists them, and both were verified live on the ChatGPT subscription backend at every text reasoning effort EVA offers. An installation or configuration that already names a text model keeps it; choose the new one under Settings or set `models.text` in the configuration.

### Fixed

- A hang-up proposed together with a lookup or action no longer ends the call before the result is spoken and sends the answer to a background text session.
- Call wording refreshed from the instruction catalog is upgraded like the built-in copy; a trailing newline from the catalog's YAML no longer made it look hand-edited.

## [0.25.0] - 2026-09-17

### Changed

- EVA follows a list of extension repositories instead of one catalog, and each is refreshed on its own. Following a repository is the trust decision: a refresh installs everything it publishes, replaces what changed, and no longer asks for a per-package review. A new extension arrives enabled; an updated one keeps exactly the actions it already had, so approvals survive updates instead of being revoked by them.
- Turning an extension off is remembered across refreshes, and each extension has an "Enable automatically" switch controlling whether a refresh may approve it when it installs it.
- A URL or file import still shows the review it always did, since nothing refreshes it.

### Removed

- The update offers and drawer count added in 0.24.0; a followed repository installs its own updates, so there is nothing to review.

## [0.24.0] - 2026-09-17

### Added

- Extension updates are offered at the top of the Extensions tab, with the installed and available versions, and counted on the drawer's Extensions entry. EVA lists the catalog when the tab opens unless it did so in the last fifteen minutes, so a waiting update is visible without asking for a refresh. Installing one still goes through the same preview, and still requires enabling its actions again.

## [0.23.0] - 2026-09-17

### Changed

- The shipped Clock extension carries its own description and setup step, like every other catalog extension. An installation that already adopted it keeps its copy until it is updated through Browse.

## [0.22.0] - 2026-09-17

### Added

- An extension package can carry its own `description` and `setup` steps, shown above its actions when reviewing an install, so an extension documents itself instead of relying on a separate file. Every catalog extension now carries them; an existing installation keeps the copy it adopted until it is updated through Browse, since a changed contract always needs re-enablement.

### Changed

- Alarms and timers use the Clock catalog extension instead of built-in tools. EVA adopts it once per configuration through the existing shipped-default mechanism; removal and disablement remain portable. Clock actions request the clock UI and report handoff rather than verified creation.

## [0.21.0] - 2026-09-16

### Added

- Tool schemas accept a bounded string map, and an intent binding can spread such an argument into extra query parameters; content projections can declare a `json` column that decodes a provider's embedded document into data. The Mova package uses both so a capture template's own prompts are readable and fillable.

## [0.20.0] - 2026-09-16

### Added

- Web search, opening a web page, email drafts, calendar events, and settings screens are catalog extensions (Web, Email, Calendar, Settings), installed and approved as shipped defaults like Google Maps.
- Declarative intent bindings can choose the action from a closed publisher map, take a whole URI from one argument restricted to declared schemes, and target a fixed `content:` insert.

### Removed

- The built-in web search, open page, email, calendar, and settings tools; the four default extensions replace them with the same behaviour.

## [0.19.0] - 2026-09-16

### Added

- Google Maps is a catalog extension: map search through `geo:` and turn-by-turn navigation through `google.navigation:` with a travel mode (driving, bicycling, walking, two-wheeler). EVA installs and approves it automatically the first time a configuration runs; `packages.appliedDefaults` in `eva.yaml` records that, so removing it stays removed everywhere.
- Declarative intent bindings can place `{name}` placeholders in the URI after its scheme, and enum string slots can map the model's readable values onto the target's codes.

### Changed

- The extension catalog is a Git repository, cloned read-only under app storage and fast-forwarded on refresh; every `packages/*.json` in it is listed. Repository indexes and their digests are gone, and index-era sources are read as their repository.

### Removed

- The built-in map search and driving navigation tools; the Google Maps extension replaces them.

## [0.18.0] - 2026-09-14

### Added

- Device assistant settings can choose whether external assist gestures, headset commands, and voice intents end after one completed request or stay open for follow-up requests. The choice is portable in `eva.yaml`; the in-app **Ask once** action remains one-and-done.

### Changed

- Refreshing the extension catalog is now a single action beside the available extensions. EVA no longer asks for an extension index URL in general settings and continues to use the configured catalog source internally.

## [0.17.1] - 2026-09-14

### Fixed

- Assistant contact lookup, SMS reads/sends, and Shizuku device-setting actions reuse existing permissions without requiring EVA’s main activity. Missing grants still require setup in EVA.
- Android’s lock-screen assistant launch callback now opens EVA’s secure hands-free screen and starts or joins voice with the conversation hidden.

## [0.17.0] - 2026-09-14

### Changed

- Declarative extension packages now come from the configured package catalog instead of being bundled into the app. Portable configuration format 3 removes bundled-package instance identities; older configurations preserve their choices and identify packages that need to be reinstalled from the catalog.

### Fixed

- The installable Mova fixture pins each `mova://` action to its intended exported activity, avoiding Android's same-app activity chooser.
- Voice instructions now require EVA to call `eva.session.end` in the same response as its closing line, because saying goodbye by itself does not close the call. Untouched stock prompt files are upgraded automatically while custom wording is preserved. Connected calls continue to play the falling end-of-call cue exactly once on normal hang-up and connection-failure teardown paths.

## [0.16.0] - 2026-09-14

### Added

- Declarative packages can mix bounded Android content-provider reads with intent handoffs. Content URIs accept typed, encoded query and path slots; reads return whole projected rows as text and structured data with honest truncation and failure outcomes.
- Extension settings expose Mova's Android read-permission request and provider availability. Mova and Paseo content authorities are visible without an AIDL service; portable configuration retains the device authorization requirements for restore.
- JVM fixtures use the installable mixed Mova and Paseo packages: template/todo/agenda reads follow Mova 7.0.1's contract, and Paseo catalog reads retain the host ID for subsequent intent actions.

- Reasoning effort is now chosen separately for the text model and the voice model. The two legs
  accept different levels -- `max` only on text, `minimal` only on voice -- so one shared choice
  could not be right for both, and the speech leg now sends an effort at all instead of silently
  leaving it to the server. Existing configuration files keep working; a file written before this
  change takes the built-in voice default.

- A short rising chime plays when a voice call goes live and a falling one when it ends, so a call
  started by the assistant gesture, or one that hangs up on its own, is obvious without looking at
  the screen. The tones follow the phone's alert volume.

- An Ask once button on the main conversation screen invokes EVA through Android's device-assistant panel, making the one-request assistant flow easy to test without using the system gesture.
- Conversations are threads that outlive a call. Hanging up no longer cancels what EVA was doing: an unfinished request carries on in the background, moving from the voice model to the text model once the call ends, and the answer arrives as a notification. Ask for something and hang up, and EVA still finishes it.
- A conversation list in the drawer. Voice and assist launches start a new conversation, and an earlier one can be reopened and continued by text or voice. A resumed session is given what was already said, including which actions ran and what they reported; a voice session waits for all of it to be acknowledged before the microphone comes back.
- A Stop control for a request in progress, which is now a different thing from hanging up.
- A request may make several read-only lookups, such as searching contacts for a misheard name, while still performing at most one action that changes something.
- A Screen control switch removes screen observation, tapping, and text replacement from newly opened provider sessions and rejects calls from stale sessions after it is switched off. It defaults to on so existing installations keep their current behavior.
- The system prompt is now a file you own. `eva-prompt.yaml` lists the components EVA's instructions are built from, each with its text, whether it applies to voice, text, or both, and an on/off switch; a component can also reword or withhold tools. EVA writes its stock prompt there on first run, reads the file at the start of every session, and reports a parse problem with its line instead of quietly using something else. Pick any file with the system picker to keep the prompt in a synced folder or a git checkout; EVA's own copy stays the fallback, reachable with `adb`.
- An Instructions screen in the drawer that switches components on and off, edits their text and scope, adds and removes them, chooses or creates the file, and resets to the stock prompt.
- Two ways a call can end, shipped as alternatives in the stock prompt. "One request" is how a phone assistant behaves: EVA answers what you asked, says a short closing line, and hangs up without asking whether there is anything else. "Open conversation" keeps the call going until you end it or ask EVA to hang up, which is what EVA did before. New installs start on "One request".
- Queueing a song so it plays after the current track. Spotify works through its Web API after connecting a user-supplied Client ID, and EVA also discovers installed players such as Jellyfin that expose searchable, editable queues through Media3. An app with no provider is answered by naming the apps that do rather than by a bare refusal.
- A separately switchable voice instruction keeps simple phone actions to a brief confirmation unless more detail is requested.
- The Instructions screen can update its catalog from the default `eva-instructions` GitHub repository or any raw HTTPS YAML source. Updates replace repository-owned text and order while preserving on/off choices for matching instruction ids; the baked-in catalog remains the offline fallback.
- Extensions can return machine-readable results. Installed-app services reply with MCP-style `content` text blocks plus `structuredContent`, and can declare an `outputSchema` that EVA enforces; declarative HTTP item projections, pointer results, and content-provider rows attach the same items as structured data beside their text. The data is journaled with the receipt, replayed into resumed conversations, and delivered to the model as quoted external data.
- Capabilities in both extension formats share one MCP tool object (`tool.name`, `title`, `description`, `inputSchema`, optional `outputSchema` and `annotations`), the same `effects` vocabulary including `external_handoff`, and the same `execution` block with `maxWaitMillis`. Tool inputs may include arrays of scalars; a declarative request body can carry one as a JSON array.
- JSON Schemas for packages, repository indexes, the shared tool object, and the installed-app describe and execute replies live under `docs/schemas/`, with decodable fixtures under `docs/examples/`.
- Installed-app `describe` now receives a request stating which protocol versions EVA accepts, and descriptors, capabilities, tools, and replies may carry a `_meta` object that EVA digests but does not interpret, so providers have a forward-compatible place for their own data.

### Changed

- Both extension formats changed shape without a compatibility path. Capabilities nest their MCP tool under `tool`, the action title lives in `tool.title`, the `cancellation`/`idempotency`/`reconciliation` fields are gone, and installed-app descriptors use `maxWaitMillis`, drop `schemaVersion` and `result.mediaType`, and reply with `content` instead of `message`. The bundled Caffeine and Messages packages were rewritten to the new shape, so their grants need renewing.
- The conversation reads as grouped turns. Each session opens with a divider naming its mode and model ("Text session · gpt-5.6-sol") and closes with "Session ended"; within a turn, the actions the model ran hang off a branch under the request, ahead of the answer, instead of appearing as unrelated cards.
- When EVA ends a voice conversation itself, the assistant panel closes with it, so a request that opened an app leaves you in that app instead of behind EVA's panel. Stopping the conversation yourself leaves the panel up, and EVA's own screen is never closed by a hang-up.

### Fixed

- Hanging up no longer kills the app. A turn that finished within milliseconds of the call ending stopped the background work service before Android had delivered its first `onStartCommand`, so `startForeground` never ran and the system killed the process with `ForegroundServiceDidNotStartInTimeException`. A stop that arrives before the latest service start is foreground is now held and applied by the service itself, including when a new background turn begins while the previous service instance is still tearing down. The voice session service shared the same shape and got the same guard.
- Voice starts again on a conversation that already has history. EVA labelled each replayed history item with a 41-character id, past the Realtime API's 32-character cap, so resuming an existing conversation by voice failed with "Invalid 'item.id': string too long." A new conversation was unaffected, because it has no history to replay.
- A request carried on after a hang-up no longer dies at the handover. EVA's own replies were resent to the text model as `input_text`, a content type the Responses API only accepts on an incoming turn, so the first request to move from voice to text came back as "OpenAI rejected the request (400): Invalid value: 'input_text'." An assistant turn is now sent as `output_text`.
- Tool results reach the model whole. Every action result was silently cut to 2,000 characters on its way to the model, so a long agenda lost most of its items and the "[Truncated]" note that would have said so. The budget now matches the 16 KiB extension result limit, and a result EVA does have to cut ends with an explicit truncation note.
- EVA starts again. The pattern matching `{{variable}}` references in the prompt file was rejected by Android's regex engine, so building the prompt aborted the app on launch. Only a device run catches this: the desktop JVM accepts the same pattern, which is why the unit tests passed.
- The model pickers list the account's models again. The field opens holding the current model, and that text was being used as a filter, so the menu showed only the model already chosen.
- "Play X on Spotify" now plays instead of stopping at Spotify's search screen. Spotify turns EVA away as a media browser client, and answers the standard play-by-name intent with a results page rather than playback. EVA now asks the app's own media session to play the words first when it has one, which needs no screen, and after falling back to the intent it asks the session the intent brought up to play them. Confirmation waits for the track to change rather than reporting whatever was already playing.

## [0.15.0] - 2026-09-14

### Added

- Experimental screen control through Shizuku on Android 11 and later. After granting Shizuku access, EVA can read a bounded accessibility hierarchy, replace an observed text field, and tap an observed element through its ordinary capability dispatcher. Screen mutations use short-lived, single-use observation references and revalidate the target before input.
- Music and podcast control that is not tied to any particular app. Pause, resume, skip, stop, and "what's playing" go through Android's media session, the same one the lock screen and headset buttons use, so Spotify, YouTube Music, a podcast player, and a browser tab all work without EVA supporting any of them individually.
- "Play Black Hole Sun on Spotify" starts the app if it is not already running, through the same interface Android Auto uses to play things in arbitrary media apps, and tells you what actually started rather than only that it asked. The app decides what the words match, and an app that turns EVA away falls back to the standard play-by-name intent.
- Media volume as a spoken control, separate from the ringer, alarms, and EVA's own voice.
- A media controls setting. Turning on notification access lets EVA read what is playing, pick between apps when two are playing at once, and confirm that a pause actually took effect instead of only reporting that a button was sent. Android offers nothing narrower for this, so the setting says plainly that notifications also reach EVA, which ignores them. Without the grant EVA still sends the play, pause, and skip buttons, and says it cannot see what received them.

## [0.14.1] - 2026-09-14

### Fixed

- Contact lookup tolerates misheard spellings such as “Alex Mallison” for “Alex Malison”, searches nicknames, and distinguishes partial matches from clear choices.
- Recent direct conversations break contact-name ties and prioritize voice transcription hints. EVA remembers numbers used for texts and calls and offers the last-used number first unless another is requested.
- Different people with identical names remain separate candidates.

## [0.14.0] - 2026-09-14

### Added

- EVA can end a voice conversation itself. When you say goodbye, say that is all, or ask it to hang up, it says a brief goodbye and ends the session once that goodbye has finished playing. Typed sessions are unchanged.

## [0.13.0] - 2026-09-14

### Added

- EVA can be selected as Android's device assistant. The assistant gesture opens a Compose panel over the current app, joins or starts a voice session, keeps conversation text hidden on the lockscreen, and does not consume screen context or screenshots.
- The settings screen reports whether EVA is the active device assistant and links to Android's assistant selection screen.

### Fixed

- EVA's required system speech recognizer delegates to on-device recognition or another installed recognizer without recursing between debug and release installs, and cleans up delegates after recognition ends.
- Assistant app launches are offered only while the panel is shown, matching Android's rejection of launches from hidden sessions.

## [0.12.0] - 2026-09-14

### Added

- Direct realtime voice now works with a signed-in ChatGPT subscription on the phone, without a broker or API key. Voice actions use the same capability dispatcher and can hand off to Android apps such as Clock.

### Fixed

- Removed an invalid local rejection of subscription voice and corrected the transcription session options that could make realtime negotiation time out.

## [0.11.0] - 2026-09-13

### Changed

- EVA asks for everything it needs the moment you open it: microphone, contacts, reading and sending texts, and notifications. A voice session that keeps running while the phone is locked or another app is in front cannot put a permission dialog on screen, so anything asked for later arrived too late to help.
- Voice keeps the microphone while EVA is in the background. The ongoing notification now covers both listening and speaking, so a session survives another app taking over the screen.

### Removed

- The listen-only option, where EVA spoke but never heard you. Voice needs the microphone; when it is declined, EVA offers to ask again or open system settings instead of connecting a half-working session.

## [0.10.0] - 2026-09-13

### Added

- Headset voice buttons start a voice session. A long-press or Bluetooth voice-recognition request opens EVA straight into voice instead of parking on the connect screen, and a locked phone shows transport controls over the keyguard.
- Voice sessions stay on the headset that started them. Requests made through headphones now answer and listen on the headphones instead of forcing the phone's speaker and microphone.

### Changed

- Typed conversations default to `gpt-5.6-sol`, verified live against the account's own model list, instead of a model name the account does not carry.
- The reasoning effort choices match what the account's models actually accept (`low` through `ultra`), and the model picker lists the account's real text and voice models again instead of coming back empty.

### Fixed

- The subscription model list request now clears the backend's client-version floor, so connect-time validation checks the chosen model against what the account can actually use.

## [0.9.0] - 2026-09-13

### Added

- The conversations already on your phone are now targets. EVA can list them, say who is in each one, and read a thread's recent messages back to you, so "what did the group say?" and "reply to that thread" both work.
- Group texts. Sending to several people at once, or to a group conversation, goes out as one MMS so everyone stays in a single thread instead of receiving separate one-to-one texts. When a carrier has group messaging switched off, EVA says so and offers a draft rather than quietly texting people one by one. Group messages EVA sends itself travel as MMS, because Android gives no third-party app a way to send RCS; opening a draft instead hands the group to your messaging app, which may send it over RCS.
- Reading conversations asks for the text-message permission the first time; declining leaves texting by name and number exactly as it was.
- Chats that have moved to RCS are only partly visible: EVA can read their older text-message history but not anything sent over RCS, and it says so when reading a conversation instead of presenting a stale thread as the whole story.
- A reasoning effort setting for typed conversations, next to the model picker.

### Changed

- Typed conversations default to `gpt-5.6`.

## [0.8.0] - 2026-09-13

### Added

- EVA can send a text message itself, so a spoken request finishes without opening a messaging app. Drafting is still available when you want to read the text first.

### Changed

- Contact lookups return one ranked best match, merge the same person duplicated across accounts, and ask you to choose only when two contacts fit equally well. EVA can also search first or last names specifically when a full name is stored differently than it was spoken.

## [0.7.0] - 2026-09-13

### Changed

- Spoken captions are noticeably more accurate. Voice sessions now transcribe with `gpt-transcribe`, tell it what it is listening to, pin the language, and trade caption latency for word accuracy. The speech model always heard the audio itself, so this changes what you read, not what EVA understands. The new model also costs less per minute than the one it replaces.
- Contact names you have already granted EVA access to are sent as transcription keywords, so spoken names are captioned with the spelling your phone knows. Names are read only when contacts access was already granted, never for typed sessions, and are limited to the 200 most-contacted.

## [0.6.0] - 2026-09-13

### Added

- Voice contact lookups assess transcription ambiguity, try ranked spelling and name-part variants, and expose a configurable retry budget.

## [0.5.1] - 2026-09-13

### Added

- A Copy code button on the ChatGPT sign-in screen, for approving the code in a browser on this phone.

## [0.5.0] - 2026-09-13

### Added

- Voice runs on your ChatGPT subscription. A signed-in account opens the realtime call itself, so speaking to EVA no longer needs an API key or a paired workstation.

## [0.4.0] - 2026-09-13

### Added

- Sign in with your ChatGPT account instead of an API key. EVA shows a one-time code, you approve it in a browser on any device, and typed conversation is then covered by your subscription rather than billed per token. The tokens are encrypted with the Android Keystore, refreshed as they expire, and excluded from backups.

### Changed

- A ChatGPT sign-in is used first when both it and an API key are present, and the key now sits behind "Use an API key instead".
- Voice still needs an API key or a paired host. A subscription covers typed conversation only. (Superseded in 0.5.0.)

## [0.3.2] - 2026-09-13

### Fixed

- A bad key or an unusable text model is now reported when you connect, instead of appearing to connect and failing on the first message.

## [0.3.1] - 2026-09-13

### Added

- The text and voice models are selectable. The picker lists the models your own account can use and also accepts a typed name, so a new model works without an app update.

### Fixed

- A rejected OpenAI request shows the provider's own message instead of the raw response body.

## [0.3.0] - 2026-09-13

### Added

- EVA runs without a workstation. Save an OpenAI API key on the phone and voice opens its own Realtime session, with the speech model calling phone actions directly; typed turns use the Responses API. The key is encrypted with the Android Keystore and excluded from backups.

### Changed

- The paired host link is now optional and only needed for subscription-backed access through a host.

## [0.2.4] - 2026-09-12

### Added

- Voice sessions perform phone actions. A spoken request is delegated to a tool call, executed through the same dispatcher and journal as typed mode, and confirmed aloud.
- A foreground service keeps the voice session alive when an action opens another app, so the confirmation plays and the conversation can continue.

## [0.2.3] - 2026-09-12

### Fixed

- Voice works in published builds. Minification left every WebRTC class present and correctly named, yet still aborted the process inside the library's native load, so release builds are no longer minified.

## [0.2.2] - 2026-09-12

### Fixed

- Voice no longer crashes the release build. Minification stripped the WebRTC classes its native library resolves by name through JNI, which aborted the process as soon as a call started.

## [0.2.1] - 2026-09-12

### Added

- The connection status line names the model in use, so it is visible whether a session runs on the text model or the realtime speech model.

## [0.2.0] - 2026-09-12

### Added

- Model-backed conversation: EVA sends its capability catalog to a provider, which chooses structured tool calls that EVA validates and executes.
- Twelve native capabilities: map search, driving navigation, text drafts, alarms, timers, dialing, web search, opening a URL, email drafts, calendar events, launching an app, and settings screens.
- Native realtime WebRTC voice conversation with microphone permission handling and a listen-only mode.
- Selectable as the system digital assistant through the assist gesture.
- A durable action journal that replays receipts for repeated calls and reports uncertain outcomes after an interruption.

## [0.1.0] - Unreleased

### Added

- Initial native Kotlin and Jetpack Compose application shell.
- Reproducible Android development environment, validation, release, and self-hosted F-Droid workflows.
