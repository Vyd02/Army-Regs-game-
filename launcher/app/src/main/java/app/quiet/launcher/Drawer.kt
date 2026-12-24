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
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * The app page. Big icons, one category at a time, and everything anchored to the bottom so a
 * short category stays within reach of a thumb.
 */
@SuppressLint("ViewConstructor")
class Drawer(
    c: Context, private val source: () -> List<AppEntry>, private val heading: String?,
    private val open: (AppEntry, View) -> Unit, private val hold: (AppEntry, View) -> Unit,
    private val search: () -> Unit, private val store: (Boolean) -> Unit, private val more: () -> Unit,
    private val close: () -> Unit, private val items: Items? = null,
) : LinearLayout(c) {
    /** Folders and shortcuts that live on the app page. */
    interface Items {
        fun icon(i: Item): android.graphics.Bitmap?
        fun open(i: Item, v: View)
        fun hold(i: Item, v: View)
    }

    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    /** Each is an [AppEntry] or an [Item]. */
    private var apps: List<Any> = emptyList()
    private var known: Map<String, AppEntry> = emptyMap()
    private var cats: List<String> = emptyList()
    var cat = ""; private set
    private var dx = 0f; private var dy = 0f; private var swipe = 0

    private val columns = Store.drawerColumns
    private val side = if (columns <= 4) 27.dp else 10.dp
    private val gapY = if (columns <= 3) 22.dp else 10.dp
    /** Distance from the screen edge to the first icon, shared by the title and buttons. */
    private val inset = side + (((resources.displayMetrics.widthPixels - 2 * side) / columns - Store.iconSize.dp) / 2).coerceAtLeast(0)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = apps.size
        override fun getItem(p: Int) = apps[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, old: View?, parent: ViewGroup): View {
            val a = apps[p]
            return ((old as? IconView) ?: IconView(context)).apply {
                if (a is Item) {
                    val kids = inside(a)
                    if (a.kind == Kind.FOLDER) folder(kids.map { it.icon }, a.title, Store.labelsDrawer, Color.WHITE, kids.sumOf(Badges::of))
                    else icon(items?.icon(a), a.title, Store.labelsDrawer, Color.WHITE)
                    setOnClickListener { items?.open(a, this) }
                    setOnLongClickListener { items?.hold(a, this); true }
                    return@apply
                }
                a as AppEntry
                icon(a.icon, a.label, Store.labelsDrawer, Color.WHITE, Badges.of(a), a.profile == Profile.PRIVATE)
                setOnClickListener { open(a, this) }
                setOnLongClickListener { hold(a, this); true }
            }
        }
    }
    private val grid = GridView(c).apply {
        numColumns = columns; adapter = this@Drawer.adapter
        selector = android.graphics.drawable.ColorDrawable(0); verticalSpacing = gapY
        isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(side, 6.dp, side, 26.dp)
        isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(28.dp); overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    private val letter = c.text("", 34f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = fill(Theme.accent, 99); alpha = 0f
    }
    private val index = LetterIndex(c) { l -> apps.indexOfFirst { (it as? AppEntry)?.letter == l }.let { if (it >= 0) grid.setSelection(it) } }
        .apply { onActive = ::bubble }
    private val title = c.text("", 28f, Color.WHITE).apply {
        typeface = Theme.title; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val searchButton = button(R.drawable.g_search, "Search") { search() }
    private val empty = c.text("", 16f, Color.WHITE.alpha(.85f)).apply { gravity = Gravity.CENTER }
    private val tabs = LinearLayout(c)
    private val bar = HorizontalScrollView(c).apply {
        isHorizontalScrollBarEnabled = false; isFillViewport = true; addView(tabs, FrameLayout.LayoutParams(-1, -1))
        background = fill(Color.WHITE.alpha(.14f), 22); clipToOutline = true
    }
    private val area = FrameLayout(c)

    init {
        orientation = VERTICAL; gravity = Gravity.BOTTOM
        addView(LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(inset, 0, (inset - 14.dp).coerceAtLeast(4.dp), 0)
            addView(title, LayoutParams(0, -2, 1f))
            if (heading == null) {
                addView(searchButton); addView(button(R.drawable.g_store, "App store") { store(cat == PRIVATE) }); addView(button(R.drawable.g_more, "App page options", more))
            }
        }, LayoutParams(-1, HEAD.dp))
        area.addView(grid); area.addView(empty, FrameLayout.LayoutParams(-1, -1))
        area.addView(index, FrameLayout.LayoutParams(26.dp, -1, Gravity.END))
        area.addView(letter, FrameLayout.LayoutParams(72.dp, 72.dp, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = 44.dp })
        addView(area, LayoutParams(-1, 0))
        addView(bar, LayoutParams(-1, BAR.dp).apply { setMargins(40.dp, 0, 40.dp, GAP.dp) })
        refresh()
    }

    private fun button(icon: Int, name: String, act: () -> Unit) = ImageView(context).apply {
        setImageDrawable(context.glyph(icon, Color.WHITE)); setPadding(10.dp, 11.dp, 10.dp, 11.dp)
        background = ripple(0, 99); contentDescription = name; setOnClickListener { act() }
        layoutParams = LayoutParams(46.dp, 48.dp)
    }

    /** The grid is only as tall as its apps need, up to the space there is. */
    override fun onMeasure(ws: Int, hs: Int) {
        val free = MeasureSpec.getSize(hs) - paddingTop - paddingBottom - HEAD.dp - (if (bar.visibility == VISIBLE) BAR.dp + GAP.dp else 0)
        val rows = (apps.size + columns - 1) / columns
        val need = if (rows == 0) 160.dp else rows * IconView.height(Store.labelsDrawer) + (rows - 1) * gapY + grid.paddingTop + grid.paddingBottom
        area.layoutParams.height = need.coerceIn(0, free.coerceAtLeast(0))
        super.onMeasure(ws, hs)
    }

    private fun bubble(l: Char?) {
        if (l != null) letter.text = "$l"
        letter.animate().alpha(if (l != null) 1f else 0f).setDuration(if (l != null) 60 else 220).start()
    }

    fun refresh() {
        val all = source()
        known = all.associateBy { it.key }
        // A folder with nothing left to show in it isn't drawn.
        val extra = if (heading != null || items == null) emptyList() else Store.drawerItems.filter { it.kind != Kind.FOLDER || inside(it).isNotEmpty() }
        val present = (all.map { it.category } + extra.map { it.cat }).toSet()
        cats = when {
            heading != null || !Store.categoriesOn -> listOf(ALL)
            else -> (if (Store.allTab) listOf(ALL) else emptyList()) + Apps.BASE_CATEGORIES.filter { it in present } +
                (present - Apps.BASE_CATEGORIES.toSet() - setOf("Work", PRIVATE)).sorted() + listOf("Work").filter { it in present }
        }.ifEmpty { listOf(ALL) }
        // Private Space has no icon in the bar: you get to it from the menu.
        if (cat !in cats && !(cat == PRIVATE && PRIVATE in present)) cat = cats.first()
        val put = extra.filter { it.kind == Kind.FOLDER }.flatMap { f -> f.children.map { it.key } }.toSet()
        val here = extra.filter { cat == ALL || it.cat == cat }.sortedBy { it.title.lowercase() }.partition { it.kind == Kind.FOLDER }
        val plain = when {
            heading != null -> all
            cat == ALL -> all.filter { it.category != PRIVATE }
            else -> all.filter { it.category == cat && it.key !in put }
        }
        apps = here.first + plain + here.second
        title.text = heading ?: when (cat) { ALL -> "Apps"; PRIVATE -> "Private space"; else -> cat }
        searchButton.visibility = if (cat == PRIVATE) GONE else VISIBLE
        empty.text = when {
            apps.isNotEmpty() -> ""
            !Apps.loaded -> "Loading your apps"
            heading != null -> "Nothing hidden yet.\nHold an app and choose Hide."
            else -> "No apps here"
        }
        adapter.notifyDataSetChanged()
        index.visibility = if (Store.sort == "A to Z" && plain.size > 24) View.VISIBLE else View.INVISIBLE
        index.letters = plain.map { it.letter }.distinct()
        buildTabs()
        requestLayout()
    }

    private fun inside(f: Item) = f.children.mapNotNull { known[it.key] }

    private fun iconFor(n: String) = when (n) {
        ALL -> R.drawable.g_apps; "Contacts" -> R.drawable.g_chat; "Internet" -> R.drawable.g_nodes
        "Games" -> R.drawable.g_game; "Media" -> R.drawable.g_media; "Utilities" -> R.drawable.g_shapes
        "Settings" -> R.drawable.g_gear; "Work" -> R.drawable.g_work
        else -> R.drawable.g_folder
    }

    private fun buildTabs() {
        tabs.removeAllViews()
        bar.visibility = if (cats.size > 1) View.VISIBLE else View.GONE
        tabs.setPadding(10.dp, 0, 10.dp, 0); tabs.gravity = Gravity.CENTER_VERTICAL
        for (n in cats) {
            val on = n == cat
            val v = ImageView(context).apply {
                setImageDrawable(context.glyph(iconFor(n), Color.WHITE)); setPadding(0, 7.dp, 0, 7.dp)
                background = ripple(if (on) Color.WHITE.alpha(.2f) else 0, 16)
                contentDescription = n; isSelected = on; minimumWidth = 46.dp
                setOnClickListener { select(n) }
                setOnLongClickListener { more(); true }
            }
            tabs.addView(v, LayoutParams(0, 42.dp, 1f).apply { marginStart = 1.dp; marginEnd = 1.dp })
            if (on) bar.post { bar.smoothScrollTo((v.left - 60.dp).coerceAtLeast(0), 0) }
        }
    }

    fun select(n: String) {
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
                val onIndex = index.visibility == View.VISIBLE && e.x > width - 26.dp
                // With few categories the bar has nothing to scroll, so swipes there may switch too.
                swipe = if (onIndex || (bar.visibility == View.VISIBLE && e.y > bar.top && cats.size > 7)) 3 else 0
            }
            MotionEvent.ACTION_MOVE -> if (swipe == 0) decide(e)
        }
        return swipe == 1 || swipe == 2
    }

    private fun decide(e: MotionEvent) {
        val mx = e.x - dx; val my = e.y - dy
        if (abs(mx) > slop * 2 && abs(mx) > abs(my) * 1.5f && cats.size > 1) swipe = 1
        else if (my > slop && my > abs(mx) && !grid.canScrollVertically(-1)) swipe = 2
        else if (abs(my) > slop) swipe = 3
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Touches on the empty space above a short category land here directly.
        if (e.actionMasked == MotionEvent.ACTION_MOVE && swipe == 0) decide(e)
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            if (swipe == 1 && abs(e.x - dx) > 48.dp) {
                val at = cats.indexOf(cat)
                select(if (at < 0) cats.first() else cats[(at + (if (e.x < dx) 1 else cats.size - 1)) % cats.size])
            } else if (swipe == 2 && e.y - dy > 64.dp) close()
        }
        return true
    }

    companion object {
        const val ALL = "All"
        const val PRIVATE = "Private"
        private const val HEAD = 68
        private const val BAR = 56
        private const val GAP = 20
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
            p.color = if (on) Color.WHITE else Color.WHITE.alpha(.75f)
            p.textSize = (if (on) 15 else 11).dp.toFloat()
            c.drawText("$l", width / 2f, top0 + step * (i + .5f) + p.textSize * .36f, p)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (letters.isEmpty() || visibility != VISIBLE) return false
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
