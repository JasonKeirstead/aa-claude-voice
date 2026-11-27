# Ending Claude's voice session from the car: research notes

Research behind version 0.3.0's **End** controls and auto-end (October 2026). The official Claude app's voice mode "will remain in voice mode until you click the 'Stop' button", and nobody can tap that while driving. These notes record which public Android mechanisms another app can use to end it, and what is still unknown until it's tested on a phone.

File and line references are to the AOSP branches named in each section.

**What 0.3.0 does with these findings:**

1. **Close the assistant session.** An invisible end screen (`EndActivity`) calls `Activity.stopLocalVoiceInteraction()`. The platform applies this to the current assistant session without checking which app started it (`VoiceInteractionManagerServiceImpl.finishLocked`). That's undocumented behaviour, so it may stop working in a future Android version.
2. **Take audio focus.** The end screen is the top app, which Android 15+ requires before an app may take audio focus. It requests permanent `AUDIOFOCUS_GAIN` (`USAGE_ASSISTANT`, `CONTENT_TYPE_SPEECH`). Claude gets `AUDIOFOCUS_LOSS` and is removed from the focus stack, so it doesn't get focus back when Claude Voice lets go half a second later. Whether Claude stops listening on that loss is unknown.
3. **Go home (optional).** Launching the home screen closes Claude's own screen if voice mode runs there.
4. **Check the result.** Claude Voice then checks the public, anonymized list of microphone recordings and tells the driver whether Claude's microphone closed.
5. **Auto-end.** Ends Claude once it has been listening with nothing playing for the chosen time. It uses the public recording and playback lists.

## Android platform research: ending Claude's voice session from the car

**Sources.** I read AOSP `frameworks/base` on the branches `android15-release`, `android15-qpr2-release`, `android16-release`, `android16-qpr2-release` and `android17-release`. I also read `build/release` and `frameworks/av` audio.aconfig on android17-release, the androidx `car/app` source and developer.android.com. Line numbers below are for android17-release unless stated.

**Confidence labels.** V = verified in source, D = documented, I = inferred, U = unknown.

### What matters most

1. **The app can cancel Claude's voice session directly, but the general case rests on a missing check.**
   - Calling `Activity.stopLocalVoiceInteraction()` from any of our activities cancels whatever voice session is currently active, whoever started it. **[V]**
   - The chain is `ActivityClientController.stopLocalVoiceInteraction` (lines 1657-1660, no token validation) → `VoiceInteractionManagerService` (VIMS) `stopLocalVoiceInteraction` (698-707) → `mImpl.finishLocked(token, true)`.
   - In `VoiceInteractionManagerServiceImpl.finishLocked` (649-656), the token comparison is skipped when `finishTask` is true. The code is identical on 15, 16 and 17.
   - It then calls `cancelLocked`, which hides the session, calls `session.destroy()` and `finishVoiceTask`, and unbinds.
   - This use is documented only for a session we started ourselves with `startLocalVoiceInteraction`. Using it on a power-button session relies on that missing check, which may be patched. **[I]**
   - Whether Claude actually stops listening depends on whether its voice mode runs inside its session or in a separate activity or service. **[U]**
2. **On Android 17, with this app's targetSdk 37, audio focus has a stricter requirement.** A focus request needs `PROCESS_CAPABILITY_FOREGROUND_AUDIO_CONTROL` (shown as `A` in dumpsys). A foreground-type process state is no longer enough. Details in Q1. **[V]**
3. **Requesting `AUDIOFOCUS_GAIN` permanently removes Claude's transient focus.** It also removes the user's paused music app from the focus stack, so music will not resume on its own. **[V]**

### Q1. Android 15+ audio-focus restriction

**Where it is enforced.**
- `AudioService.requestAudioFocus` calls `HardeningEnforcer.blockFocusMethod`. A block returns `AUDIOFOCUS_REQUEST_FAILED`. **[V]**
- That method checks the app-op `OP_TAKE_AUDIO_FOCUS` in foreground mode (`AppOpsUidStateTrackerImpl.evalModeInternal`, lines 144-164). **[V]**
- The Android 15 behavior-changes page says: "must be the top app or running a foreground service." **[D]**

**Exemptions that apply on every version** (`evalModeInternal`):
- one of our app widgets is visible;
- `isPendingTopUid` (an activity launch is in progress);
- `isTempAllowlistedForFgsWhileInUse` (a temporary "while-in-use" grant; see Q3).

Callers holding `MODIFY_AUDIO_SETTINGS_PRIVILEGED`, `MODIFY_AUDIO_ROUTING` or a uid below 10000 bypass the check; Android 17 adds `MODIFY_PHONE_STATE`. **[V]**

**Rule by Android version:**

| Version | Rule | Qualifying process states | Evidence |
|---|---|---|---|
| 15 initial and QPR1 | Process must hold the audio-control capability | TOP and PERSISTENT get every capability. A foreground service (FGS) of any type gets it only if it was started with while-in-use rights. BOUND_TOP and an FGS state reached by binding get nothing. Bindings pass it on only with `BIND_INCLUDE_CAPABILITIES`. | `ro_foreground_audio_control` is ENABLED in release config ap3a. `getOpCapability` maps the op to the capability. `OomAdjuster` lines 2305-2316 and `getDefaultCapability`. **[V]** |
| 15 QPR2, 16, 16 QPR2 | Process-state rule | PERSISTENT, TOP, BOUND_TOP, FGS, BOUND_FGS are allowed. IMPORTANT_FOREGROUND (for example, only a SYSTEM_ALERT_WINDOW (SAW) overlay window) and TOP_SLEEPING are denied. Apps targeting below 35 are never blocked. | The capability mapping is removed. `AppOpsUidStateTracker.processStateToUidState`; the threshold is `UID_STATE_MAX_LAST_NON_RESTRICTED`. A16's stricter "full" check runs only after a privileged `setEnableHardening(true)` call (default off). **[V]** |
| 17, targetSdk 37 | Process-state rule **and** the capability (`OP_CONTROL_AUDIO`) | The strict level is applied unless the app holds `BLUETOOTH_CONNECT` (then only the process-state rule applies) or uses USAGE_ALARM with exact-alarm permission. | `HardeningEnforcer` lines 405-470. Release config cp2a (SDK 37.0, REL) sets `hardening_partial`, `hardening_strict` and `hardening_bfgs` to ENABLED, READ_ONLY. **[V]** OEM builds may differ. **[I]** |

**How a process gets the capability on Android 17** (`CapabilityController`):
- TOP gets every capability.
- An FGS gives it only if it was started with while-in-use rights (`isFgsAllowedWiuForCapabilities`).
- A service binding always passes on whatever the client holds (`evaluateAudioPolicy`; `OomAdjusterImpl` line 1927).
- It is stripped if the final process state is worse than BOUND_FGS (`OomAdjusterImpl` lines 2234-2239). **[V]**

**When the state drops,** app-ops keep the old value for 5 s after leaving TOP or FGS, and for 1 s otherwise (`AppOpsService` settle times). **[V]**

**Is a process that is only bound by Android Auto (AA) enough?**
- On 15 initial: no, unless AA binds with `BIND_INCLUDE_CAPABILITIES`. **[V/U]**
- On 15 QPR2 and 16: yes, if AA's host process is FGS or TOP. A bound service inherits an FGS client's process state unchanged (`OomAdjuster` lines 3004-3066). **[V]** AA's actual process state is **[U]**.
- On 17: yes only if AA's host itself holds the capability. **[U]**

**Does a running `shortService` FGS qualify?**
- Its process state is FGS until 5 s after its timeout (`"fg-service-short"`). **[V]**
- That is enough on 15 QPR2 and 16.
- On 15 and 17-strict it qualifies only if started with while-in-use rights. **[V]**

**Does a resumed, top activity of ours (launched through the SAW background-launch exemption) qualify?**
- Yes, while some display is awake. **[V]**
- When no display is awake, the top process state becomes `TOP_SLEEPING` (`ActivityTaskManagerService.sleepIfNeededLocked`, lines 5787-5796). That is denied on every version. **[V]**
- Whether AA's projected display counts as "awake" while the phone is locked is **[U]**.

### Q2. Focus loss when we request GAIN

**Claude does not get focus back.**
- `FocusRequester.focusLossForGainRequest(GAIN)` (line 317) returns `AUDIOFOCUS_LOSS` whatever the loser's earlier state.
- `handleFocusLossFromGain` (line 360) marks that loss as definitive.
- `propagateFocusLossFromGain_syncAf` (line 660) then removes the loser from the focus stack, so it does not regain focus when we abandon. **[V]**
- This also hits the user's paused music app. **[V]**
- GAIN_TRANSIENT or TRANSIENT_EXCLUSIVE would only give Claude `LOSS_TRANSIENT`, and it would get focus back. **[V]**

**When our request can fail:**
- the hardening check (Q1);
- `canReassignAudioFocus` is false, meaning a locked owner is on top of the stack. That is a Telecom ring or call (15 and 16 test the `IN_VOICE_COMM_FOCUS_ID` client id or the lock flag; 17 tests the lock flag). The result is FAILED, or DELAYED with `DELAY_OK`;
- an external focus policy registered by a privileged app (as on Automotive OS);
- 17's focus isolation (privileged);
- more than 100 stack entries, or a dead binder. **[V]**

**What does not cause failure:**
- `MODE_IN_COMMUNICATION` set by a VoIP app. No such check exists in `MediaFocusControl`. **[V]**
- Fading. It only delays the loser's LOSS callback by 2000 ms. It applies only when the loser's players are MEDIA or GAME usage and not speech, our request is not CONTENT_TYPE_SPEECH, and the loser lacks `PAUSES_ON_DUCKABLE_LOSS` (`FadeOutManager.canCauseFadeOut`, `FadeConfigurations`). **[V]**

**Which attributes to use.** I recommend `USAGE_ASSISTANT` with `CONTENT_TYPE_SPEECH`. Speech content skips fading, so Claude gets LOSS immediately. USAGE_ASSISTANT is a public, non-system usage. A GAIN request is otherwise usage-agnostic on a phone, so USAGE_MEDIA works too. **[V/I]** How AA maps usages to car audio streams is **[U]**.

**Caveat:** audio focus does not affect recording. Whether Claude stops listening on LOSS is **[U]**.

### Q3. FGS temp allowlist from media session callbacks

**Which commands.** These `MediaSessionRecord` controller-side calls all call `MediaSessionService.tempAllowlistTargetPkgIfPossible` (lines 891-929): play, pause, stop, prepare*, playFrom*, skipToTrack, next, previous, fastForward, rewind, seekTo, rate, setPlaybackSpeed, sendCommand, sendCustomAction, adjustVolume, setVolumeTo and sendMediaButton. **[V]**

**Conditions on the controller (for example, Android Auto):**
- Its uid must differ from ours.
- If the controller itself passes the while-in-use check (TOP, visible, background-activity-start privilege or permission, system uid, and so on), we get the while-in-use grant for 10 s. That grant also satisfies the audio-focus exemption in Q1.
- If the controller passes the while-in-use check or could start an FGS itself, we are added to the FGS temp allowlist for 10 s. Both durations are `MediaSessionDeviceConfig` defaults. **[V]**
- The logcat line `MediaSessionService: tempAllowlistTargetPkgIfPossible ... [WIU] [FGS]` shows which grants were given. Whether AA's host gets them is **[U]**.

**Media-button events:**
- Hardware keys go through `PhoneWindowManager` line 5186 (`sendMediaButtonEvent(event, true)`) and are dispatched as system, so both grants apply. **[V]**
- An app calling `dispatchMediaKeyEvent` is the caller itself, so the conditions above apply to it.
- With no session, `MediaButtonReceiverHolder.send` grants an unconditional 10 s FGS allowlist and background activity start. **[V]**
- MediaBrowserService `onGetRoot`/`onLoadChildren` grant nothing. **[I]**

### Q4. Starting an FGS from a Car App Library click

**Documentation.** No exemption is documented for car apps. The `CarAppService` javadoc says the app on the car display is "not consider[ed] ... in the foreground" for location, and recommends an FGS running in the same process. **[D]**

**What the code allows** (`ActiveServices`):
- (a) A non-short FGS client's binding passes on the capability to start FGS from the background. With that, any of our processes at BOUND_FGS or better can start an FGS (line 9524). **[V]**
- (b) `REASON_FGS_BINDING`: any non-persistent client bound to us that could itself start an FGS (`canBindingClientStartFgsLocked`). **[V]**
- (c) A 10 s grace period after any of our activities started or finished. This also grants while-in-use rights (`BackgroundLaunchProcessController`, `ACTIVITY_BG_START_GRACE_PERIOD_MS` = 10 s). **[V]**
- (d) SAW only with a visible `TYPE_APPLICATION_OVERLAY` window when targeting 35 or higher (lines 9573-9579). **[V/D]**
- (e) The user's battery-optimization exemption. **[D]**

Click callbacks from the host get no temp allowlist. An FGS started through (a) or (b) has no while-in-use rights, which matters for audio focus on 15 and 17. **[V]** AA's host process state and bind flags are **[U]**.

### Q5. `shortService`

- Requirements: `foregroundServiceType="shortService"` plus `FOREGROUND_SERVICE`. No type-specific permission. Not sticky. **[D]**
- Timeout: 3 min from `startForeground`, then `onTimeout`. The process state drops 5 s later and the app gets an ANR 10 s after that (`ActivityManagerConstants` lines 1064, 1077, 1128). **[V]**
- Background start: the same rules as any FGS. A short FGS does not grant the capability to start other FGS from the background. **[D/V]**
- It must be started, not just bound; otherwise `StartForegroundCalledOnStoppedServiceException`. Changing another type to short is always allowed (`ActiveServices` lines 2425-2453). **[V]**

### Q6. Hiding the default assistant's overlay

**What hides it.**
- VIMS listens for `ACTION_CLOSE_SYSTEM_DIALOGS` and calls `session.closeSystemDialogs()`, except for the reasons "voiceinteraction", "dream" and "assist" (`VoiceInteractionManagerServiceImpl` lines 164-181).
- The default `VoiceInteractionSession.onCloseSystemDialogs()` calls `hide()`, but Claude can override it. **[V]**
- The home key triggers this path (`PhoneWindowManager.startDockOrHome` sends "homekey"). **[V]**
- `onLockscreenShown()` also defaults to `hide()`. **[V]**

**An app's own startActivity does not.** No close-system-dialogs call appears in `ActivityStarter`, `ActivityTaskSupervisor` or `RootWindowContainer` for an app-initiated start, including the HOME intent. **[V]** The overlay is probably not hidden by the framework. **[I]**

**An app targeting 31+ cannot close system dialogs. Confirmed.**
- `checkCanCloseSystemDialogs` throws a SecurityException (`LOCK_DOWN_CLOSE_SYSTEM_DIALOGS`) unless the caller holds the signature permission `BROADCAST_CLOSE_SYSTEM_DIALOGS` or is instrumented.
- The notification-token route is also refused for targetSdk ≥ 31 (`NotificationManagerService.canCloseSystemDialogs`, line 16428).
- `hideCurrentSession` requires `ACCESS_VOICE_INTERACTION_SERVICE`. **[V]**

**Other relevant checks.**
- `startLocalVoiceInteraction` requires our activity to be the focused top activity; otherwise it throws a SecurityException (lines 1637-1639). **[V]**
- See the first finding above for `stopLocalVoiceInteraction`.

### Q7. Observing other apps' audio

**Playback.**
- With `javap` on android-37, `AudioPlaybackConfiguration` exposes only `getAudioAttributes()` and `getAudioDeviceInfo()`. `isActive()` is @SystemApi, not public. **[V]**
- Apps without `MODIFY_AUDIO_ROUTING` receive only active configurations: started and not muted. Paused, idle and stopped players are excluded.
- Each entry is anonymized. Usage, content type and flags are kept. uid and pid are -1, the player type is unknown, and the device is null (`PlaybackActivityMonitor` lines 778-822 and 1076-1085; `anonymizedCopy`). **[V]**

**Recording.** `getActiveRecordingConfigurations` and `AudioRecordingCallback` return all apps' active recordings, anonymized (uid -1, empty package). The capture source, session id, formats and `isClientSilenced` are kept (`RecordingActivityMonitor` lines 292-301 and 370-385). **[V]**

**Is a quiet-timeout heuristic feasible?**
- "Some app has the mic open" can be detected reliably, and that app is almost certainly Claude. **[I]**
- "Claude is not speaking" cannot be detected reliably: a continuous WebRTC or AAudio stream stays active through silence. **[I]**
- `AudioManager.getMode()` and the mode-changed listener are public extra signals. **[V/I]**

### Q8. `dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY)`

**The path.** `AudioManager.dispatchMediaKeyEvent` → `MediaCommunicationManager` (as a normal app, not system) → `MediaSessionService.dispatchMediaKeyEvent` (line 1981) with our identity. **[V]** The receiver is chosen in this order:
1. The global-priority session. If one is active, non-system callers are refused.
2. A system key listener.
3. An OEM custom dispatcher.
4. The "media button session" (`MediaSessionStack.updateMediaButtonSessionIfNeeded`, lines 196-274):
   - It walks uids by most recent start of active playback. Any usage counts except notification, ringtone, alarm and notification-event.
   - It picks the first uid that has a session; inactive sessions are not excluded.
5. If no app has a session, the last media-button receiver PendingIntent. **[V]**

**Caveats.**
- If Claude has a session and spoke last, Claude receives PLAY. The same happens to us if we played audio last. Claude having a session is **[U]**.
- The music app gets the FGS and while-in-use temp grants only if we pass those checks at dispatch time (Q3). **[V]**

### Recommendations, most reliable first

1. **"End" from the car: one trampoline activity, then a short FGS.**
   - Trigger: a MessageTemplate action, or the media tile's `onPause`/`onStop`/custom "END" action, which also covers steering-wheel pause.
   - Launch a translucent `EndClaudeActivity` through the SAW exemption onto DEFAULT_DISPLAY.
   - In `onCreate`, call `stopLocalVoiceInteraction()` first.
   - While it is TOP, or within the 10 s grace, start the `shortService` FGS and call `startForeground`. That start comes with while-in-use rights, so focus works on 15 through 17-strict.
   - `requestAudioFocus(GAIN)` with ASSISTANT/SPEECH attributes and no `DELAY_OK`.
   - Abandon after about 300 to 500 ms.
   - If music was playing before Claude woke, dispatch PLAY down and up, and do not play audio from our own session.
   - Stop the service and finish the activity.
   - Where possible, wake Claude with `startLocalVoiceInteraction` so that stopping it is the documented use.
2. **Confirm the result.** After 1 to 2 s, check `getActiveRecordingConfigurations()`. If a recording we don't own is still active, show "Claude may still be listening" in the car with an option to open Claude. Optionally launch HOME as a secondary push, which helps only if Claude runs voice mode in an activity. **[I]**
3. **Automatic end.** Use the recording callback for session start and stop. End automatically when the mic stays open but no new playback with ASSISTANT, VOICE_COMMUNICATION or speech usage starts for N seconds (for example 45 to 60). Add a hard cap of around 10 minutes. **[I]**
4. **Optional hardening on Android 17.** A granted `BLUETOOTH_CONNECT` permission drops focus enforcement to the process-state level (verified). An overlay window or the battery-optimization exemption makes an FGS start possible but gives no while-in-use rights.
5. **Not possible:** `ACTION_CLOSE_SYSTEM_DIALOGS` or `closeSystemDialogs`, `hideCurrentSession`.

**Check these on a device before relying on them:**
- `adb shell dumpsys activity processes ai.langguard.claudeauto`: process state and capability letters (F = start FGS from background, A = audio control) while AA is idle.
- `adb logcat -s MediaSessionService:I` for the `[WIU][FGS]` grants after an AA tap.
- `adb shell dumpsys audio` for "Hardening enforcement" and the focus stack.
- `adb shell dumpsys voiceinteraction` for the active session and `supportsLocalInteraction`.
- `adb shell dumpsys media_session` for "Media button session is …".

Web sources: [Android 15 behavior changes](https://developer.android.com/about/versions/15/behavior-changes-15), [FGS background-start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start), [FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types), [Sharing audio input](https://developer.android.com/media/platform/sharing-audio-input), [CarAppService reference](https://developer.android.com/reference/androidx/car/app/CarAppService), [Car App Library guide](https://developer.android.com/training/cars/apps).

### Q1. Car App Library 1.8.0-rc01: MessageTemplate, Header, refresh

The 1.8.0-rc01 AAR has no sources jar, so its classes were decompiled with javap and compared with javadoc from androidx-main sources. androidx-main is newer than rc01: its Header has subtitle and background, which rc01 does not.

**MessageTemplate body actions (`addAction`)**
- **Max actions:** 2.
  - Evidence: `MessageTemplate$Builder.addAction` validates with `ActionsConstraints.ACTIONS_CONSTRAINTS_BODY_WITH_PRIMARY_ACTION`. In the `ActionsConstraints` static init, that constraint copies CONSERVATIVE (`setMaxActions(2)`).
  - Confidence: verified-in-source (rc01 bytecode).
- **Both can have custom titles:** yes. `setMaxCustomTitles(2)` is set.
  - Title spans: `setTitleTextConstraints(COLOR_ONLY)`, so only `ForegroundCarColorSpan` is allowed.
  - Icons are not required (`requireActionIcons` is not set).
  - The javadoc says: "This template allows up to 2 Actions in its body. Each action's title color can be customized with ForegroundCarColorSpan."
  - Confidence: verified-in-source.
- **Primary:** one action may carry `FLAG_PRIMARY` (`setMaxPrimaryActions(1)`).
  - A second one throws "Action list exceeded max number of 1 primary actions".
  - `FLAG_PRIMARY` is `@RequiresCarApi(4)`.
  - `restrictBackgroundColorToPrimaryAction` is not set on this constraint, so the library does not reject a background color on either action.
  - Confidence: verified-in-source.
- **Other checks:** `Action.Builder.build()` requires an icon or a title on a custom action. The template must have a non-empty message ("Message cannot be empty"). Confidence: verified-in-source.

**Header**
- **Start action:** `Header.Builder.setStartHeaderAction` validates with `ACTIONS_CONSTRAINTS_HEADER`: max 1 action, icons required, and no click listener on custom actions. In practice only `Action.APP_ICON` or `Action.BACK` work (javadoc: "Only one of APP_ICON or BACK is supported"). Confidence: verified-in-source.
- **End actions:** in rc01 the library does not validate them at all.
  - `Header.Builder.addEndHeaderAction` just does `list.add`, and `Header.build()` only checks that a title or start action exists.
  - `MessageTemplate.Builder.setHeader` copies the end actions into the deprecated `mActionStrip` through `ActionStrip.Builder.addAction`. That step only rejects duplicate non-custom action types and requires plain-text titles (`CarTextConstraints.CONSERVATIVE`, no spans).
  - It does not apply `ACTIONS_CONSTRAINTS_SIMPLE`, which the deprecated `setActionStrip` does apply.
  - Confidence: verified-in-source.
- **Safe limit for end actions:** treat it as max 2 actions, at most 1 with a title, with background color only on the primary one.
  - This matches `ACTIONS_CONSTRAINTS_SIMPLE` (`maxActions 2`, `maxCustomTitles 1`, `TEXT_ONLY` titles, `restrictBackgroundColorToPrimaryAction`).
  - The `setActionStrip` javadoc says "up to 2 Actions… one of them can contain a title".
  - Hosts below Car API 7 receive the end actions as this action strip; Header is `@RequiresCarApi(7)`.
  - What the host enforces for Header end actions is unknown. Header javadoc: "In a Non-map screen (eg. MessageTemplate), actions appear as is… A background color is allowed on the primary action."
  - Confidence: documented (javadoc) plus inferred.
- **Title and icon together:** allowed on one Action. Only `APP_ICON`, `BACK` and `COMPOSE_MESSAGE` (title) and `MEDIA_PLAYBACK` forbid them. Confidence: verified-in-source (`Action.Builder.build`).
- **ParkedOnlyOnClickListener:** no constraint forbids it in the header or body.
  - `OnClickDelegateImpl.create` only records `instanceof ParkedOnlyOnClickListener` as `mIsParkedOnly`, and the host enforces it.
  - While driving, the host does not run it and shows a "parked only" message.
  - So it must **not** be used for "End Claude", or the driver cannot end the session while moving.
  - Its javadoc says actions that "direct the users to their phones must only execute while parked". This is a possible Play-policy concern for the wake action, not for End.
  - Confidence: verified-in-source plus documented.

**Refresh (does not use up the 5-template quota)**
- **MessageTemplate rule:** "this template is considered a refresh of a previous one if the title and messages have not changed."
  - Source: MessageTemplate class javadoc, androidx-main `MessageTemplate.java`.
  - So changing action titles, colors or flags, or adding and removing an action, still counts as a refresh. Changing the message text or the title does not, and uses a quota step.
  - Confidence: documented.
- **Who decides:** the host. `TemplateWrapper` has `setRefresh` / `isRefresh`, and `Screen.getTemplateWrapper` only reuses the template id when `mUseLastTemplateId` is set. No refresh logic exists in the library. Confidence: verified-in-source.
- **Quota rules** (https://developer.android.com/training/cars/apps/library/template-restrictions):
  - The limit is 5 templates per task, and MessageTemplate is an allowed final template.
  - Running out of quota means "the host displays an error message… before closing the app".
  - Popping back gives quota back.
  - Launching the app from the launcher or a notification resets the quota.
  - Confidence: documented.

### Q2. Android Auto media apps (framework MediaSession)

- **Which buttons are shown:** controls come from the enabled actions. Required actions are `ACTION_PLAY`, `ACTION_PAUSE`, `ACTION_STOP`, `ACTION_PLAY_FROM_MEDIA_ID` and `ACTION_PLAY_FROM_SEARCH`. "When users click these buttons, the system invokes the corresponding callback."
  - Source: https://developer.android.com/training/cars/media/enable-playback. Confidence: documented.
- **Pause vs stop, and the callback.** In AOSP car-media-common `PlaybackViewModel.getMainAction()`:
  - With `STATE_PLAYING` (or buffering, connecting and similar), the main button is PAUSE if `ACTION_PAUSE` or `ACTION_PLAY_PAUSE` is set, otherwise STOP if `ACTION_STOP` is set, otherwise disabled.
  - The PAUSE button calls `mMediaController.getTransportControls().pause()`, which reaches `MediaSession.Callback.onPause`.
  - Controls are only valid when the state is not `STATE_NONE` and there is metadata or a main action.
  - This is verified-in-source for the AAOS reference media center. The Android Auto projection app (Gearhead) is closed source, so for AA it is inferred to behave the same.
- **Custom actions:**
  - `PlaybackState.CustomAction.Builder` throws if the action, name or icon resource id is empty or 0 (verified-in-source, AOSP `PlaybackState.java`).
  - Icons "must be vector drawables", and actions go into the transport bar if space permits, otherwise into Overflow, in the order you add them. The skip-prev/next slots can be reserved. Source: enable-playback page (documented).
  - Design guide on counts: up to 9 actions in the playback card, overflow when there are more than 5, and "up to 4 secondary custom actions". Source: https://developers.google.com/cars/design/android-auto/apps/playback-view.
  - The guide also says "Provide up to 6 custom actions (or up to 8, if not using Next and Previous)". Source: https://developers.google.com/cars/design/create-apps/media-apps/customize-playback-controls.
  - The two pages are slightly inconsistent. Confidence: documented.
- **Steering-wheel key:** Android Auto delivers steering-wheel presses as KeyEvents to the session's `onMediaButtonEvent`.
  - Example from VLC: `deviceId=0`, `flags=0x4`; a long press has `flags=0x84` and `repeatCount=1`. Source: https://mailman.videolan.org/pipermail/android/2020-November/019144.html.
  - Confidence: documented by a third party (2020).
- **Default media-key handling** (AOSP `MediaSession.Callback.onMediaButtonEvent`; verified-in-source):
  - `PLAY_PAUSE` and `HEADSETHOOK` are held for `ViewConfiguration.getDoubleTapTimeout()`. A single tap calls `onPause()` when the state is `STATE_PLAYING` and pause is supported, otherwise `onPlay()`.
  - A double tap calls `onSkipToNext()` if supported.
  - `MEDIA_PAUSE` calls `onPause` and `MEDIA_STOP` calls `onStop`, each only if that action bit is set.
- **Media-key routing on the phone itself** (Bluetooth, or if AA uses global dispatch) is not "whichever session says it is playing":
  - `MediaSessionStack.updateMediaButtonSessionIfNeeded` takes the uids that most recently **played audio** (`AudioPlayerStateMonitor.getSortedAudioPlaybackClientUids`, any active player) and skips apps that have no media session.
  - So a session that reports `STATE_PLAYING` but never outputs audio never becomes the media-button session.
  - Playing even a short silent AudioTrack would put our uid at the top.
  - Confidence: verified-in-source (AOSP main). Whether AA sends keys directly to its selected source's controller or through global dispatch is unknown.
- **Gotchas with fake `STATE_PLAYING`:**
  - Docs: do not autoplay on connect. Quality guideline MA-1: "must not autoplay on startup or without user initiated action" (documented).
  - I found no documented rule that AA requires audio focus or switches source automatically (unknown).
  - When the user picks another media app in AA, our session likely gets `onPause`/`onStop` (inferred). This must not trigger "End Claude" unless a Claude session is flagged active. `MediaSession.getCurrentControllerInfo().getPackageName()` (public, checked with javap) can identify the caller.
- **Dashboard (Coolwalk) card:**
  - It shows AA's current media source with Play/Pause plus Previous/Next. Custom actions are mostly not on the card.
  - A redesign that adds like/shuffle/repeat depending on app and screen size is reported as still in testing, and a beta adds swipeable multiple media cards (Android Authority / autoevolution reports, found through search).
  - So our pause button very likely shows on the card when `STATE_PLAYING` and `ACTION_PAUSE` are set; a custom "End" icon likely does not.
  - Confidence: inferred / reported.

### Q3. Official Claude Android app voice mode (public information)

- **How it ends:** "Claude will remain in voice mode until you click the 'Stop' button in the lower right corner." There is no auto-timeout and no documented voice command to end it. Engadget agrees: "remain in voice mode until you tap Stop".
  - Sources: https://support.claude.com/en/articles/11101966-use-voice-mode, https://www.engadget.com/2231293/how-to-use-claude-voice-mode/.
  - Confidence: documented. Whether saying "goodbye" ends it is unknown; I found no source.
- **Continuous listening:** hands-free is the default: "Claude listens continuously and responds to natural pauses". Push-to-talk is optional, and voice mode is beta. Source: the same help article. Confidence: documented.
- **Behavior when another app takes audio focus, in the background, or with the screen locked:** not documented anywhere I found.
  - I did not find the phrase "Paused while another app is using audio" in any public source.
  - Confidence: unknown.
- **Claude's internals** (does it have a MediaSession, a microphone foreground service, or a notification with an End action?): unknown.
  - The help article does not cover this, and searches found nothing.
  - My attempt to fetch the APK for manifest inspection was blocked by Cloudflare (apkpure/apkmirror returned 403).
- **Default assistant:**
  - Reviews confirm Claude appears in Settings > Default apps > Digital assistant, and that a long power-button press "fires up Claude instantly… jump straight into a hands-free conversation" (https://www.androidpolice.com/switched-from-gemini-to-claude-for-month-on-android-have-clear-verdict/).
  - MakeUseOf found Claude "couldn't use the lock screen at all" (https://www.makeuseof.com/gave-chatgpt-claude-gemini-perplexity-same-android-chores-who-deserves-power-button/).
  - A user report says the assistant role is lost after updates (https://github.com/anthropics/claude-code/issues/41696).
  - Anthropic has no help article on assistant or overlay behavior.
  - Confidence: reported.
- **Cars:** there is no Android Auto support. Claude for CarPlay arrived in September 2026 with in-app controls to "mute and unmute, and end and resume conversations" and no wake word (https://www.macrumors.com/2026/09/04/anthropics-claude-is-coming-to-carplay/). Confidence: documented by press.

### Q4. Public reports of ending a third-party assistant's voice mode from a car

- No reports found for Claude, ChatGPT or Perplexity on **Android Auto**. ChatGPT on Android Auto is only a feature request (https://community.openai.com/t/feature-request-make-chatgpt-a-native-voice-assistant-on-android-and-android-auto/1402532).
- On CarPlay, both ChatGPT and Claude end voice sessions with an on-screen End/Mute control inside their own CarPlay app (alternativeto.net, MacRumors). Nobody reports using steering-wheel buttons to end them.
- For comparison, Google's own Gemini Live on Android Auto: "to stop your Live conversation, say 'Stop.' For now, you can only start and stop Live with your voice" (https://support.google.com/gemini/answer/16735982). Android Authority found voice-stop unreliable and a "Stop" button on screen.
- Overall: nothing public shows a working way to end a third-party assistant from AA. Confidence: unknown / not found.

### Recommendations for Claude Voice, most reliable first

1. **Car App MessageTemplate** (best tap target):
   - Two body actions: "Talk to Claude" (`FLAG_PRIMARY`) and "End Claude", both with a plain `OnClickListener`, never ParkedOnly.
   - Keep the title and message text constant and show state only through action titles and colors. Those changes count as refreshes; changing the message uses a quota step and the host closes the app after 5.
   - Optionally add one icon-only end header action as well (at most 2, at most 1 titled).
2. **One shared `endClaude()` routine** that only uses cooperative steps:
   - Stop our own local voice interaction if we started one (`stopLocalVoiceInteraction`).
   - Request audio focus (`AUDIOFOCUS_GAIN`, our own usage) and keep it briefly.
   - Launch HOME with `setLaunchDisplayId(DEFAULT_DISPLAY)`.
   - Then confirm through `AudioManager.getActiveRecordingConfigurations()` / `registerAudioRecordingCallback`. Non-privileged apps get all active capture configs, anonymized (verified: AOSP `RecordingActivityMonitor.getActiveRecordingConfigurations` → `anonymizeForPublicConsumption`). You can see `getClientAudioSource()` and `isClientSilenced()`, but not the uid.
   - Report "Claude still listening" on the car screen if the capture persists.
   - Whether Claude actually stops on focus loss or when moved to the background is **unverified**. Test on device with `adb shell dumpsys audio` (focus stack, recorders), `dumpsys media_session` and `dumpsys activity services com.anthropic.claude`.
3. **Media tile:**
   - While a Claude session is flagged active, report `STATE_PLAYING` with `ACTION_PAUSE | ACTION_PLAY_PAUSE | ACTION_STOP | ACTION_PLAY`, metadata such as "Claude listening — tap pause to end", and a CustomAction "End" with a vector icon.
   - Route `onPause`, `onStop`, `onCustomAction` and an overridden `onMediaButtonEvent` (handle `PLAY_PAUSE`, `PAUSE`, `STOP`, `HEADSETHOOK`, and long-press, which comes with `repeatCount>0`) to `endClaude()`, then set `STATE_PAUSED`.
   - Only act when a session is flagged active, so switching AA to another media app does not end anything unexpectedly. Check `getCurrentControllerInfo()` if needed.
   - The single-tap key path has a double-tap delay (`getDoubleTapTimeout()`). Do not set `ACTION_SKIP_TO_NEXT`, or a double press goes to `onSkipToNext` instead of pausing.
4. **Steering wheel when AA routes keys globally, or over Bluetooth only:** play about 200 ms of silent AudioTrack (`USAGE_MEDIA`) when the session starts. The AOSP logic makes our session the media-button session (verified), unless Claude itself has a media session and plays audio later, which is unknown. This is a workaround and conflicts with the spirit of MA-1, so only do it after a user action.
5. **Automatic end:**
   - Use `registerAudioRecordingCallback` plus `registerAudioPlaybackCallback` (public, anonymized; playback exposes `getAudioAttributes().getUsage()`).
   - Rules: if a voice capture has been active with no assistant/media playback for N seconds (idle), or a hard maximum session time has passed, run `endClaude()`. Clear the "active" flag when the capture disappears.
   - First log the real configs on device to learn Claude's capture source and playback usage; these are unknown.
6. **Conditional, for the user to decide:** if on-device `dumpsys` shows Claude exposes a MediaSession or an ongoing notification with a Stop/End action, a NotificationListener (granted by the user) plus `MediaSessionManager.getActiveSessions()` → `transportControls.stop()` would end it through Claude's own public surface. It is public API but needs notification access, and it is borderline under your "cooperative only" rule. Nothing public confirms Claude has such a session or action.
