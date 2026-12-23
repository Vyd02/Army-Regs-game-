package app.quiet.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private fun app(k: String, p: Int = 0, x: Int = 0, y: Int = 0) = Item(Kind.APP, k, page = p, x = x, y = y)

    @Test fun calculator() {
        assertEquals("14", Calc.eval("2+3*4"))
        assertEquals("0.3", Calc.eval("0.1+0.2"))
        assertEquals("-9", Calc.eval("-3^2"))
        assertEquals("15", Calc.eval("50 × 30%"))
        assertEquals("1000000", Calc.eval("1,000*1,000"))
        for (bad in listOf("5", "-5", "1/0", "2+", "(1+2", "wi-fi", "a+1", "1.2.3+1")) assertNull(bad, Calc.eval(bad))
    }

    @Test fun searchRanking() {
        assertEquals(1, SearchPanel.score("Gmail", "gm"))
        assertEquals(2, SearchPanel.score("Google Maps", "map"))
        assertEquals(3, SearchPanel.score("Play Store", "ps"))
        assertNull(SearchPanel.score("Clock", "z"))
    }

    @Test fun nearestAvoidsOccupiedAndRespectsEdges() {
        val l = Layout(mutableListOf(app("a")))
        assertEquals(1 to 0, l.nearest(0, 0, 0, 1, 1, 5, 7))
        assertEquals(3 to 5, l.nearest(0, 9, 9, 2, 2, 5, 7))
        assertNull(l.nearest(0, 0, 0, 5, 7, 5, 7))
    }

    @Test fun folderLifecycle() {
        val a = app("a", x = 2, y = 3); val b = app("b", x = 4); val c = app("c", x = 1)
        val l = Layout(mutableListOf(a, b, c))
        assertTrue(l.merge(a, b))
        val f = l.at(0, 2, 3)!!
        assertEquals(Kind.FOLDER, f.kind)
        assertTrue(l.merge(f, c))
        assertEquals(listOf(a, b, c), f.children)
        l.takeOut(f, c); l.takeOut(f, b)
        assertSame(a, l.at(0, 2, 3))
        assertEquals(1, l.items.size)
    }

    @Test fun stackKeepsSizeAndRejectsApps() {
        val w = Item(Kind.WIDGET, widgetId = 1, w = 4, h = 2); val v = Item(Kind.WIDGET, widgetId = 2, w = 2, h = 2, y = 3)
        val l = Layout(mutableListOf(w, v))
        assertTrue(l.merge(w, v))
        val s = l.items.single()
        assertEquals(listOf(4, 2), listOf(s.w, s.h))
        assertFalse(l.merge(s, app("a")))
        l.takeOut(s, w)
        assertEquals(listOf(4, 2), listOf(v.w, v.h))
        assertSame(v, l.items.single())
    }

    @Test fun shrinkingTheGridLosesNothingAndNothingOverlaps() {
        val l = Layout()
        for (y in 0 until 12) for (x in 0 until 8) l.items += app("$x,$y", x = x, y = y)
        l.items += Item(Kind.WIDGET, widgetId = 1, page = 1, w = 8, h = 3)
        for (x in 0 until 7) l.items += app("d$x", p = Item.DOCK, x = x)
        l.refit(4, 5, 3)
        assertEquals(12 * 8 + 1 + 7, l.items.size)
        for (i in l.items) {
            assertTrue(i.x + i.w <= 4 && i.y + i.h <= 5)
            assertTrue(l.items.none { it !== i && it.page == i.page && it.overlaps(i.x, i.y, i.w, i.h) })
        }
        assertEquals(3, l.on(Item.DOCK).size)
    }

    @Test fun emptyPagesClose() {
        val l = Layout(mutableListOf(app("a", 1), app("b", 4), app("d", Item.DOCK)))
        l.dropEmptyPages()
        assertEquals(listOf(0, 1, -1), l.items.map { it.page })
    }
}
