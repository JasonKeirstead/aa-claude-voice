package ai.langguard.claudeauto.car

import ai.langguard.claudeauto.R
import ai.langguard.claudeauto.assistant.ClaudeAssistant
import ai.langguard.claudeauto.assistant.ClaudeEnder
import ai.langguard.claudeauto.assistant.WakeMessages
import ai.langguard.claudeauto.assistant.WakeReporter
import ai.langguard.claudeauto.assistant.WakeState
import ai.langguard.claudeauto.assistant.WakeStatus
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

/**
 * "Talk to Claude" wakes Claude, your phone's assistant, hands-free; "End" ends the conversation,
 * since Claude otherwise keeps listening until it's stopped on the phone.
 *
 * Android Auto limits how often an app may show a *changed* screen (a few per visit, after which it
 * closes the app). A screen with the same title and message counts as a free refresh, so the text
 * never changes: results are shown as toasts, and "waking"/"ending" only toggle the loading spinner.
 */
class TalkScreen(carContext: CarContext) : Screen(carContext) {
    private val openedAt = SystemClock.elapsedRealtime()
    private var loading = false
    private var lastToasted: WakeStatus? = null

    init {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WakeReporter.status.collect { status ->
                    val nowLoading = status.state == WakeState.WAKING || status.state == WakeState.ENDING
                    if (nowLoading != loading) {
                        loading = nowLoading
                        invalidate()
                    }
                    if (status.at >= openedAt && status !== lastToasted && status.state in TOAST_STATES) {
                        lastToasted = status
                        val text = WakeMessages.title(carContext, status) + ". " + WakeMessages.detail(carContext, status)
                        CarToast.makeText(carContext, text, CarToast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val talk = Action.Builder()
            .setTitle(carContext.getString(R.string.car_talk))
            .setIcon(icon())
            .setBackgroundColor(CarColor.PRIMARY)
            .setFlags(Action.FLAG_PRIMARY)
            // Not parked-only: it starts a voice session rather than sending the driver to the phone.
            // The application context launches on the phone's display, not the car app's.
            .setOnClickListener { ClaudeAssistant.wake(carContext.applicationContext) }
            .build()
        // Never parked-only: the driver must be able to stop Claude listening while driving.
        val end = Action.Builder()
            .setTitle(carContext.getString(R.string.car_end))
            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_end)).build())
            .setOnClickListener { ClaudeEnder.end(carContext.applicationContext) }
            .build()
        // Opening the full Claude app means using the phone, so Android Auto only allows it when parked.
        val openApp = Action.Builder()
            .setTitle(carContext.getString(R.string.car_open_app))
            .setOnClickListener(ParkedOnlyOnClickListener.create { openClaudeOnPhone() })
            .build()
        val builder = MessageTemplate.Builder(carContext.getString(R.string.car_message))
            .setHeader(
                Header.Builder()
                    .setTitle(carContext.getString(R.string.car_title))
                    .setStartHeaderAction(Action.APP_ICON)
                    .addEndHeaderAction(openApp)
                    .build()
            )
            .addAction(talk)
            .addAction(end)
        // A loading template can't also show an icon.
        if (loading) builder.setLoading(true) else builder.setIcon(icon())
        return builder.build()
    }

    private fun icon() = CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_mic)).build()

    private fun openClaudeOnPhone() {
        val app = carContext.applicationContext
        val intent = ClaudeAssistant.openAppIntent(app)
        val message = when {
            intent == null -> R.string.wake_not_installed_detail
            // Without the background-launch permission Android silently blocks it.
            !Settings.canDrawOverlays(app) -> R.string.wake_needs_permission_detail
            else -> try {
                app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), ClaudeAssistant.phoneDisplay())
                R.string.car_check_phone
            } catch (e: RuntimeException) {
                R.string.wake_failed_detail
            }
        }
        CarToast.makeText(carContext, message, CarToast.LENGTH_LONG).show()
    }

    private companion object {
        val TOAST_STATES = WakeState.entries.toSet() - WakeState.IDLE - WakeState.WAKING - WakeState.ENDING
    }
}
