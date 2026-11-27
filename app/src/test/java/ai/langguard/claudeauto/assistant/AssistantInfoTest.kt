package ai.langguard.claudeauto.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistantInfoTest {
    private val service = "com.anthropic.claude/.assistant.ClaudeVoiceInteractionService"

    @Test
    fun relativeClassNamesAreExpanded() {
        assertEquals(
            Component("com.anthropic.claude", "com.anthropic.claude.assistant.ClaudeVoiceInteractionService"),
            Component.parse(service),
        )
        assertEquals(Component("a.b", "x.Y"), Component.parse("a.b/x.Y"))
        assertNull(Component.parse("no-slash"))
        assertNull(Component.parse(""))
    }

    @Test
    fun theSameAppInBothSettingsIsAnOverlaySession() {
        val info = AssistantInfo.from(service, service)
        assertEquals(AssistantMode.SESSION, info.mode)
        assertEquals(true, info.isPackage("com.anthropic.claude"))
    }

    @Test
    fun anAssistantWithoutAVoiceServiceIsAnAppScreen() {
        val info = AssistantInfo.from("com.anthropic.claude/.MainActivity", "")
        assertEquals(AssistantMode.ACTIVITY, info.mode)
        assertEquals("com.anthropic.claude.MainActivity", info.component?.className)
    }

    @Test
    fun anotherAssistantIsNotClaude() {
        val gemini = "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService"
        val info = AssistantInfo.from(gemini, gemini)
        assertEquals(false, info.isPackage("com.anthropic.claude"))
        assertEquals("com.google.android.googlequicksearchbox", info.component?.packageName)
    }

    @Test
    fun noAssistantSet() {
        val info = AssistantInfo.from("", "")
        assertEquals(AssistantMode.NONE, info.mode)
        assertEquals(false, info.isPackage("com.anthropic.claude"))
    }

    @Test
    fun anUnreadableVoiceServiceSettingLeavesTheModeUnknownButNamesTheAssistant() {
        val info = AssistantInfo.from(service, null)
        assertEquals(AssistantMode.UNKNOWN, info.mode)
        assertEquals(true, info.isPackage("com.anthropic.claude"))
        assertEquals(false, info.isPackage("com.google.android.googlequicksearchbox"))
    }

    @Test
    fun anUnreadableSettingIsUnknown() {
        val info = AssistantInfo.from(null, null)
        assertEquals(AssistantMode.UNKNOWN, info.mode)
        assertNull(info.isPackage("com.anthropic.claude"))
    }
}
