package com.fatherman.applock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Test build only: sets the PIN and locked apps without tapping through the screens. */
class CiReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val s = Store(ctx)
        i.getStringExtra("pin")?.let { s.setPin(it) }
        i.getStringExtra("apps")?.let { a -> s.apps = a.split(",").filter { it.isNotEmpty() }.toSet() }
        if (i.hasExtra("relock")) s.relockMs = i.getIntExtra("relock", 0).toLong()
        Session.load(ctx)
        resultData = "service=${LockService.live != null} apps=${s.apps}"
    }
}
