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
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.animation.PathInterpolator

val density get() = android.content.res.Resources.getSystem().displayMetrics.density
val Int.dp get() = (this * density).toInt()

/** Material You colors, straight from the phone's own palette, so Quiet matches the rest of the system. */
object Theme {
    var accent = 0xFFA8C8FF.toInt(); private set
    var accent2 = 0xFFD6BEE4.toInt(); private set
    var onAccent = 0xFF0A305F.toInt(); private set
    /** Quiet emphasis: selected rows, icon circles. */
    var container = 0xFF3E4759.toInt(); private set
    var onContainer = 0xFFDAE2F9.toInt(); private set
    var surface = 0xFF1A1B1F.toInt(); private set
    var card = 0xFF26282E.toInt(); private set
    /** Controls that sit on the see-through shade. */
    var raised = 0xFF35373E.toInt(); private set
    var text = 0xFFF1F0F4.toInt(); private set
    var dim = 0xFFC4C6CF.toInt(); private set
    var onWall = Color.WHITE; private set
    val iconBg get() = container
    val iconFg get() = onContainer
    /** A soft wash of the wallpaper's own color, so the picture still shows through. */
    val scrim: Int get() {
        val h = FloatArray(3); Color.colorToHSV(wall, h)
        h[1] = h[1].coerceAtMost(.16f); h[2] = h[2].coerceIn(.22f, .43f)
        return Color.HSVToColor(h).alpha(.80f)
    }
    val face: Typeface get() = weight(400)
    val faceBold: Typeface get() = weight(600)
    private var plex: List<Typeface> = emptyList()
    private var display: Typeface? = null
    private var wall = 0xFF5A6060.toInt()
    /** Heavy geometric face for page titles. */
    val title: Typeface get() = display?.takeIf { Store.font == "plex" } ?: weight(700)
    fun weight(w: Int): Typeface = if (Store.font == "plex" && plex.isNotEmpty()) plex[if (w < 450) 0 else if (w < 550) 1 else 2]
        else Typeface.create(Typeface.create(Store.font, Typeface.NORMAL), w, false)

    /** M3 "emphasized" easing: quick start, long soft landing. */
    val ease = PathInterpolator(.05f, .7f, .1f, 1f)

    fun palette(c: Context) {
        if (plex.isEmpty()) {
            plex = listOf(R.font.plex_regular, R.font.plex_medium, R.font.plex_semibold).map { c.resources.getFont(it) }
            display = c.resources.getFont(R.font.montserrat_bold)
        }
        if (!Store.wallpaperAccent) {
            accent = 0xFF2A8BFF.toInt(); accent2 = 0xFF8EC2FF.toInt(); onAccent = Color.WHITE
            container = 0xFF31363D.toInt(); onContainer = Color.WHITE
            surface = 0xFF17191D.toInt(); card = 0xFF22252A.toInt(); raised = 0xFF33373D.toInt()
            text = Color.WHITE; dim = 0xFFB9BEC6.toInt()
            return
        }
        accent = c.getColor(android.R.color.system_accent1_200)
        accent2 = c.getColor(android.R.color.system_accent3_200)
        onAccent = c.getColor(android.R.color.system_accent1_800)
        container = c.getColor(android.R.color.system_accent2_700)
        onContainer = c.getColor(android.R.color.system_accent2_100)
        surface = c.getColor(android.R.color.system_neutral1_900)
        card = mix(surface, c.getColor(android.R.color.system_neutral1_800), .95f)
        raised = mix(c.getColor(android.R.color.system_neutral1_800), c.getColor(android.R.color.system_neutral1_700), .45f)
        text = c.getColor(android.R.color.system_neutral1_50)
        dim = c.getColor(android.R.color.system_neutral2_200)
    }

    private fun mix(a: Int, b: Int, t: Float) = android.animation.ArgbEvaluator().evaluate(t, a, b) as Int

    /** Dark or light text on the wallpaper. Returns true if that changed. */
    fun update(c: WallpaperColors?): Boolean {
        if (c == null) return false
        val before = onWall to wall
        wall = c.primaryColor.toArgb()
        onWall = if (c.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0) 0xFF15181A.toInt() else Color.WHITE
        return before != onWall to wall
    }
}

fun Int.alpha(a: Float) = this and 0xFFFFFF or ((a * 255).toInt() shl 24)

/** Glass that sits on the wallpaper: a soft fill and one fine edge that catches light from the top. */
class Glass(private val radius: Float, private val fill: Float = .16f) : Drawable() {
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
    private val r = RectF()

    override fun onBoundsChange(b: android.graphics.Rect) {
        val i = edge.strokeWidth / 2
        r.set(b.left + i, b.top + i, b.right - i, b.bottom - i)
        val bright = Theme.onWall != Color.WHITE
        val f = if (bright) fill * 3.2f else fill
        body.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            Color.WHITE.alpha((f * 1.2f).coerceAtMost(.9f)), Color.WHITE.alpha((f * .85f).coerceAtMost(.9f)), Shader.TileMode.CLAMP)
        edge.shader = if (!Store.edgeLight) null else LinearGradient(r.left, r.top, r.left + r.width() * .35f, r.bottom,
            intArrayOf(Color.WHITE.alpha(if (bright) .95f else .55f), Theme.accent.alpha(.14f), Theme.accent2.alpha(.34f)),
            floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        if (!Store.edgeLight) edge.color = Color.TRANSPARENT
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

fun fill(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius.dp.toFloat() }

/** A filled shape with a touch ripple. Corners: top and bottom radius in dp. */
fun ripple(color: Int, top: Int, bottom: Int = top): Drawable {
    fun shape(c: Int) = GradientDrawable().apply {
        setColor(c); val t = top.dp.toFloat(); val b = bottom.dp.toFloat(); cornerRadii = floatArrayOf(t, t, t, t, b, b, b, b)
    }
    return RippleDrawable(ColorStateList.valueOf(Theme.text.alpha(.14f)), shape(color), shape(Color.WHITE))
}

fun Context.glyph(id: Int, color: Int, size: Int = 24): Drawable = getDrawable(id)!!.mutate().apply { setTint(color); setBounds(0, 0, size.dp, size.dp) }

/** Shared text helper. */
fun Context.text(s: CharSequence, sp: Float = 15f, color: Int = Theme.text, bold: Boolean = false) =
    android.widget.TextView(this).apply {
        text = s; textSize = sp; setTextColor(color)
        typeface = if (bold) Theme.faceBold else Theme.face
        if (sp >= 24f) letterSpacing = -.01f
    }
