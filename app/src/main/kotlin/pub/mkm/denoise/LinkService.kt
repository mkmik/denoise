package pub.mkm.denoise

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.util.Log
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process, and with it the connections, alive while the app is closed. Shows how they
 * are doing, and a button to end them. Stops by itself when there is none to keep.
 */
class LinkService : Service() {
    private val scope = MainScope()
    private var latest = 0
    private var watching = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latest = startId
        val model = (application as App).model
        startForeground(NOTE, Alerts.staying(this, model), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (intent?.action == STOP) model.pause()
        if (!watching) {
            watching = true
            scope.launch {
                model.links.collect { links ->
                    // Not when it was started again in the meantime: Android wants to see the notification then.
                    if (links.values.all { it == Link.Off }) stopSelf(latest)
                    else getSystemService(NotificationManager::class.java).notify(NOTE, Alerts.staying(this@LinkService, model))
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() = scope.cancel()

    companion object {
        private const val NOTE = 1
        private const val STOP = "stop"

        /** Works only while the app is on screen. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, LinkService::class.java))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "service", e)
            }
        }

        fun stop(context: Context): Intent = Intent(context, LinkService::class.java).setAction(STOP)
    }
}
