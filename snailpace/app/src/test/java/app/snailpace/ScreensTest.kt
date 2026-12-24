package app.snailpace

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import android.view.View.MeasureSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment.getApplication
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Renders the real screens to build/screens so they can be looked at without a phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h1500dp-xhdpi")
class ScreensTest {
    private val store = Store(getApplication())

    private fun seed(today: Int) {
        val e = store.prefs.edit()
        listOf(31, 62, 18, 44, 27, 35).forEachIndexed { i, n -> e.putInt("c|${LocalDate.now().minusDays(6L - i)}|com.instagram.android", n) }
        e.apply()
        store.add("com.google.android.youtube", today / 4)
        store.add("com.instagram.android", today - today / 4)
        store.addSeconds(today * 21)
    }
    private fun save(v: View, name: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(b.width > 0)
    }
    private fun home(name: String, on: Boolean) {
        if (on) Settings.Secure.putString(getApplication().contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(getApplication(), SnailService::class.java).flattenToString())
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        save(a.window.decorView, name)
    }

    @Test fun firstRun() = home("first-run", false)
    @Test fun midday() { seed(22); home("tired", true) }
    @Test fun overLimit() { seed(57); home("over", true) }
    @Test @Config(qualifiers = "w320dp-h1500dp-xhdpi") fun smallPhone() { seed(133); home("small", true) }

    @Test fun overlayShowsCountAndNudge() {
        val o = Overlay(Robolectric.buildService(SnailService::class.java).get(), store)
        o.showBubble(23)
        assertEquals("23 reels today", o.bubble!!.contentDescription)
        fun lay(v: View, w: Int, mode: Int) { v.measure(MeasureSpec.makeMeasureSpec(w, mode), 0); v.layout(0, 0, v.measuredWidth, v.measuredHeight) }
        lay(o.bubble!!, 800, MeasureSpec.AT_MOST); save(o.bubble!!, "bubble")
        o.showNudge(40) {}
        assertNotNull(o.card)
        lay(o.card!!, 760, MeasureSpec.EXACTLY); save(o.card!!, "nudge")
        o.hide()
        assertNull(o.bubble); assertNull(o.card)
    }
    @Test fun bubbleCanBeTurnedOff() {
        store.bubble = false
        val o = Overlay(Robolectric.buildService(SnailService::class.java).get(), store)
        o.showBubble(3)
        assertNull(o.bubble)
    }
}
