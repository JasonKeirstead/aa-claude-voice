package ai.langguard.claudeauto.assistant

/**
 * Decides, from what Android shows every app, whether a conversation with Claude is still going.
 * Claude Voice never records or plays audio itself, so after the hand-off:
 * - a microphone recording means Claude is listening;
 * - audio playing means Claude (or perhaps a navigation prompt) is speaking.
 *
 * Nothing can tell a driver who is talking from silence, so auto-end measures the time since Claude
 * last spoke or started listening for a new turn, and the choices are generous.
 *
 * Kept free of Android so the rules can be unit tested. Times are elapsedRealtime milliseconds.
 *
 * @param autoEndMs end the conversation once Claude has been listening this long with nothing
 *   playing; 0 turns this off.
 */
class ConversationTracker(private val startedAt: Long, private val autoEndMs: Long) {
    enum class Event {
        NONE,

        /** Nothing recording or playing for a while: Claude closed, or was closed on the phone. */
        OVER,

        /**
         * After [OVER], Claude started listening again (it was only thinking quietly). Sound alone
         * doesn't count: it may be a podcast or navigation, not Claude.
         */
        RESUMED,

        /** Still listening, but quiet for [autoEndMs]: time to end it. */
        AUTO_END,

        /** Stop following: over for good, or longer than anything we should follow. */
        GONE,
    }

    /** False between [Event.OVER] and [Event.RESUMED]. */
    var active = true
        private set

    private var lastActivityAt = startedAt
    private var lastSoundAt = startedAt
    private var overAt = 0L
    private var wasRecording = false

    fun update(now: Long, recording: Boolean, playing: Boolean): Event {
        // Claude starting to listen begins a turn: the quiet time counts from there.
        val startedListening = recording && !wasRecording
        wasRecording = recording
        if (now - startedAt >= MAX_MS) return Event.GONE
        if (!active) {
            return when {
                recording -> {
                    active = true
                    lastActivityAt = now
                    lastSoundAt = now
                    Event.RESUMED
                }
                now - overAt >= DORMANT_MS -> Event.GONE
                else -> Event.NONE
            }
        }
        if (recording || playing) lastActivityAt = now
        if (playing || startedListening) lastSoundAt = now
        return when {
            !recording && !playing && now - lastActivityAt >= OVER_AFTER_MS -> {
                active = false
                overAt = now
                Event.OVER
            }
            autoEndMs > 0 && recording && !playing && now - lastSoundAt >= autoEndMs -> Event.AUTO_END
            else -> Event.NONE
        }
    }

    companion object {
        /**
         * Long enough for Claude to start up and for short gaps while it thinks with the microphone
         * off, short enough that the car's player soon offers play again once Claude is gone. A
         * longer quiet think is caught by [DORMANT_MS]: the conversation resumes when Claude listens.
         */
        const val OVER_AFTER_MS = 12_000L

        /** After it seems over, keep watching this long in case Claude was only thinking quietly. */
        const val DORMANT_MS = 3 * 60_000L

        const val MAX_MS = 2 * 60 * 60_000L
    }
}
