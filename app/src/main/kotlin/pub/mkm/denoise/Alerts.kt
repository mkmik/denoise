package pub.mkm.denoise

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Notifications: that denoise is connected, and what needs the user while the app is not on screen. */
object Alerts {
    private const val NEEDS = "needs"
    private const val STAYING = "staying"
    private const val LOCKED = "locked"

    /** Extra of the intent that opens a Space: its id. */
    const val SPACE = "space"
    const val TAB_ID = "tab"

    fun start(context: Context, model: Model) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(NEEDS, "Needs you", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel(STAYING, "Connection", NotificationManager.IMPORTANCE_LOW))
        model.scope.launch {
            // What has been told or seen, by the tag of its notification.
            var told = emptyMap<String, String>()
            combine(model.world, model.visible) { w, v -> w to v }.collect { (world, visible) ->
                if (!world.loaded) return@collect
                val needs = world.needsYou().associateBy { it.tab?.id ?: it.space.id }
                for (tag in if (visible) told.keys else told.keys - needs.keys) manager.cancel(tag, 0)
                if (!visible && model.alerts) for ((tag, need) in needs) if (told[tag] != need.key) {
                    manager.notify(tag, 0, about(context, world, need))
                }
                told = needs.mapValues { it.value.key }
            }
        }
        model.scope.launch {
            combine(model.link.map { it == Model.Link.Locked }, model.visible) { locked, visible -> locked && !visible }
                .distinctUntilChanged().collect { locked ->
                    if (!locked) manager.cancel(LOCKED, 0)
                    else if (model.alerts) manager.notify(LOCKED, 0, builder(context, NEEDS)
                        .setContentTitle("The connection was lost")
                        .setContentText("Unlock denoise to connect again. Until then it can't tell you what needs you.").build())
                }
        }
    }

    private fun builder(context: Context, channel: String, intent: Intent = Intent(context, MainActivity::class.java)) =
        Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

    /** The one that stays while denoise is connected, or tries to be. */
    fun staying(context: Context, model: Model): Notification {
        val host = Address.parse(model.address)?.host ?: "the Mac"
        val stop = PendingIntent.getService(context, 0, LinkService.stop(context), PendingIntent.FLAG_IMMUTABLE)
        return builder(context, STAYING).setOngoing(true).setAutoCancel(false).setShowWhen(false)
            .setContentTitle(
                when (model.link.value) {
                    is Model.Link.On -> "Connected to $host"
                    Model.Link.Connecting -> "Connecting to $host…"
                    else -> "Not connected to $host"
                },
            )
            .setContentText(if (model.link.value == Model.Link.Locked) "It connects again when you unlock the phone or open denoise" else null)
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build())
            .build()
    }

    private fun about(context: Context, world: World, need: World.Need): Notification {
        // The data makes intents for different tabs different, so that one doesn't replace another.
        val open = Intent(context, MainActivity::class.java).setData(Uri.fromParts("denoise", need.tab?.id ?: need.space.id, null))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(SPACE, need.space.id).putExtra(TAB_ID, need.tab?.id)
        val title = need.space.label + (need.tab?.let { " · ${world.title(it)}" } ?: "")
        return builder(context, NEEDS, open).setContentTitle(title)
            .setContentText(need.message.ifEmpty { NEED_WORDS[need.dot] })
            .setStyle(Notification.BigTextStyle().bigText(need.message.ifEmpty { NEED_WORDS[need.dot] })).build()
    }
}

/** The dots in words. */
val NEED_WORDS = mapOf("waiting" to "Waiting for you", "error" to "Failed", "done" to "Done", "busy" to "Working", "idle" to "Idle")
