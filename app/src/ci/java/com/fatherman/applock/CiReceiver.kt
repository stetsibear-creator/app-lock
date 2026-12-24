package com.fatherman.applock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Test build only: sets things up and reports what is on screen. */
class CiReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        TestHooks.note = { Log.i("AppLockTest", it) }
        val s = Store(ctx)
        i.getStringExtra("pin")?.let { s.setPin(it) }
        i.getStringExtra("apps")?.let { a -> s.apps = a.split(",").filter { it.isNotEmpty() }.toSet() }
        i.getStringExtra("rule")?.let { s.setRule(i.getStringExtra("for")!!, Rule.load(it)) }
        i.getStringExtra("sentence")?.let { s.sentence = it.replace('_', ' ') }
        i.getStringExtra("code")?.let { s.code = it }
        if (i.hasExtra("relock")) s.relockMs = i.getIntExtra("relock", 0).toLong()
        if (i.hasExtra("walk")) TestHooks.walk?.invoke(i.getIntExtra("walk", 0))
        i.getStringExtra("scan")?.let { TestHooks.scan?.invoke(it) }
        Session.load(ctx)
        resultData = "service=${LockService.live != null} apps=${s.apps} own=${s.rule(ctx.packageName).save()}"
    }
}
