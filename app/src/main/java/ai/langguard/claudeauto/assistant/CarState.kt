package ai.langguard.claudeauto.assistant

import android.content.Context
import android.os.SystemClock
import androidx.car.app.connection.CarConnection

/**
 * Whether the phone is connected to Android Auto (or the car runs Android Automotive with this app),
 * from the car host's public connection provider. Auto-end only acts in the car: at home, ending
 * Claude would cut the owner off while they use the phone.
 */
object CarState {
    @Volatile
    var connected = false
        private set

    @Volatile
    private var connectedAt = 0L

    /**
     * Counts car connections as this process sees them. A process started while the phone is
     * already connected counts that as a new connection too: it can't tell when the car connected.
     */
    @Volatile
    var connection = 0
        private set

    /** The phone connected to the car (or this process first saw it connected) less than [ms] ago. */
    fun connectedWithin(ms: Long): Boolean = connected && SystemClock.elapsedRealtime() - connectedAt < ms

    /** Call once, on the main thread (Application.onCreate). */
    fun watch(context: Context) {
        CarConnection(context.applicationContext).type.observeForever { type ->
            val now = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            if (now && !connected) {
                connectedAt = SystemClock.elapsedRealtime()
                connection++
            }
            connected = now
        }
    }
}
