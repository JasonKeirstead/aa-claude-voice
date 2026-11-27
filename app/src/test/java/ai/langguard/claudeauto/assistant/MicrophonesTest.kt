package ai.langguard.claudeauto.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class MicrophonesTest {
    @Test
    fun onlyRecordingsThatWerentThereBeforeAreNew() {
        assertEquals(0, Microphones.newSince(current = listOf(7), before = listOf(7)))
        assertEquals(1, Microphones.newSince(current = listOf(7, 12), before = listOf(7)))
        // Another app's recording stopped while Claude's started: the count is the same, Claude's is new.
        assertEquals(1, Microphones.newSince(current = listOf(12), before = listOf(7)))
    }

    @Test
    fun repeatedIdsCountEachTime() {
        assertEquals(1, Microphones.newSince(current = listOf(3, 3), before = listOf(3)))
        assertEquals(0, Microphones.newSince(current = listOf(3), before = listOf(3, 3)))
    }

    @Test
    fun talkingAgainKeepsTheRecordingsFromBeforeBothWakes() {
        // First wake: only another app's recording (7). Second wake while Claude (12) listens.
        assertEquals(listOf(7), Microphones.common(listOf(7), listOf(7, 12)))
        assertEquals(emptyList<Int>(), Microphones.common(emptyList(), listOf(12)))
    }
}
