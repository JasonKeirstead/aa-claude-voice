package ai.langguard.claudeauto.assistant

/**
 * Microphone recordings, as the audio session ids Android shows for every app's recordings
 * (anonymized otherwise). Comparing ids rather than counts means one recording stopping while
 * another starts, or a recording that was already there, can't be mistaken for Claude.
 *
 * Lists rather than sets: ids can repeat (several recordings in one session).
 */
object Microphones {
    /** How many of [current] weren't there in [before]. */
    fun newSince(current: List<Int>, before: List<Int>): Int {
        val left = before.toMutableList()
        return current.count { id -> !left.remove(id) }
    }

    /** The recordings in both lists: those that were running before both of two wakes. */
    fun common(a: List<Int>, b: List<Int>): List<Int> {
        val left = b.toMutableList()
        return a.filter { id -> left.remove(id) }
    }
}
