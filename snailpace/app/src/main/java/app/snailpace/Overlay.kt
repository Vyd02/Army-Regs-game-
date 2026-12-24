package app.snailpace

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The floating counter and the "time to stop" card, drawn over the reels. */
class Overlay(private val ctx: AccessibilityService, private val store: Store) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val titan = ctx.resources.getFont(R.font.titan_one)
    internal var bubble: LinearLayout? = null
        private set
    internal var card: View? = null
        private set
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun snail(mood: Mood, w: Int) = ImageView(ctx).apply {
        setSnail(mood)
        layoutParams = LinearLayout.LayoutParams(dp(w), dp(w * 42 / 60))
    }
    private fun ImageView.setSnail(mood: Mood) {
        setImageResource(snailRes(mood, 0))
        (drawable as? BitmapDrawable)?.isFilterBitmap = false
        scaleType = ImageView.ScaleType.FIT_XY
    }
    private fun text(s: String, size: Float, color: Int = INK) = TextView(ctx).apply {
        text = s; textSize = size; setTextColor(color); typeface = titan; includeFontPadding = false
    }
    private fun panel(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); setStroke(dp(3), INK)
    }
    private fun params(w: Int, flags: Int) = LayoutParams(w, LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE or flags, PixelFormat.TRANSLUCENT)

    fun showBubble(count: Int) {
        if (!store.bubble) return removeBubble()
        val view = bubble ?: makeBubble()
        val mood = moodFor(count, store.limit)
        (view.getChildAt(0) as ImageView).setSnail(mood)
        (view.getChildAt(1) as TextView).text = count.toString()
        view.background = panel(if (mood == Mood.HIDING) CORAL else LEAF, 18)
        view.contentDescription = "$count reels today"
    }

    @SuppressLint("ClickableViewAccessibility") // drag only, there is nothing to click
    private fun makeBubble(): LinearLayout {
        val lp = params(LayoutParams.WRAP_CONTENT, LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
            gravity = Gravity.TOP or Gravity.START; x = store.bubbleX; y = store.bubbleY
        }
        val view = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(12), dp(6))
            addView(snail(Mood.HAPPY, 40))
            addView(text("0", 20f).apply { setPadding(dp(6), 0, 0, 0) })
        }
        var gx = 0f; var gy = 0f
        view.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { gx = e.rawX - lp.x; gy = e.rawY - lp.y }
                MotionEvent.ACTION_MOVE -> {
                    val m = ctx.resources.displayMetrics
                    lp.x = (e.rawX - gx).toInt().coerceIn(0, (m.widthPixels - v.width).coerceAtLeast(0))
                    lp.y = (e.rawY - gy).toInt().coerceIn(0, (m.heightPixels - v.height).coerceAtLeast(0))
                    wm.updateViewLayout(v, lp)
                }
                MotionEvent.ACTION_UP -> { store.bubbleX = lp.x; store.bubbleY = lp.y }
            }
            true
        }
        wm.addView(view, lp)
        bubble = view
        return view
    }

    fun showNudge(count: Int, leave: () -> Unit) {
        removeCard()
        fun button(label: String, fill: Int, color: Int, act: () -> Unit) = text(label, 17f, color).apply {
            gravity = Gravity.CENTER; background = panel(fill, 14); minHeight = dp(52)
            isClickable = true; setOnClickListener { removeCard(); act() }
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val over = count - store.limit
        val view = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = panel(LEAF, 24)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            addView(snail(Mood.HIDING, 130))
            addView(text("That's $count reels", 28f).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(6)) })
            addView(text(if (over <= 0) "You've reached your limit for today." else "$over past your limit for today.", 15f).apply {
                typeface = ctx.resources.getFont(R.font.outfit); fontVariationSettings = "'wght' 500"; gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(16))
            })
            addView(LinearLayout(ctx).apply {
                addView(button("Leave", INK, Color.WHITE, leave))
                addView(View(ctx), LinearLayout.LayoutParams(dp(10), 1))
                addView(button("10 more", Color.WHITE, INK) {})
            }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        val width = minOf(ctx.resources.displayMetrics.widthPixels - dp(32), dp(420))
        wm.addView(view, params(width, LayoutParams.FLAG_DIM_BEHIND).apply { gravity = Gravity.CENTER; dimAmount = .6f; flags = flags and LayoutParams.FLAG_NOT_TOUCH_MODAL.inv() })
        card = view
    }

    private fun removeBubble() { bubble?.let(wm::removeView); bubble = null }
    private fun removeCard() { card?.let(wm::removeView); card = null }
    fun hide() { removeBubble(); removeCard() }

    companion object {
        val INK = Color.rgb(35, 20, 50)
        val LEAF = Color.rgb(174, 224, 92)
        val CORAL = Color.rgb(255, 112, 120)
    }
}
