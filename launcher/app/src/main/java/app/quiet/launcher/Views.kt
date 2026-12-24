package app.quiet.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import kotlin.math.abs
import kotlin.math.roundToInt

/** An app, shortcut or folder: icon, label and badge drawn in one pass. */
class IconView(c: Context) : View(c) {
    private var bmp: Bitmap? = null
    private var minis: List<Bitmap> = emptyList()
    private var folder = false
    private var label = ""
    private var shown = true
    private var badge = 0
    private var shield = false
    private val shieldIcon by lazy { context.getDrawable(R.drawable.g_private_badge)!! }
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val round = Store.iconShape == "Circle"
    private val glass = Glass(if (round) 99.dp.toFloat() else 19.dp.toFloat(), .2f)
    private val iconPx get() = Store.iconSize.dp

    init {
        isClickable = true; isLongClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun icon(b: Bitmap?, text: String, showLabel: Boolean, color: Int, count: Int = 0, private: Boolean = false) {
        shield = private
        bind(b, emptyList(), false, text, showLabel, color, count)
    }
    fun folder(icons: List<Bitmap>, text: String, showLabel: Boolean, color: Int, count: Int) {
        shield = false
        bind(null, icons.take(4), true, text, showLabel, color, count)
    }

    private fun bind(b: Bitmap?, m: List<Bitmap>, f: Boolean, text: String, showLabel: Boolean, color: Int, count: Int) {
        bmp = b; minis = m; folder = f; label = text; shown = showLabel; badge = count
        tp.color = color; tp.typeface = Theme.weight(500); tp.textSize = 12.5f * resources.displayMetrics.scaledDensity
        if (color == Color.WHITE) tp.setShadowLayer(8f, 0f, 1.5f, 0x66000000) else tp.clearShadowLayer()
        contentDescription = when {
            count > 0 -> "$text, $count notifications"
            f -> "$text, folder"
            else -> text
        }
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w),
        if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else height(shown))

    override fun setPressed(p: Boolean) {
        super.setPressed(p)
        animate().scaleX(if (p) .92f else 1f).scaleY(if (p) .92f else 1f).setDuration(if (p) 90 else 260).setInterpolator(Theme.ease).start()
    }

    private fun room(x: Float, y: Float, s: Float) = (s * Icons.MARGIN).let { RectF(x - it, y - it, x + s + it, y + s + it) }

    override fun onDraw(c: Canvas) {
        val s = iconPx.coerceAtMost(minOf(width, height)).toFloat()
        val textH = if (shown) tp.textSize * 2.2f else 0f
        val left = (width - s) / 2
        val top = ((height - s - textH) / 2).coerceAtLeast(0f)
        if (folder) {
            glass.setBounds(left.toInt(), top.toInt(), (left + s).toInt(), (top + s).toInt())
            glass.draw(c)
            val m = s * if (round) .28f else .34f; val gap = s * if (round) .06f else .08f; val o = (s - 2 * m - gap) / 2
            minis.forEachIndexed { i, b ->
                val x = left + o + (i % 2) * (m + gap); val y = top + o + (i / 2) * (m + gap)
                c.drawBitmap(b, null, room(x, y, m), pic)
            }
        } else bmp?.let { c.drawBitmap(it, null, room(left, top, s), pic) }

        if (shield) {
            // Private Space apps carry a small shield, wherever they appear.
            val k = s / 62f; val x = left + s - 12 * k; val y = top + s - 11 * k
            dot.color = Color.WHITE; c.drawCircle(x, y, 13 * k, dot)
            val h = (8 * k).toInt(); shieldIcon.setBounds(x.toInt() - h, y.toInt() - h, x.toInt() + h, y.toInt() + h); shieldIcon.draw(c)
        }
        if (badge > 0) {
            val number = Store.badgeNumbers
            val r = if (number) 9.dp.toFloat() else 6.dp.toFloat()
            dot.color = Theme.accent
            c.drawCircle(left + s - r * .6f, top + r * .6f, r, dot)
            if (number) {
                dot.color = Theme.onAccent; dot.textAlign = Paint.Align.CENTER; dot.textSize = 11.dp.toFloat()
                c.drawText(if (badge > 99) "99" else "$badge", left + s - r * .6f, top + r * .6f + 4.dp, dot)
            }
        }
        if (shown) {
            val t = TextUtils.ellipsize(label, tp, width - 6.dp.toFloat(), TextUtils.TruncateAt.END)
            c.drawText(t, 0, t.length, width / 2f, top + s + tp.textSize * 1.7f, tp)
        }
    }

    companion object { fun height(labels: Boolean) = Store.iconSize.dp + if (labels) 42.dp else 16.dp }
}

/** Built-in clock: date, time, then next alarm and battery. Needs no permission. */
@SuppressLint("ViewConstructor")
class ClockTile(c: Context, onTap: () -> Unit) : LinearLayout(c) {
    private val alarm = chip(R.drawable.g_alarm)
    private val battery = chip(R.drawable.g_battery)
    private val watch = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = status(i) }

    init {
        orientation = VERTICAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(14.dp, 0, 14.dp, 0)
        fun clock(size: Float, h12: String, h24: String, w: Int) = TextClock(c).apply {
            format12Hour = h12; format24Hour = h24; setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size); setTextColor(Theme.onWall)
            typeface = Theme.weight(w); includeFontPadding = false
            if (Theme.onWall == Color.WHITE) setShadowLayer(18f, 0f, 2f, 0x40000000)
        }
        addView(clock(20f, "EEEE, MMMM d", "EEEE, d MMMM", 500).apply { setPadding(4.dp, 0, 0, 0) })
        addView(clock(104f, "h:mm", "HH:mm", 400).apply { letterSpacing = -.045f; setPadding(0, 2.dp, 0, 6.dp) })
        addView(LinearLayout(c).apply { setPadding(4.dp, 0, 0, 0); addView(alarm); addView(battery) })
        setOnClickListener { onTap() }
    }

    private fun chip(icon: Int) = context.text("", 15f, Theme.onWall).apply {
        typeface = Theme.weight(500); gravity = Gravity.CENTER_VERTICAL; visibility = GONE
        setCompoundDrawables(context.glyph(icon, Theme.onWall, 18), null, null, null); compoundDrawablePadding = 5.dp
        setPadding(0, 0, 16.dp, 0)
    }

    private fun status(i: Intent?) {
        if (i?.action == Intent.ACTION_BATTERY_CHANGED) {
            val max = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / max
            battery.visibility = if (level >= 0) VISIBLE else GONE
            battery.text = if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) "$level%, charging" else "$level%"
        }
        val next = context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime
        // Only an alarm in the next day is worth a glance.
        val soon = next != null && next - System.currentTimeMillis() < 24 * 3600_000L
        alarm.visibility = if (soon) VISIBLE else GONE
        if (soon) alarm.text = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(next!!))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        status(context.registerReceiver(watch, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
        }, Context.RECEIVER_NOT_EXPORTED))
    }

    override fun onDetachedFromWindow() {
        try { context.unregisterReceiver(watch) } catch (_: IllegalArgumentException) { }
        super.onDetachedFromWindow()
    }
}

/** Built-in search bar. */
@SuppressLint("ViewConstructor")
class SearchTile(c: Context, onTap: () -> Unit) : FrameLayout(c) {
    init {
        addView(c.text("Search", 17f, Theme.onWall.alpha(.85f)).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(20.dp, 0, 20.dp, 0)
            setCompoundDrawables(c.glyph(R.drawable.g_search, Theme.onWall, 22), null, null, null); compoundDrawablePadding = 14.dp
            background = Glass(99.dp.toFloat())
            setOnClickListener { onTap() }
        }, LayoutParams(-1, 58.dp, Gravity.CENTER).apply { marginStart = 4.dp; marginEnd = 4.dp })
    }
}

/**
 * Frame around widgets. Detects long press even when the widget takes the touch,
 * and flips between widgets with a vertical swipe when it holds a stack.
 */
@SuppressLint("ViewConstructor")
class WidgetFrame(c: Context, val stacked: Boolean, val onLong: (WidgetFrame) -> Unit) : FrameLayout(c) {
    var index = 0; private set
    var onFlip: ((Int) -> Unit)? = null
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var dx = 0f; private var dy = 0f
    private var fired = false
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG)
    private val press = Runnable {
        fired = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLong(this)
    }

    fun show(i: Int) {
        index = i.coerceIn(0, (childCount - 1).coerceAtLeast(0))
        for (n in 0 until childCount) getChildAt(n).visibility = if (n == index) VISIBLE else INVISIBLE
        invalidate()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx = e.x; dy = e.y; fired = false
                postDelayed(press, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (abs(e.x - dx) > slop || abs(e.y - dy) > slop) removeCallbacks(press)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> removeCallbacks(press)
        }
        super.dispatchTouchEvent(e)
        return true
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (fired) return true
        return stacked && e.actionMasked == MotionEvent.ACTION_MOVE && abs(e.y - dy) > slop &&
            abs(e.y - dy) > abs(e.x - dx) && !scrollableAt(getChildAt(index), e.x, e.y, if (e.y < dy) 1 else -1)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (stacked && !fired && e.actionMasked == MotionEvent.ACTION_UP && abs(e.y - dy) > slop * 2) {
            val up = e.y < dy
            show((index + (if (up) 1 else childCount - 1)) % childCount)
            getChildAt(index).apply {
                translationY = (if (up) 1 else -1) * height * .25f; alpha = 0f
                animate().translationY(0f).alpha(1f).setDuration(200).start()
            }
            onFlip?.invoke(index)
        }
        return true
    }

    override fun onDetachedFromWindow() { removeCallbacks(press); super.onDetachedFromWindow() }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        if (!stacked) return
        val gap = 9.dp; var y = height / 2f - (childCount - 1) * gap / 2f
        for (i in 0 until childCount) {
            dots.color = Theme.onWall.alpha(if (i == index) .95f else .35f)
            c.drawCircle(width - 4.dp.toFloat(), y, 2.5f * density, dots); y += gap
        }
    }
}

/** True if something under (x, y) can itself scroll vertically in [dir]. */
fun scrollableAt(v: View?, x: Float, y: Float, dir: Int): Boolean {
    if (v == null || v.visibility != View.VISIBLE) return false
    if (v.canScrollVertically(dir)) return true
    if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) {
        val k = v.getChildAt(i)
        val lx = x + v.scrollX - k.left; val ly = y + v.scrollY - k.top
        if (lx >= 0 && ly >= 0 && lx < k.width && ly < k.height && scrollableAt(k, lx, ly, dir)) return true
    }
    return false
}

/** One page of the home grid, also used for the dock. */
class CellGrid(c: Context, var cols: Int, var rows: Int) : ViewGroup(c) {
    val cw get() = (width - paddingLeft - paddingRight).coerceAtLeast(1) / cols.toFloat()
    val ch get() = (height - paddingTop - paddingBottom).coerceAtLeast(1) / rows.toFloat()
    private var ghost: IntArray? = null
    private val ghostGlass = Glass(24.dp.toFloat(), .2f)

    init { setWillNotDraw(false); clipChildren = false; clipToPadding = false }

    fun put(v: View, i: Item) { v.tag = i; addView(v) }
    fun find(i: Item): View? = (0 until childCount).map { getChildAt(it) }.firstOrNull { it.tag === i }

    /** Highlights where a drop would land. */
    fun ghost(x: Int, y: Int, w: Int, h: Int) { ghost = intArrayOf(x, y, w, h); invalidate() }
    fun clearGhost() { if (ghost != null) { ghost = null; invalidate() } }

    override fun onDraw(c: Canvas) {
        val g = ghost ?: return
        val l = paddingLeft + g[0] * cw; val t = paddingTop + g[1] * ch
        ghostGlass.setBounds((l + 4.dp).toInt(), (t + 4.dp).toInt(), (l + g[2] * cw - 4.dp).toInt(), (t + g[3] * ch - 4.dp).toInt())
        ghostGlass.draw(c)
    }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); val h = MeasureSpec.getSize(hs)
        setMeasuredDimension(w, h)
        val uw = (w - paddingLeft - paddingRight) / cols.toFloat(); val uh = (h - paddingTop - paddingBottom) / rows.toFloat()
        for (n in 0 until childCount) {
            val v = getChildAt(n); val i = v.tag as Item
            v.measure(MeasureSpec.makeMeasureSpec((i.w * uw).toInt(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((i.h * uh).toInt(), MeasureSpec.EXACTLY))
        }
    }

    /** Dock only: an upward swipe, with the icon it started on. Pages leave this to [Pager]. */
    var onSwipeUp: ((View?) -> Unit)? = null
    private var dx = 0f; private var dy = 0f
    private val slop = ViewConfiguration.get(c).scaledTouchSlop

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { dx = e.x; dy = e.y }
        return onSwipeUp != null && e.actionMasked == MotionEvent.ACTION_MOVE && dy - e.y > slop && dy - e.y > abs(e.x - dx)
    }

    /** Only reached with events after a swipe was caught; a first touch on an empty cell belongs to the page below. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (onSwipeUp == null || e.actionMasked == MotionEvent.ACTION_DOWN) return false
        if (e.actionMasked == MotionEvent.ACTION_UP && dy - e.y > 36.dp) onSwipeUp?.invoke(under(dx, dy))
        return true
    }

    fun under(x: Float, y: Float) = (0 until childCount).map { getChildAt(it) }
        .firstOrNull { it.visibility == VISIBLE && x >= it.left && x < it.right && y >= it.top && y < it.bottom }

    override fun onLayout(ch0: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (n in 0 until childCount) {
            val v = getChildAt(n); val i = v.tag as Item
            val x = paddingLeft + (i.x * cw).toInt(); val y = paddingTop + (i.y * ch).toInt()
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        }
    }
}

/** Horizontal home pages plus every home gesture. */
@SuppressLint("ViewConstructor")
class Pager(c: Context, private val onGesture: (String) -> Unit, private val onEmptyLong: (Float, Float) -> Unit) : ViewGroup(c) {
    var page = 0; private set
    var onScroll: ((Float) -> Unit)? = null
    /** Upward pull that follows the finger: begin returns false to fall back to a plain gesture. */
    var pullBegin: (() -> Boolean)? = null
    var pullMove: ((Float) -> Unit)? = null
    var pullEnd: ((Float, Float) -> Unit)? = null
    /** Runs an icon's own swipe-up action. */
    var onIconSwipe: ((View) -> Unit)? = null
    private var icon: View? = null
    private var pulling = false
    private var canPull = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var dx = 0f; private var dy = 0f; private var startScroll = 0
    private var mode = 0 // 0 undecided, 1 paging, 2 vertical, 3 done
    private var fingers = 1
    private var vt: VelocityTracker? = null
    private var anim: ValueAnimator? = null

    private val taps = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { onGesture("Double tap"); return true }
        override fun onLongPress(e: MotionEvent) {
            if (mode == 0 && fingers == 1) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); mode = 3; onEmptyLong(e.x, e.y)
            }
        }
    })
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (d.scaleFactor < .8f && mode != 3) { mode = 3; settle(0f); onGesture("Pinch in") }
            return false // keep accumulating from the start of the pinch
        }
    }).apply { isQuickScaleEnabled = false }

    fun go(p: Int, animate: Boolean = true) {
        page = p.coerceIn(0, (childCount - 1).coerceAtLeast(0))
        anim?.cancel()
        val target = page * width
        if (!animate || width == 0) { scrollX = target; report(); return }
        anim = ValueAnimator.ofInt(scrollX, target).apply {
            duration = 420; interpolator = Theme.ease
            addUpdateListener { scrollX = it.animatedValue as Int; report() }
            start()
        }
    }

    private fun report() = onScroll?.invoke(if (width == 0) 0f else scrollX / width.toFloat()).let { }

    private fun settle(vx: Float) {
        if (width == 0) return
        val at = scrollX / width.toFloat()
        go(when {
            vx < -600 -> kotlin.math.floor(at).toInt() + 1
            vx > 600 -> kotlin.math.ceil(at).toInt() - 1
            else -> at.roundToInt()
        })
    }

    private fun track(e: MotionEvent) {
        pinch.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx = e.x; dy = e.y; mode = 0; fingers = 1; startScroll = scrollX; icon = null
                anim?.cancel()
                vt?.recycle(); vt = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_POINTER_DOWN -> fingers = maxOf(fingers, e.pointerCount)
            MotionEvent.ACTION_MOVE -> if (mode == 0) {
                val mx = e.x - dx; val my = e.y - dy
                if (abs(mx) > slop && abs(mx) > abs(my) && fingers == 1) { mode = 1; startScroll = scrollX; dx = e.x }
                else if (abs(my) > slop && abs(my) > abs(mx)) { mode = 2; canPull = true }
            }
        }
        // Velocity in screen space: our own scrolling must not feed back into it.
        val o = MotionEvent.obtain(e); o.setLocation(e.rawX, e.rawY); vt?.addMovement(o); o.recycle()
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        track(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (mode == 0 && scrollX != page * width) settle(0f)
            return false
        }
        if (fingers > 1) return true
        if (mode == 2) {
            // Leave vertical swipes to scrolling widgets and stacks.
            val grid = getChildAt(page) as? CellGrid ?: return true
            for (i in 0 until grid.childCount) {
                val v = grid.getChildAt(i)
                if (dx >= v.left && dx < v.right && dy >= v.top && dy < v.bottom &&
                    ((v as? WidgetFrame)?.stacked == true || scrollableAt(v, dx - v.left, dy - v.top, if (e.y < dy) 1 else -1))) {
                    mode = 3; return false
                }
            }
            if (e.y < dy) icon = (grid.under(dx, dy) as? IconView)?.takeIf { (it.tag as? Item)?.swipe?.isNotEmpty() == true }
            return true
        }
        return mode == 1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_DOWN) track(e) // DOWN was tracked while intercepting
        taps.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (mode == 1) {
                val max = (childCount - 1) * width
                var s = startScroll - (e.x - dx)
                if (s < 0) s *= .3f else if (s > max) s = max + (s - max) * .3f
                scrollX = s.toInt(); report()
            } else if (mode == 2) {
                if (canPull) { canPull = false; if (fingers == 1 && e.y < dy && icon == null) pulling = pullBegin?.invoke() == true }
                if (pulling) pullMove?.invoke(dy - e.y)
            }
            MotionEvent.ACTION_UP -> {
                vt?.computeCurrentVelocity(1000)
                if (pulling) { pulling = false; pullEnd?.invoke(dy - e.y, -(vt?.yVelocity ?: 0f)); settle(0f) }
                else if (mode == 1) settle(vt?.xVelocity ?: 0f)
                else if (icon != null && mode == 2 && fingers == 1) { if (dy - e.y > 36.dp) onIconSwipe?.invoke(icon!!); settle(0f) }
                else {
                    if (mode == 2 && abs(e.y - dy) > 48.dp)
                        onGesture((if (fingers > 1) "Two-finger swipe " else "Swipe ") + if (e.y < dy) "up" else "down")
                    settle(0f)
                }
                mode = 0
            }
            MotionEvent.ACTION_CANCEL -> { if (pulling) { pulling = false; pullEnd?.invoke(0f, 0f) }; settle(0f); mode = 0 }
        }
        return true
    }

    override fun onMeasure(ws: Int, hs: Int) {
        setMeasuredDimension(MeasureSpec.getSize(ws), MeasureSpec.getSize(hs))
        for (i in 0 until childCount) getChildAt(i).measure(
            MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).layout(i * width, 0, (i + 1) * width, height)
        if (changed) scrollX = page * width
    }

    override fun shouldDelayChildPressedState() = true
}

class PageDots(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var count = 1; set(v) { field = v; invalidate() }
    var at = 0f; set(v) { field = v; invalidate() }
    override fun onDraw(c: Canvas) {
        if (count < 2) return
        // The current page is a short bar that slides and stretches between dots.
        val gap = 14 * density; val r = 3 * density
        var x = (width - (count - 1) * gap) / 2f
        for (i in 0 until count) {
            val near = (1 - abs(at - i)).coerceIn(0f, 1f)
            p.color = Theme.onWall.alpha(.38f + .57f * near)
            c.drawRoundRect(x - r - 4 * density * near, height / 2f - r, x + r + 4 * density * near, height / 2f + r, r, r, p); x += gap
        }
    }
}

/** Material 3 switch. */
@SuppressLint("ViewConstructor")
class Toggle(c: Context, private val on: Boolean) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(42.dp, 25.dp)
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat(); val line = 2 * density
        p.style = if (on) Paint.Style.FILL else Paint.Style.STROKE
        p.strokeWidth = line; p.color = if (on) Theme.accent else Theme.dim.alpha(.6f)
        val i = if (on) 0f else line / 2
        c.drawRoundRect(i, i, w - i, h - i, h / 2, h / 2, p)
        p.style = Paint.Style.FILL; p.color = if (on) Theme.onAccent else Theme.dim
        c.drawCircle(if (on) w - h / 2 else h / 2, h / 2, (if (on) 9.5f else 6.5f) * density, p)
    }
}

/** Drag the edges to resize a widget; tap outside to finish. */
@SuppressLint("ViewConstructor")
class Resizer(c: Context, private val grid: CellGrid, private val item: Item, private val layout: Layout,
              private val changed: () -> Unit, private val done: () -> Unit) : View(c) {
    private val glass = Glass(20.dp.toFloat(), .08f)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private var side = -1
    private var orig = IntArray(4)
    private var sx = 0f; private var sy = 0f

    private fun box(): RectF {
        val a = IntArray(2); val b = IntArray(2)
        grid.getLocationInWindow(a); getLocationInWindow(b)
        val l = a[0] - b[0] + grid.paddingLeft + item.x * grid.cw
        val t = a[1] - b[1] + grid.paddingTop + item.y * grid.ch
        return RectF(l, t, l + item.w * grid.cw, t + item.h * grid.ch)
    }

    private fun knobs(r: RectF) = listOf(r.left to r.centerY(), r.centerX() to r.top, r.right to r.centerY(), r.centerX() to r.bottom)

    override fun onDraw(c: Canvas) {
        val r = box()
        glass.setBounds(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()); glass.draw(c)
        knob.color = Theme.accent
        for ((x, y) in knobs(r)) c.drawCircle(x, y, 9.dp.toFloat(), knob)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sx = e.x; sy = e.y
                orig = intArrayOf(item.x, item.y, item.w, item.h)
                val near = knobs(box()).map { (x, y) -> maxOf(abs(x - e.x), abs(y - e.y)) }
                side = near.indices.minBy { near[it] }.takeIf { near[it] < 36.dp } ?: -1
                if (side < 0) done()
            }
            MotionEvent.ACTION_MOVE -> if (side >= 0) {
                val mx = ((e.x - sx) / grid.cw).roundToInt(); val my = ((e.y - sy) / grid.ch).roundToInt()
                var (x, y, w, h) = orig
                when (side) {
                    0 -> { val d = mx.coerceAtMost(w - 1); x += d; w -= d }
                    1 -> { val d = my.coerceAtMost(h - 1); y += d; h -= d }
                    2 -> w = (w + mx).coerceAtLeast(1)
                    3 -> h = (h + my).coerceAtLeast(1)
                }
                if ((x != item.x || y != item.y || w != item.w || h != item.h) &&
                    layout.free(item.page, x, y, w, h, grid.cols, grid.rows, item)) {
                    item.x = x; item.y = y; item.w = w; item.h = h
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    changed(); invalidate()
                }
            }
        }
        return true
    }
}
