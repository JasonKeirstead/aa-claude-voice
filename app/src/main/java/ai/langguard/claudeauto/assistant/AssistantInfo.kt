package ai.langguard.claudeauto.assistant

/** An app component, as Android stores it in settings: "package/class", where class may be ".Relative". */
data class Component(val packageName: String, val className: String) {
    companion object {
        fun parse(flattened: String?): Component? {
            val text = flattened?.trim().orEmpty()
            val slash = text.indexOf('/')
            if (slash <= 0 || slash == text.lastIndex) return null
            val packageName = text.substring(0, slash)
            val cls = text.substring(slash + 1)
            return Component(packageName, if (cls.startsWith(".")) packageName + cls else cls)
        }
    }
}

/** How the default assistant runs when it is woken. */
enum class AssistantMode {
    /** A voice-interaction service: its session shows over the current screen, even the lock screen. */
    SESSION,

    /** An app screen (ACTION_ASSIST activity): it can't show over a secure lock screen. */
    ACTIVITY,

    /** No digital assistant is set. */
    NONE,

    /** This phone doesn't let apps read the setting. */
    UNKNOWN,
}

/**
 * The phone's default digital assistant, from the two secure settings the system UI uses:
 * "assistant" (the chosen assistant) and "voice_interaction_service" (set when that assistant is a
 * voice-interaction service).
 */
data class AssistantInfo(val mode: AssistantMode, val component: Component?) {
    /**
     * Whether [packageName] is the assistant; null if that can't be told. With the mode unknown but
     * the chosen assistant readable, [component] is that assistant.
     */
    fun isPackage(packageName: String): Boolean? = when (mode) {
        AssistantMode.SESSION, AssistantMode.ACTIVITY -> component?.packageName == packageName
        AssistantMode.NONE -> false
        AssistantMode.UNKNOWN -> component?.let { it.packageName == packageName }
    }

    companion object {
        /** Null means the setting couldn't be read; an empty string means it is set to nothing. */
        fun from(assistant: String?, voiceInteractionService: String?): AssistantInfo {
            if (assistant == null) return AssistantInfo(AssistantMode.UNKNOWN, null)
            if (assistant.isBlank()) return AssistantInfo(AssistantMode.NONE, null)
            val chosen = Component.parse(assistant) ?: return AssistantInfo(AssistantMode.UNKNOWN, null)
            // Which assistant is known, but not whether it is a session or an app screen.
            if (voiceInteractionService == null) return AssistantInfo(AssistantMode.UNKNOWN, chosen)
            val service = Component.parse(voiceInteractionService)
            return if (service != null && service.packageName == chosen.packageName) {
                AssistantInfo(AssistantMode.SESSION, service)
            } else {
                AssistantInfo(AssistantMode.ACTIVITY, chosen)
            }
        }
    }
}
