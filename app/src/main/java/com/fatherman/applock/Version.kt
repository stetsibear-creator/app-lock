package com.fatherman.applock

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Which version is installed and which is the newest. Build 45 is v 4.5. */
object Version {
    private const val URL_LATEST = "https://api.github.com/repos/stetsibear-creator/app-lock/releases/latest"

    /** The newest app file itself, its version in its name, so the phone's browser downloads it. */
    fun download(build: Int) = "https://github.com/stetsibear-creator/app-lock/releases/download/latest/AppLock-v${build / 10}.${build % 10}.apk"

    fun old(mine: Int, newest: Int) = mine > 1 && newest > mine

    fun name(build: Int) = "v ${build / 10}.${build % 10}"

    fun label(mine: Int, newest: Int) =
        if (old(mine, newest)) "${name(mine)} / ${name(newest)} (Old version)" else name(mine)

    /** The build number at the end of a release's name, or null. */
    fun build(releaseName: String): Int? = Regex("- build (\\d+)\\s*$").find(releaseName)?.groupValues?.get(1)?.toIntOrNull()

    @Suppress("DEPRECATION")
    fun mine(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode

    // Kept apart from the settings: it is not his, so it stays out of the backup.
    private fun saved(ctx: Context) = ctx.getSharedPreferences("version", Context.MODE_PRIVATE)

    /** The last one found. 0 if none yet. */
    fun newest(ctx: Context) = saved(ctx).getInt("newest", 0)

    /** Asks for the newest one. [changed] runs, on another thread, if the answer is new. */
    fun check(ctx: Context, changed: () -> Unit) {
        // Builds made on a computer have no real number.
        if (mine(ctx) <= 1) return
        val app = ctx.applicationContext
        thread {
            try {
                val link = URL(URL_LATEST).openConnection() as HttpURLConnection
                link.connectTimeout = 8000
                link.readTimeout = 8000
                link.setRequestProperty("User-Agent", "AppLock")
                link.setRequestProperty("Accept", "application/vnd.github+json")
                try {
                    if (link.responseCode != 200) return@thread
                    val found = build(JSONObject(link.inputStream.bufferedReader().readText()).getString("name")) ?: return@thread
                    if (found != newest(app)) {
                        saved(app).edit().putInt("newest", found).apply()
                        changed()
                    }
                } finally {
                    link.disconnect()
                }
            } catch (_: Exception) {
                // Offline: the last one found is still shown.
            }
        }
    }
}
