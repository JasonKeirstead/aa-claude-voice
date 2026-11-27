package ai.langguard.claudeauto.assistant

import android.content.Context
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

    /** Call once, on the main thread (Application.onCreate). */
    fun watch(context: Context) {
        CarConnection(context.applicationContext).type.observeForever { type ->
            connected = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
        }
    }
}
