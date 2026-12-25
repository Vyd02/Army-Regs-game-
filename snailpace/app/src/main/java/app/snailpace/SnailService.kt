package app.snailpace

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs

/** Listens for scrolling in the tracked apps, works out which scrolls are reels, and counts them. */
class SnailService : AccessibilityService() {
    private class Scroll(val time: Long, val from: Int, val dy: Int, val vertical: Boolean)

    private var listening = false
    private val dayMarker = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = store.markDay()
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var store: Store
    private lateinit var overlay: Overlay

    private var pager: AccessibilityNodeInfo? = null   // the reel pager on screen now
    private var pagerPkg = ""
    private var counter = ReelCounter()
    private var counted: AccessibilityNodeInfo? = null // the pager [counter] belongs to, kept after it leaves the screen
    private var pageHeight = 1
    private var misses = 0

    private var suspect: AccessibilityNodeInfo? = null // a scrolling view not yet known to be a reel pager
    private val held = ArrayList<Scroll>()

    override fun onServiceConnected() {
        store = Store(this)
        overlay = Overlay(this, store)
        store.markDay()
        registerReceiver(dayMarker, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_DATE_CHANGED) })
        listening = true
        if (BuildConfig.DEBUG) serviceInfo = serviceInfo.apply { packageNames = packageNames + FIXTURE }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
        val pkg = e.packageName?.toString() ?: return
        if (e.fromIndex < 0 && e.scrollDeltaX == 0 && e.scrollDeltaY == 0) return // layout pass, nothing moved
        val node = e.source ?: return
        val s = Scroll(SystemClock.uptimeMillis(), e.fromIndex, e.scrollDeltaY, abs(e.scrollDeltaY) > abs(e.scrollDeltaX))
        if (node == pager) return count(s)

        val id = node.viewIdResourceName.orEmpty()
        if (Tracked.of(pkg)?.pagerIds?.any(id::endsWith) == true) {
            open(node, pkg)
            return count(s)
        }
        // Unknown view: hold its events until it settles, then check whether it pages like reels do.
        if (node != suspect) { suspect = node; held.clear() }
        if (held.size < 60) held += s
        main.removeCallbacks(judge)
        main.postDelayed(judge, SETTLE_MS)
    }

    private val judge = Runnable {
        val node = suspect ?: return@Runnable
        if (held.any { it.vertical } && node.refresh() && isFullScreenPager(node)) {
            open(node, node.packageName.toString())
            held.forEach(::count)
        }
        suspect = null
        held.clear()
    }

    /** Reels show one page at a time that exactly fills a tall container. Ordinary feeds never settle that way. */
    @Suppress("DEPRECATION") // getBoundsInParent is the only bounds not clipped to the screen
    private fun isFullScreenPager(node: AccessibilityNodeInfo): Boolean {
        val box = Rect().also(node::getBoundsInScreen)
        if (box.height() < resources.displayMetrics.heightPixels * .6) return false
        return (0 until node.childCount).any { i ->
            val child = node.getChild(i) ?: return@any false
            val seen = Rect().also(child::getBoundsInScreen)
            val full = Rect().also(child::getBoundsInParent)
            val slack = box.height() * .04
            abs(seen.top - box.top) < slack && abs(seen.height() - box.height()) < slack && abs(full.height() - box.height()) < slack
        }
    }

    private fun open(node: AccessibilityNodeInfo, pkg: String) {
        pager = node
        pagerPkg = pkg
        // Coming back to the same pager keeps its place, so reels already seen are not counted again.
        if (node != counted) { counted = node; counter = ReelCounter() }
        pageHeight = Rect().also(node::getBoundsInScreen).height().coerceAtLeast(1)
        misses = 0
        overlay.showBubble(store.total())
        main.removeCallbacks(tick)
        main.postDelayed(tick, 1000)
    }

    private fun count(s: Scroll) {
        val n = counter.onScroll(s.time, s.from, s.dy / pageHeight.toFloat())
        if (n == 0) return
        store.add(pagerPkg, n)
        val total = store.total()
        overlay.showBubble(total)
        if (store.nudge && total >= store.nextNudge) {
            store.nextNudge = total + NUDGE_EVERY
            overlay.showNudge(total) { performGlobalAction(GLOBAL_ACTION_HOME) }
        }
    }

    /** Once a second while reels are open: add watch time, or tidy up when the pager has gone. */
    private val tick = object : Runnable {
        override fun run() {
            val node = pager ?: return
            val front = rootInActiveWindow?.packageName?.toString()
            val visible = getSystemService(PowerManager::class.java).isInteractive &&
                node.refresh() && node.isVisibleToUser &&
                (front == null || front == pagerPkg || front == packageName || front == "com.android.systemui")
            if (visible) { misses = 0; store.addSeconds(1) } else if (++misses >= 2) return close()
            main.postDelayed(this, 1000)
        }
    }

    private fun close() {
        pager = null
        overlay.hide()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (::overlay.isInitialized) overlay.hide()
        if (listening) unregisterReceiver(dayMarker)
        super.onDestroy()
    }

    companion object {
        const val SETTLE_MS = 350L
        const val NUDGE_EVERY = 10
        const val FIXTURE = "app.snailpace.fixture"
    }
}
