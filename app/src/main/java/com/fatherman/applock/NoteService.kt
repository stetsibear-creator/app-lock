package com.fatherman.applock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Swaps a chosen app's notifications for one that shows only the app's name. */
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
        // Calls and running controls (music, timers) are left alone: hiding them could lose a call.
        if (!sbn.isClearable || sbn.notification.category == Notification.CATEGORY_CALL) return

        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL, "Locked notifications", NotificationManager.IMPORTANCE_DEFAULT)
        // The app's own notification has already made its sound.
        channel.setSound(null, null)
        channel.enableVibration(false)
        manager.createNotificationChannel(channel)
        // If the stand-in can't be shown, keep the real one rather than lose it.
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) return

        val name = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)).toString()
        } catch (_: Exception) {
            app
        }
        val tap = sbn.notification.contentIntent ?: packageManager.getLaunchIntentForPackage(app)?.let {
            PendingIntent.getActivity(this, app.hashCode(), it, PendingIntent.FLAG_IMMUTABLE)
        }
        manager.notify(app, ID, Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_lock)
            .setContentTitle(name)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build())
        cancelNotification(sbn.key)
    }

    companion object {
        private const val CHANNEL = "locked"
        private const val ID = 1

        var live: NoteService? = null
            private set

        /** Takes away the stand-in for [app]. */
        fun clear(ctx: Context, app: String) =
            ctx.getSystemService(NotificationManager::class.java).cancel(app, ID)
    }
}
