package app.quiet.launcher

import android.app.WallpaperColors
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable

val density get() = android.content.res.Resources.getSystem().displayMetrics.density
val Int.dp get() = (this * density).toInt()

/** Colors taken from the wallpaper through the system palette API. The image itself is never read. */
object Theme {
    var accent = 0xFF9FE0C8.toInt(); private set
    var accent2 = 0xFF7FB4E8.toInt(); private set
    var onWall = Color.WHITE; private set
    var iconBg = 0xFF1E2B27.toInt(); private set
    var iconFg = 0xFFCDEFE2.toInt(); private set
    /** Tinted scrim behind the app page, search and folders. */
    var scrim = 0xB0101416.toInt(); private set
    val face: Typeface get() = Typeface.create(Store.font, Typeface.NORMAL)
    val faceBold: Typeface get() = Typeface.create(Typeface.create(Store.font, Typeface.NORMAL), 600, false)

    /** Returns true if anything changed. */
    fun update(c: WallpaperColors?): Boolean {
        if (c == null) return false
        val before = accent to onWall
        // The most colorful of the wallpaper's main colors, so a beige sky doesn't wash everything out.
        val all = listOfNotNull(c.primaryColor, c.secondaryColor, c.tertiaryColor).map { it.toArgb() }
        val vivid = all.maxBy(::saturation)
        val light = c.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        accent = tone(vivid, .45f, 1f)
        accent2 = tone(all.firstOrNull { it != vivid } ?: vivid, .5f, .95f)
        iconBg = tone(c.primaryColor.toArgb(), .55f, .24f)
        iconFg = tone(c.primaryColor.toArgb(), .22f, .97f)
        // Bright wallpapers need a denser scrim, or the app page turns to grey mud.
        scrim = tone(vivid, .45f, .12f).alpha(if (light) .9f else .7f)
        onWall = if (light) 0xFF15181A.toInt() else Color.WHITE
        return before != accent to onWall
    }

    private fun saturation(color: Int) = FloatArray(3).also { Color.colorToHSV(color, it) }.let { it[1] * it[2] }

    /** Keeps the hue, sets brightness, caps saturation. Greys stay grey. */
    private fun tone(color: Int, maxSat: Float, value: Float): Int {
        val h = FloatArray(3)
        Color.colorToHSV(color, h)
        h[1] = h[1].coerceAtMost(maxSat); h[2] = value
        return Color.HSVToColor(h)
    }
}

fun Int.alpha(a: Float) = this and 0xFFFFFF or ((a * 255).toInt() shl 24)

/**
 * A glass panel: faint fill, plus an edge that catches light in the wallpaper's own colors.
 * With [onWall] it sits straight on the wallpaper, and turns to smoked glass when that is bright.
 */
class Glass(private val radius: Float, private val fill: Float = .14f, private val onWall: Boolean = false) : Drawable() {
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.4f * density }
    private val r = RectF()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val i = edge.strokeWidth / 2
        r.set(b.left + i, b.top + i, b.right - i, b.bottom - i)
        val smoked = onWall && Theme.onWall != Color.WHITE
        val tint = if (smoked) Theme.scrim or (0xFF shl 24) else Color.WHITE
        val strength = if (smoked) fill * 1.5f else fill
        body.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            tint.alpha(strength * if (smoked) .8f else 1.35f), tint.alpha(strength * if (smoked) 1.2f else .7f), Shader.TileMode.CLAMP)
        val a = Theme.accent; val a2 = Theme.accent2
        edge.shader = if (!Store.edgeLight) null else SweepGradient(r.centerX(), r.centerY(),
            intArrayOf(a2.alpha(.55f), a.alpha(.10f), a.alpha(.65f), Color.WHITE.alpha(.95f), a.alpha(.55f), a2.alpha(.10f), a2.alpha(.55f)),
            floatArrayOf(0f, .2f, .45f, .62f, .78f, .92f, 1f))
        if (!Store.edgeLight) edge.color = Color.WHITE.alpha(.14f)
    }

    override fun draw(c: Canvas) {
        val rad = radius.coerceAtMost(r.height() / 2)
        c.drawRoundRect(r, rad, rad, body)
        c.drawRoundRect(r, rad, rad, edge)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(f: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Shared text helper for overlays. */
fun Context.text(s: CharSequence, sp: Float = 15f, color: Int = Color.WHITE, bold: Boolean = false) =
    android.widget.TextView(this).apply {
        text = s; textSize = sp; setTextColor(color)
        typeface = if (bold) Theme.faceBold else Theme.face
    }
