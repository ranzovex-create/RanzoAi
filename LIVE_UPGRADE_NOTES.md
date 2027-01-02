# Live voice upgrade (NOT built as an APK, NOT run on a phone)
## Changed
- New `live/` package: one Gemini Live connection (gemini-live-1) for hearing, thinking, speaking and tools.
- Start/typed chat now use only the live session. No audio focus is requested.
- message.send goes without a question only for: clear spoken send words, one exact contact, no screen/file text read in that turn.
  Other risky actions need a spoken "haan", checked in code.
- Fixed: MODIFY_AUDIO_SETTINGS and CALL_PHONE missing; multiple contacts picked the first one; empty number reported as a call.
- Removed: LinuxTaskEngine.kt.
## Checked
- live/*.kt and Guardrail.kt type-check against android-23 + OkHttp 3.13 with stubs for project classes (app uses OkHttp 4.10).
- VoiceConsent sample sentences pass.
## Not checked
- Gradle build, service/activity edits, real Gemini Live connection, phone behaviour.
## Next (after the first good build)
- Delete old pipeline: LiveMic, GeminiTranscriber, legacy SpeechRecognizer code, router path, unused TTS.
- On-device wake word; notification voice-reply through the live session; file sharing tool.

## Round 2 (also not built or run on a phone)
- Screen: instant element list, screenshot on request, live watch (2 s, max 2 min), tap by number, scroll, back/home.
  Taps on send/pay/delete-like buttons need a spoken yes. screen.read/do/guide are no longer offered to the live model.
- New: note_write, file_share (WhatsApp preview), jarvis_stop, stored preferences and time in the prompt.
- Announcements are spoken by the live session.
- Fixed: call audio could be streamed; wake lock expired after 30 min; early "yes"; Hindi contact names;
  tool result after reconnect; silent connection failure.

## Round 3 (not built or run)
- File share number uses PhoneNumbers; live actions go to ActionLog; recent_actions (undo) and stop_task added;
  looking/cancel no longer wait behind actions; boot script waits for first unlock.
- Open: no wake word or local reflex; Magisk module not in the ZIP; background mic after reboot needs a phone test.

## Round 4 (not built or run)
- Tools: media_control, notifications_read (OTP/bank/private hidden from the cloud), notification_reply (direct reply), automation_create/list/delete.
- Old announcements no longer open the old reply window while live runs.
- magisk/jarvis_watchdog: install from the Magisk app (restarts the service, respects Stop, gives up after 5 tries).

## Round 5 (not built or run on a phone)
- Login now uses the documented ?key= URL (the old header was undocumented). The key is hidden in logs.
- Setup falls back to a simpler version if the server refuses the full one (no proactivity/search/compression).
- Server-side silence set to 600 ms; client tail 1 s; interactionStatus IN_PROGRESS no longer ends a turn.
- New: privacy_mode (pause mic N minutes), 90 min/day audio allowance, longer warm connection while charging, stricter self-voice filter.
- Protocol JSON checked against Google reference field names with a real org.json (sample run).

## Round 6 (not built or run on a phone)
- Prompt rewritten: understand intent, say "samajh nahi paya Boss" when unsure, retry, any app by itself.
- New tools: think_hard (deep model, max 10 per session), open_link, usage_report.
- Model and voice come from settings keys live_model / live_voice (defaults in LiveProtocol).
- Token saving: shorter tool texts, context window cut at 24k tokens, 1 s audio tail, 90 min/day allowance.
- Swipe positions come from the screen size; WhatsApp Business is found too.

## Round 7 (not built or run on a phone)
- New main screen: ui/hud (3D network sphere, orbits, 4 stage panels, voice wave, hold-to-talk). Old dashboard opens with a long-press on the core.
- live/LiveHud carries phase and levels from the session to the screen. Hold-to-talk sends audio without the voice gate.
- Tested: HudMath (sphere, edges, rotation, projection, orbit, wave). NOT compiled: Compose files (no Compose libraries offline).

## Round 8 (not built or run on a phone)
- Cause of the double YouTube search: the server withdrew a running tool call when sound reached the mic, and Jarvis cancelled it half way. Calls now finish; repeats are blocked; a failed play triggers an automatic screen check and fix (LiveRecover).
- Failed UI tools come back with "SCREEN NOW"; taps find the element again after rotation or 2.5 s.
- Confirmation: asked only for delete/uninstall/payment/raw shell; a message to a named single contact goes at once; Send button allowed when the user asked to send.
- Memory: owner facts from assets/owner_profile.txt, recent talk and lessons in every session, resume handle kept 90 min, nightly-style summary after idle, backup copy in /sdcard/Documents/Jarvis/memory.json restored after reinstall.
- Tools: time_now, location_now, self_diagnose (repairs accessibility, reads own log, report in Documents/Jarvis).
- Bluetooth headset microphone (SCO) with fallback to the phone mic; BLUETOOTH permissions added.
- HUD: four switches (notifications, accessibility, GPS, Bluetooth mic) beside the mic button.

## Round 9 (not built or run on a phone)
- Name check: NameGate (Vosk, on the phone) opens the microphone only when "Jarvis" is heard anywhere in a sentence; up to 8 s of the same sentence before the name is kept and sent. Model is downloaded once from gate_model_url (default: small Indian-English model). Without the model, Jarvis listens as before.
- Second check on the server transcript (Addressing): speech not meant for Jarvis gets no spoken answer, starts no task and is not saved. Allowed: hold-to-talk, name said, follow-up window (follow_up_s, default 8 s) after Jarvis speaks, a waiting yes/no, typed or phone-made text.
- Tool listen_mode: name or always. LiveRecover tidied.

## Round 10 (not built or run on a phone)
- phone_control: mobile data, airplane (asks when turning on), do-not-disturb, ringer, screen off/on, hardware keys, any settings page.
- Fixed: the name recogniser could be closed while in use (native crash risk); phone-made text stayed "for Jarvis" for ever (now 20 s).
- Owner file is re-applied whenever its text changes. Private/public rule in the prompt: only the OWNER section is told to anyone.

## Round 11 (not built or run on a phone)
- Screen reading: accessibility first, then a root uiautomator dump (UiDump); taps fall back to root coordinates; typing falls back to root for plain English text. If both fail, the message points to screen_look (screenshot).
- LiveUnlock: UI tools wake the phone and swipe it open (no lock code). With a PIN, the boss says it once, Jarvis types it; it is never stored, logged or written to the history (secret window). The phone goes back to sleep 25 s after the last task it woke the phone for.
- ScreenUnlock.kt (old, never unlocks) is left as it was.
- Checked: 188 calls from live/ and ui/ into project code all exist; UiDump parser tested.

## Round 12 (fix for lag, silent speaker, device errors; not built or run on a phone)
- Cause of stutter: the audio loop read the ENCRYPTED settings store several times per frame (each read decrypts), and ran the name recogniser inside the loop. Settings are now cached (reloaded every 3 s on a background thread) and the recogniser has its own thread that drops frames when slow.
- Cause of "he answers but I hear nothing": (1) the name check threw the spoken answer away when "Jarvis" was not in the transcript; (2) after a plug/unplug of Bluetooth or USB the speaker and microphone objects died and were never reopened. Both fixed: name mode is OFF by default; speaker and mic reopen by themselves.
- Bluetooth microphone is OFF by default (BT MIC switch), no call-mode switching unless it is on, gives up after 2 failures.
- Faster: unlock check uses KeyguardManager/PowerManager instead of a slow root dump; no automatic screen look after successful actions (only after failures); HUD at about 30 fps with fewer points.
- Settings keys: name_gate (0/1, default 0), bt_mic (0/1, default 0), follow_up_s.

## Round 13 (not built or run on a phone)
- Bluetooth microphone code removed on the owner request (BluetoothMic.kt, BT MIC switch, SCO, BLUETOOTH permissions). Android routes sound by itself; the mic is the phone mic. Mic and speaker still reopen after any plug/unplug.
- "Stuck thinking": every task now has a time limit (30 s, YouTube 50 s, install 90 s) and tells the model when it was stopped; if no answer comes within 10 s the same sentence is sent again once on a fresh connection, then a beep and a note on screen.
- "Answer starts, no sound": echo guard (mic must be clearly louder than his own echo while he speaks); if the server cuts him off within 1.5 s of starting, the mic stays deaf while he speaks for one minute.
- Faster first word: connection stays open 8 min idle (30 min charging); the memory block is prepared in advance instead of while connecting.
- Location: fresh GPS fix (8 s), then network, then last known; street/area/postal code, accuracy, map link; background location is granted with root.

## Round 14 (not built or run on a phone)
- Mic and playback logic put back to how v7 behaved: speech detection thresholds (600 / 1800, floor x2.5 / x4, 2 / 4 frames), no echo guard, no deaf period, no device-change reopening. Only a microphone that really died (5 read errors) or a speaker that returns a write error is opened again.
- Kept from later rounds because they do not change the audio path: tool time limits, 10 s no-answer retry, cached settings, warm connection (8 min), name check OFF by default, Bluetooth code removed.
- System prompt shortened to about half.

## Round 15: full line-by-line review of live/ (not built or run on a phone)
Fixed: stale resume handle downgraded the whole setup; go-away cut a reply in half; retry could fire while a new sentence was being said; one bad frame could kill the mic thread; stuck call mode was silent (now logged and shown); lessons/diagnoses were missing from the backup file; song dedupe was defeated by slightly different words (now one song job at a time, same wish blocked for 20 s, max 3 tries a minute); screen_move reported "done" on failure; announcements were lost when the line was down (now spoken by the phone voice unless the line is open); Jarvis replies were not redacted before saving.
Checked: 160 calls into project code exist; tests pass (consent 14, addressing 16, ui dump 10, protocol).

## Round 16 (compared with the real v7 zip; not built or run on a phone)
- Compared line by line with the uploaded v7. Mic detection, send logic, playback, state handling are the same as v7. Added since: tool time limits, 10 s no-answer retry, cached settings, warm line, one-song-at-a-time, recovery, unlock, memory, phone_control, location, name check (off).
- Put back from v7: the original system prompt (personality and agent rules) plus short additions; proactive audio on by default (lean fallback if the server refuses).
- New: the app now measures the line opening time and each reply time ("Reply came in 1.4 s"), shown in the log and in usage_report; the line is opened as soon as Jarvis starts.
