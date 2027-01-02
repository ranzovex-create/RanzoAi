# v35-live — ethical hacking (own network only), friendlier talk (logic tests and compile check pass; APK NOT built, NOT run on a phone)
- New security/ package: NetScan (ARP/nmap parsing), WebRecon (header/path/certificate checks), SecurityTools (runs the real checks), NmapBinary (installs the real, precompiled arm64 nmap from the kost/nmap-android project used by F-Droid's NetworkMapper).
- Tools: net_devices (who is on the current Wi-Fi, vendor from MAC), net_wifi_nearby, net_ports (real nmap if installed, else a direct common-port check), net_install_nmap, web_check (headers, certificate, a few common exposed paths).
- A new Wi-Fi network is confirmed once ("is this your own network?"), then never asked again; no question at all for the network already in use. Known networks are remembered.
- Deliberately not built: password/hash cracking, handshake capture or cracking, deauth/jamming, exploitation frameworks. These stay out regardless of how they are asked for.
- Prompt: react like a real friend, vary wording, offer ideas while planning, never chase a greeting with "how can I help".
- Found and fixed while re-checking: NmapBinary.kt was missing its closing brace (would not have compiled); a coroutine scope had the wrong import.
- nmap's checksum is a placeholder until the first real download is verified: net_install_nmap will refuse to run an unverified file once a checksum is pinned, but for now only the download and extraction are checked, not a hash match.

# v34-live — recheck, one continuing conversation, opening animation (logic tests and page preview pass; APK NOT built, NOT run on a phone)
- Fixed (v33 voice lock): with the lock on, the mic loop skipped idle close and the no-answer retry; Jarvis's own speech could enter the voiceprint during enrolment.
- Fixed: a very quick tool could stay listed as running; a queued tool's wait counted against its time limit; tapping repeated labels took the first one.
- New: screen_move enter (search / submit).
- Conversation: a greeting is not a new start; the last talk (up to 12 hours) and how long ago is given to a new connection.
- HUD opens with an animation; state is re-sent if the page loaded late.

# v33-live — voice lock (logic tests and library type-check pass; APK NOT built, NOT run on a phone)
- Speaker check on the phone with sherpa-onnx 1.13.8 (app/libs jar + two arm64 libraries in jniLibs) and the 3D-Speaker CAM++ model, downloaded once (28 MB, SHA-256 checked).
- voice_lock tool: learn (about 40 s of speech), on, off, strict, normal, loose, delete, status.
- Only recognised speech is sent to Gemini; long sentences are re-checked every 2 s. Holding the mic button always works.
- If the check cannot load, Jarvis hears everybody and logs it.
- Measured on 3 labelled speakers (Chinese/English, not Hindi): at 0.42-0.50 no owner misses for pieces of 1.5 s and longer; very short pieces are weaker.

# v32-live — live coding terminal (logic tests and page preview pass; APK NOT built, NOT run on a phone)
- Code is shown while Gemini writes it (streaming). The terminal keeps a short log: model used, saved files, limit and script errors in red.

# v31-live — notifications, language, coding model (logic tests pass; APK NOT built, NOT run on a phone)
- A granted but unconnected notification listener is now reconnected (rebind, then re-grant; MIUI autostart switch tried). "Permission is there" is no longer treated as "working".
- access_status reports what is really granted and connected; setup_access(what) grants what Gemini chooses.
- Speech language is a saved setting (default Hindi), changed only through set_language, so it no longer drifts to Maithili.
- Coding tries gemini-4-hydrogen first, then 3.8-flash, the selected model, flash-lite. Script errors after opening are repaired once automatically.

# v30-live — hologram screen and coding (logic tests and page preview pass; APK NOT built, NOT run on a phone)
- New screen: assets/hud (the boss's picture with live layers) in a WebView. Old Compose HUD (JarvisHud.kt, HudMath.kt) removed.
  Brain: tap start/stop, hold for console. Microphone: hold to talk, tap to stop. Terminal: empty until coding, tap to read the code.
- Coding: code_build / code_open / code_list / code_undo. Web projects only (HTML, CSS, JS). Served on 127.0.0.1, opened in Chrome, copied to Documents/Jarvis/projects.
  Script errors reported by the page are fed into the next change. Model: gemini-3.8-flash, then the selected model, then flash-lite.

# v29-live — permissions, YouTube, self-learning (logic tests pass; APK NOT built, NOT run on a phone)
- setup_access asked for permissions Android 11 does not have (POST_NOTIFICATIONS, exact alarms), reported them as missing and asked again. It now asks only for what this phone has, only when something is missing, and remembers the yes. MIUI background-start switch is tried too.
- YouTube: a second search with mostly the same words is refused; old playback is paused before searching; after a tap Jarvis waits for the video; player state comes from dumpsys media_session, and "cannot tell" is no longer reported as "not playing".
- Automatic lessons: when a step failed and the job then succeeded, the working steps are saved for that app (typed text is never stored).

# v28-live — fast screen reading, look-act-verify (APK NOT built, NOT run on a phone)
- Cause of the slow reading: an empty tree for a moment sent Jarvis to `uiautomator dump`, which takes seconds and suppresses accessibility services while it runs.
- Screen reading rewritten: all visible windows, retries for about a second, switches shown [ON]/[OFF]; root dump only when the service cannot start. Same rule in the older RootUi.dump.
- After each step Jarvis waits until the screen stops changing, then reads it.
- YouTube: media_youtube opens search results; Gemini picks the video and confirms with the media player's own state. LiveRecover (fixed tap rules) is deleted.
- message_send also returns the screen so the result is checked.

# v27-live — learning and judgement (logic tests pass; APK NOT built, NOT run on a phone)
- lesson_save: how a job finally worked in an app is kept on the phone (max 30) and shown only when that app is opened.
- Prompt: infer intent, ask one short question only when readings differ, verify the result, try another way after a failure.
- Fixed: an identical name word ("Rahul" / "Rahul Kumar") now counts as a certain match (existing NameMatch test failed).
- A history database error at start no longer prevents the connection.
- Existing phone-free tests run here: Guardrail, NameMatch, ShellQuote, UiDump, VoiceConsent, Addressing, SmartEntityExtractor pass. The others need Android or missing libraries.

# v26-live — two bugs from v24/v25 (APK NOT built, NOT run on a phone)
- The microphone heard the phone's own announcements (isSpeaking is never set for them) and could send them to Gemini as the boss's words. It now waits while they play.
- After v25 every app and social notification was read aloud, because the phone-side check says "speak" by default. Only chat messages, calls and high-priority items are spoken; the rest stay in the history.

# v25-live — fewer API calls on the free tier (logic tests pass; APK NOT built, NOT run on a phone)
- Notifications are classified on the phone; Gemini is asked only for chat messages that can be replied to.
- RateGuard: at most 10 text calls per minute per model; after a 429 the model rests and gemini-3.1-flash-lite is used.
- Fixed: announcements meant for the phone voice were still sent to Gemini Live (including in v24). Text stays on the phone now.
- Gemini TTS: no pre-made lines, natural voice off by default (a saved setting is kept).

# v24-live — Google quota and token use (logic tests pass; APK NOT built, NOT run on a phone)
- A quota error is no longer treated as a bad setup: no retry loop, no resend; the session is dropped, a wait of 1 to 5 minutes, one spoken notice.
- History compression (14k -> 7k) is always sent, also in the reduced setup.
- A session ends after 5 quiet minutes; the next one starts fresh with the last few lines only.
- history_recall reads older talk from the phone on demand (minutes back, today, yesterday).
- Smaller screen lists, screenshots (long side 1280) and slower, shorter screen watch.
- Chat announcements use the phone voice again (no model turn per message).
- The log shows the tokens of each turn.

# v23-live — fixes from the first run on the phone (APK of this version NOT built or run yet)
- Fixed: the phone switched its screen off 25 s after Jarvis had woken or unlocked it. That timer is removed; Android's own screen timeout applies.
- Fixed: "back"/recents did nothing when accessibility was not connected (root key is now the fallback).
- Fixed: "बंद करो" was treated as "stop the task"; app_close can now close the app in front.
- After each screen step the new screen is returned to the model. New: screen_point (tap, long press, double tap anywhere), screen_find (scroll until found).

# v22-live — Gemini decides, any language (APK NOT built, NOT run on a phone)
- Yes/no answers are read by Gemini (classifyAnswer); word lists only when Gemini cannot be reached.
- A message or location goes at once to a single matching contact; after screen/message text was read, Gemini checks that the boss asked.
- Read-only shell diagnostics and screen recording run without a question (not after reading other people's text).
- While a task runs, Gemini judges whether a sentence is a stop order (the on-phone word check stays as instant backup).
- Prompt: answer in the language just spoken; no "shall I" for normal work.
- Still fixed code on purpose: root block list, Guardrail, delete/payment button words, stop words.

# v21-live — instant stop, one-time access, clearer progress (logic tests pass; APK NOT built, NOT run on a phone)
- Stop words ("रुको", "रुक जाओ", "stop", "बंद करो") are detected on the phone and cancel running tasks, voice, screen watching and a waiting question. A quick tap on the mic does the same.
- After a stop, further tool calls are refused for 3 s; the message Send button is not pressed for a cancelled task.
- setup_access: one spoken yes, then root grants all needed permissions, notification access and accessibility (other accessibility services stay on).
- Standing yes (only airplane mode, power key, notification access, screen recording); trust_reset forgets it. Delete, uninstall, payment and shell still ask every time.
- Prompt: short acknowledgment before a task, result after it.
- Fixed: an empty accessibility tree now falls back to the root screen dump.

# v20-live — clean HUD (APK NOT built, NOT run on a phone)
- HUD: the three switches beside the microphone are removed; the microphone is alone in the middle.
- Their jobs: location permission and location are switched on by root when the position is asked; phone_control has location, notification_access (asks once) and accessibility.
- Friendlier prompt; general questions are answered like a chat assistant, with Google Search for recent facts.
- .gitignore now covers .env and signing keys.

# v19-live — notifications in live mode (APK NOT built, NOT run on a phone)
- Chat announcements are spoken by the live voice when the line is open, so follow-ups are understood. Codes, bank/private text and calls stay on the phone voice.
- Fixed: auto reply could be sent although the boss had answered live Jarvis (for example "mat bhejo"). The deaf old reply window is no longer opened in live mode.
- New tool auto_reply (on asks once, off, status).
- Check: whole-source compile against android.jar without the external libraries shows no new error messages compared with v16. This is not a full build.

# v18-live — autonomy (pure logic compiled and tested; APK NOT built, NOT run on a phone)
- Spoken (non-silent) automations now run through the live session, so their yes/no questions can be answered. The old path is only the fallback.
- Open goals (goal_add / goal_update / goal_done / goal_list): at most 10, kept across restarts and shown to the model. Secrets are refused.
- The microphone ignores the phone's own TTS voice (alarms, announcements); hold-to-talk still works.
- location_share and message_send get 60 s instead of 30 s.

# v17-live — async tool fixes and location sharing (protocol and consent logic compiled and tested; APK NOT built, NOT run on a phone)
- A sentence that already started a task is no longer re-sent after 10 s (could repeat a song, message or call).
- Tools now declare BLOCKING / NON_BLOCKING. Only media_youtube, app_install, think_hard, self_diagnose run in the background, so yes/no confirmations see the right turn.
- Background results carry scheduling (WHEN_IDLE, or INTERRUPT on failure).
- think_hard, time_now, location_now no longer wait behind phone actions.
- proactivity is only sent to 2.5 models; the reduced-setup fallback is now logged.
- Send queue raised from 100 to 200 frames.
- New tool location_share (one contact; asks unless the boss clearly said to share and named the person).

# v23 — safer autonomous agent, 43 tools, permission minimisation

- Raw `shell.run` diagnostics require exact-action confirmation; multi-line input, shell chaining, pipes, redirection, command substitution and common destructive/system-mutating commands are denied at the agent and legacy direct-intent boundaries.
- Every `message.send`, `message.delete`, `screen.do`, `screen task`, `app.install`, and `app.uninstall` requires explicit confirmation. Confirmation prompts are generated from the actual tool arguments rather than trusting model-authored wording.
- Guardrails are rechecked immediately before execution, including when a pending task resumes after a service restart. Clarification answers never authorize later actions.
- Agent budget raised to 24 tool steps with an eight-minute run deadline; deadline metadata survives a pending confirmation.
- Added agent wrappers for volume, brightness, flashlight, Wi-Fi, Bluetooth, battery saver, screenshot, bounded screen recording, hotspot, auto-rotation, call answer/reject, app close, alarm, timer, network status and nearby Wi-Fi scan.
- Microphone permission is requested only after the user taps Start; contacts/SMS/call/location permissions are not requested as a first-launch bundle. Root setup no longer silently grants runtime permissions, notification access, microphone app-ops, or Accessibility. Accessibility recovery only rebinds a service already enabled by the user; always-on microphone defaults OFF. The boot script checks the explicit Stop marker before starting the service, and the phone-state receiver is no longer exported.
- Automatic notification replies now default to OFF because they send external messages without a fresh confirmation.
- Legacy direct-intent message, call, file, UI-click, and root-command routes now use a shared exact-action consent preview; local message fast paths route through AgentLoop.
- Screen tasks, app install/uninstall, and one-message deletion are routed through the guarded agent or a matching confirmed ScreenAgent callback.
- Device lock PIN storage/typing and automatic keyguard dismissal are disabled; older saved PIN data is cleared when the voice service starts. The user must unlock the phone manually.
- Added `JARVIS_V23_AUDIT_REPORT.md` and `JARVIS_AUTONOMY_BLUEPRINT.md`; refreshed README.
- Gradle tests could not run in this environment because Gradle 9.3.1 could not be downloaded (`UnknownHostException: services.gradle.org`). Compilation and rooted-device behavior remain unverified.

# v22 — songs really play, one confirmation, gallery delete, story posting

- **YouTube:** song requests always go through Gemini (the local shortcut that typed the whole sentence into the search box is off). If no action actually ran, the result is "nothing was done" instead of Gemini's optimistic "played it".
- **One confirmation:** the model no longer asks permission itself before a risky step; the safety system asks once, and the user's answer is read by Gemini in any language (`classifyAnswer`). An approved step is not asked again (`preApproved`).
- **Gallery:** new `gallery.list` (first / last / middle N photos or videos) and `files.delete_many` (one confirmation, protected paths denied). New `GalleryEngine` with tests.
- **Named file in a folder:** search the folder, delete exactly that file.
- **Story / status posting:** screen agent now has 24 steps; prompts describe open app, then operate the screen with the full goal.

# v21 — every spoken result worded by Gemini, root shell self-heals

- **Remaining fixed spoken sentences removed** (port-scan question, Kali, Wi-Fi scan, IP, country, voice style, ambiguous contact, missing recipient, dialer, failed command): they are now facts. One choke point in `routeAndExecute` words any
  "FACT:" result with Gemini (2.5 s limit) or speaks the plain facts if Gemini is unreachable, so no path can speak a bare marker or a canned line.
- **Root shell:** if the long-lived `su` shell had died (sleep, Magisk restart) and the command had not been sent yet, a new shell is opened and the command is sent again once. A command that was already sent is never repeated.

# v20 — file safety, one agent run at a time, Gradle wrapper, release rules

- **Gradle wrapper restored** (`gradlew`, `gradlew.bat`, `gradle-wrapper.jar`, generated from a real Gradle install; the project's own properties file, Gradle 9.3.1, is unchanged).
- **Files (audit result):** the older intent path called FileSystemEngine with only a weak check (exact storage roots), so deleting or copying inside `/data/data/<app>`, `/data/adb` or `/system` was not stopped there.
  Every operation now goes through the same rule as the agent (`Guardrail.pathVerdict`), checks the source exists, never overwrites an existing target (move, copy, rename, zip, unzip), refuses a folder moved/copied/zipped into itself,
  verifies the result afterwards, and extraction checks every entry first (zip-slip, existing files, 20 000 entries, 4 GB real size) and falls back to `unzip -n` (never overwrite). Results are facts for Gemini to word, not fixed sentences.
- **Agent:** runs and resumes are serialised (a second request waits instead of interleaving), and a new goal drops an older paused question so a late "yes" cannot trigger the old risky call.
- **ProGuard rules** for Moshi, Gemini models, Retrofit, Room and the agent are written; minify is still off (needs a tested release build first).
- Tests: `FileSafetyTest` (refusals and temp-folder cases, no phone needed).

# v19 — music keeps playing while listening, honest YouTube check, names matched by sound

- **Music paused when listening (typing mode):** that mode is the phone's own recogniser, a stop-gap used when the live mic fails or speech-to-text failed 3 times. It switched the phone into call audio mode, which stops music.
  It no longer does that while music plays, and the live mic (no typing, no pause, echo-protected, "Jarvis" name required while music plays) is retried every 25 s until it works.
- **YouTube "played" without playing:** `AudioManager.isMusicActive` is true for any sound (an earlier video, Jarvis's own voice). Success now needs YouTube's own media session to show PLAYING with a new title (or just started);
  without notification access the weaker check cannot count Jarvis's voice and also needs the watch screen open.
- **Contact names by sound:** new `NameMatch` (consonant skeleton, works across Devanagari/Latin and across spellings, no fixed names). Order: phone search, sound match over all contacts, and only if unclear Gemini picks among the closest real contact names.
  The name saved in the phone book is used for the chat search, not the recogniser's spelling.
- Tests: `NameMatchTest`.

# v18 — notifications understood by type, AI-written lines, auto-reply when the user is silent

- **Notification type:** Gemini now also receives what Android itself says (category, inline-reply action, group chat, MessagingStyle, channel). New kinds REMINDER and SYSTEM;
  an unknown notification is APP/SYSTEM/OTHER, never "message" by default (NotificationBrain used to default to MESSAGE).
- **Privacy before the AI:** a code, bank alert or private message is judged on the phone and its text is NOT sent to Gemini (only "content withheld"). A family sender no longer makes a code safe.
- **Auto-reply (on by default, voice switch "auto reply band karo"):** after the announcement the user has the reply window. If they say nothing, Jarvis writes a reply with Gemini and sends it
  through the notification's inline-reply action, then tells the user what it sent. Only ordinary one-to-one personal chats; never codes, bank, private, promo/spam, groups, or messages about money/passwords;
  no invented facts about the user; max 1 per sender per 10 min and 10 per hour; if Gemini cannot write a safe reply nothing is sent (the canned fallback replies were removed).
- **Written to Jarvis by name** (also spelling variants such as जारविस/जारदीश, judged by Gemini): Jarvis answers at once as the assistant and tells the user.
- **No fixed spoken lines:** ReplyManager, NotificationBrain, alarm/timer/mode results now give facts to Gemini. Safety nets that remain: offline call line, the OTP read-out (spoken locally, never sent to Gemini).
- Tests: `AutoReplyPolicyTest`.

# v17 — unified memory, task state, capability detection, honest metrics

- **MemoryStore (new, one place for all memory):** MemoryManager, MemoryBrain and MemoryAIEngine now all write through it. Kinds: short_term (expires in 24 h), long_term,
  preference, conversation, personal, project, task, style, device, automation (kept in the existing `category` column: no database migration). Duplicates are merged,
  a newer fact replaces an older one, a GUESS (`kind:assumed`) never overwrites something the user said and is labelled [GUESS] in the prompt. Memories related to
  the user's sentence are retrieved and added to the prompt before every answer.
- **User control:** agent tools `memory.remember / recall / list / forget`; erasing a whole kind or everything asks for the user's yes (Guardrail).
- **Agent:** a run waiting for the user's yes/answer is saved and survives a service restart (90 s); finished tasks are remembered (last 30) so "continue what I told you"
  has context. New tools `device.capabilities` (measured: root, accessibility, permissions, Play Store, YouTube, WhatsApp, Termux, Kali) and `device.status`.
- **Honest device status:** CPU 15% and 36 degrees were invented when root could not read them; unknown values are now left out of the spoken summary.
- Checked and kept as is: manifest exports (system-protected services only), notification privacy (OTP only read on request, replies need approval), root block list.
- Tests: `MemoryStoreTest`.

# v16 — install / uninstall apps for real, Nepali country code

- **Install:** `app.install` agent tool (`AppManager.install`): Play Store search, ScreenAgent opens the right result and presses Install, then waits until the app
  really appears in the app list. Free apps only; payment/sign-in prompts are handed back to the user. Reports what actually happened.
- **Uninstall / delete app:** `app.find` (fuzzy match by name; asks when several match) then `app.uninstall` (Guardrail: always asks the user, naming the exact app) removes it
  with root (`pm uninstall`) and checks it is gone. User apps only: system apps and the Magisk/Play/Settings components are refused. Jarvis can remove itself (scheduled 12 s
  later so it can say goodbye). Without root only Android's own remove dialog is opened, and Jarvis says it is not removed yet. Gemini is told to send install/uninstall to the agent.
- **Phone country:** the hard-coded India code (91 for every 10-digit number) is gone. `PhoneNumbers` uses the user's country (default Nepal, change by voice "मेरा देश ... है",
  intent SET_COUNTRY) and Android's own number library; numbers that already carry + or 00 are untouched.
- Agent tool time limit raised to 4 min (installs). Tests: `AppManagerTest`.

# v15 — master-prompt audit, first verified repairs

- RootCommandEngine: `executeNonRootFallback` used `timeoutMs` that was not declared there (compile error); it is now a parameter and the real timeout is passed.
- JarvisDatabase: `fallbackToDestructiveMigration()` removed. Only versions 1-2 (never exported, cannot be migrated) may be rebuilt; from 3 on data is kept and each
  new version needs an entry in `JarvisDatabase.MIGRATIONS`.
- PreferencesManager: no more silent plain-text fallback for the API key. A broken keystore file gets one clean retry; if the Keystore is unusable, settings stay
  in memory only, the old plain-text copy (if any) is used for the run and erased, and the user is told (`SECURE_STORAGE_MESSAGE`).

# v14 — works from the background, real screen speed, alarms, honest "playing"

- **Background / home screen / locked phone:** since Android 10 an app that is not on screen cannot open other apps; `startActivity` silently did nothing,
  so YouTube never opened ("result not found") and the clock only "opened". New `ActivityLauncher` starts every app/intent through root (`am start`),
  which is allowed at any time; plain `startActivity` remains the fallback. Used by YouTube, music, open-app, alarm/timer, messaging, call/SMS.
- **Screen reading in seconds, not minutes:** the screen is read from the Accessibility service's live window tree (milliseconds, switches shown as [ON]/[OFF]).
  The root `uiautomator dump` is only a fallback, one try, own shell, 9 s limit (before: 3 tries x 60 s behind a shared lock = 5-6 min). No more screen wake-up
  before every read. ScreenReader and guide work without root when Accessibility is on.
- **Alarm off for real:** "disable the 6:30 alarm" opens the alarm list and ScreenAgent turns its switch OFF, looking at the screen; the answer comes from what it saw.
  The phone is unlocked first for this. The old intent is the fallback without root.
- **"Playing" only when it plays:** YouTube success now needs real audio; a paused player gets a Play key press; otherwise Jarvis says it could not confirm.
- **Own/song voice gate:** the "name required while music plays" gate was dropping to off while a video buffered, an ad loaded or a song changed, so lyrics were
  taken for commands. It now stays up 8 s after the last music sample (sampled every second) and 25 s after Jarvis starts a song.
- Tests: `ActivityLauncherTest`.

# v13 — natural voice, faster start of speech

- **Natural voice (was robotic):** the robotic sound came from the default "Ultron" profile (pitch 0.66, bass boost, loudness boost, equaliser).
  New default is a plain voice: new keys `voice3_*`, no effects. On top of that, answers are spoken with the Gemini speech model
  (`CloudVoice`, voice "Orus", model `gemini-3.1-flash-tts-preview`, both changeable) through `NaturalVoice`: each sentence is sent to the voice model
  the moment Gemini finishes writing it, all in parallel, played in order. If a sentence is late (3.5 s first / 9 s later) or the voice fails, the
  phone voice continues the same answer without a gap. Toggle by voice: "natural आवाज़" / "robot आवाज़"; "voice Puck" changes the voice.
- **Instant thinking sounds:** the lines of the PhraseBank (fillers, acknowledgements, wake and retry lines) are turned into audio once (`prewarmPhrases`,
  slowly, to respect the free quota) and cached; they then play at once in the same voice (`speakQuick`). Not cached yet → phone voice.
- **Speed:** Gemini (thinking), the hearing model and the voice model connections are opened when the mic starts and kept alive every 4 min;
  Gemini is told to start every answer with a short 5-10 word sentence so speech can begin at once; ScreenAgent waits less between steps (0.9 s → 0.5 s).
- **No self-hearing, audited:** natural answers (isSpeaking from first audio to the last sample + tail), cached short lines (SpeechActivity.begin/end around the
  track) and phone-voice lines (SpeechActivity) are all visible to the mic; a thinking sound is cut when the answer starts; stopping cuts the natural track too.
- Tests: `NaturalVoiceStyleTest`.

# Version 12 – autonomous agent (ReAct) + safety guardrail

Checked the user's architecture idea against v11. Already present and kept: Gemini brain (free API), screen agent, multi-step planner, file tools, root denylist, smart contact search, YouTube direct play, memory, interrupt (LiveMic), error recovery. Missing and now added:
- agent/AgentLoop.kt: real ReAct loop (thought -> one tool -> real result -> next thought), up to 12 steps, loop detection (same call 3 times forces an honest final answer), unknown/invalid replies are corrected, every spoken line written by Gemini. Routed by the new module AGENT (intent AGENT_TASK) for jobs whose next step depends on what the last step found; simple single actions keep their fast normal paths.
- agent/AgentTools.kt: 17 tools (files.search/move/copy/rename/delete, shell.run, app.open, media.youtube, contact.find, message.send, message.delete, screen.read/do/guide, memory.remember/recall, wait), each a thin wrapper of an existing engine.
- agent/Guardrail.kt: ONE place that decides ALLOW / CONFIRM / DENY before any tool runs: system and app-private paths and whole storage roots are never written; delete always asks; shell commands that change the phone ask, read-only ones pass, the permanent block list is refused; message.delete always asks; message.send asks when the contact was only guessed. A paused run continues exactly where it stopped after the user's yes, ends after a no, and is dropped if the user says something else (90 s expiry). Verified by running 16 cases.
- Messaging: delete a message in a chat (screen agent, only one message, only after the yes). Smart name search/guess with confirmation when approximate.
- screen.guide: the user does the task, Jarvis looks at the screen and says the next step without touching it.
- Voiceprint tested on synthetic voices (owner accepted, 3 other voices rejected); pitch now counts 3x in the distance.
- Task reply re-wording call (composeReply) timeout cut from 3.5 s to 2.2 s; skipped for agent answers (already worded by Gemini).
Not done: merging "hearing" and "answering" into one Gemini call (the transcript is needed first for the wake/echo/voice checks), and local-model STT/TTS (Whisper/Piper need native libraries the project does not ship; hearing stays on the free Gemini API, speech on Android's built-in voice).
Version 12.0 (code 12).

# Version 11 – no hard-coded lines, no cloud voice, faster start of speech

- Removed the Gemini cloud voice (CloudVoice.kt, its settings and the TTSManager code). It needed a separate TTS call per answer and switched streaming off, which made replies late. Speech now always starts at the first finished sentence (the first piece may end at a comma once it is 22+ characters).
- No fixed spoken lines for conversation: thinking sounds, "go ahead", "say it again", wake-up replies and offline notes are written by Gemini in the user's style (learning/PhraseBank.kt), cached and refreshed every 3 h. Voice-enrolment messages are written by Gemini on the spot. With an empty bank Jarvis stays silent instead of speaking a fixed sentence. Task/tool result messages (for example "chat opened") are still fixed texts.
- Cleanup of duplicate code: one TTS-finished handler (was two copies), one model resolver in GeminiBrain (was two copies), one permission list in MainActivity (was two copies).
- Checked every source file with the Kotlin compiler for syntax errors (none) and every new symbol for existence (none missing). A full build still needs Android Studio.
- Version 11.0 (code 11).

# Version 10 – faster, more human, learns from corrections

Speed (target: answer starts about 0.5-0.8 s sooner):
- Speculative hearing: when you pause for 260 ms the audio so far is already sent to Gemini; if you stay quiet the result is ready when the sentence ends (if you go on, it is thrown away).
- End-of-sentence silence shortened (640/470/380 ms instead of 800/600/500).
- HTTPS connection to Gemini is opened when the mic starts.
- Short chat or command turns use the fast flash-lite model even when a Pro model is selected (Pro is kept for long or reasoning questions).
- Thinking sound starts after 550 ms instead of 800 ms.

Human habits (always on, in every reply): read the mood, live chat rhythm, handle interruptions, take corrections, natural curiosity.
Self-training: spoken corrections ("बहुत लंबा", "धीरे बोलो", "हिंदी में बोलो", "ऐसा मत बोलो ...") become permanent style rules at once.
Version 10.0 (code 10).

# Version 9 – audio pipeline repair

Why Jarvis did not hear the owner:
- Bare sentences (no name) went to the router as "overheard", and it dropped them. Now they count as addressed when the owner's voiceprint matched, when Jarvis just spoke, or when the name was said.
- The echo filter threw away any reply sharing 30% of its words (or any short phonetic substring) with Jarvis's last sentence, and the YouTube filter dropped words from the song title. Replaced by a strict check: only a clip that really repeats Jarvis (>=60% of 3+ words, or an identical 2-word clip) is dropped.
- Mic thresholds were too high (min 420 RMS, 3.2x noise). Now 230 and 2.6x; soft or distant speech is amplified up to 8x before transcription.
Why Jarvis heard itself:
- Recording source is now VOICE_COMMUNICATION (phone echo canceller removes speaker output, Jarvis and the song, without call mode or audio focus), then VOICE_RECOGNITION, then MIC.
- Self-speech tail 380 -> 750 ms (covers gaps between streamed sentences); barge-in needs 320 ms and a higher level over the measured echo.
- Clips that began while Jarvis spoke are checked against his last words even when short.
- Version 9.0 (code 9).

# Version 8 – natural conversation + voiceprint

- Gate changed as asked: quiet phone = normal conversation, no "Jarvis" needed; music/video playing = name required.
- Voiceprint (voice/VoiceProfile.kt): say "Jarvis meri awaaz yaad karo", speak 5 sentences; afterwards other voices, TV, songs and Jarvis's own voice are dropped before any network call. "meri awaaz bhool jao" deletes it. Threshold is calibrated from your own samples; while music plays it is relaxed. It is a convenience filter, not a security lock.
- Without a voiceprint: circuit breaker (8 unnamed sentences per 2 min) and repeated-sentence filter remain.
- Removed the fixed "always 4 to 6 sentences" rule from the prompt: answer length now follows the user's own style.
- Audit: no duplicate functions or repeated lines found; no hard-coded keys.
- Version 8.0 (code 8).

# Version 7 – loop and self-start fixes

- ROOT CAUSE of "Jarvis opens the mic by itself after I switched it off": the app button only stopped the service; the keep-alive alarm (every ~10 min), boot receiver and notification reply-window then started it again. Now the button calls stopByUser(), which also clears always-on and tells the root watchdog. Notification reply windows no longer start a switched-off Jarvis. The button turns it back on (startByUser()).
- Strict wake word: a sentence is acted on only if it contains "Jarvis", or is a short follow-up within 10 s of Jarvis speaking to someone who called him in the last minute (max 3 follow-ups per call). While any music/video is playing, the name is ALWAYS required.
- Loop breakers: at most 4 answers without the name per 2 minutes; the same sentence 3 times in a minute is treated as a looping sound and ignored; clips over 15 s with no name are dropped.
- Jarvis's own voice (answers, notifications, thinking sounds) is registered in SpeechActivity and rejected by the mic.
- Version 7.0 (code 7).

# Version 6 – Jarvis (live conversation)

- Renamed MAX -> Jarvis everywhere (code, classes, prompts, wake words, UI). Stored names (applicationId com.aistudio.maxvoiceassistant, max_* prefs/DB/boot-script names) are kept on purpose so existing data and root boot scripts keep working.
- LiveMic: always-open microphone (AudioRecord, no audio focus, no call mode), so music keeps playing. Gemini hears each sentence and labels it speech / music / assistant_voice / noise; music and Jarvis's own voice are never obeyed.
- Full duplex: talk over Jarvis or say "रुको" and it stops at once and listens for the next task.
- Notification echo fixed: SpeechActivity records everything Jarvis says (including notifications); the mic rejects it.
- Human feel: thinking sounds ("हम्म...") for questions, short acknowledgements, instant dispatch when speech ends.
- Skills: teach Jarvis ("ye skill sikho..."), list and remove; repeated requests suggest a skill.
- Self-training style: Jarvis learns how you talk (language mix, fillers, length) and mirrors it; explicit rules via "aise baat kiya karo".
- YouTube: plays the named song directly (MEDIA_PLAY_FROM_SEARCH, verified), falls back to search + tap.
- WhatsApp: number normalised to country code, wrong send/voice button match removed, send verified.
- Fallback: if Gemini hearing is unavailable (no key/network), the old recogniser is used automatically.

NOT compiled here (no Android SDK). Build once and send me any error text.

# MAX – changes made in review round 1

Safety
- root.shell / termux.command: now HIGH risk, need voice confirmation, blocked while phone is locked.
- kali.tool: now needs confirmation and is blocked while locked.
- RootCommandEngine: hard denylist (rm -rf on system/storage paths, dd to /dev, mkfs, fastboot, curl|sh ...). Also covers Termux/Linux tasks because they go through the same engine.
- TaskPlanner: pending confirmation expires after 20 seconds; confirmation must be an exact word (no more startsWith("yes")); Devanagari words (हाँ, ठीक है, करो) accepted.

Security / privacy
- CallSmsReceiver: requires BROADCAST_SMS (only the system can deliver SMS); call-state moved to PhoneStateReceiver.
- allowBackup = false.
- Gemini API key sent in x-goog-api-key header instead of the URL.
- SMS text, spoken queries and raw Gemini replies are logged only in debug builds.

Build
- Removed dependency on the missing debug.keystore. Debug and release (without env keys) sign with the standard Android debug key, so the APK installs on a phone.

NOT compiled here (no Android SDK in this environment). Please build once in Android Studio and send me any error text.

# Round 2 – smarter, Jarvis-style MAX

Personality (all generated by Gemini, nothing hard-coded)
- System prompt rewritten: calm, witty Iron-Man-Jarvis style, fresh wording every time, reply length follows the moment (greetings/chat 1-3 sentences, finished actions one line). Stock example phrases that the model used to copy were removed.
- Temperature 0.2 -> 0.75 (+ topP 0.95). The old value made Gemini repeat itself.
- The last 6 reply openings are sent to Gemini ("RECENT_REPLY_OPENINGS") so it never starts a reply the same way.
- Contradicting rules in PersonalityEngine / VoicePersonalityManager removed (they said "1-2 sentences", "always sir/boss", and quoted stock phrases).
- Fixed fake-greeting fallbacks: if Gemini's answer cannot be parsed MAX now says it did not catch that, instead of pretending to greet.

Understands who the user is talking to
- New JSON field `addressed_to_max`. With the always-open mic, speech that is a conversation with other people, TV, calls etc. is ignored silently: nothing is spoken, executed, saved to chat history, and the screen does not wake up.
- Wake word, typed text, voice-reply sessions and the first utterance after pressing the mic button are always treated as addressed.
- Local keyword shortcuts (routines, regex message/music/app parsing) now run only when MAX is clearly addressed or in an active conversation (spoke in the last 12 s / mic pressed in the last 8 s). Everything else goes to Gemini first.
- New `lastMaxSpokeEndAt` timer: counts only when MAX itself finished speaking (the old lastTtsEndTime was also reset by overheard speech).

Understands before acting (messaging)
- Prompt rules: extract only the contact name and only the message text; never pass the raw sentence; ask one short question when something is missing.
- `SmartEntityExtractor.looksLikeCommandNoise()` blocks leaked commands from being typed into a chat; `AppAutomationEngine.automateMessaging` now refuses an empty contact and treats leaked commands as "no message".
- WhatsApp capability now looks up the contact in the phone book: if several people match MAX asks which one; if one matches the saved number opens the chat directly (fast and reliable); otherwise the existing "look in chat list, else search" screen automation runs.

NOT compiled here (no Android SDK). Please build once and send me any error text.

# Round 3 – real task fixes

Music / YouTube
- YouTubeAIEngine rewritten: opens search, WAITS for real results (no fixed sleep), picks the first genuine video and never an ad / sponsored card, waits for the watch screen, skips "Skip ads", and reports success only when audio is really playing. The spoken reply now comes from this verified result (it used to be Gemini's pre-written "playing..." line).
- "play X on YouTube" typed by the old regex path used the default music player and failed; AudioPlaybackEngine now routes YouTube to the real engine.
- Sentences like "play X and turn the volume up" go to Gemini (clean song name in `query`, `followup_volume` applied after it really plays).

Volume
- ROOT CAUSE of "volume drops when I talk to MAX": AcousticEchoManager.duckAudio() set the system music volume to 25% whenever the mic opened or MAX spoke, then restored an old saved value, which also cancelled the user's own "volume up". Ducking and audio-focus requests are now disabled (KEEP_MEDIA_VOLUME_UNTOUCHED). MAX's own voice is 80% of full volume.
- "volume up/down" now moves about 20% of the range instead of one tick (and no longer sends a second root step).

Alarm / timer / clock
- ROOT CAUSE of "always 7:00": the Gemini JSON schema never asked for hour/minute, so code fell back to `?: 7` (timer `?: 300`). Schema now requires hour/minute/seconds, a new TimeParser understands "4 बजे", "शाम 5", "साढ़े चार", "9 pm", "रात 10:30" etc. directly from the sentence (AM/PM = next occurrence), and nothing is ever defaulted: if no time is understood MAX asks. The spoken confirmation says the real time.
- "What time is it" used a loose `contains("time")` / `contains("date")` (matched "update", "sometime"). Replaced with precise patterns; alarms/timers are excluded; the answer is spoken from the real clock in natural Hindi.

Messaging (WhatsApp, Messenger, Telegram, Instagram)
- New event-driven chat flow: open app, back out of any old chat, look for the contact in the chat list, if not visible use search with ONLY the name, ask when several people match, open the chat, type, send, verify the box cleared, then say "<name> को मैसेज भेज दिया है, कि <message>".
- Facebook chats go to Messenger.

Control any screen
- New module UI_CONTROL (capability ui.control): scroll_down / scroll_up / swipe_left / swipe_right / tap_nth ("first video") / tap_text / back / home / recents / notifications. tap_nth skips ads.

Security
- RootShellExecutor (used for Gemini's shell_commands) had NO denylist; it now uses RootCommandEngine.isBlockedCommand. Contact names / phone numbers are sanitised before being placed into shell commands.
- The router sent every intent containing "APP" (e.g. WHATSAPP_MESSAGE) to the device module; fixed.

# Round 4 – long, human replies and a human voice

Replies
- Conversation (greetings, chat, opinions, advice): 5 to 7 flowing sentences with humour, attitude, maturity and a natural counter-question or suggestion. Task acknowledgements stay one or two confident lines. A bare "hello, what do you need" is explicitly forbidden in the prompt.

Voice
- New natural voice: tts/CloudVoice.kt uses the Gemini text-to-speech model (default gemini-3.1-flash-tts-preview, voice "Charon", 24 kHz) and plays it through an AudioTrack. A reply is split into two parts so the first sentence starts quickly.
- The phone's own voice is the automatic backup: no internet, quota (429), wrong model name or any error switches to it, and the natural voice pauses itself for a while after a failure so MAX never waits twice.
- Model name, voice name and on/off are stored in PreferencesManager (cloud_voice_enabled / cloud_voice_name / cloud_voice_model). Voices to try: Charon, Orus, Fenrir, Algenib, Gacrux, Puck.
- The backup phone voice is slightly slower (0.94) for a calmer rhythm.

NOT compiled here (no Android SDK).


# v5 – built on fixed v4 after the builder's version undid many fixes

Why v5: the source returned by the builder had reverted the v4 fixes (alarm always 7:00, wrong time,
YouTube blind tap and false "playing", music volume dropping when the mic opens, old WhatsApp flow,
scroll/tap commands gone, short replies, weaker root safety). v5 starts again from v4 and keeps only the
builder's valid build change (firebase BoM 34.17.0).

One pipeline instead of copies
- New engine/CoreActions.kt: the only implementation of alarm, timer and "what time / date is it".
  VoiceIntentRouter and CapabilityRegistry both call it. Alarm and timer ask for the time when it was not
  understood (never default to 7:00 / 5 minutes); success is reported only when the system accepted it.
- Alarm / timer messages are cleaned before they can reach a root shell command.
- Removed brain/ExecutionEngine.kt: nothing called it (dead duplicate of IntentExecutionLayer).
- CapabilityRegistry is now marked as test-only matching; the live path is VoiceIntentRouter -> IntentExecutionLayer.

Replies and conversation
- Prompt rewritten for FULL answers: conversation 6-9 sentences, explanations 8-12, greeting 6-8, tasks 2-3.
  Removed the leftover "1-2 sentences" / "concise" rules in GeminiBrain, PersonalityEngine, VoicePersonalityManager.
- New "CHAT OR TASK?" rule: plain talk stays plain talk (no pushing tasks), commands are acted on.
- Hardcoded greeting lists ("हाँ जी सर, क्या हुक्म है" ...) removed from VoiceIntentRouter and MaxVoiceService;
  one shared offline line (GeminiBrain.offlineWakeLine) is used only when there is no key / no internet.
- Mood detection used loose substring matches ("short", "port", "fast", "fail" fired on normal words and forced
  one-line replies). Now whole-word matches, and "short" is no longer a hurry word.
- English-only routine/failure sentences in PersonalityEngine and the Gemini no-response fallback are now Hindi.

NOT compiled here (no Android SDK). Please build once in Android Studio and send me any error text.

## v5 – second check (voice command errors)
- VoicePromptNormalizer: one keyword inside a longer sentence used to hijack it. "Rahul ko bolo ki wifi band kar diya"
  switched WiFi off, "thanks ... gaana play karo" answered only "welcome", and "Rahul ko bolo kitne baje aana hai"
  answered the clock. Local shortcuts now run only for short, single-purpose sentences (chat <= 8 words, device <= 10,
  and never when the sentence has message / media words). Everything else goes to Gemini, which reads the whole sentence.
- Device words are matched as whole words (Latin and Devanagari, nukta-insensitive): "on" no longer fires inside
  "phone", "up" inside "update", "max" inside the wake word, "kam" inside other words.
- Date questions such as "आज कौन सी तारीख है" / "aaj konsi tarikh hai" were not recognised at all; fixed.
- New unit tests for these cases in VoicePromptNormalizerTest.

## v5 – third check: bare words, port scan on localhost, fake "message sent", and UNDO
Found
- A lone mis-heard word ("prompt", "message") could make Gemini return a tool intent. The planner then used 127.0.0.1 as the
  default scan target (TaskPlanner), and the messaging branch used the contact "Contact" with an empty message and still
  reported success (IntentExecutionLayer). Any intent containing the word MESSAGE (even "READ_MESSAGES") was treated as "send".
Fixed
- Gemini prompt: "NEVER ACT ON A FRAGMENT" rule, mandatory `confidence`, and a CLARIFY intent that asks one short question.
- Router guard (before anything runs): a NETWORK / KALI / ROOT / TERMUX / scan action is blocked unless the user's own words
  mention it; a port scan without an explicit host asks for the host; confidence < 0.6 asks instead of acting.
- TaskPlanner no longer defaults to 127.0.0.1.
- Messaging never invents a recipient: no contact or number -> MAX asks whom and what; read/list/check intents never send.
Undo / correct / repeat by voice (decided by the AI brain, not hard-coded)
- New engine/ActionLog.kt keeps the last actions: what was asked, the result, Gemini's own `undo_hint`, and a snapshot of the
  phone BEFORE it ran (music volume, ringer, brightness, wifi, bluetooth, airplane mode).
- That history goes to Gemini on every turn as RECENT_ACTIONS. The prompt tells Gemini to work out what "उसे हटा दो / वापस करो /
  पहले जैसा कर दो / undo / फिर से / थोड़ा कम" refers to, return the reverse as a normal command, MAX runs it automatically, and
  Gemini confirms what was reversed. Irreversible things (sent message, deleted file) are said honestly with the nearest fix.
- Tests: ActionLogTest, plus new cases in VoicePromptNormalizerTest.

## v5 – full scan pass (report in the chat)
Hindi recognition (root cause of "prompt"/"message"/"port" being heard)
- MaxVoiceService: speech recogniser language was hard-coded "en-US" (Hindi only "additional"), so Hindi speech came back
  as random English words. Now `PreferencesManager.getSpeechLanguage()` (default hi-IN, English/Nepali additional) with
  automatic fallback to en-IN on ERROR_LANGUAGE_*; recogniser errors 9/10/12/13 handled (no endless restart loop).
Dangerous "any reply means yes" holes
- TaskPlanner: a pending reboot / port-scan / destructive-root plan ran on ANY reply that was not an English cancel word
  (Devanagari "नहीं" or stray speech executed it). Now only a clear yes runs it; anything else cancels. Devanagari yes/no added.
- ReplyManager: "shall I send this reply?" sent the message on any reply that was not an English no-word. Same fix.
- Gemini's own requires_confirmation / HIGH risk flag was ignored; now it asks first (e.g. file deletion).
Shell / file safety
- New utils/ShellQuote.kt. FileSystemEngine: spoken search word was pasted into a root `find '*...*'` (quote break-out =
  arbitrary root command); now quoted. Delete/move/copy refuse "/", /sdcard, /storage/emulated/0, /data, /system ... and ".." paths.
  Zip-slip guard in extractZip. Rename cannot carry a path.
- DeviceController.closeApp: raw text went into `am force-stop`, and "com.<name>" was guessed; now resolves the real package.
  openApp: an empty/short app label matched every request and could open a random app.
- RootCommandEngine: readLine() had no timeout inside the shell lock, so one hung command froze MAX forever. 60 s command
  timeout, 20 s su-spawn timeout, bounded output, file descriptors closed.
- NetworkController: Wi-Fi scan reported invented -60 dBm / 2412 MHz / WPA2 and garbage SSIDs; now real values or nothing.
  Hosts for ping/DNS/nmap are cleaned (no "-option" injection). No guessing 192.168.1.x when the phone has no IP.
Truthfulness
- IntentExecutionLayer: file actions, calls and failed shell commands now speak their real result (a refused delete is no
  longer announced as done); call without CALL_PHONE says "dialer opened", not "calling".
- Router: offline weather no longer says "weather is normal"; weather words matched as whole words ("train" is not rain).
- Torch root fallback no longer reports success when nothing was switched.
Gemini client
- Retired model id gemini-3.1-flash-lite-preview replaced by gemini-3.1-flash-lite (verified against Google's model list).
- Invalid API key (401/403/API_KEY_INVALID) now says so instead of "server problem" and stops wasting 4 retries.
- JSON with text around it is trimmed; a number/boolean inside "parameters" no longer discards the whole command.
Service robustness
- startForegroundService callers: startForeground now called immediately (no ForegroundServiceDidNotStartInTime crash).
- Wake lock renewed every listen cycle (died after 30 min), keyguard re-enabled and system sounds un-muted on destroy.
- Notification text is wrapped as untrusted data before it goes to Gemini (prompt-injection).
- PreferencesManager: encrypted prefs built once (was rebuilt on every call); plaintext fallback uses its own file.
Language / canned lines
- ~35 English "Sir, ..." lines in ReplyManager / NotificationBrain / TaskPlanner / PersonalityEngine are now Hindi.
- MemoryManager no longer injects "ALWAYS address the user as Sir" (it contradicted the personality rule).
- Manifest: ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, CHANGE_WIFI_STATE added.
- Tests: ShellQuoteTest, ActionLogTest, more VoicePromptNormalizerTest cases.

NOT compiled (no Android SDK). Not read line-by-line yet: MaxAccessibilityService, YouTubeAIEngine, AudioPlaybackEngine,
TTSManager/CloudVoice, AcousticEchoManager, notification listener, the three Memory* classes, ContextEngine,
Kali/Linux/Termux engines, MainActivity/Compose UI.

## v5 – speed ("live" feel) and a smarter notification listener
Speed
- Streaming: for a direct conversation MAX now uses Gemini's streaming call (GeminiBrain.streamVoiceQuery). The reply starts with
  CHAT or TASK; CHAT answers are spoken sentence by sentence while Gemini is still writing (first sentence after ~1 s instead of after
  the whole reply). TASK answers are parsed exactly as before. TTSManager gained a sentence queue (beginStream / speakStreamed /
  endStream) that reports "done" once, at the very end, so the microphone does not reopen between sentences.
- Natural cloud voice (a second network round trip for every reply) is now OFF by default; the phone's voice speaks at once.
  It can still be switched on in settings; then replies are spoken after the whole text is ready, as before.
- End-of-speech wait shortened (complete 800->550 ms, possibly-complete 600->400 ms).
- Replies: conversation 4-6 sentences (never under 15 words, first sentence is the direct answer), explanations 6-9.
  (6-9 / 8-12 made Gemini write for 4+ seconds before anything was spoken.)
- Voice selection no longer re-scored on every sentence.
Notification listener
- Calls were never announced (Android marks an incoming-call notification "ongoing" and the old filter dropped it). Fixed: calls are
  detected by category / dialer package, ongoing-call updates and ringing repeats are ignored (one announcement per call).
- OFFLINE (no internet or no API key): only calls are spoken, with a short line: "<name> का कॉल आ रहा है" / "अननोन नंबर से कॉल
  आ रहा है" / missed-call variants. Everything else is stored silently. Works with the app closed (it is a system-bound listener).
- ONLINE: one Gemini call per notification decides category, whether to speak at all, and WRITES the announcement itself in Hindi,
  including advice (family call -> pick up; unknown number -> be careful and ask; OTP/bank -> never read digits, ask first; private
  message -> ask first). The fixed English "Sir, ..." sentences are now only a Hindi fallback if Gemini does not answer.
- "Family" was decided by substrings in the notification text ("maa" in "maaf", "mom" in "moment", "work" in "network"). Now whole
  words, in Devanagari too, and only the sender name counts, never the message text.
- Notification speech no longer overwrites the voice service's TTS callbacks (it used to stop the microphone from resuming).
- Classifier timeouts 15 s -> 6/9 s, MINIMAL thinking, group-summary duplicates skipped.

## v5 – accessibility on a rooted phone, and turning an alarm OFF
"Accessibility permission dao" although it was given
- The message was not hard-coded nonsense: the code checks `MaxAccessibilityService.instance`, which stays null when Android has
  not bound the service (stale after an update / force-stop / crash) even though the switch in Settings is ON.
- New engine/AccessibilityBootstrap.kt: on a rooted phone MAX takes its own service out of `enabled_accessibility_services` and puts
  it back (settings put secure ...), which makes Android bind it again, then waits for it. Used by YouTube, app automation and UI control.
- New engine/RootUi.kt: root can do what accessibility did. `uiautomator dump` reads the screen, `input tap/swipe/keyevent` touch it.
  * UI_CONTROL (scroll, swipe, back, home, recents, notification shade, tap by text, tap Nth item) now goes straight through root first.
  * YouTube song playing has a complete root path (find first non-ad video, tap, wait for the watch screen, skip ads, verify audio),
    used when accessibility is not available.
  * WhatsApp send fallback now finds and taps the real Send button through root. The old fallback pressed Enter (only a new line)
    and still said "sent".
- Gemini is told this phone is rooted and must never ask the user for accessibility for these actions.
Alarm off
- "alarm band / disable / hata do" used to be treated like "set alarm" (so it set another one). New CoreActions.cancelAlarm /
  cancelTimer (AlarmClock ACTION_DISMISS_ALARM / DISMISS_TIMER; by time, all, or the next one) with an honest reply (the clock app
  does the deleting) and a fallback that opens the alarm list. Prompt: intents DISMISS_ALARM / DISMISS_TIMER, times taken from
  RECENT_ACTIONS. Manifest: com.android.alarm.permission.SET_ALARM (set and dismiss need it).
- Tests: RootUiParseTest.

## v5 – deep Ultron-like voice, screen reading, screen agent, calls
Voice (tts/VoiceStyle.kt, TTSManager)
- Default voice is now deep, slow and heavy: pitch 0.58, rate 0.88, plus bass boost, equaliser (low bands up, highs down),
  a medium-hall reverb and loudness gain, all attached to the speech's own audio session. Each effect is optional (phones differ).
- Gemini controls it: intent SET_VOICE_STYLE with profile ultron/deep/normal, a relative change (deeper, lighter, faster, slower) or exact
  pitch / rate / bass. Values are clamped and stored; the next sentence uses them. The optional cloud voice is now "Algenib" with a deep,
  heavy style prompt.
Screen (engine/RootUi, ScreenReader, ScreenAgent)
- READ_SCREEN: root reads the text on screen (uiautomator), and takes a screenshot when the user asks what MAX can SEE or the screen is
  mostly pictures. Gemini then reads the named line, summarises, answers or describes. The screenshot is deleted right after use.
- SCREEN_TASK: a look-decide-tap loop (max 10 steps, root input) for jobs without a direct intent. It refuses payments / transfers /
  deletions (asks instead), can type only plain English letters and digits, and is used as the fallback for in-app automation when
  accessibility cannot be started.
- Calls: ANSWER_CALL / REJECT_CALL through root key events, verified by reading the telephony call state afterwards.
Other fixes found on the way
- Spotify / default player said "playing" after only sending an intent. It now checks that audio is really playing, retries through root
  (media key 126, media_session dispatch) and says so honestly if it does not start.
- Echo filter threw away short real answers ("हाँ", "नहीं", "रुको") that happen to be words inside MAX's last sentence.
- Gemini now gets the full date, 24 h time and time zone (it only had "Monday, 10:45 PM").
- Tests: VoiceAndScreenTest.

## v5 – bare "date"/"time" and AUTOMATIONS (a phone agent that works by itself)
Date / time
- Hearing just "date", "तारीख", "डेट", "time", "टाइम" or "समय" no longer makes MAX announce today's date. Only complete questions
  ("आज की तारीख क्या है", "what's the date today", "अभी कितने बजे हैं") are answered by the instant shortcut; bare words go to Gemini,
  which now has a rule to ask what the user wants (which date, which day, how many days, a reminder?). Gemini also computes other-date
  questions ("15 अगस्त को कौन सा दिन था") from the real clock in its context. Tests added.
Automations (engine/Automations.kt, receiver/AutomationReceiver.kt, service/AutomationService.kt)
- Spoken rules, stored encrypted, run later without being asked again. Gemini creates them (CREATE_AUTOMATION / LIST_AUTOMATIONS /
  DELETE_AUTOMATION) and later also decides HOW to do the task: the stored task is the user's own words and runs through the same
  router as a live voice command (so every capability and every safety confirmation applies).
- Triggers: a time (daily / weekdays / weekends / chosen days / one-off "after 10 minutes"), battery below N %, charger connected,
  charger removed, a notification from a given app or person, an incoming call (anyone, a named person, or an unknown number).
  Names are stored with Devanagari and Latin spellings (Gemini writes both).
- Time rules use AlarmManager (exact alarms; granted through root), are re-booked after a reboot (BOOT_COMPLETED) and after every run.
  A one-off is deleted before it runs. Rules run in a short foreground service, then it stops.
- Only the sender and app name of a notification are passed into the task, never the message text (prompt-injection safety).
- Battery rules are watched while the MAX voice service runs (Android does not allow battery-level broadcasts in the manifest).
- Screen agent and screen reader now wake the screen (and dismiss a PIN-less lock screen) before they look.
- Tests: AutomationsTest.

## v5 – voice sounded like "a hand over the speaker" (root cause + retune), more fixes
Root cause
- While MAX spoke, the service switched the phone into MODE_IN_COMMUNICATION (call audio mode) for echo cancellation, but the
  microphone is closed during speech (BARGE_IN_DIAGNOSTIC_DISABLED), so it cancelled nothing. The call path is quiet and band-limited:
  that was the muffled, quiet voice even at full volume. MAX now speaks in the normal media mode (echo cancellation stays for listening).
Retune of my first deep voice (it was too slow, too bass-heavy for a phone speaker, with a hall reverb that smeared the words)
- Pitch 0.66, normal speed 1.0 (was 0.88), bass boost 450 (was 900), no reverb, equaliser lifts 100-400 Hz (weight) and 1.5-6 kHz
  (clarity) and cuts nothing, loudness gain 1100 mB (was 450), utterance volume 1.0. New saved-settings keys so the old quiet values
  are not kept. Gemini can change gain too: "आवाज़ और तेज़ करो" (louder) / softer, besides deeper, lighter, faster, slower.
Other fixes from the extra scan
- MemoryBrain wrote the text "com.example...@1a2b3c.TERMUX_PREFIX" into the prompt (string template without braces).
- Memory singletons could be created twice under a race; the owner name is read from one place instead of a second hard-coded copy.
- AutomationEngine's mode announcements (night / gaming / work / driving / normal) were English; now Hindi.

## v5 – deeper scan of the remaining files (about 85 % of the code now read line by line)
Security / reliability
- Kali, Termux and Linux tasks ran in their own private `su` shells: no safety blocklist (a spoken "rm -rf /" got through), no time limit,
  and the Kali command was pasted inside single quotes (a quote broke out into a root shell). All three now use the single RootCommandEngine
  (blocklist, time limit, output limit); Kali quoting uses ShellQuote; new executeLong() gives scans a 10 minute limit.
- RootShellExecutor (a second, unprotected root implementation with no timeout) now delegates to RootCommandEngine.
Wrong behaviour
- "tell me a joke" / "tell me the time" were read as "send a message to a contact called 'me a joke'". Names that start with a pronoun or a
  question word, or are longer than four words, are no longer treated as contacts.
- Names spoken in Hindi but saved in English (राहुल / Rahul) found no contact. ContactResolver.resolveSmart tries a direct match first and,
  only if nothing matches, asks Gemini for other spellings (cached).
- Every call and SMS was announced twice (receiver and notification listener) and in English. The receiver now stays quiet when the listener is on,
  speaks Hindi otherwise, and no longer overwrites the voice service's TTS callbacks.
- Weather: without location permission it silently used New Delhi for every unknown time zone. Now it grants location through root, and
  says "no data" instead of the wrong city when it cannot tell where the phone is.
- Spam filter: "off", "sale", "deal", "hurry" alone marked ordinary messages as promotions (and silenced them). Only real marketing phrases count.
- OTP reading returned the first number in the SMS (often the amount). It now returns the number next to OTP / code / कोड.
- LinuxTaskEngine confirmation list matched "format" inside "information" and "chroot" (used by every Kali command).
Self-setup (engine/RootSetup.kt, runs when the voice service starts)
- On a rooted phone MAX grants itself microphone, contacts, call log (caller names need it), SMS, location and notification permissions,
  enables its notification listener, exempts itself from battery optimisation and background limits, allows exact alarms, and repairs the
  accessibility service. No walk through Settings, and no "disable battery optimisation" step for the user.
Still unread: JarvisCoreCanvas (animation UI), most of MainActivity's layout code, the data layer, parts of AcousticEchoManager.

## v5 – "Hey MAX" with the app closed (Android 11, rooted)
- Starts by itself after every boot: BOOT_COMPLETED receiver, plus a Magisk / KernelSU script (/data/adb/service.d/max_assistant.sh)
  written by MAX that waits for boot and runs `am start-foreground-service` as root (works even after a force-stop).
- Comes back when swiped away from Recents (onTaskRemoved) and is checked every ~10 minutes (keep-alive alarm); a killed service is started again.
- Android 11 allows the microphone only "while in use": MAX sets `appops RECORD_AUDIO allow` through root to lift that for the background service.
- An explicit stop (ACTION_STOP) turns this off ("always on" = false) so it does not restart against the user's wish; Start turns it back on.
- UNTESTED on a real phone. Cost: more battery use and the microphone indicator stays on while listening.

## v5 – companion Magisk module (MAX-Assistant-Magisk-Module.zip, separate file)
- The app writes /data/adb/max_assistant_stopped when the user stops MAX on purpose and removes it on start, so the module's watchdog respects it.
- The app no longer writes its own service.d boot script when the module is installed (they would start the service twice).

## v5 – final round: camera, Gemini-written replies, dead code removed
- Camera (engine/CameraCapture.kt): "सेल्फी लो" / "पीछे के कैमरे से फ़ोटो लो" takes a real photo with no camera app and no accessibility: Camera2
  opens the camera, lets exposure and focus settle, shoots, and root saves it to DCIM/Camera and refreshes the gallery. CAMERA permission and the
  Android 11 background-camera restriction are handled through root. If the user does not say which camera, Gemini asks one short question;
  if they do, it just does it. Gemini now has a rule: act, do not ask permission for obvious things.
- Replies are written by Gemini: after a task the app hands Gemini only the true facts (what was done, success or not) and Gemini words the
  answer (GeminiBrain.composeReply, 3.5 s limit; if Gemini is slow the plain factual sentence is spoken). So "फ़ोटो ले ली", "भेज दिया",
  "नहीं हो पाया" are never fixed strings. Chat replies already came from Gemini.
- Removed dead duplicate pipeline: the capability/ package (CapabilityRegistry, CapabilityModels), RiskEngine, VerificationEngine, ExecutionEngine,
  and the five tests that only tested that dead matcher. The live path is VoiceIntentRouter -> IntentExecutionLayer.
- README.md rewritten (the old one was builder boilerplate).

## v5 – hands-free on a locked phone, understanding the unsaid, builder prompt
- engine/ScreenUnlock.kt: before anything that needs the screen, MAX wakes the phone and opens the lock screen (no lock / swipe: wm dismiss-keyguard;
  PIN: types the PIN only if the user said "मेरा PIN ... है, याद रखो"; pattern / biometric: says it cannot). After a task it unlocked for, it puts the screen
  back to sleep. The PIN is handled before the sentence reaches Gemini, logs or chat history, is stored encrypted, and is removed by "PIN भूल जाओ".
- engine/PhoneState.kt: every request carries a live line (battery, charging, screen locked, app in front, music playing, ringer, network, weekday),
  fetched in parallel and cached 6 s, so Gemini can understand what the user left unsaid. The prompt tells it how to use it.
- engine/HabitTracker.kt: the kind of action and the hour (never text or names) are counted; an action done around the same hour on 3+ days in two weeks becomes a
  "HABITS NOTICED" hint that Gemini mentions once, naturally, offering to automate it.
- proguard-rules.pro: keep rules for JSON models (minify is off; this protects a future release build).
- AI_BUILDER_PROMPT.md: the instruction text to give the AI builder together with the ZIP.
- Tests: HandsFreeBrainTest.

## v5 – performance audit, thinking and planning
Measured / found (static audit; nothing was run on a phone)
- The system prompt is about 26,600 characters (roughly 9,000 tokens) and was sent with EVERY request, together with twenty full previous replies.
- Four database reads built the memory context one after the other before every request.
- A long root job (an nmap scan could run 10 minutes) held the shared root shell, so screen-state checks, unlocking, taps and volume queued behind it.
- About twenty root commands ran at every start of the voice service, blocking the same shell for seconds.
- A busy group chat started one Gemini call per notification, all at once.
- A single sentence with several requests ("message Rahul, then play a song, and set an alarm") was handled as one intent; the rest was lost.
Changed
- History sent to Gemini: last 12 exchanges, 400 characters each. Memory texts are built in parallel and reused for 20 s.
- engine/PerfTrace.kt: every request is timed (context, gemini, task, reply). "MAX, तुम धीमे क्यों हो?" -> intent PERFORMANCE_REPORT -> real numbers.
- Long jobs (executeLong) run in their own `su` process and no longer block the shared shell (safety blocklist and time limit unchanged).
- RootSetup does the full setup only after install/update or twice a day.
- Notification classification: two Gemini calls at a time, identical notifications reused for a minute.
- Thinking depth is adaptive: MINIMAL for short commands (fast), LOW / MEDIUM for longer or reasoning questions (GeminiBrain.thinkingLevelFor).
- engine/MultiStep.kt: MULTI_STEP intent. Gemini splits one sentence into up to 8 self-contained commands; each runs through the normal pipeline and is checked;
  a failed step goes back to Gemini (thinking MEDIUM) which decides retry / skip / stop (max two re-plans); one final reply is worded from the facts of all steps.
- Tests: ThinkingAndPerfTest.


## v24 — Control Center & Tool Safety
- Added a live, searchable, risk-filterable Agent Tool Catalog to the dashboard.
- Exposed registry-backed tool metadata and risk labels in the AI tool description.
- Hardened bulk file deletion: reject oversized batches, duplicate paths, and protected paths before mutation; removed silent truncation.
- Added catalog metadata and bulk-delete policy tests.
- Updated Android version metadata to 23.0 / versionCode 23.
- Full Android build remains unverified because Gradle distribution download was unavailable in the build environment.
