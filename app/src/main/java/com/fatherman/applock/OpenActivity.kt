package com.fatherman.applock

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** What a disguised home screen icon taps: it covers the screen if the app is locked, then opens it. */
class OpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(APP)?.let { app ->
            packageManager.getLaunchIntentForPackage(app)?.let {
                // The fake name on the icon says nothing about which app this is, so cover from here.
                LockService.live?.opening(app)
                // A disguised app stays off the recent apps screen, so its real icon and name never show there.
                if (Disguise.of(this, app) != null) it.addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                startActivity(it)
            }
        }
        finish()
    }

    companion object {
        const val APP = "app"
    }
}
