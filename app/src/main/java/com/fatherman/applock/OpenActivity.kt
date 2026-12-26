package com.fatherman.applock

import android.app.Activity
import android.os.Bundle

/** What a disguised home screen icon taps: it opens the real app, which then locks as usual. */
class OpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(APP)?.let { app ->
            packageManager.getLaunchIntentForPackage(app)?.let { startActivity(it) }
        }
        finish()
    }

    companion object {
        const val APP = "app"
    }
}
