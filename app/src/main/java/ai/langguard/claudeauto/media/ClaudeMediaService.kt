package ai.langguard.claudeauto.media

import ai.langguard.claudeauto.ClaudeAutoApp
import ai.langguard.claudeauto.R
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import ai.langguard.claudeauto.assistant.ClaudeEnder
import ai.langguard.claudeauto.assistant.ClaudeSession
import ai.langguard.claudeauto.assistant.WakeMessages
import ai.langguard.claudeauto.assistant.WakeReporter
import ai.langguard.claudeauto.assistant.WakeState
import ai.langguard.claudeauto.assistant.WakeStatus
import ai.langguard.claudeauto.ui.MainActivity
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser.MediaItem
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.SystemClock
import android.service.media.MediaBrowserService
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * "Claude Voice" in Android Auto's app launcher, presented as a media app because Android Auto's
 * "Unknown sources" setting lets sideloaded media apps run (template apps need Google Play).
 *
 * It never plays audio. Tapping "Talk to Claude" wakes Claude on the phone; Claude's own voice
 * reaches the car speakers through Android Auto's normal phone-audio routing. While Claude has the
 * conversation, the player shows as playing, so its pause button (and the steering-wheel play/pause
 * button) ends Claude; an "End Claude" button is always there too.
 *
 * Built on the framework MediaBrowserService/MediaSession (no player needed; androidx.media is
 * deprecated).
 */
class ClaudeMediaService : MediaBrowserService() {
    private lateinit var session: MediaSession
    private lateinit var callers: TrustedCallers
    private val scope = MainScope()
    private val settings by lazy { ClaudeAutoApp.from(this).settings }
    private val createdAt = SystemClock.elapsedRealtime()
    private var shown = WakeStatus(WakeState.IDLE)
    private val art: Bitmap by lazy {
        ContextCompat.getDrawable(this, R.drawable.ic_talk_art)!!.toBitmap(ART_SIZE, ART_SIZE)
    }

    override fun onCreate() {
        super.onCreate()
        callers = TrustedCallers(this)
        session = MediaSession(this, "ClaudeVoice").apply {
            setCallback(callback)
            isActive = true
        }
        sessionToken = session.sessionToken
        show(WakeStatus(WakeState.IDLE))
        // Only this drive's results: never replay an old error when Android Auto reconnects.
        scope.launch { WakeReporter.status.filter { it.at >= createdAt }.collect(::show) }
        // The play-button option changes which buttons the car shows, and so does Claude having the
        // conversation (or not) any more.
        scope.launch { settings.playButtonWakesFlow.drop(1).collect { show(shown) } }
        scope.launch { ClaudeSession.active.drop(1).collect { show(shown) } }
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        if (!callers.isTrusted(clientPackageName, clientUid)) {
            Log.i(TAG, "Refusing media browser connection from $clientPackageName")
            return null
        }
        // System media resumption connects with EXTRA_RECENT and then presses play, which must not
        // wake Claude at random. There is nothing to resume, so decline it.
        if (rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT) == true) return null
        val rootFlags = rootHints?.getInt(KEY_ROOT_CHILDREN_SUPPORTED_FLAGS, 0) ?: 0
        val playableAtRoot = (rootFlags and MediaItem.FLAG_PLAYABLE) != 0
        return BrowserRoot(if (playableAtRoot) ROOT_FLAT_ID else ROOT_ID, null)
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaItem>>) {
        val items = when (parentId) {
            // The host can show playable items at the top level: one tap to talk.
            ROOT_FLAT_ID, FOLDER_ID -> mutableListOf(talkItem())
            // Otherwise the top level must be browsable: one folder holding the talk item.
            ROOT_ID -> mutableListOf(folderItem())
            else -> mutableListOf()
        }
        result.sendResult(items)
    }

    private fun talkItem() = MediaItem(
        MediaDescription.Builder()
            .setMediaId(TALK_ID)
            .setTitle(getString(R.string.media_talk_title))
            .setSubtitle(getString(R.string.media_talk_subtitle))
            .setIconBitmap(art)
            .build(),
        MediaItem.FLAG_PLAYABLE,
    )

    private fun folderItem() = MediaItem(
        MediaDescription.Builder()
            .setMediaId(FOLDER_ID)
            .setTitle(getString(R.string.car_title))
            .setIconBitmap(art)
            .build(),
        MediaItem.FLAG_BROWSABLE,
    )

    private val callback = object : MediaSession.Callback() {
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            if (mediaId == TALK_ID) wake()
        }

        // "Hey Google, play Claude Voice" lands here.
        override fun onPlayFromSearch(query: String?, extras: Bundle?) = wake()

        // Android Auto may send "play" on its own (resuming at the start of a drive, steering-wheel
        // buttons), so the bare play button only wakes Claude if the user opted in.
        override fun onPlay() {
            // A second press of play/pause just after an end belongs to that end, not a new wake.
            if (settings.playButtonWakes && !ClaudeEnder.endedRecently()) wake()
        }

        override fun onPrepare() = Unit
        override fun onPrepareFromMediaId(mediaId: String?, extras: Bundle?) = Unit
        override fun onPrepareFromSearch(query: String?, extras: Bundle?) = Unit
        // Android Auto can also pause or stop on its own (switching to another media app, the car
        // turning off), so these only end Claude while Claude has the conversation.
        override fun onPause() = pauseOrStop()
        override fun onStop() = pauseOrStop()

        // The steering-wheel button: end Claude on the first press. The default handling waits to see
        // if a second press follows, and a double press would then do nothing at all. Presses just
        // after an end are absorbed, so they don't count as "play" and wake Claude again.
        override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
            val event = IntentCompat.getParcelableExtra(mediaButtonIntent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            val active = ClaudeSession.active.value
            if (event != null && event.keyCode in END_KEYS && (active || ClaudeEnder.endedRecently())) {
                if (active && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) pauseOrStop()
                return true
            }
            return super.onMediaButtonEvent(mediaButtonIntent)
        }

        override fun onCustomAction(action: String, extras: Bundle?) {
            if (action == ACTION_END && trustedCaller()) ClaudeEnder.end(this@ClaudeMediaService)
        }
    }

    private fun pauseOrStop() {
        if (!ClaudeSession.active.value) {
            // Leave an end's result showing; otherwise back to "Talk to Claude".
            if (!ClaudeEnder.endedRecently()) show(WakeStatus(WakeState.IDLE))
            return
        }
        if (trustedCaller()) ClaudeEnder.end(this, fromCarPause = true)
    }

    private fun wake() {
        if (trustedCaller()) ClaudeAssistant.wake(this)
    }

    /** The session token also reaches apps with notification access, so check every command too. */
    private fun trustedCaller(): Boolean {
        val caller = session.currentControllerInfo
        return callers.isTrusted(caller.packageName, caller.uid).also { trusted ->
            if (!trusted) Log.i(TAG, "Ignoring a command from ${caller.packageName}")
        }
    }

    /** Mirrors the wake result on Android Auto's player screen. */
    private fun show(reported: WakeStatus) {
        shown = reported
        val claudeActive = ClaudeSession.active.value
        // Once a message has settled, a conversation still going shows as "listening".
        val status = if (claudeActive && reported.state == WakeState.IDLE) WakeStatus(WakeState.LISTENING) else reported
        val detail = when {
            claudeActive && status.state.isHandedOff -> WakeMessages.detail(this, status) + " " + getString(R.string.media_pause_to_end)
            status.state != WakeState.IDLE -> WakeMessages.detail(this, status)
            settings.playButtonWakes -> getString(R.string.media_idle_play)
            else -> getString(R.string.media_idle_choose)
        }
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, TALK_ID)
                .putString(MediaMetadata.METADATA_KEY_TITLE, WakeMessages.title(this, status))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, detail)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                .build()
        )
        val state = PlaybackState.Builder()
            .setActions(actions(claudeActive))
            .addCustomAction(
                PlaybackState.CustomAction.Builder(ACTION_END, getString(R.string.media_end), R.drawable.ic_end).build()
            )
        if (claudeActive) {
            // Claude has the conversation: show a pause button, which ends it.
            state.setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
        } else if (status.state.isSetupProblem) {
            // Something to fix in setup: Android Auto shows the message and a button that opens setup.
            // It settles back to normal after a few seconds, so the next tap simply tries again.
            state.setState(PlaybackState.STATE_ERROR, 0, 0f)
                .setErrorMessage(WakeMessages.detail(this, status))
                .setExtras(Bundle().apply {
                    putString(KEY_ERROR_RESOLUTION_LABEL, getString(R.string.media_open_setup))
                    putParcelable(KEY_ERROR_RESOLUTION_INTENT, setupIntent())
                })
        } else {
            // One-off problems (locked phone, Claude didn't start) are shown in the title/subtitle,
            // not as a blocking error.
            state.setState(PlaybackState.STATE_STOPPED, 0, 0f)
        }
        session.setPlaybackState(state.build())
    }

    /** Advertise the play button only when it does something. */
    private fun actions(claudeActive: Boolean): Long {
        var actions = PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or PlaybackState.ACTION_PLAY_FROM_SEARCH or
            PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_STOP
        if (settings.playButtonWakes) actions = actions or PlaybackState.ACTION_PLAY
        // The steering-wheel play/pause button pauses (ends Claude) while playing.
        if (claudeActive) actions = actions or PlaybackState.ACTION_PLAY_PAUSE
        return actions
    }

    private fun setupIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    override fun onDestroy() {
        scope.cancel()
        session.release()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ClaudeMediaService"
        const val ROOT_ID = "root"
        const val ROOT_FLAT_ID = "root_flat"
        const val FOLDER_ID = "claude"
        const val TALK_ID = "talk_to_claude"
        const val ACTION_END = "ai.langguard.claudeauto.action.END"
        val END_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP,
        )
        const val ART_SIZE = 256

        // Keys shared with Android Auto (androidx.media.utils.MediaConstants values).
        const val KEY_ROOT_CHILDREN_SUPPORTED_FLAGS = "androidx.media.MediaBrowserCompat.Extras.KEY_ROOT_CHILDREN_SUPPORTED_FLAGS"
        const val KEY_ERROR_RESOLUTION_LABEL = "android.media.extras.ERROR_RESOLUTION_ACTION_LABEL"
        const val KEY_ERROR_RESOLUTION_INTENT = "android.media.extras.ERROR_RESOLUTION_ACTION_INTENT"
    }
}
