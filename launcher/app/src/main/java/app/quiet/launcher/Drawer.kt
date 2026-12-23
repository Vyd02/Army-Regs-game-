package app.quiet.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** The app page: automatic categories, a grid, and an A to Z index on the scroll bar. */
@SuppressLint("ViewConstructor")
class Drawer(
    c: Context, private val source: () -> List<AppEntry>, private val heading: String?,
    private val open: (AppEntry, View) -> Unit, private val hold: (AppEntry, View) -> Unit,
    private val privateRow: (() -> Pair<String, () -> Unit>?)?, private val close: () -> Unit,
) : LinearLayout(c) {
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var apps: List<AppEntry> = emptyList()
    private var cats: List<String> = emptyList()
    private var cat = "All"
    private var dx = 0f; private var dy = 0f; private var swipe = 0

    private val adapter = object : BaseAdapter() {
        override fun getCount() = apps.size
        override fun getItem(p: Int) = apps[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, old: View?, parent: ViewGroup): View {
            val a = apps[p]
            return ((old as? IconView) ?: IconView(context)).apply {
                icon(a.icon, a.label, Store.labelsDrawer, Color.WHITE, Badges.of(a))
                setOnClickListener { open(a, this) }
                setOnLongClickListener { hold(a, this); true }
            }
        }
    }
    private val grid = GridView(c).apply {
        numColumns = Store.drawerColumns; adapter = this@Drawer.adapter
        selector = android.graphics.drawable.ColorDrawable(0); verticalSpacing = 6.dp
        isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(8.dp, 8.dp, 0, 16.dp)
        isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(24.dp)
    }
    private val index = LetterIndex(c) { letter ->
        val at = apps.indexOfFirst { it.letter == letter }
        if (at >= 0) grid.setSelection(at)
    }
    private val tabs = LinearLayout(c)
    private val tabScroll = HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }
    private val privateButton = c.text("", 14f, Theme.accent, true).apply { gravity = Gravity.CENTER; setPadding(0, 10.dp, 0, 10.dp) }
    private val empty = c.text("", 15f, Color.WHITE.alpha(.7f)).apply { gravity = Gravity.CENTER }

    init {
        orientation = VERTICAL
        if (heading != null) addView(c.text(heading, 22f, bold = true).apply { setPadding(20.dp, 12.dp, 20.dp, 4.dp) })
        addView(LinearLayout(c).apply {
            addView(FrameLayout(c).apply {
                addView(grid); addView(empty, FrameLayout.LayoutParams(-1, -1))
            }, LayoutParams(0, -1, 1f))
            addView(index, LayoutParams(28.dp, -1))
        }, LayoutParams(-1, 0, 1f))
        addView(privateButton, LayoutParams(-1, -2))
        addView(tabScroll, LayoutParams(-1, -2))
        refresh()
    }

    fun refresh() {
        val all = source()
        val present = all.map { it.category }.toSet()
        cats = listOf("All") + Apps.BASE_CATEGORIES.filter { it in present } +
            (present - Apps.BASE_CATEGORIES.toSet() - setOf("Work", "Private")).sorted() +
            listOf("Work", "Private").filter { it in present }
        if (!Store.categoriesOn || heading != null) cats = listOf("All")
        if (cat !in cats) cat = "All"
        // Private Space apps appear only under their own tab.
        val showPrivate = "Private" !in cats
        apps = if (cat == "All") all.filter { showPrivate || it.category != "Private" } else all.filter { it.category == cat }
        empty.text = when {
            apps.isNotEmpty() -> ""
            !Apps.loaded -> "Loading your apps"
            heading != null -> "Nothing hidden yet.\nHold an app and choose Hide."
            else -> "No apps here"
        }
        adapter.notifyDataSetChanged()
        index.visibility = if (Store.sort == "A to Z" && apps.size > 15) View.VISIBLE else View.INVISIBLE
        index.letters = apps.map { it.letter }.distinct()
        val p = privateRow?.invoke()
        privateButton.visibility = if (p == null || (cat != "All" && cat != "Private")) View.GONE else View.VISIBLE
        privateButton.text = p?.first; privateButton.setOnClickListener { p?.second?.invoke() }
        buildTabs()
    }

    private fun buildTabs() {
        tabs.removeAllViews()
        tabScroll.visibility = if (cats.size > 1) View.VISIBLE else View.GONE
        tabs.setPadding(12.dp, 4.dp, 12.dp, 12.dp)
        for (n in cats) {
            val on = n == cat
            val v: TextView = context.text(n, 14f, if (on) 0xFF101416.toInt() else Color.WHITE, on).apply {
                setPadding(16.dp, 11.dp, 16.dp, 11.dp)
                background = if (on) android.graphics.drawable.GradientDrawable().apply { setColor(Theme.accent); cornerRadius = 99.dp.toFloat() }
                else Glass(99.dp.toFloat(), .08f)
                isSelected = on
                setOnClickListener { select(n) }
            }
            tabs.addView(v, LayoutParams(-2, -2).apply { marginEnd = 8.dp })
            if (on) tabScroll.post { tabScroll.smoothScrollTo((v.left - 60.dp).coerceAtLeast(0), 0) }
        }
    }

    private fun select(n: String) { cat = n; refresh(); grid.setSelection(0) }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dx = e.x; dy = e.y
                val onIndex = index.visibility == View.VISIBLE && e.x > width - 32.dp
                swipe = if (onIndex || (tabScroll.visibility == View.VISIBLE && e.y > tabScroll.top)) 3 else 0
            }
            MotionEvent.ACTION_MOVE -> if (swipe == 0) {
                val mx = e.x - dx; val my = e.y - dy
                if (abs(mx) > slop * 2 && abs(mx) > abs(my) * 1.5f && cats.size > 1) swipe = 1
                else if (my > slop && my > abs(mx) && !grid.canScrollVertically(-1)) swipe = 2
                else if (abs(my) > slop) swipe = 3
            }
        }
        return swipe == 1 || swipe == 2
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            if (swipe == 1 && abs(e.x - dx) > 48.dp)
                select(cats[(cats.indexOf(cat) + (if (e.x < dx) 1 else cats.size - 1)) % cats.size])
            else if (e.y - dy > 64.dp) close()
        }
        return true
    }
}

@SuppressLint("ViewConstructor")
class LetterIndex(c: Context, private val pick: (Char) -> Unit) : View(c) {
    var letters: List<Char> = emptyList(); set(v) { field = v; invalidate() }
    private var active: Char? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val step get() = (height / letters.size.coerceAtLeast(1).toFloat()).coerceAtMost(22.dp.toFloat())
    private val top0 get() = (height - step * letters.size) / 2

    override fun onDraw(c: Canvas) {
        letters.forEachIndexed { i, l ->
            val on = l == active
            p.typeface = if (on) Theme.faceBold else Theme.face
            p.color = if (on) Theme.accent else Color.WHITE.alpha(.7f)
            p.textSize = (if (on) 20 else 11).dp.toFloat()
            c.drawText("$l", width / 2f - if (on) 6.dp else 0, top0 + step * (i + .5f) + p.textSize * .36f, p)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> active = null
            else -> {
                val l = letters[((e.y - top0) / step).toInt().coerceIn(0, letters.size - 1)]
                if (l != active) { active = l; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); pick(l) }
            }
        }
        invalidate()
        return true
    }
}
