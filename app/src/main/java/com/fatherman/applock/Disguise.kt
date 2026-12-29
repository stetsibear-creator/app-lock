package com.fatherman.applock

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon

/** A made-up name and picture that one locked app goes by. */
object Disguise {
    class Picture(val id: String, val title: String, val color: Int, val shape: Int)

    class Style(val id: String, val title: String)

    /** What is chosen for one app. */
    data class Look(val on: Boolean, val name: String, val picture: String, val style: String)

    val PICTURES = listOf(
        Picture("calculator", "Calculator", 0xFF2E7D32.toInt(), R.drawable.dg_calculator),
        Picture("notes", "Notes", 0xFFF9A825.toInt(), R.drawable.dg_notes),
        Picture("clock", "Clock", 0xFF3949AB.toInt(), R.drawable.dg_clock),
        Picture("calendar", "Calendar", 0xFF2E7D32.toInt(), R.drawable.dg_calendar),
        Picture("weather", "Weather", 0xFF0288D1.toInt(), R.drawable.dg_weather),
        Picture("camera", "Camera", 0xFFC62828.toInt(), R.drawable.dg_camera),
        Picture("gallery", "Gallery", 0xFFAD1457.toInt(), R.drawable.dg_gallery),
        Picture("files", "My Files", 0xFFEF6C00.toInt(), R.drawable.dg_files),
        Picture("settings", "Settings", 0xFF546E7A.toInt(), R.drawable.dg_settings),
        Picture("torch", "Flashlight", 0xFF5D4037.toInt(), R.drawable.dg_torch),
        Picture("music", "Music", 0xFF6A1B9A.toInt(), R.drawable.dg_music),
        Picture("compass", "Compass", 0xFF00695C.toInt(), R.drawable.dg_compass),
        Picture("book", "Dictionary", 0xFF4E342E.toInt(), R.drawable.dg_book),
        Picture("mail", "Mail", 0xFF1565C0.toInt(), R.drawable.dg_mail),
        Picture("phone", "Phone", 0xFF388E3C.toInt(), R.drawable.dg_phone),
        Picture("map", "Maps", 0xFF00838F.toInt(), R.drawable.dg_map),
        Picture("wallet", "Budget", 0xFF33691E.toInt(), R.drawable.dg_wallet),
        Picture("health", "Health", 0xFFD81B60.toInt(), R.drawable.dg_health),
        Picture("shop", "Shopping List", 0xFF7B1FA2.toInt(), R.drawable.dg_shop),
        Picture("radio", "Radio", 0xFFBF360C.toInt(), R.drawable.dg_radio),
        Picture("tools", "Tools", 0xFF455A64.toInt(), R.drawable.dg_tools),
        Picture("leaf", "Garden", 0xFF2E7D32.toInt(), R.drawable.dg_leaf),
        Picture("mic", "Recorder", 0xFFD32F2F.toInt(), R.drawable.dg_mic),
        Picture("timer", "Timer", 0xFF0277BD.toInt(), R.drawable.dg_timer),
    )

    val STYLES = listOf(
        Style("color", "Color"),
        Style("fade", "Color fade"),
        Style("soft", "Soft"),
        Style("light", "White"),
        Style("dark", "Dark"),
        Style("gray", "Gray")
    )

    fun picture(id: String) = PICTURES.firstOrNull { it.id == id } ?: PICTURES[0]

    private fun mix(a: Int, b: Int, part: Float): Int {
        fun at(shift: Int) = (((a shr shift and 0xFF) * (1 - part) + (b shr shift and 0xFF) * part).toInt()) shl shift
        return (0xFF shl 24) or at(16) or at(8) or at(0)
    }

    /**
     * The picture as a square of [size] dots. [full] is for the home screen, which cuts its own shape
     * out of the middle two thirds; otherwise the corners are rounded here.
     */
    fun draw(ctx: Context, pictureId: String, style: String, size: Int, full: Boolean = false): Bitmap {
        val p = picture(pictureId)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val white = -1
        val black = 0xFF000000.toInt()
        var mark = white
        when (style) {
            "fade" -> paint.shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(),
                mix(p.color, white, 0.35f), mix(p.color, black, 0.3f), Shader.TileMode.CLAMP)
            "soft" -> { paint.color = mix(p.color, white, 0.78f); mark = mix(p.color, black, 0.2f) }
            "light" -> { paint.color = 0xFFF5F5F5.toInt(); mark = p.color }
            "dark" -> { paint.color = 0xFF17171A.toInt(); mark = mix(p.color, white, 0.45f) }
            "gray" -> paint.color = 0xFF5F6368.toInt()
            else -> paint.color = p.color
        }
        if (full) c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        else c.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), size * 0.3f, size * 0.3f, paint)
        val glyph = (size * if (full) 0.4f else 0.6f).toInt()
        val from = (size - glyph) / 2
        val d = ctx.getDrawable(p.shape)!!.mutate()
        d.setTint(mark)
        d.setBounds(from, from, from + glyph, from + glyph)
        d.draw(c)
        return out
    }

    /** Null when [app] goes by its real name. */
    fun of(ctx: Context, app: String): Look? = Store(ctx).disguise(app).takeIf { it.on && it.name.isNotBlank() }

    private fun realName(ctx: Context, app: String) = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(app, 0)).toString()
    } catch (_: Exception) {
        null
    }

    /** The name to show for [app] outside App Lock's own settings. Null if it is gone. */
    fun name(ctx: Context, app: String): String? = of(ctx, app)?.name ?: realName(ctx, app)

    /** The picture to show for [app]. Null if it is gone. */
    fun icon(ctx: Context, app: String): Drawable? {
        of(ctx, app)?.let { return BitmapDrawable(ctx.resources, draw(ctx, it.picture, it.style, 256)) }
        return try {
            ctx.packageManager.getApplicationIcon(app)
        } catch (_: Exception) {
            null
        }
    }

    // ---- The home screen icon ----

    private fun id(app: String) = "open:$app"

    /** Whether the home screen already has the icon for [app]. */
    fun onHome(ctx: Context, app: String) =
        ctx.getSystemService(ShortcutManager::class.java).pinnedShortcuts.any { it.id == id(app) }

    private fun shortcut(ctx: Context, app: String, look: Look): ShortcutInfo {
        val fake = look.on && look.name.isNotBlank()
        val name = if (fake) look.name else realName(ctx, app) ?: app
        val icon = if (fake) Icon.createWithAdaptiveBitmap(draw(ctx, look.picture, look.style, 432, true)) else {
            val real = ctx.packageManager.getApplicationIcon(app)
            val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
            real.setBounds(72, 72, 360, 360)
            real.draw(Canvas(bitmap))
            Icon.createWithAdaptiveBitmap(bitmap)
        }
        return ShortcutInfo.Builder(ctx, id(app))
            .setActivity(ComponentName(ctx, "${ctx.packageName}.HideMe"))
            .setShortLabel(name)
            .setLongLabel(name)
            .setIcon(icon)
            .setIntent(Intent(ctx, OpenActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(OpenActivity.APP, app))
            .build()
    }

    /** Asks the phone to put the icon on the home screen. False if the home screen can't. */
    fun addToHome(ctx: Context, app: String, look: Look): Boolean = try {
        val manager = ctx.getSystemService(ShortcutManager::class.java)
        manager.isRequestPinShortcutSupported && manager.requestPinShortcut(shortcut(ctx, app, look), null)
    } catch (_: Exception) {
        false
    }

    /** Gives an icon already on the home screen the new look. */
    fun refresh(ctx: Context, app: String, look: Look) {
        try {
            if (onHome(ctx, app)) ctx.getSystemService(ShortcutManager::class.java).updateShortcuts(listOf(shortcut(ctx, app, look)))
        } catch (_: Exception) {
        }
    }
}
