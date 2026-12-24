package app.quiet.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** Draws every icon in the chosen shape, from the chosen pack, optionally tinted to the wallpaper. */
class Icons(private val ctx: Context) {
    private val density = ctx.resources.displayMetrics.density
    private val size = (Store.iconSize * density).toInt()
    private val pack = Store.iconPack.takeIf { it.isNotEmpty() }?.let { runCatching { Pack(ctx, it) }.getOrNull() }
    private val themed = Store.themedIcons
    private val shape = Store.iconShape

    /** An icon the user chose for [key], if there is one. */
    fun custom(key: String): Bitmap? = Store.icon(key)?.let { (b, whole) ->
        val d = android.graphics.drawable.BitmapDrawable(ctx.resources, b)
        if (whole) cut(bitmap { c -> d.setBounds(0, 0, size, size); d.draw(c) }) else lift(raw(d))
    }

    fun forApp(a: LauncherActivityInfo, key: String): Bitmap {
        custom(key)?.let { return it }
        pack?.icon(a.componentName.flattenToString())?.let { return lift(raw(it)) }
        return render(a.getIcon(ctx.resources.displayMetrics.densityDpi.coerceAtLeast(480)))
    }

    private fun bitmap(draw: (Canvas) -> Unit) =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    private fun raw(d: Drawable) = bitmap { d.setBounds(0, 0, size, size); d.draw(it) }

    /** Bakes a soft contact shadow around the icon, so drawing it stays a single bitmap blit. */
    private fun lift(b: Bitmap): Bitmap {
        val m = (size * MARGIN).toInt(); val at = IntArray(2)
        val shade = b.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(size * .055f, BlurMaskFilter.Blur.NORMAL) }, at)
        return Bitmap.createBitmap(size + 2 * m, size + 2 * m, Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            c.drawBitmap(shade, (m + at[0]).toFloat(), m + at[1] + size * .03f, Paint().apply { color = 0x4D000000 })
            c.drawBitmap(b, m.toFloat(), m.toFloat(), null)
        }
    }

    fun render(d: Drawable): Bitmap {
        val mono = if (themed && d is AdaptiveIconDrawable) d.monochrome else null
        if (shape == "Original" && mono == null) return lift(raw(d))
        val s = size.toFloat()
        val square = bitmap { c ->
            val pad = (s / 4).toInt() // adaptive layers are 108dp around a 72dp viewport
            when {
                mono != null -> {
                    c.drawColor(Theme.iconBg)
                    mono.mutate().setTint(Theme.iconFg)
                    mono.setBounds(-pad, -pad, size + pad, size + pad); mono.draw(c)
                }
                d is AdaptiveIconDrawable -> listOfNotNull(d.background, d.foreground).forEach {
                    it.setBounds(-pad, -pad, size + pad, size + pad); it.draw(c)
                }
                else -> {
                    c.drawColor(Color.WHITE)
                    val m = (s * .14f).toInt()
                    d.setBounds(m, m, size - m, size - m); d.draw(c)
                }
            }
        }
        return cut(square)
    }

    /** Painting the picture through a shader gives smooth edges; clipPath leaves them jagged. */
    private fun cut(square: Bitmap) = lift(bitmap { c ->
        c.drawPath(path(shape, size.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        })
    })

    companion object {
        /** Room for the shadow on each side, as a fraction of the icon. */
        const val MARGIN = .12f
        val SHAPES = listOf("Squircle", "Circle", "Rounded", "Teardrop", "Original")

        fun path(shape: String, s: Float) = Path().apply {
            when (shape) {
                "Circle" -> addCircle(s / 2, s / 2, s / 2, Path.Direction.CW)
                "Rounded" -> addRoundRect(0f, 0f, s, s, s * .2f, s * .2f, Path.Direction.CW)
                "Teardrop" -> addRoundRect(0f, 0f, s, s,
                    floatArrayOf(s / 2, s / 2, s / 2, s / 2, s * .12f, s * .12f, s / 2, s / 2), Path.Direction.CW)
                else -> { // superellipse |x|^4 + |y|^4 = 1
                    for (i in 0..72) {
                        val t = i * Math.PI / 36
                        val x = sign(cos(t)) * abs(cos(t)).pow(.5)
                        val y = sign(sin(t)) * abs(sin(t)).pow(.5)
                        val px = (s / 2 * (1 + x)).toFloat(); val py = (s / 2 * (1 + y)).toFloat()
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
            }
        }

        /** Installed icon packs as package name to label. */
        fun packs(ctx: Context): List<Pair<String, String>> {
            val pm = ctx.packageManager
            return listOf(
                Intent("org.adw.launcher.THEMES"),
                Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME"),
            ).flatMap { pm.queryIntentActivities(it, 0) }
                .map { it.activityInfo.packageName to it.activityInfo.applicationInfo.loadLabel(pm).toString() }
                .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        }
    }

    /** Reads the common appfilter.xml format used by almost every icon pack. */
    class Pack(ctx: Context, val pkg: String) {
        private val res: Resources = ctx.packageManager.getResourcesForApplication(pkg)
        private val names = HashMap<String, String>()

        init {
            val id = res.getIdentifier("appfilter", "xml", pkg)
            if (id != 0) res.getXml(id).use { read(it) }
            else res.assets.open("appfilter.xml").use { s ->
                read(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(s, null) })
            }
        }

        private fun read(x: XmlPullParser) {
            while (x.next() != XmlPullParser.END_DOCUMENT) {
                if (x.eventType != XmlPullParser.START_TAG || x.name != "item") continue
                val c = x.getAttributeValue(null, "component") ?: continue
                val d = x.getAttributeValue(null, "drawable") ?: continue
                names.putIfAbsent(c.removePrefix("ComponentInfo{").removeSuffix("}"), d)
            }
        }

        /** Every icon in the pack by name, for choosing one by hand. */
        val all get() = names.values.distinct().sorted()

        fun icon(component: String): Drawable? = names[component]?.let(::drawable)

        fun drawable(name: String): Drawable? {
            val id = res.getIdentifier(name, "drawable", pkg)
            return if (id == 0) null else runCatching { res.getDrawable(id, null) }.getOrNull()
        }
    }
}
