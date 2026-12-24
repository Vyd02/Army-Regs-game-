package app.quiet.launcher

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.os.Process
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** Drives the real activities with fake apps, and saves pictures to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w427dp-h952dp-480dpi")
class ScreenTest {
    private val names = listOf("Amazon", "Calculator", "Calendar", "Camera", "Chess", "Chrome", "Clock", "Contacts", "Discord",
        "Drive", "Files", "Gmail", "Keep", "Maps", "Messages", "Music", "Netflix", "Phone", "Photos", "Play Store", "Reddit", "Settings",
        "Signal", "Spotify", "Weather", "YouTube")

    @Before fun fakeApps() {
        val la = shadowOf(Apps.la)
        names.forEachIndexed { n, s ->
            // Stand-ins with real-looking glyphs, so the pictures judge the design fairly.
            val g = mapOf("Amazon" to "store", "Calculator" to "tools", "Calendar" to "widget", "Camera" to "camera", "Chess" to "game", "Chrome" to "globe",
                "Clock" to "clock", "Contacts" to "person", "Discord" to "game", "Drive" to "archive", "Files" to "folder", "Gmail" to "mail", "Keep" to "pencil",
                "Maps" to "pin", "Messages" to "chat", "Music" to "media", "Netflix" to "media", "Phone" to "phone", "Photos" to "image", "Play Store" to "store",
                "Reddit" to "chat", "Settings" to "gear", "Signal" to "shield", "Spotify" to "media", "Weather" to "globe", "YouTube" to "media")[s]
            val ctx = RuntimeEnvironment.getApplication()
            val icon = Bitmap.createBitmap(324, 324, Bitmap.Config.ARGB_8888).also {
                val c = Canvas(it); val hue = n * 137f % 360; val pale = n % 3 == 0
                c.drawPaint(Paint().apply { shader = LinearGradient(0f, 54f, 0f, 270f, Color.HSVToColor(floatArrayOf(hue, if (pale) .04f else .62f, .98f)),
                    Color.HSVToColor(floatArrayOf((hue + 18) % 360, if (pale) .1f else .8f, if (pale) .93f else .78f)), Shader.TileMode.CLAMP) })
                ctx.getDrawable(ctx.resources.getIdentifier("g_$g", "drawable", ctx.packageName))!!.mutate().apply {
                    setTint(if (pale) Color.HSVToColor(floatArrayOf(hue, .75f, .65f)) else Color.WHITE); setBounds(100, 100, 224, 224); draw(c)
                }
            }
            Fake.add(la, s, icon)
        }
        Apps.reload(); settle(); Theme.update(DARK)
    }

    @org.junit.After fun detach() { Theme.update(DARK); Apps.onChange = null; Badges.onChange = null }

    private fun settle() = repeat(3) {
        Apps.io.submit {}.get(20, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
    }

    private val DARK = android.app.WallpaperColors(Color.valueOf(0xFF24524A.toInt()), Color.valueOf(0xFF1D2B4F.toInt()), null, android.app.WallpaperColors.HINT_SUPPORTS_DARK_THEME)
    private var light = false
    private fun shot(v: View, name: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, v.width.toFloat(), v.height.toFloat(), if (light) 0xFFF6E9DC.toInt() else 0xFF24524A.toInt(), if (light) 0xFFCFE0EE.toInt() else 0xFF1D2B4F.toInt(), Shader.TileMode.CLAMP) })
        v.draw(c)
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun <T> all(v: View, k: Class<T>): List<T> =
        (if (k.isInstance(v)) listOf(k.cast(v)!!) else emptyList()) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it), k) } else emptyList()

    private fun swipe(v: View, x0: Float, y0: Float, x1: Float, y1: Float) {
        val t = android.os.SystemClock.uptimeMillis()
        fun send(a: Int, x: Float, y: Float, d: Long) = MotionEvent.obtain(t, t + d, a, x, y, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, x0, y0, 0)
        for (i in 1..10) send(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 10, y0 + (y1 - y0) * i / 10, i * 16L)
        send(MotionEvent.ACTION_UP, x1, y1, 170)
        settle()
    }

    @Test fun homeDrawerSearch() {
        val first = Robolectric.buildActivity(HomeActivity::class.java)
        val c = Robolectric.buildActivity(HomeActivity::class.java)
        assertEquals(names.size, Apps.all.size)
        first.setup(); settle(); first.pause().stop().destroy() // lays out the default home
        fun app(n: String) = Apps.all.first { it.label == n }.key
        val l = Store.layout
        for ((i, n) in listOf("Phone", "Messages", "Chrome", "Gmail", "Camera").withIndex()) l.items += Item(Kind.APP, app(n), page = Item.DOCK, x = i)
        for ((i, n) in listOf("Maps", "Spotify", "Photos").withIndex()) l.items += Item(Kind.APP, app(n), x = i, y = 5)
        val f = Item(Kind.FOLDER, title = "Social", x = 3, y = 5)
        for (n in listOf("Discord", "Reddit", "Signal")) f.children += Item(Kind.APP, app(n))
        l.items += f
        l.items += Item(Kind.APP, app("Netflix"), page = 1)
        c.setup(); settle()
        c.let {
            val r = c.get().window.decorView
            shot(r, "1-home")
            assertEquals(1, all(r, ClockTile::class.java).size)
            val pager = all(r, Pager::class.java).single()
            val w = r.width.toFloat(); val h = r.height.toFloat()
            swipe(r, w * .8f, h * .4f, w * .2f, h * .4f); assertEquals(1, pager.page)
            swipe(r, w * .2f, h * .4f, w * .8f, h * .4f); assertEquals(0, pager.page)

            swipe(r, w * .5f, h * .6f, w * .5f, h * .3f)
            assertEquals(1, all(r, Drawer::class.java).size)
            shot(r, "2-apps")
            c.newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN)); settle()
            assertEquals(0, all(r, Drawer::class.java).size)

            swipe(r, w * .5f, h * .4f, w * .5f, h * .7f)
            val field = all(r, EditText::class.java).single()
            field.setText("ca"); settle(); shot(r, "3-search")
            field.setText("12.5*8"); settle()
            assertTrue(all(r, TextView::class.java).any { it.text.toString() == "100" })
            c.newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN)); settle()

            all(r, IconView::class.java).first { it.contentDescription == "Social, folder" }.performClick(); settle(); shot(r, "4-folder")
            c.newIntent(android.content.Intent(android.content.Intent.ACTION_MAIN)); settle()

            // Hidden apps leave the drawer and search, and are not drawn at home.
            Store.toggle("hidden", app("Maps"))
            assertTrue(Apps.visible().none { it.label == "Maps" })
            c.pause().resume(); settle()
            assertEquals(View.INVISIBLE, all(r, IconView::class.java).first { it.contentDescription == "Maps" }.visibility)
            c.pause().stop().destroy()
        }
    }

    /** Android's drag service isn't available here, so this feeds the drag listener directly. */
    private fun drag(a: HomeActivity, item: Item, parent: Item?, app: AppEntry?, source: View, path: List<Pair<Float, Float>>) {
        val k = Class.forName("app.quiet.launcher.HomeActivity\$Drag").declaredConstructors.first { it.parameterCount == 5 }.apply { isAccessible = true }
        val d = k.newInstance(item, parent, app, source, item !in Store.layout.items && parent == null)
        HomeActivity::class.java.getDeclaredField("drag").apply { isAccessible = true }.set(a, d)
        val on = HomeActivity::class.java.getDeclaredMethod("onDrag", android.view.DragEvent::class.java).apply { isAccessible = true }
        fun send(act: Int, x: Float, y: Float) {
            val e = org.mockito.Mockito.mock(android.view.DragEvent::class.java)
            org.mockito.Mockito.`when`(e.action).thenReturn(act); org.mockito.Mockito.`when`(e.x).thenReturn(x)
            org.mockito.Mockito.`when`(e.y).thenReturn(y); org.mockito.Mockito.`when`(e.localState).thenReturn(d)
            on.invoke(a, e)
        }
        send(android.view.DragEvent.ACTION_DRAG_STARTED, 0f, 0f)
        for ((x, y) in path) { send(android.view.DragEvent.ACTION_DRAG_LOCATION, x, y); shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS) }
        send(android.view.DragEvent.ACTION_DROP, path.last().first, path.last().second)
        send(android.view.DragEvent.ACTION_DRAG_ENDED, 0f, 0f)
        settle()
    }

    @Test fun dragAndDrop() {
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle()
        val a = c.get(); val r = a.window.decorView; val l = Store.layout
        l.items.clear()
        val ak = Apps.all
        val one = Item(Kind.APP, ak[0].key, x = 0, y = 6); val two = Item(Kind.APP, ak[1].key, x = 2, y = 6)
        val w1 = Item(Kind.CLOCK, x = 0, y = 0, w = 5, h = 2); val w2 = Item(Kind.CLOCK, x = 0, y = 2, w = 4, h = 2)
        l.items += listOf(one, two, w1, w2)
        Store.revision++; c.pause().resume(); settle()
        fun grid() = all(r, CellGrid::class.java).first()
        fun at(x: Int, y: Int) = grid().let { (it.paddingLeft + (x + .5f) * it.cw) to (it.paddingTop + (y + .5f) * it.ch) }
        fun view(i: Item) = all(r, CellGrid::class.java).firstNotNullOf { it.find(i) }

        // Move an app to a free cell.
        drag(a, one, null, ak[0], view(one), listOf(at(0, 6), at(2, 5), at(4, 5)))
        assertEquals(4 to 5, one.x to one.y)
        // Drop it on another app to make a folder, then pull it out again.
        drag(a, one, null, ak[0], view(one), listOf(at(4, 5), at(2, 6)))
        val f = l.at(0, 2, 6)!!; assertEquals(Kind.FOLDER, f.kind); assertEquals(listOf(two, one), f.children)
        drag(a, one, f, ak[0], view(f), listOf(at(2, 6), at(1, 5)))
        assertEquals(1 to 5, one.x to one.y); assertEquals(two, l.at(0, 2, 6))
        // Widgets into a stack, flip it, and back out.
        drag(a, w2, null, null, view(w2), listOf(at(1, 2), at(1, 0)))
        val s = l.at(0, 1, 0)!!; assertEquals(Kind.STACK, s.kind); assertEquals(5, s.w)
        val p = at(4, 0); swipe(r, p.first, p.second + 150, p.first, p.second - 150)
        assertEquals(1, (view(s) as WidgetFrame).index)
        drag(a, w2, s, null, view(s), listOf(at(1, 0), at(2, 3)))
        assertTrue(w1 in l.items && w2 in l.items && s !in l.items)
        // New app from the app page into the dock, and removal through the top bar.
        val new = Item(Kind.APP, ak[5].key)
        val dock = all(r, CellGrid::class.java).last(); val dy = r.height - 60f * density
        drag(a, new, null, ak[5], dock, listOf(at(2, 5), dock.left + dock.cw * 1.5f to dy))
        assertEquals(Item.DOCK, new.page); assertEquals(1, new.x)
        drag(a, new, null, ak[5], view(new), listOf(dock.left + dock.cw * 1.5f to dy, at(2, 3), 60f * density to 20f * density))
        assertTrue(new !in l.items)
        for (i in l.items) assertTrue(l.items.none { it !== i && it.page == i.page && it.overlaps(i.x, i.y, i.w, i.h) })
        // Holding without moving opens the menu.
        drag(a, one, null, ak[0], view(one), listOf(at(1, 5)))
        assertTrue(all(r, TextView::class.java).any { it.text == "Lock with fingerprint" })
        shot(r, "6-menu")
        c.pause().stop().destroy()
    }

    /** Same bars as the phone: 52dp status bar with camera, 24dp gesture bar, optional keyboard. */
    private fun bars(v: View, ime: Int = 0) {
        v.dispatchApplyWindowInsets(android.view.WindowInsets.Builder()
            .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 52.dp, 0, 0))
            .setInsetsIgnoringVisibility(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 52.dp, 0, 0))
            .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 24.dp))
            .setInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 24.dp))
            .setInsets(android.view.WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, ime)).build())
        settle()
    }

    private fun tour(tag: String) {
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle()
        val r = c.get().window.decorView; bars(r)
        shot(r, "$tag-1-home")
        val home = android.content.Intent(android.content.Intent.ACTION_MAIN)
        val call = HomeActivity::class.java.getDeclaredMethod("gesture", String::class.java).apply { isAccessible = true }
        call.invoke(c.get(), "Swipe up"); settle(); bars(r); shot(r, "$tag-2-apps")
        HomeActivity::class.java.getDeclaredMethod("appPageSheet").apply { isAccessible = true }.invoke(c.get()); settle(); shot(r, "$tag-2b-sheet")
        c.newIntent(home); settle()
        call.invoke(c.get(), "Swipe down"); settle(); bars(r, 300.dp)
        all(r, EditText::class.java).single().setText("ca"); settle(); shot(r, "$tag-4-search"); c.newIntent(home); settle(); bars(r)
        HomeActivity::class.java.getDeclaredMethod("homeMenu", Float::class.java, Float::class.java).apply { isAccessible = true }
            .invoke(c.get(), 600f, 1200f); settle(); shot(r, "$tag-5-menu")
        c.pause().stop().destroy()
    }

    /** A made-up backup with the same tables as a real one. */
    private fun fakeBackup(): ByteArray {
        val f = File.createTempFile("smart", ".db")
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(f, null).use { d ->
            for (q in listOf(
                "CREATE TABLE HomeItem(id INTEGER, idLaunchable INTEGER, idWidget INTEGER, screen INTEGER, cellX REAL, cellY REAL, spanX REAL, spanY REAL)",
                "CREATE TABLE Widget(id INTEGER, parentId INTEGER, provider TEXT)", "CREATE TABLE Launchable(id INTEGER, idParentFolderLaunchable INTEGER, position INTEGER)",
                "CREATE TABLE Action(idLaunchable INTEGER, actionId INTEGER, intentUri TEXT, userId INTEGER, label TEXT, deepShortcutId TEXT)",
                "CREATE TABLE Category(id TEXT, customLabel TEXT)", "CREATE TABLE DrawerItem(packageName TEXT, activityName TEXT, userId INTEGER, categoryId TEXT, hidden INTEGER)",
                "INSERT INTO Widget VALUES(1,NULL,'ginlemon.flowerfree/ginlemon.flower.viewWidget.ClockWidget'),(2,NULL,'x/x.SearchBarPlaceholder'),(3,NULL,'com.other/.W')",
                "INSERT INTO HomeItem VALUES(1,NULL,1,5,0,0,4,3),(2,NULL,2,5,0,8,4,1),(3,1,NULL,5,0,7,1,1),(4,2,NULL,5,1,7,1,1),(5,3,NULL,5,2,7,1,1),(6,4,NULL,6,0,0,1,1),(7,NULL,3,6,1,1,2,2)",
                "INSERT INTO Launchable VALUES(1,NULL,-1),(2,NULL,-1),(3,NULL,-1),(4,NULL,-1),(5,4,0),(6,4,1)",
                "INSERT INTO Action VALUES(1,1,'#Intent;component=com.test.phone/Main;end',0,'Phone',NULL),(2,1,'#Intent;component=com.test.maps/.Renamed;end',0,'Maps',NULL)," +
                    "(3,1,'#Intent;component=com.gone/.M;end',0,'Gone',NULL),(5,1,'#Intent;component=com.test.signal/Main;end',0,'Signal',NULL),(6,1,'#Intent;component=com.test.reddit/Main;end',0,'Reddit',NULL)",
                "INSERT INTO Category VALUES('phone',NULL),('utility','Tools')",
                "INSERT INTO DrawerItem VALUES('com.test.chess','Main',0,'utility',0),('com.test.phone','Main',0,'phone',0),('com.test.keep','Main',0,'phone',1),('com.p','M',10,'phone',1)",
            )) d.execSQL(q)
        }
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            fun add(n: String, b: ByteArray) { z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry() }
            add("databases/contact", ByteArray(10)); add("databases/ginlemon.flower.db", f.readBytes())
            add("shared_prefs/ginlemon.flowerfree.xml", ("<map><string name=\"last_position\">1;2</string><string name=\"launcher_profile_#0\">" +
                "{&quot;gridUserSettings&quot;:{&quot;columns&quot;:4,&quot;rows&quot;:9,&quot;hasLabel&quot;:false},&quot;drawerSettings&quot;:{&quot;portraitColumns&quot;:3,&quot;hasLabel&quot;:true}}</string></map>").toByteArray())
        }
        f.delete()
        return out.toByteArray()
    }

    @Test fun smartLauncherImport() {
        val ctx = RuntimeEnvironment.getApplication()
        fun find(n: String) = Apps.all.first { it.label == n }.key
        Store.columns = 5; Store.keepUndo()
        val r = SmartImport.read(ctx, fakeBackup().inputStream())
        assertTrue(ctx.cacheDir.list()!!.none { "slbk" in it })
        r.apply()
        val l = Store.layout
        assertEquals(listOf(4, 9, 3), listOf(Store.columns, Store.rows, Store.drawerColumns)); assertTrue(!Store.labelsHome && !Store.dockOn)
        assertEquals(listOf(4, 3), l.at(0, 0, 0)!!.let { assertEquals(Kind.CLOCK, it.kind); listOf(it.w, it.h) })
        assertEquals(Kind.SEARCH, l.at(0, 2, 8)!!.kind)
        assertEquals(find("Phone"), l.at(0, 0, 7)!!.key); assertEquals(find("Maps"), l.at(0, 1, 7)!!.key)
        assertEquals(listOf(find("Signal"), find("Reddit")), l.at(1, 0, 0)!!.children.map { it.key })
        assertEquals("Tools", Store.category(find("Chess"))); assertTrue(find("Keep") in Store.hidden)
        assertEquals("${r.skipped}", 3, r.skipped.size)
        assertTrue(runCatching { SmartImport.read(ctx, "junk".byteInputStream()) }.isFailure)
        Store.undo { true }
        assertEquals(5, Store.columns); assertTrue(Store.dockOn && find("Keep") !in Store.hidden && !Store.canUndo)
    }

    @Test fun privatePage() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup(); settle()
        val mixed = Apps.all.mapIndexed { n, e -> if (n < 15) AppEntry(e.info, 10, Profile.PRIVATE, e.icon, "x") else e }
        val d = Drawer(a.get(), { mixed }, null, { _, _ -> }, { _, _ -> }, {}, {}, {}, {})
        val r = a.get().window.decorView
        val root = all(r, Pager::class.java).single().parent as ViewGroup
        root.addView(d, android.widget.FrameLayout.LayoutParams(-1, -1)); d.setBackgroundColor(Theme.scrim); d.setPadding(0, 52.dp, 0, 24.dp)
        assertTrue(all(d, IconView::class.java).none { v -> mixed.take(15).any { it.label == v.contentDescription } })
        d.select(Drawer.PRIVATE); settle(); shot(r, "7-private")
        assertEquals(15, all(d, android.widget.GridView::class.java).single().adapter.count)
        a.pause().stop().destroy()
    }

    @Test fun lookDark() { firstRun(); tour("dark") }
    @Test fun lookLight() {
        light = true; firstRun()
        Theme.update(android.app.WallpaperColors(Color.valueOf(0xFFF6E9DC.toInt()), Color.valueOf(0xFFCFE0EE.toInt()), null, android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT))
        tour("light")
    }
    @Test fun lookLargeText() { RuntimeEnvironment.setFontScale(1.3f); firstRun(); tour("large") }

    /** Marks first run done and fills the dock, as on a phone where the default apps resolve. */
    private fun firstRun() {
        Store.setRename(Apps.all[2].key, "Samsung Health Monitor")
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle(); c.pause().stop().destroy()
        for ((i, n) in listOf("Phone", "Messages", "Chrome", "Gmail", "Camera").withIndex())
            Store.layout.items += Item(Kind.APP, Apps.all.first { it.label == n }.key, page = Item.DOCK, x = i)
        Store.saveLayout()
    }

    @Test fun settingsAndBackup() {
        Store.columns = 5
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get(); settle()
        bars(a.window.decorView); shot(a.window.decorView, "set-1")
        val open = SettingsActivity::class.java.getDeclaredMethod("open", String::class.java).apply { isAccessible = true }
        for ((n, p) in listOf("Home screen", "Look", "App page", "Gestures", "Privacy", "Backup").withIndex()) {
            open.invoke(a, p); settle(); if (n in 1..4) shot(a.window.decorView, "set-${n + 1}")
        }
        Store.columns = 6; Store.toggle("hidden", "x"); Store.setGesture("Pinch in", "Search")
        val text = Store.export()
        Store.columns = 4; Store.toggle("hidden", "x"); Store.setGesture("Pinch in", "None")
        Store.import(text) { true }
        assertEquals(6, Store.columns); assertTrue("x" in Store.hidden); assertEquals("Search", Store.gesture("Pinch in"))
        val before = Store.export()
        for (bad in listOf("", "{}", """{"quiet":1,"settings":{},"home":[{"kind":"NOPE"}]}""")) {
            assertTrue(runCatching { Store.import(bad) { true } }.isFailure)
            assertEquals(before, Store.export())
        }
    }

    // region version 4 features

    private val app get() = RuntimeEnvironment.getApplication()
    private fun key(n: String) = Apps.all.first { it.label == n }.key
    private fun call(a: Any, name: String, vararg args: Any?) =
        a.javaClass.declaredMethods.first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(a, *args)
    private fun started() = shadowOf(app).nextStartedActivity
    private val home = android.content.Intent(android.content.Intent.ACTION_MAIN)

    @Test fun guestModeShowsOnlyAllowedApps() {
        firstRun()
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        Store.setGuestApps(listOf(key("Camera"), key("Chess"), key("Maps"), key("Keep"))); Store.toggle("hidden", key("Keep"))
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle()
        call(c.get(), "startGuest"); settle()
        fun check(a: HomeActivity) {
            val r = a.window.decorView; bars(r)
            val v = all(r, GuestView::class.java).single()
            assertEquals(listOf("Camera", "Chess", "Maps"), all(v, IconView::class.java).map { it.contentDescription })
            for (g in Store.GESTURES.keys) call(a, "gesture", g)
            for (x in Store.ACTIONS + "app:${key("Gmail")}") call(a, "run", x, null)
            call(a, "openDrawer", false, false)
            swipe(r, r.width * .5f, r.height * .5f, r.width * .5f, r.height * .1f)
            assertEquals(0, all(r, Drawer::class.java).size + all(r, SearchPanel::class.java).size)
            assertEquals(View.GONE, all(r, Pager::class.java).single().visibility)
            all(r, CellGrid::class.java).last().let { assertEquals(View.GONE, it.visibility) }
            assertEquals(null, started())
        }
        check(c.get()); shot(c.get().window.decorView, "v4-guest")
        c.newIntent(home); settle(); check(c.get())
        c.pause().stop().destroy()
        // A restart comes straight back to guest mode, and settings won't open.
        val again = Robolectric.buildActivity(HomeActivity::class.java); again.setup(); settle(); check(again.get())
        assertTrue(Robolectric.buildActivity(SettingsActivity::class.java).setup().get().isFinishing)
        Store.guest = false; call(again.get(), "syncGuest"); settle()
        assertEquals(0, all(again.get().window.decorView, GuestView::class.java).size)
        assertEquals(View.VISIBLE, all(again.get().window.decorView, Pager::class.java).single().visibility)
        again.pause().stop().destroy()
    }

    @Test fun guestModeNeedsAScreenLock() {
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle()
        Store.setGuestApps(listOf(key("Camera"))); call(c.get(), "startGuest")
        assertTrue(!Store.guest); c.pause().stop().destroy()
    }

    @Test fun scheduledHomes() {
        firstRun()
        fun at(day: Int, h: Int) = java.util.Calendar.getInstance().apply { set(2026, java.util.Calendar.NOVEMBER, day, h, 0) } // 2 November 2026 is a Monday
        val base = Store.layout.toJson().toString()
        val work = Store.addHome("Work", false)
        assertTrue(!Store.pickHome(at(1, 12)))
        assertTrue(Store.pickHome(at(2, 12))); assertEquals(work.id, Store.homeId)
        Store.layout.items += Item(Kind.APP, key("Gmail"), x = 2, y = 3); Store.layout.items += Item(Kind.WIDGET, widgetId = 77, x = 0, y = 3); Store.saveLayout()
        assertTrue(Store.pickHome(at(2, 18))); assertEquals(base, Store.layout.toJson().toString())
        assertTrue(Store.usesWidget(77)) // still on the home screen that isn't showing
        // A manual choice holds until the schedule next changes.
        Store.chooseHome(work.id, at(2, 18)); assertEquals(work.id, Store.homeId)
        assertTrue(!Store.pickHome(at(2, 23)))
        assertTrue(!Store.pickHome(at(3, 10))); assertTrue(Store.pickHome(at(3, 18))); assertEquals("", Store.homeId)
        // A smaller grid also applies to the one not showing.
        Store.columns = 3; Store.layout.refit(3, Store.rows, Store.dockColumns)
        Store.pickHome(at(4, 12)); assertTrue(Store.layout.items.all { it.page < 0 || it.x + it.w <= 3 })
        // The running launcher follows.
        Store.chooseHome("", at(4, 12))
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle(); bars(c.get().window.decorView)
        Store.saveHome(work.apply { days = (1..7).toSet(); from = 0; to = 0 })
        app.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_TIME_TICK)); settle()
        assertEquals(work.id, Store.homeId)
        assertTrue(all(c.get().window.decorView, IconView::class.java).any { it.contentDescription == "Gmail" })
        c.pause().stop().destroy()
        assertTrue(Store.removeHome(work.id).any { it.widgetId == 77 })
        assertEquals("", Store.homeId); assertTrue(!Store.usesWidget(77))
    }

    @Test fun appPageFoldersAndShortcuts() {
        firstRun()
        Store.drawerItems += Item(Kind.FOLDER, title = "Chat", cat = "Contacts", children = mutableListOf(Item(Kind.APP, key("Signal")), Item(Kind.APP, key("Discord")), Item(Kind.APP, key("Reddit"))))
        Store.drawerItems += Item(Kind.SHORTCUT, "com.test.chrome|0|x", title = "My site", cat = "Contacts")
        Store.saveDrawer(); Store.init(app)
        assertEquals(2, Store.drawerItems.size); assertTrue(Store.usesShortcut("com.test.chrome|0|x"))
        Store.setIcon("com.test.chrome|0|x", IconPicker(Robolectric.buildActivity(SettingsActivity::class.java).get(), "", {}, {}).symbol(R.drawable.g_home, IconPicker.COLORS[2]), true)
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle(); val r = c.get().window.decorView; bars(r)
        call(c.get(), "gesture", "Swipe up"); settle(); bars(r)
        val d = all(r, Drawer::class.java).single()
        fun names() = all(d, IconView::class.java).map { it.contentDescription.toString() }
        assertEquals("Chat, folder", names().first()); assertEquals("My site", names().last())
        assertTrue("${names()}", names().none { it in listOf("Signal", "Discord", "Reddit") })
        shot(r, "v4-page")
        call(c.get(), "appPageSheet"); settle(); shot(r, "v4-sheet"); call(c.get(), "closeTop"); settle()
        all(d, IconView::class.java).first().performClick(); settle(); shot(r, "v4-folder")
        assertTrue(all(r, IconView::class.java).any { it.contentDescription == "Signal" }); call(c.get(), "closeTop"); settle()
        all(d, IconView::class.java).first().performLongClick(); settle()
        assertTrue(all(r, TextView::class.java).any { it.text == "Choose apps" }); call(c.get(), "closeTop"); settle()
        // A folder whose apps are all hidden disappears instead of hinting at them.
        for (n in listOf("Signal", "Discord", "Reddit")) Store.toggle("hidden", key(n))
        d.refresh(); settle(); assertTrue("Chat, folder" !in names())
        c.pause().stop().destroy()
    }

    @Test fun swipeUpOnIcons() {
        firstRun()
        val i = Item(Kind.APP, key("Maps"), x = 1, y = 4, swipe = "dial:+1 555 0100|Sam"); val plain = Item(Kind.APP, key("Photos"), x = 3, y = 4)
        Store.layout.items += listOf(i, plain); Store.layout.on(Item.DOCK)[1].swipe = "Search"; Store.saveLayout(); Store.init(app)
        val c = Robolectric.buildActivity(HomeActivity::class.java); c.setup(); settle(); val r = c.get().window.decorView; bars(r)
        val g = all(r, CellGrid::class.java); val page = g.first(); val dock = g.last()
        fun up(v: CellGrid, x: Int, y: Int) { val px = v.left + v.paddingLeft + (x + .5f) * v.cw; val py = v.top + v.paddingTop + (y + .5f) * v.ch; swipe(r, px, py, px, py - 500) }
        up(page, 1, 4)
        started().let { assertEquals(android.content.Intent.ACTION_DIAL, it.action); assertEquals("tel:+1 555 0100", android.net.Uri.decode(it.dataString)) }
        assertEquals(0, all(r, Drawer::class.java).size)
        up(page, 3, 4); assertEquals(1, all(r, Drawer::class.java).size); c.newIntent(home); settle()
        up(dock, 1, 0); assertEquals(1, all(r, SearchPanel::class.java).size); c.newIntent(home); settle()
        up(dock, 0, 0); assertEquals(1, all(r, Drawer::class.java).size); c.newIntent(home); settle()
        c.pause().stop().destroy()
    }

    @Test fun ownIcons() {
        val k = key("Gmail"); val before = Apps[k]!!.icon
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        Store.setIcon(k, IconPicker(a, k, {}, {}).symbol(R.drawable.g_mail, IconPicker.COLORS[4]), true)
        Apps.reload(); settle()
        val now = Apps[k]!!.icon
        assertTrue(!now.sameAs(before)); assertEquals(before.width, now.width)
        assertEquals(0, Color.alpha(now.getPixel(2, 2))) // still cut to the icon shape
        val px = now.getPixel(now.width / 2, now.height / 5); assertTrue(Color.blue(px) > Color.green(px))
        val saved = Store.export(); Store.setIcon(k, null, false); Apps.reload(); settle(); assertTrue(Apps[k]!!.icon.sameAs(before))
        Store.import(saved) { true }; Apps.reload(); settle(); assertTrue(Apps[k]!!.icon.sameAs(now))
    }

    @Test fun backupCarriesEverythingButUsage() {
        firstRun(); Store.countLaunches = true; Store.countLaunch(key("Maps")); Store.countSince()
        val h = Store.addHome("Work", true); Store.drawerItems += Item(Kind.FOLDER, title = "F", cat = "Media", children = mutableListOf(Item(Kind.APP, key("Music")))); Store.saveDrawer()
        val text = Store.export()
        for (s in listOf("launches", "opened", "countSince", "\"guest\"")) assertTrue(s, s !in text)
        Store.removeHome(h.id); Store.drawerItems.clear(); Store.saveDrawer()
        Store.import(text) { true }
        assertEquals("Work", Store.homes().single().name); assertEquals("F", Store.drawerItems.single().title)
        Store.chooseHome(h.id); assertTrue(Store.layout.on(Item.DOCK).size == 5)
        // An odd home screen id can't point outside the app's folder.
        val before = Store.export()
        assertTrue(runCatching { Store.import(text.replace(h.id, "../x")) { true } }.isFailure); assertEquals(before, Store.export())
        // Backups from before this version still open.
        Store.import("""{"quiet":1,"settings":{"columns":4},"home":[]}""") { true }; assertEquals(4, Store.columns); assertTrue(Store.homes().isEmpty() && Store.drawerItems.isEmpty())
    }

    @Test fun privacyCheckAndCleanup() {
        fun install(n: String, vararg p: Pair<String, Boolean>) = shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = Apps[key(n)]!!.pkg; applicationInfo = ApplicationInfo().apply { packageName = Apps[key(n)]!!.pkg }
            requestedPermissions = p.map { "android.permission." + it.first }.toTypedArray()
            requestedPermissionsFlags = p.map { if (it.second) android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED else 0 }.toIntArray()
        })
        install("Weather", "ACCESS_COARSE_LOCATION" to true, "ACCESS_FINE_LOCATION" to true, "ACCESS_BACKGROUND_LOCATION" to true)
        install("Maps", "ACCESS_COARSE_LOCATION" to true, "ACCESS_FINE_LOCATION" to true, "ACCESS_BACKGROUND_LOCATION" to false)
        install("Amazon", "ACCESS_COARSE_LOCATION" to true, "CAMERA" to false); install("Signal", "RECORD_AUDIO" to true, "CAMERA" to true)
        android.provider.Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", "com.test.chess/.L:${app.packageName}/.BadgeService")
        Store.toggle("hidden", key("Signal"))
        var r = Audit.run(app, false)
        assertEquals(listOf("Weather" to Audit.ALWAYS, "Amazon" to "Approximate, while in use", "Maps" to "While in use"), r.getValue("Location").map { it.name to it.note })
        assertTrue(r.getValue("Camera").isEmpty() && r.getValue("Microphone").isEmpty())
        assertEquals(listOf("Chess"), r.getValue(Audit.NOTIFICATIONS).map { it.name })
        r = Audit.run(app, true); assertEquals(listOf("Signal"), r.getValue("Camera").map { it.name })

        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get(); settle(); val v = a.window.decorView; bars(v)
        val open = SettingsActivity::class.java.getDeclaredMethod("open", String::class.java).apply { isAccessible = true }
        fun page(p: String?, name: String) { open.invoke(a, p); settle(); shot(v, name) }
        page("Privacy check", "v4-check"); page("check:Location", "v4-topic")
        Store.addHome("Work", true); page("Schedule", "v4-schedule")
        page("App cleanup", "v4-cleanup0")
        // Counting began 100 days ago; Maps was opened just now, Chess 95 days ago.
        Store.countLaunches = true; val now = System.currentTimeMillis(); val day = 86_400_000L
        Store.sp.edit().putLong("countSince", now - 100 * day).putString("opened", org.json.JSONObject().put(key("Maps"), now).put(key("Chess"), now - 95 * day).toString()).commit()
        fun stale(d: Int) = (call(a, "stale", d) as List<*>).map { (it as Pair<*, *>).let { p -> (p.first as AppEntry).label } }
        assertTrue(stale(90).let { "Maps" !in it && "Signal" !in it && it.last() == "Chess" && "Amazon" in it })
        page("App cleanup", "v4-cleanup")
        val doomed = SettingsActivity::class.java.getDeclaredField("doomed").apply { isAccessible = true }.get(a) as MutableSet<String>
        doomed += listOf(key("Amazon"), key("Chess")); page("App cleanup", "v4-cleanup2")
        while (started() != null) Unit
        all(v, TextView::class.java).first { it.text == "Uninstall 2 apps" }.performClick()
        fun asked() = shadowOf(a).nextStartedActivityForResult?.intent?.dataString
        assertEquals("package:com.test.amazon", asked())
        call(a, "onActivityResult", 7, android.app.Activity.RESULT_OK, null)
        assertEquals("package:com.test.chess", asked())
        // Declining one stops there.
        doomed += listOf(key("Amazon"), key("Chess")); (SettingsActivity::class.java.getDeclaredField("queue").apply { isAccessible = true }.get(a) as ArrayDeque<String>).add(key("Clock"))
        call(a, "onActivityResult", 7, android.app.Activity.RESULT_CANCELED, null); assertEquals(null, asked())
    }

    // endregion

    @Test fun jsonRoundTrip() {
        val l = Layout(mutableListOf(Item(Kind.APP, "a"), Item(Kind.APP, "b", x = 1)))
        l.merge(l.items[0], l.items[1])
        assertEquals(l.toJson().toString(), Layout.fromJson(l.toJson()).toJson().toString())
    }

    @Test fun neverHasInternet() {
        val c = RuntimeEnvironment.getApplication()
        val p = c.packageManager.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertTrue("$p", p.none { "INTERNET" in it || "NETWORK" in it || "QUERY_ALL" in it })
    }
}

internal object Fake {
    fun add(la: org.robolectric.shadows.ShadowLauncherApps, label: String, icon: Bitmap,
            cn: ComponentName = ComponentName("com.test." + label.lowercase().replace(" ", ""), "Main")) {
        val info = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).let {
            val ai = ActivityInfo().apply { packageName = cn.packageName; name = cn.className; applicationInfo = ApplicationInfo().apply { packageName = cn.packageName } }
            org.mockito.Mockito.mock(LauncherActivityInfo::class.java).also { m ->
                org.mockito.Mockito.`when`(m.componentName).thenReturn(cn)
                org.mockito.Mockito.`when`(m.user).thenReturn(Process.myUserHandle())
                org.mockito.Mockito.`when`(m.label).thenReturn(label)
                org.mockito.Mockito.`when`(m.applicationInfo).thenReturn(ai.applicationInfo)
                org.mockito.Mockito.`when`(m.getIcon(org.mockito.ArgumentMatchers.anyInt())).thenReturn(
                    android.graphics.drawable.AdaptiveIconDrawable(android.graphics.drawable.BitmapDrawable(null, icon), null))
            }
        }
        la.addActivity(Process.myUserHandle(), info)
    }
}
