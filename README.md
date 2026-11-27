# Claude Voice for Android Auto

Puts **Claude** in Android Auto. Tap it in the car and it wakes Claude, your phone's digital assistant, through the same system request the power button uses where the phone allows it. You talk, and Claude answers. Tap **End** (or press pause) when you're done, or let Claude Voice end it once nobody has spoken for a while. Claude's voice mode otherwise keeps listening until someone taps Stop on the phone.

Android Auto's voice button and "Hey Google" always go to Google's assistant, so even with Claude set as your phone's assistant there's no way to reach it from the car. This app adds that missing button.

**Claude Voice never talks to Anthropic.** It has no API key, no login, and doesn't even request internet access. The official Claude app does all the talking, with your account, your subscription and everything Claude knows about you. Claude Voice only asks Android to start it.

## What you get in the car

| Entry | Where it shows up | Install |
|---|---|---|
| **Claude Voice** media tile | Android Auto's app launcher, with the media apps. Tap **Talk to Claude**. While Claude has the conversation, the player shows as playing: its ⏸ button (and the steering-wheel play/pause button) ends Claude. There's also an **End Claude** button. | Sideload the APK and turn on Android Auto's **Unknown sources** |
| **Claude** car screen | Android Auto's app launcher: **Talk to Claude** and **End** buttons, plus **Open Claude** at the top, which works only while parked | From Google Play: an [Internal App Sharing](https://play.google.com/console/about/internalappsharing/) link is enough (no review). Android Auto doesn't load sideloaded car-screen apps. |

By default the media tile's player screen has no ▶ button while Claude is idle, because Android Auto can press play by itself when you start the car. Turn on *Play button in the car also wakes Claude* in the app's options to get one that means "talk again".

"Hey Google, play Claude Voice" might also work while Google's voice still works in your car, but see the Gemini caveat under Limitations. It's untested.

## How a tap reaches Claude

```
tap in the car
  │
  ├─ "Power-button assist" is the method in use (automatic mode tries it first), the screen is on,
  │  and the phone is unlocked (or Claude is an overlay assistant, which shows above the lock
  │  screen) → asks Android's system UI to start the default assistant
  │  (SearchManager.launchAssist, the path the power button uses). No extra permission needed.
  │
  └─ otherwise, or (in automatic mode) if the phone doesn't allow that call → invisible wake
     screen on the phone's display
        • Android only lets a background app bring up a screen if you allowed Claude Voice to
          "Display over other apps"
        • turns the screen on and shows over the lock screen
        • lock screen: dismissed only if that needs no PIN (swipe, or Extend Unlock near your car).
          With a PIN/pattern/fingerprint lock it never pops up the PIN pad: it only tries methods
          that open Claude as an overlay above the lock screen, or tells you to unlock when parked
        • tries the wake methods in order until one is accepted:
            Power-button assist   SearchManager.launchAssist (system UI)
            Assistant session     Activity.showAssist
            Assistant screen      ACTION_ASSIST → Claude's assistant activity
            Voice session         Activity.startLocalVoiceInteraction
            Voice command         ACTION_VOICE_COMMAND → Claude app
            Hands-free search     ACTION_VOICE_SEARCH_HANDS_FREE → Claude app
  │
  ▼
Claude listens and answers. The car first says "Sent to Claude", then "Claude is listening" once it
sees a microphone recording start. Claude's voice reaches the car through Android Auto's normal
phone-audio routing.
```

Anthropic doesn't document how other apps can start Claude's voice, so the setup screen shows which of these your phone and Claude version support, lets you test them, and remembers the one that works. Opening the full Claude app is never automatic. It's only available as the car screen's parked-only **Open Claude** button.

After the hand-off, Claude Voice follows the conversation using what Android shows every app: which microphone recordings are running (anonymized, but each has an audio session id) and whether anything is playing. A recording that wasn't there before the hand-off means Claude is listening. Thirty seconds with nothing recording or playing means the conversation is probably over, so the car goes back to "Talk to Claude". Claude Voice keeps watching for 3 more minutes in case Claude was only thinking quietly, and picks the conversation up again if Claude starts listening.

## How End stops Claude

Claude's voice mode listens until its Stop button is tapped, and Anthropic offers no way for other apps to stop it. So **End** (or ⏸, or auto-end) uses only things Android offers every app:

```
End in the car
  │
  ├─ invisible end screen on the phone (needs "Display over other apps"; shows over the lock screen)
  │     1. closes the assistant session that's showing (Activity.stopLocalVoiceInteraction, which Android
  │        applies to the current assistant session, like the home key)
  │     2. takes audio focus for half a second (permanent AUDIOFOCUS_GAIN). Claude loses focus for good,
  │        which voice apps usually treat as "stop". Android only gives audio focus to the top app on an
  │        awake display, so for this step the end screen turns the phone's screen on.
  │        Not on the car's first pause or stop: Android Auto also sends those by itself when you switch
  │        to another media app, and that app's music would stop too. If Claude is still listening
  │        afterwards, the car says so, and the next pause does take audio focus.
  │     3. goes to the home screen, so Claude's own screen closes too (option, on by default)
  │
  └─ without the permission: only step 2, which Android 15 and later usually refuse to a background app
  │
  ▼
1.5 s later: is Claude's microphone still on? The car says "Claude stopped", or "Claude may still be
listening", or "Claude may still be listening… finish setup" if the permission is missing. With no
conversation going on at all, it says "Claude isn't running" and does nothing. If only voice-like
sound is playing (Claude speaking with its microphone off, or a podcast), it only closes the assistant
session, without taking audio focus or going home. It says "Claude stopped" if that sound stops, and
"Asked Claude to stop" if it goes on (tap End again once Claude has finished talking).
```

**Auto-end** (setup screen, *Ending Claude*): Off, 30 s, **45 s** (default), 1 min or 2 min. Claude Voice ends Claude once Claude has been listening that long since it last spoke or started listening, with nothing playing: Claude finished answering and nobody spoke. Anything voice-like playing on the phone, including Claude speaking or a navigation prompt, restarts the count, and so does Claude opening its microphone for a new turn. Music doesn't count. Auto-end only acts while the phone is connected to Android Auto, so it never cuts you off when you use Claude on the phone.

If an end doesn't stop Claude ("Claude may still be listening"), Claude Voice keeps following the conversation, so ⏸ in the car can try again, this time with audio focus. Auto-end doesn't retry.

The other end options are **Go to the home screen when ending** (on by default) and **Resume music after ending** (off by default). The second resumes the music that was playing when Claude woke. With *Pause music before waking Claude* turned off, Claude Voice always resumes it: Claude paused it, and ending takes audio focus for good, so it would otherwise stay paused. Android sends "play" to the app that most recently played audio and has a media player, so if Claude has one, "play" could go to Claude.

Ending stops music only to bring it back: if music was playing when the end began (by its content type), Claude Voice sends "play" once it lets go of the audio. Auto-end leaves the audio alone while music plays: that app has taken it from Claude already.

Pressing ⏸ on the media tile (or the steering-wheel play/pause button, while Claude Voice is the car's media app) ends Claude only while Claude has the conversation. Android Auto also pauses or stops apps on its own (switching to another media app, the car turning off), and those reach the same buttons. A second press right after an end is ignored, so it can't wake Claude again. The **End Claude** button always ends.

## Setup (on the phone, once)

1. Install the APK: build it (see Build below; it lands in `app/build/outputs/apk/release/app-release.apk`) or use a release build you were given. It installs over 0.2.0 if both are signed with the same key. If you used the earlier "Ask Claude" version, this replaces it and deletes the API key it stored.
2. Open **Claude Voice** and go down the checklist:
   - **Claude app** installed.
   - **Claude is your digital assistant**. Some phones don't reveal this to apps, in which case the row says so.
   - **Allowed to wake and end Claude from the car**: tap **Allow** and turn on *Display over other apps*. **End** needs this too. On Android 15 and later the switch is greyed out for apps installed from a file. Open **App info** → ⋮ → **Allow restricted settings** first, then come back and tap **Allow**.
   - **Phone stays unlocked in the car**: set up **Extend Unlock** (Smart Lock) with your car's Bluetooth as a trusted device, so the lock screen can be dismissed without a PIN while you drive.
3. Under **How to wake Claude**, tap **Test: wake Claude in 10 seconds**, then lock the screen or go to the home screen. That copies the car: Claude Voice is in the background when you tap. Answer **Did Claude start listening?** "Yes, keep this" remembers the method. "No, skip it" makes automatic mode skip it next time.
4. Under **Ending Claude**, tap **Test: end Claude in 20 seconds**, go to the home screen, hold the power button to start Claude, and leave Claude's screen alone until the countdown ends. The result says whether Claude's microphone closed; "Claude isn't running" means there was nothing to end. Pick the auto-end time here too (it only acts in the car).
5. In Android Auto: open its settings, tap **Version and permission info** 10 times to enable developer mode, then ⋮ → **Developer settings** → turn on **Unknown sources**.

## Try this first (no code, while parked)

Connect to Android Auto, hold the power button to wake Claude, and ask something. Check two things:
- Does the answer come out of the car speakers?
- Does Claude still hear you with the phone in its mount?

Where Claude's voice plays and which microphone it uses are up to the Claude app and Android Auto, not Claude Voice. If this test works, Claude Voice just adds the missing button in the car.

## Limitations

- **Gemini in the car:** Google says [Gemini in Android Auto needs Gemini set as your phone's digital assistant](https://support.google.com/gemini/answer/16735982). With Claude as your assistant, "Hey Google", the steering-wheel voice button and voice replies to messages may stop working in the car. You can switch back under Settings → Apps → Default apps.
- **Not tested on real hardware yet.** Which wake method Claude responds to, how it behaves on a locked phone, and how Android Auto treats the media tile are only known once you try it.
- **"Power-button assist" uses a system call** (reached by reflection) that some phones may block. The other methods are standard Android calls.
- **Whether Claude stops on End is up to Claude, and untested.** Closing the assistant session relies on Android not checking which app started it (`VoiceInteractionManagerServiceImpl.finishLocked` skips that check), which Google could change. Whether Claude's voice mode stops when it loses audio focus or goes to the background isn't documented. Claude Voice checks the microphone afterwards and says so in the car if Claude is still listening.
- **Auto-end can't hear.** It only sees whether something is recording and whether anything is playing. If Claude keeps an audio stream playing even in silence, Claude Voice never sees "quiet", and auto-end never triggers. If you talk (or Claude thinks silently) for longer than the auto-end time without anything playing, Claude is ended mid-question. Pick a longer time or Off if that happens.
- **The media tile shows as "playing" while Claude has the conversation**, so Android Auto offers a pause button for it, which can appear on the dashboard's media card too. It never plays audio itself.
- **Following Claude is a guess from anonymized audio state.** Claude Voice assumes recordings that start after the hand-off are Claude's (Android shows each recording's session id, not its app). If another app starts recording at the same time, "Claude is listening" and "Claude stopped" can be wrong. When Claude Voice isn't following a conversation, End assumes any live recording is Claude's.
- **Play review:** the car-screen version uses the generic `IOT` category, because Android Auto has no category for assistants. That's fine for private installs but unlikely to pass Play review for a public release.
- **Signing:** without your own key, release builds are signed with the local debug key, which is fine for sideloading on your own phone. To use your own key, set `releaseStoreFile`, `releaseStorePassword`, `releaseKeyAlias` and `releaseKeyPassword` in `local.properties`, or the `CLAUDE_VOICE_*` environment variables. Keep using the same key afterwards, because Android only installs updates signed with the same key.

## Security

Only trusted callers can use the media tile: the system, preinstalled apps such as Android Auto and the Google app, and Android Auto verified by its signing certificate. Without that check, other apps could borrow Claude Voice's "Display over other apps" permission. The same check applies to every command, including pause, stop and End Claude. The car screen only accepts Android Auto as a host. The wake and end screens aren't exported. The voice-search entry ignores any method list a caller sends and uses your settings instead.

## Build

Needs JDK 17+ and the Android SDK with platform 37.2 (`compileSdk` 37.2, `targetSdk` 37, `minSdk` 29); point `local.properties` at it (`sdk.dir=...`). The Android Gradle plugin downloads missing SDK packages once their licenses are accepted.

```bash
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk (~2 MB)
./gradlew testDebugUnitTest lint
```

| File | Role |
|---|---|
| `assistant/ClaudeAssistant.kt` | Detects the Claude app, the default assistant and the supported wake methods; starts a wake |
| `assistant/WakeActivity.kt` | Invisible wake screen: lock-screen handling, then the hand-off with fallbacks, a watchdog and a safety net |
| `assistant/WakeMethod.kt`, `AssistantInfo.kt` | Wake methods and their order; parsing the assistant settings |
| `assistant/ClaudeSession.kt`, `ConversationTracker.kt`, `Microphones.kt` | Follows a conversation after the hand-off: listening, over, auto-end |
| `assistant/CarState.kt` | Whether the phone is connected to Android Auto (auto-end only acts in the car) |
| `assistant/ClaudeEnder.kt`, `EndActivity.kt` | Ends Claude: invisible end screen, closing the session, audio focus, home, the microphone check |
| `assistant/WakeReporter.kt`, `WakeMessages.kt`, `WakeTest.kt` | Shared status, driver-facing messages, the setup test countdowns |
| `media/ClaudeMediaService.kt`, `TrustedCallers.kt` | The sideload-friendly Android Auto media tile and its caller allowlist |
| `car/ClaudeCarAppService.kt`, `TalkScreen.kt` | The car screen and its buttons: Talk, End, Open Claude (Car App Library) |
| `ui/MainActivity.kt` | Phone setup checklist, method tests, options |

Research notes: `docs/ending-claude-research.md` covers what other apps can do to end the assistant's session (AOSP-verified), audio-focus rules by Android version, and the Android Auto media and car-screen constraints.

To see what happens on a phone, connected over USB with debugging on:

```bash
adb logcat -s ClaudeEnder EndActivity WakeActivity ClaudeAssistant MediaSessionService:I
adb shell dumpsys audio            # focus stack, recorders, "AudioHardening" refusals
adb shell dumpsys voiceinteraction # Claude's assistant session
adb shell dumpsys activity processes ai.langguard.claudeauto   # process state and capabilities
```

"Claude" is a trademark of Anthropic. This is an unofficial personal project, not affiliated with or endorsed by Anthropic.

Released under the MIT License (see `LICENSE`).
