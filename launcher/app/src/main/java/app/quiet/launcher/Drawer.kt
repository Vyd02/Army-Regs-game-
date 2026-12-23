package app.quiet.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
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
    private val privateRow: (() -> Pair<String, () -> Unit>?)?, private val search: (() -> Unit)?, private val close: () -> Unit,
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
                icon(a.icon, a.label, Store.labelsDrawer, Theme.text, Badges.of(a))
                setOnClickListener { open(a, this) }
                setOnLongClickListener { hold(a, this); true }
            }
        }
    }
    private val grid = GridView(c).apply {
        numColumns = Store.drawerColumns; adapter = this@Drawer.adapter
        selector = android.graphics.drawable.ColorDrawable(0); verticalSpacing = 8.dp
        isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(10.dp, 4.dp, 0, 24.dp)
        isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(36.dp)
    }
    private val index = LetterIndex(c) { letter ->
        val at = apps.indexOfFirst { it.letter == letter }
        if (at >= 0) grid.setSelection(at)
    }.apply { onActive = { l -> bubble(l) } }
    private val letter = c.text("", 34f, Theme.onContainer, true).apply {
        gravity = Gravity.CENTER; background = fill(Theme.container, 99); alpha = 0f
    }
    private val title = c.text("", 36f).apply { typeface = Theme.weight(500); maxLines = 1 }
    private val tabs = LinearLayout(c)
    private val tabScroll = HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(tabs, FrameLayout.LayoutParams(-1, -2))
        background = fill(Theme.raised, 32); clipToOutline = true
    }
    private val privateButton = c.text("", 15f, Theme.onContainer).apply {
        typeface = Theme.weight(500); gravity = Gravity.CENTER_VERTICAL; setPadding(18.dp, 12.dp, 22.dp, 12.dp)
        setCompoundDrawables(c.glyph(R.drawable.g_shield, Theme.onContainer, 20), null, null, null); compoundDrawablePadding = 10.dp
        background = ripple(Theme.container, 99)
    }
    private val empty = c.text("", 16f, Theme.dim).apply { gravity = Gravity.CENTER }

    init {
        orientation = VERTICAL
        addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(24.dp, 20.dp, 16.dp, 14.dp)
            addView(title, LayoutParams(0, -2, 1f))
            if (search != null) addView(android.widget.ImageView(c).apply {
                setImageDrawable(c.glyph(R.drawable.g_search, Theme.text)); scaleType = android.widget.ImageView.ScaleType.CENTER
                background = ripple(Theme.raised, 99); contentDescription = "Search"; setOnClickListener { search.invoke() }
            }, LayoutParams(48.dp, 48.dp))
        })
        addView(FrameLayout(c).apply {
            addView(LinearLayout(c).apply {
                addView(FrameLayout(c).apply {
                    addView(grid); addView(empty, FrameLayout.LayoutParams(-1, -1))
                }, LayoutParams(0, -1, 1f))
                addView(index, LayoutParams(30.dp, -1))
            })
            addView(letter, FrameLayout.LayoutParams(72.dp, 72.dp, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = 44.dp })
        }, LayoutParams(-1, 0, 1f))
        addView(privateButton, LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = 12.dp })
        addView(tabScroll, LayoutParams(-1, -2).apply { setMargins(16.dp, 0, 16.dp, 12.dp) })
        refresh()
    }

    private fun bubble(l: Char?) {
        if (l != null) letter.text = "$l"
        letter.animate().alpha(if (l != null) 1f else 0f).setDuration(if (l != null) 60 else 220).start()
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
        title.text = heading ?: if (cat == "All") "All apps" else cat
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

    private fun iconFor(n: String) = when (n) {
        "All" -> R.drawable.g_apps; "Communication" -> R.drawable.g_chat; "Internet" -> R.drawable.g_globe
        "Games" -> R.drawable.g_game; "Media" -> R.drawable.g_media; "Utilities" -> R.drawable.g_tools
        "Settings" -> R.drawable.g_gear; "Work" -> R.drawable.g_work; "Private" -> R.drawable.g_shield
        else -> R.drawable.g_folder
    }

    /** Icons only, apart from the current category, which opens up to show its name. */
    private fun buildTabs() {
        tabs.removeAllViews()
        tabScroll.visibility = if (cats.size > 1) View.VISIBLE else View.GONE
        tabs.setPadding(6.dp, 6.dp, 6.dp, 6.dp)
        for (n in cats) {
            val on = n == cat
            val v: TextView = context.text(if (on) n else "", 15f, Theme.onAccent).apply {
                typeface = Theme.weight(600); gravity = Gravity.CENTER_VERTICAL; maxLines = 1
                setCompoundDrawables(context.glyph(iconFor(n), if (on) Theme.onAccent else Theme.dim, 24), null, null, null)
                compoundDrawablePadding = if (on) 8.dp else 0
                setPadding(if (on) 16.dp else 10.dp, 0, if (on) 20.dp else 10.dp, 0)
                background = ripple(if (on) Theme.accent else 0, 99)
                contentDescription = n; isSelected = on
                setOnClickListener { select(n) }
            }
            // Spare width goes between the icons, so the bar always fills evenly.
            if (tabs.childCount > 0) tabs.addView(View(context), LayoutParams(0, 1, 1f))
            tabs.addView(v, LayoutParams(-2, 52.dp))
            if (on) tabScroll.post { tabScroll.smoothScrollTo((v.left - 60.dp).coerceAtLeast(0), 0) }
        }
    }

    private fun select(n: String) {
        if (n == cat) { grid.smoothScrollToPosition(0); return }
        val dir = if (cats.indexOf(n) > cats.indexOf(cat)) 1 else -1
        cat = n; refresh(); grid.setSelection(0)
        for (v in listOf(grid, title)) {
            v.alpha = 0f; v.translationX = dir * 40f * density
            v.animate().alpha(1f).translationX(0f).setDuration(380).setInterpolator(Theme.ease).start()
        }
    }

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
    var onActive: ((Char?) -> Unit)? = null
    private var active: Char? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val step get() = (height / letters.size.coerceAtLeast(1).toFloat()).coerceAtMost(22.dp.toFloat())
    private val top0 get() = (height - step * letters.size) / 2

    override fun onDraw(c: Canvas) {
        letters.forEachIndexed { i, l ->
            val on = l == active
            p.typeface = if (on) Theme.faceBold else Theme.face
            p.color = if (on) Theme.accent else Theme.dim
            p.textSize = (if (on) 15 else 11).dp.toFloat()
            c.drawText("$l", width / 2f, top0 + step * (i + .5f) + p.textSize * .36f, p)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { active = null; onActive?.invoke(null) }
            else -> {
                val l = letters[((e.y - top0) / step).toInt().coerceIn(0, letters.size - 1)]
                if (l != active) { active = l; onActive?.invoke(l); performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); pick(l) }
            }
        }
        invalidate()
        return true
    }
}
