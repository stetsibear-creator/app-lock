package com.fatherman.applock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Swaps a chosen app's notifications for one that says it is locked, or its made-up name. */
class NoteService : NotificationListenerService() {
    override fun onListenerConnected() {
        live = this
        Session.load(this)
        sweep()
    }

    override fun onListenerDisconnected() {
        live = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = hide(sbn)

    /** Also covers the ones already there. */
    fun sweep() {
        activeNotifications?.forEach { hide(it) }
    }

    private fun hide(sbn: StatusBarNotification) {
        val app = sbn.packageName
        if (app == packageName) return
        val store = Store(this)
        // Only while the app is really locked: open or not yet due, its notifications show as normal.
        if (!store.hidesNotes(app) || !Session.gate.blocked(app, Session.now())) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL, "Locked notifications", NotificationManager.IMPORTANCE_DEFAULT)
        // The app's own notification has already made its sound.
        channel.setSound(null, null)
        channel.enableVibration(false)
        manager.createNotificationChannel(channel)
        // If the stand-in can't be shown, keep the real one rather than lose it.
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) return

        val fake = Disguise.of(this, app)
        // A disguised app goes by its made-up name; any other is not named at all.
        val name = fake?.name ?: "Locked app"
        val tap = sbn.notification.contentIntent ?: packageManager.getLaunchIntentForPackage(app)?.let {
            PendingIntent.getActivity(this, app.hashCode(), it, PendingIntent.FLAG_IMMUTABLE)
        }
        // Ongoing ones (calls, music, timers) can't be removed, only put away for a moment. They come
        // back, get put away again while the app is locked, and stay once it is open.
        val ongoing = !sbn.isClearable || sbn.notification.category == Notification.CATEGORY_CALL
        if (ongoing) {
            snoozeNotification(sbn.key, AWAY_MS)
            // The stand-in was already put up for this one.
            if (!stoodIn.add(sbn.key)) return
        }
        manager.notify(app, ID, Notification.Builder(this, CHANNEL)
            .setSmallIcon(fake?.let { Disguise.picture(it.picture).shape } ?: R.drawable.ic_blank)
            .setContentTitle(name)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build())
        if (!ongoing) cancelNotification(sbn.key)
    }

    companion object {
        private const val CHANNEL = "locked"
        private const val ID = 1
        private const val AWAY_MS = 30_000L
        private val stoodIn = HashSet<String>()

        var live: NoteService? = null
            private set

        /** Takes away the stand-in for [app]. */
        fun clear(ctx: Context, app: String) {
            stoodIn.removeAll { it.contains("|$app|") }
            ctx.getSystemService(NotificationManager::class.java).cancel(app, ID)
        }
    }
}
