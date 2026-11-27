package ai.langguard.claudeauto.car

import ai.langguard.claudeauto.R
import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator

/** "Claude" on Android Auto's car screen (Car App Library). Only Android Auto may connect. */
class ClaudeCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        HostValidator.Builder(applicationContext)
            .addAllowedHosts(R.array.trusted_car_hosts)
            .build()

    override fun onCreateSession(sessionInfo: SessionInfo): Session = TalkSession()
}

private class TalkSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = TalkScreen(carContext)
}
