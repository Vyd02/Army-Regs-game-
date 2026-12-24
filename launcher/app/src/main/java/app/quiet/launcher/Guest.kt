package app.quiet.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** What someone else sees: the time and the apps you allowed. No search, menus, badges or gestures. */
@SuppressLint("ViewConstructor")
class GuestView(c: Context, private val open: (AppEntry, View) -> Unit, end: () -> Unit) : LinearLayout(c) {
    private val grid = GridLayout(c).apply { columnCount = 4 }

    init {
        orientation = VERTICAL; isClickable = true
        addView(ClockTile(c) {}, LayoutParams(-1, 210.dp).apply { setMargins(10.dp, 20.dp, 10.dp, 0) })
        addView(ScrollView(c).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = false
            addView(LinearLayout(c).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; addView(grid) })
        }, LayoutParams(-1, 0, 1f))
        addView(c.text("End guest mode", 16f, Theme.onWall).apply {
            typeface = Theme.weight(500); gravity = Gravity.CENTER_VERTICAL; setPadding(20.dp, 13.dp, 24.dp, 13.dp); background = Glass(99.dp.toFloat())
            setCompoundDrawables(c.glyph(R.drawable.g_lock, Theme.onWall, 20), null, null, null); compoundDrawablePadding = 10.dp
            setOnClickListener { end() }
        }, LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, 20.dp, 0, 20.dp) })
        refresh()
    }

    fun refresh() {
        grid.removeAllViews()
        val w = (resources.displayMetrics.widthPixels - 28.dp) / 4
        for (a in allowed()) grid.addView(IconView(context).apply {
            icon(a.icon, a.label, true, Theme.onWall)
            setOnClickListener { open(a, this) }
        }, GridLayout.LayoutParams().apply { width = w; height = (Store.iconSize + 46).dp })
    }

    companion object {
        /** Hidden, work and Private Space apps never appear, even if they were ticked before. */
        fun choices() = Apps.visible().filter { it.profile == Profile.MAIN }
        fun allowed() = choices().filter { it.key in Store.guestApps }.sortedBy { it.label.lowercase() }
    }
}
