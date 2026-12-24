package app.quiet.launcher

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.WallpaperManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.SizeF
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

fun Activity.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

/** Fingerprint, face or screen lock. The launcher never sees or stores any credential. */
fun Activity.authenticate(title: String, ok: () -> Unit) {
    if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
        toast("Set a screen lock on your phone to protect this"); ok(); return
    }
    BiometricPrompt.Builder(this).setTitle(title)
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        .build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) = ok()
        })
}

/** Lets go of system resources held by an item that has left the home screen, unless something else still uses them. */
fun letGo(c: android.content.Context, i: Item) {
    if (i.swipe.startsWith("cut:")) i.swipe.removePrefix("cut:").let { if (!Store.usesShortcut(it)) Apps.unpin(it) }
    when (i.kind) {
        Kind.WIDGET -> if (!Store.usesWidget(i.widgetId)) AppWidgetHost(c.applicationContext, HomeActivity.HOST_ID).deleteAppWidgetId(i.widgetId)
        Kind.SHORTCUT -> if (!Store.usesShortcut(i.key)) Apps.unpin(i.key)
        else -> i.children.forEach { letGo(c, it) }
    }
}

@SuppressLint("ClickableViewAccessibility")
class HomeActivity : Activity() {
    /** What is being dragged: a new app or an existing item, possibly from inside a folder or stack. */
    private class Drag(val item: Item, val parent: Item?, val app: AppEntry?, val source: View, val isNew: Boolean) {
        var x0 = 0f; var y0 = 0f; var moved = false; var refused = false
        /** From the finger to the middle of the thing being carried. */
        var dx = 0f; var dy = 0f
    }

    /** Hands the finger to a drag as soon as one starts, whatever view it began on. */
    private inner class Root : FrameLayout(this@HomeActivity) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            lastX = e.x; lastY = e.y
            if (e.actionMasked == MotionEvent.ACTION_DOWN) touching = true
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) touching = false
            val d = drag ?: return super.dispatchTouchEvent(e)
            onDrag(d, e)
            return true
        }

        /** Tells the view under the finger that its touch is over. */
        fun releaseTouch() {
            val t = android.os.SystemClock.uptimeMillis()
            val c = MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, lastX, lastY, 0)
            super.dispatchTouchEvent(c); c.recycle()
        }
    }

    private lateinit var root: Root
    private lateinit var pager: Pager
    private lateinit var dots: PageDots
    private lateinit var dock: CellGrid
    private lateinit var dropBar: LinearLayout
    private lateinit var overlays: FrameLayout
    private lateinit var shade: View
    private lateinit var leaving: FrameLayout
    private lateinit var host: AppWidgetHost
    private val awm by lazy { AppWidgetManager.getInstance(this) }
    private val wallpaper by lazy { WallpaperManager.getInstance(this) }
    private var insets = Rect()
    private var ime = 0
    private var builtRevision = -1
    private var drag: Drag? = null
    private var drawer: Drawer? = null
    private var search: SearchPanel? = null
    private var pendingWidget: Pair<Int, Item?>? = null
    private var resumed = false
    private var guest: GuestView? = null
    /** The icon waiting for a photo, and the item waiting for a contact. */
    private var photoFor: String? = null
    private var dialFor: Item? = null
    private val clock = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            // Never swap the home screen out from under someone who is using it.
            if (overlays.childCount == 0 && drag == null && !Store.guest && Store.pickHome()) switched()
        }
    }

    private val layout get() = Store.layout
    private val cols get() = Store.columns
    private val rows get() = Store.rows

    private val colorListener = WallpaperManager.OnColorsChangedListener { c, which ->
        if (which and WallpaperManager.FLAG_SYSTEM != 0 && Theme.update(c)) { rebuild(); if (Store.themedIcons) Apps.reload() }
    }

    // region lifecycle

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        host = object : AppWidgetHost(applicationContext, HOST_ID) {
            override fun onProvidersChanged() = Unit
            override fun onAppWidgetRemoved(id: Int) { root.post { dropWidget(id) } }
        }
        photoFor = b?.getString("photoFor")
        b?.getInt("pendingWidget", 0)?.takeIf { it != 0 }?.let { pendingWidget = it to null }
        window.setDecorFitsSystemWindows(false)
        window.isNavigationBarContrastEnforced = false
        Theme.palette(this)
        Theme.update(wallpaper.getWallpaperColors(WallpaperManager.FLAG_SYSTEM))
        wallpaper.addOnColorsChangedListener(colorListener, Apps.main)

        root = Root().apply { clipChildren = false }
        pager = Pager(this, ::gesture, ::homeMenu)
        dots = PageDots(this)
        dock = CellGrid(this, Store.dockColumns, 1)
        overlays = FrameLayout(this)
        shade = View(this).apply { alpha = 0f }
        // Closing screens finish their animation here, out of reach of touches.
        leaving = object : FrameLayout(this) { override fun dispatchTouchEvent(e: MotionEvent) = false }
        dropBar = LinearLayout(this).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        pager.onScroll = { at ->
            dots.at = at
            if (pager.childCount > 1 && root.windowToken != null)
                wallpaper.setWallpaperOffsets(root.windowToken, (at / (pager.childCount - 1)).coerceIn(0f, 1f), .5f)
        }
        root.addView(pager, FrameLayout.LayoutParams(-1, -1))
        root.addView(dots, FrameLayout.LayoutParams(-1, 16.dp, Gravity.BOTTOM))
        root.addView(dock, FrameLayout.LayoutParams(-1, 92.dp, Gravity.BOTTOM))
        root.addView(shade, FrameLayout.LayoutParams(-1, -1))
        root.addView(leaving, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlays, FrameLayout.LayoutParams(-1, -1))
        root.addView(dropBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        pager.onIconSwipe = { v -> (v.tag as? Item)?.let { run(it.swipe, v) } }
        dock.onSwipeUp = { v ->
            val s = (v?.tag as? Item)?.swipe.orEmpty()
            if (s.isNotEmpty()) run(s, v) else gesture("Swipe up")
        }
        pager.pullBegin = {
            (Store.gesture("Swipe up") == "App page" && overlays.childCount == 0).also { if (it) openDrawer(false, pulled = true) }
        }
        pager.pullMove = ::pull
        pager.pullEnd = { dist, speed ->
            drawer?.let { d ->
                if (dist > root.height * .16f || speed > 900) { arrive(d); stageTo(1f) } else close(d)
            }
        }
        root.setOnApplyWindowInsetsListener { _, i ->
            val s = i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            insets = Rect(s.left, s.top, s.right, s.bottom)
            ime = i.getInsets(WindowInsets.Type.ime()).bottom
            applyInsets()
            WindowInsets.CONSUMED
        }
        setContentView(root)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        Apps.onChange = {
            firstRun(); rebuild(); drawer?.refresh(); search?.refresh(); guest?.refresh()
            if (!Store.guest && wantPrivate && Apps.all.any { it.profile == Profile.PRIVATE }) {
                wantPrivate = false
                if (drawer == null) openDrawer(false)
                drawer?.select(Drawer.PRIVATE)
            }
        }
        if (Apps.loaded) firstRun()
    }

    override fun onStart() {
        super.onStart(); try { host.startListening() } catch (_: Exception) { }
        registerReceiver(clock, android.content.IntentFilter(Intent.ACTION_TIME_TICK).apply { addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED) }, RECEIVER_NOT_EXPORTED)
    }
    override fun onStop() { super.onStop(); cancelDrag(); unregisterReceiver(clock); try { host.stopListening() } catch (_: Exception) { } }

    override fun onResume() {
        super.onResume()
        resumed = true
        Badges.onChange = { rebuildIcons(); drawer?.refresh() }
        val swap = !Store.guest && Store.pickHome()
        if (builtRevision != Store.revision) { applySettings(); rebuild(); drawer?.refresh() }
        if (swap) pager.go(0, false)
        syncGuest()
    }

    override fun onPause() { resumed = false; super.onPause() }

    override fun onDestroy() {
        wallpaper.removeOnColorsChangedListener(colorListener)
        Apps.onChange = null; Badges.onChange = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        pendingWidget?.let { out.putInt("pendingWidget", it.first) }
        photoFor?.let { out.putString("photoFor", it) }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.action != Intent.ACTION_MAIN) return
        val wasHome = resumed && overlays.childCount == 0 && pager.page == 0
        closeAll(); pager.go(0)
        if (wasHome) gesture("Home button")
    }

    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) bars() }

    private fun back() { if (overlays.childCount > 0) closeTop() else pager.go(0) }

    // endregion
    // region building the home screen

    private fun applySettings() {
        Theme.palette(this); shortcutIcons.clear()
        if (Store.secureWindow) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        shade.setBackgroundColor(Theme.scrim)
        bars()
        applyInsets()
    }

    private fun bars() {
        val c = window.insetsController ?: return
        c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (Store.immersive) c.hide(WindowInsets.Type.statusBars()) else c.show(WindowInsets.Type.statusBars())
        val dark = Theme.onWall != Color.WHITE && overlays.childCount == 0
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        c.setSystemBarsAppearance(if (dark) light else 0, light)
    }

    private fun applyInsets() {
        (dock.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = insets.bottom + 4.dp; leftMargin = 14.dp; rightMargin = 14.dp
            height = (Store.iconSize + 32).dp
        }
        dock.visibility = if (Store.dockOn && !Store.guest) View.VISIBLE else View.GONE
        (dots.layoutParams as FrameLayout.LayoutParams).bottomMargin = insets.bottom + if (Store.dockOn) (Store.iconSize + 38).dp else 0
        dock.requestLayout(); dots.requestLayout()
        for (i in 0 until pager.childCount) padPage(pager.getChildAt(i))
        guest?.setPadding(0, insets.top, 0, insets.bottom)
        dropBar.setPadding(12.dp, insets.top + 8.dp, 12.dp, 8.dp)
        padOverlays()
    }

    private fun padPage(v: View) = v.setPadding(10.dp, insets.top + 12.dp, 10.dp, insets.bottom + if (Store.dockOn) (Store.iconSize + 56).dp else 18.dp)
    private fun padOverlays() {
        for (i in 0 until overlays.childCount) overlays.getChildAt(i).let {
            if (it !is Resizer && it !is Sheet) it.setPadding(0, insets.top, 0, maxOf(insets.bottom, ime))
        }
    }

    private fun firstRun() {
        if (Store.firstRunDone || !Apps.loaded) return
        layout.items += Item(Kind.CLOCK, page = 0, x = 0, y = 0, w = cols, h = 2)
        layout.items += Item(Kind.SEARCH, page = 0, x = 0, y = rows - 1, w = cols, h = 1)
        val pm = packageManager
        listOf(
            Intent(Intent.ACTION_DIAL), Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL),
            Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
        ).mapNotNull { i ->
            val found = pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName }
            val best = pm.resolveActivity(i, 0)?.activityInfo?.packageName
            (listOfNotNull(best) + found).firstNotNullOfOrNull { p -> Apps.all.firstOrNull { it.pkg == p && it.profile == Profile.MAIN } }
        }.distinctBy { it.key }.take(Store.dockColumns).forEachIndexed { n, a ->
            layout.items += Item(Kind.APP, a.key, page = Item.DOCK, x = n)
        }
        Store.firstRunDone = true
        Store.saveLayout()
    }

    private fun rebuild() {
        if (drag?.moved == true) return // every way a drag ends rebuilds
        builtRevision = Store.revision
        val pages = layout.pageCount()
        val at = pager.page
        pager.removeAllViews()
        for (p in 0 until pages) pager.addView(page(p))
        dock.removeAllViews(); dock.cols = Store.dockColumns
        dock.background = Glass(32.dp.toFloat())
        layout.on(Item.DOCK).forEach { dock.put(viewFor(it), it) }
        dots.count = pages
        pager.go(at, false)
        shade.setBackgroundColor(Theme.scrim)
        bars()
    }

    private fun page(p: Int) = CellGrid(this, cols, rows).also { g ->
        padPage(g)
        layout.on(p).forEach { g.put(viewFor(it), it) }
    }

    private fun grids() = (0 until pager.childCount).map { pager.getChildAt(it) as CellGrid } + dock

    /** Refreshes badges and labels without recreating widgets. */
    private fun rebuildIcons() {
        for (g in grids()) for (n in 0 until g.childCount) (g.getChildAt(n) as? IconView)?.let { bindIcon(it, it.tag as Item) }
    }

    private fun save() { Store.saveLayout(); rebuild() }

    private val shortcutIcons = HashMap<String, Bitmap?>()
    private fun iconOf(i: Item): Bitmap? = when (i.kind) {
        Kind.APP -> Apps[i.key]?.icon
        Kind.SHORTCUT -> shortcutIcons[i.key] ?: (Icons(this).custom(i.key) ?: Apps.shortcut(i.key)?.let(::shortcutIcon))?.also { shortcutIcons[i.key] = it }
        else -> null
    }

    private fun shortcutIcon(s: ShortcutInfo) = try {
        Apps.la.getShortcutIconDrawable(s, resources.displayMetrics.densityDpi)?.let { Icons(this).render(it) }
    } catch (_: Exception) { null }

    private fun nameOf(i: Item) = when (i.kind) {
        Kind.APP -> Apps[i.key]?.label ?: if (Apps.loaded) "Unavailable" else ""
        Kind.CLOCK -> "Clock"
        Kind.SEARCH -> "Search bar"
        Kind.WIDGET -> awm.getAppWidgetInfo(i.widgetId)?.loadLabel(packageManager) ?: "Widget"
        else -> i.title
    }

    private fun bindIcon(v: IconView, i: Item) {
        val label = Store.labelsHome && i.page != Item.DOCK
        // Hidden apps never show through a folder preview.
        if (i.kind == Kind.FOLDER) v.folder(shown(i).mapNotNull(::iconOf), i.title, label, Theme.onWall,
            shown(i).sumOf { c -> Apps[c.key]?.let(Badges::of) ?: 0 })
        else v.icon(iconOf(i), nameOf(i), label, Theme.onWall, Apps[i.key]?.let(Badges::of) ?: 0, Apps[i.key]?.profile == Profile.PRIVATE)
    }

    private fun shown(folder: Item) = folder.children.filter { it.key !in Store.hidden }

    private fun viewFor(i: Item): View = when (i.kind) {
        Kind.APP, Kind.SHORTCUT, Kind.FOLDER -> IconView(this).apply {
            bindIcon(this, i)
            // A removed app, a locked Private Space app, or a hidden app keeps its place but is not drawn.
            if ((i.kind == Kind.APP && Apps.loaded && Apps[i.key] == null) || i.key in Store.hidden) visibility = View.INVISIBLE
            setOnClickListener { activate(i, this) }
            setOnLongClickListener { startDrag(Drag(i, null, Apps[i.key], this, false)); true }
        }
        else -> WidgetFrame(this, i.kind == Kind.STACK) { f -> startDrag(Drag(i, null, null, f, false)) }.apply {
            (if (i.kind == Kind.STACK) i.children else listOf(i)).forEach { addView(widgetView(it, i), FrameLayout.LayoutParams(-1, -1)) }
            // widgetId doubles as "last shown index" for a stack.
            show(if (i.kind == Kind.STACK) i.widgetId else 0)
            onFlip = { i.widgetId = it; Store.saveLayout() }
        }
    }

    private fun widgetView(i: Item, frame: Item): View {
        if (i.kind == Kind.CLOCK) return ClockTile(this) { tryStart(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
        if (i.kind == Kind.SEARCH) return SearchTile(this) { openSearch() }
        val info = awm.getAppWidgetInfo(i.widgetId)
            ?: return text("Widget unavailable", 14f, Theme.onWall).apply { gravity = Gravity.CENTER; background = Glass(20.dp.toFloat()) }
        return host.createView(this, i.widgetId, info).apply {
            setPadding(4.dp, 4.dp, 4.dp, 4.dp)
            val dm = resources.displayMetrics
            val w = (dm.widthPixels - 16.dp) / cols * frame.w / dm.density - 8
            val h = (dm.heightPixels - insets.top - insets.bottom - if (Store.dockOn) (Store.iconSize + 64).dp else 30.dp) / rows * frame.h / dm.density - 8
            updateAppWidgetSize(Bundle(), listOf(SizeF(w.coerceAtLeast(40f), h.coerceAtLeast(40f))))
        }
    }

    // endregion
    // region actions

    private fun activate(i: Item, v: View) {
        when (i.kind) {
            Kind.APP -> Apps[i.key]?.let { launch(it, v) }
            Kind.SHORTCUT -> Apps.shortcut(i.key)?.let { startShortcut(it, v) } ?: toast("That shortcut is no longer available")
            Kind.FOLDER -> openFolder(i)
            else -> Unit
        }
    }

    private fun launch(a: AppEntry, v: View?) {
        val go = {
            if (!Store.guest) Apps.opened(a)
            val r = Rect().also { v?.getGlobalVisibleRect(it) }
            val o = v?.takeIf { it.isAttachedToWindow }?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height).toBundle() }
            try { Apps.la.startMainActivity(a.cn, a.user, r, o) } catch (_: Exception) { toast("Couldn't open ${a.label}") }
            root.postDelayed({ closeAll() }, 350)
        }
        if (a.key in Store.locked) authenticate("Unlock ${a.label}") { go() } else go()
    }

    private fun startShortcut(s: ShortcutInfo, v: View?) {
        val go = {
            try { Apps.la.startShortcut(s, Rect().also { v?.getGlobalVisibleRect(it) }, null); closeAll() }
            catch (_: Exception) { toast("Couldn't open that shortcut") }
        }
        // A locked app must not be reachable through its shortcuts either.
        val serial = Apps.um.getSerialNumberForUser(s.userHandle)
        if (Apps.all.any { it.pkg == s.`package` && it.serial == serial && it.key in Store.locked }) authenticate("Unlock shortcut") { go() } else go()
    }

    private fun tryStart(i: Intent) = try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
        catch (_: Exception) { toast("No app can open that"); false }

    private fun gesture(name: String) {
        if (overlays.childCount > 0) return
        run(Store.gesture(name), null)
    }

    /** An action by name, or "app:key", "cut:shortcut key" or "dial:number|name". */
    private fun run(a: String, v: View?) {
        if (Store.guest) return
        when (a) {
            "None" -> Unit
            "App page" -> openDrawer(false)
            "Search" -> openSearch()
            "Hidden apps" -> authenticate("Show hidden apps") { openDrawer(true) }
            "Launcher settings" -> openSettings()
            "Guest mode" -> startGuest()
            "Notifications" -> panel("expandNotificationsPanel", AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "Quick settings" -> panel("expandSettingsPanel", AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            "Lock screen" -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            "Recent apps" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            else -> when (a.substringBefore(':')) {
                "app" -> Apps[a.removePrefix("app:")]?.let { launch(it, v) } ?: toast("That app is no longer available")
                "cut" -> Apps.shortcut(a.removePrefix("cut:"))?.let { startShortcut(it, v) } ?: toast("That shortcut is no longer available")
                // Opens the dialer with the number filled in, so a stray swipe never places a call.
                "dial" -> tryStart(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", a.removePrefix("dial:").substringBefore('|'), null)))
            }
        }
    }

    @SuppressLint("WrongConstant")
    private fun panel(method: String, fallback: Int) {
        try { getSystemService("statusbar")!!.let { it.javaClass.getMethod(method).invoke(it) } }
        catch (_: Exception) { global(fallback) }
    }

    private fun global(action: Int) {
        if (GestureService.run(action)) return
        AlertDialog.Builder(this).setTitle("Turn on lock and recents gestures")
            .setMessage("Android only lets an accessibility service turn the screen off or open recents. This one receives no events and can't read your screen.\n\nChoose “Quiet: lock and recents gestures” on the next page.")
            .setPositiveButton("Open settings") { _, _ -> tryStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNegativeButton("Not now", null).show()
    }

    private fun openSettings(page: String? = null) = startActivity(Intent(this, SettingsActivity::class.java).putExtra("page", page))

    // endregion
    // region guest mode and scheduled home screens

    private fun startGuest() {
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) return toast("Set a screen lock on your phone first. It's what ends guest mode")
        if (GuestView.allowed().isEmpty()) return pickApps("Apps guests can use", GuestView.choices(), emptySet()) { if (it.isNotEmpty()) { Store.setGuestApps(it); startGuest() } }
        Store.guest = true
        Apps.privateSpace()?.let { if (!Apps.um.isQuietModeEnabled(it)) lockPrivate() }
        syncGuest()
    }

    /** Matches the screen to [Store.guest]. While it's on, nothing else exists to swipe, hold or search. */
    private fun syncGuest() {
        val on = Store.guest
        if (on == (guest != null)) return
        if (on) {
            closeAll()
            guest = GuestView(this, { a, v -> if (a.key in Store.guestApps) launch(a, v) }) {
                authenticate("End guest mode") { Store.guest = false; syncGuest(); rebuild() }
            }.also { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        } else { root.removeView(guest); guest = null }
        for (v in listOf(pager, dots, overlays, shade)) v.visibility = if (on) View.GONE else View.VISIBLE
        applyInsets()
    }

    private fun switched() {
        rebuild(); pager.go(0, false)
        for (v in listOf(pager, dock)) { v.alpha = 0f; v.animate().alpha(1f).setDuration(420).setInterpolator(Theme.ease).start() }
    }

    private fun homesMenu() {
        val all = Store.homes()
        if (all.isEmpty()) return openSettings("Schedule")
        val ids = listOf("") + all.map { it.id }
        AlertDialog.Builder(this).setTitle("Home screen")
            .setSingleChoiceItems((listOf("Everyday") + all.map { it.name }).toTypedArray(), ids.indexOf(Store.homeId)) { d, n -> d.dismiss(); Store.chooseHome(ids[n]); switched() }
            .setNeutralButton("Set up times") { _, _ -> openSettings("Schedule") }.setNegativeButton("Cancel", null).show()
    }

    // endregion
    // region overlays

    /** 0 is home, 1 is fully behind an open screen. Home sinks back as the shade comes up. */
    private var stage = 0f
    private var stageAnim: ValueAnimator? = null

    private fun setStage(p: Float) {
        stage = p
        shade.alpha = p
        val out = (1 - p * 1.8f).coerceAtLeast(0f); val scale = 1 - .08f * p
        for (v in listOf(pager, dock, dots)) { v.alpha = out; v.scaleX = scale; v.scaleY = scale }
    }

    private fun stageTo(p: Float) {
        stageAnim?.cancel()
        stageAnim = ValueAnimator.ofFloat(stage, p).apply {
            duration = if (p > stage) 420 else 360; interpolator = Theme.ease
            addUpdateListener { setStage(it.animatedValue as Float) }
            start()
        }
    }

    private fun arrive(v: View) {
        v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(Theme.ease).start()
    }

    /** The app page under a moving finger. */
    private fun pull(dist: Float) {
        val d = drawer ?: return
        val p = (dist / (root.height * .42f)).coerceIn(0f, 1f)
        stageAnim?.cancel(); setStage(p)
        d.alpha = (p * 1.5f).coerceAtMost(1f); d.translationY = (1 - p) * root.height * .22f
    }

    private val full = HashSet<View>()

    private fun show(v: View, scrim: Boolean = true, pulled: Boolean = false) {
        v.isClickable = true
        overlays.addView(v, FrameLayout.LayoutParams(-1, -1))
        padOverlays()
        if (scrim) {
            full += v
            v.alpha = 0f
            if (v is Drawer || v is SearchPanel) v.translationY = 72 * density else { v.scaleX = .9f; v.scaleY = .9f }
            blur(true)
            if (!pulled) { arrive(v); stageTo(1f) }
        }
        bars()
    }

    private fun closeTop() { if (overlays.childCount > 0) close(overlays.getChildAt(overlays.childCount - 1)) }

    private fun close(v: View) {
        if (v.parent !== overlays) return
        val wasFull = full.remove(v)
        v.animate().cancel()
        overlays.removeView(v)
        if (v !is Resizer) {
            leaving.addView(v)
            if (v is Sheet) v.card.animate().translationY(v.card.height.toFloat()).setDuration(220).setInterpolator(Theme.ease).start()
            v.animate().alpha(0f).setDuration(if (wasFull || v is Sheet) 200 else 120).setInterpolator(Theme.ease)
                .translationY(if (v is Drawer || v is SearchPanel) 72 * density else 0f)
                .withEndAction { leaving.post { leaving.removeView(v) } }.start()
        }
        if (v === drawer) drawer = null
        if (v === search) { search = null; window.insetsController?.hide(WindowInsets.Type.ime()) }
        if (wasFull && full.isEmpty()) { stageTo(0f); blur(false) }
        bars()
    }

    private fun closeAll() { while (overlays.childCount > 0) closeTop() }

    private fun blur(on: Boolean) {
        val use = on && Store.blur && windowManager.isCrossWindowBlurEnabled
        if (use) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = if (use) 32.dp else 0 }
    }

    private fun openDrawer(hidden: Boolean, pulled: Boolean = false) {
        if (Store.guest) return
        val open = { a: AppEntry, v: View -> launch(a, v) }
        val hold = { a: AppEntry, v: View ->
            // Hidden apps get a menu only: dragging one home would reveal it.
            if (hidden) appMenu(a, null, null, v)
            else startDrag(Drag(Item(Kind.APP, a.key), null, a, v, true))
        }
        drawer = Drawer(this, if (hidden) Apps::hidden else Apps::visible, if (hidden) "Hidden apps" else null, open, hold,
            search = { closeAll(); openSearch() },
            store = { if (!Apps.openStore(this, it)) toast("Couldn't open the app store") },
            more = ::appPageSheet, close = { drawer?.let(::close) }, items = object : Drawer.Items {
                override fun icon(i: Item) = iconOf(i)
                override fun open(i: Item, v: View) = if (i.kind == Kind.FOLDER) openFolder(i, true) else activate(i, v)
                override fun hold(i: Item, v: View) = drawerMenu(i, v)
            })
        show(drawer!!, pulled = pulled)
    }

    private var wantPrivate = false

    /** Private Space: unlock it through Android if needed, then show its page. */
    private fun openPrivate() {
        val u = Apps.privateSpace() ?: return toast(if (android.os.Build.VERSION.SDK_INT < 35) "Private Space needs Android 15" else "Set up Private Space in Android settings, and make Quiet your default home app")
        if (!Apps.um.isQuietModeEnabled(u)) {
            if (Apps.all.any { it.profile == Profile.PRIVATE }) drawer?.select(Drawer.PRIVATE) else { wantPrivate = true; Apps.reload() }
            return
        }
        wantPrivate = true
        try { Apps.um.requestQuietModeEnabled(false, u) } catch (_: Exception) { wantPrivate = false; toast("Set Quiet as your default home app first") }
    }

    private fun lockPrivate() {
        val u = Apps.privateSpace() ?: return
        try { Apps.um.requestQuietModeEnabled(true, u) } catch (_: Exception) { toast("Set Quiet as your default home app first") }
        Apps.reload(600)
    }

    private fun appPageSheet() {
        if (drawer?.cat == Drawer.PRIVATE) {
            sheet("Private space", listOf(Quick("Add app", R.drawable.g_plusapps) { if (!Apps.openStore(this, true)) toast("Couldn't open the app store") },
                Quick("Lock now", R.drawable.g_lock) { lockPrivate() }), listOf(Line("Hidden apps", R.drawable.g_eyeoff) { hiddenPage() }), "App page")
            return
        }
        val rows = mutableListOf(
            Line("Category bar", R.drawable.g_bar, { Store.categoriesOn }) { Store.categoriesOn = !Store.categoriesOn; drawer?.refresh() },
            Line("Show all apps in the bar", R.drawable.g_apps, { Store.allTab }) { Store.allTab = !Store.allTab; drawer?.refresh() },
            Line("Sorting", R.drawable.g_sort) {
                val o = Store.SORTS
                AlertDialog.Builder(this).setTitle("Sorting").setSingleChoiceItems(o.toTypedArray(), o.indexOf(Store.sort)) { d, n ->
                    Store.sort = o[n]; Store.tidyUsage(); if (o[n] == "Most used" && !Store.countLaunches) toast("Turn on “Count app launches” in Privacy for this to work")
                    Apps.reload(); d.dismiss()
                }.show()
            },
            Line("Private space", R.drawable.g_eye) { openPrivate() },
            Line("Hidden apps", R.drawable.g_eyeoff) { hiddenPage() },
        )
        val quick = mutableListOf(Quick("Add category", R.drawable.g_plusapps) { ask("New category", "") { if (it.isNotBlank()) fillCategory(it) } })
        quick += Quick("Add shortcut", R.drawable.g_plus) {
            pickShortcut { key, name, app -> Store.drawerItems += Item(Kind.SHORTCUT, key, title = name, cat = here() ?: app.category); drawerSaved() }
        }
        quick += Quick("Add folder", R.drawable.g_folder) { newDrawerFolder() }
        here()?.let { c -> rows.add(0, Line("Apps in $c", R.drawable.g_pencil) { fillCategory(c) }) }
        sheet("App page", quick, rows, "App page")
    }

    /** The open category, if it's one that things can be put in. */
    private fun here() = drawer?.cat?.takeIf { it != Drawer.ALL && it != Drawer.PRIVATE && it != "Work" }

    private fun drawerSaved() { Store.saveDrawer(); drawer?.refresh() }

    /** Apps that could go in [f]: an app sits in one app page folder at a time. */
    private fun folderChoices(f: Item?): List<AppEntry> {
        val taken = Store.drawerItems.filter { it !== f }.flatMap { it.children }.map { it.key }.toSet()
        return Apps.visible().filter { it.profile == Profile.MAIN && it.key !in taken }
    }

    private fun newDrawerFolder() = ask("New folder", "") { name ->
        pickApps(name.ifBlank { "Folder" }, folderChoices(null), emptySet()) { keys ->
            if (keys.isEmpty()) return@pickApps
            val cat = here() ?: keys.mapNotNull { Apps[it]?.category }.groupingBy { it }.eachCount().maxBy { it.value }.key
            Store.drawerItems += Item(Kind.FOLDER, title = name.ifBlank { "Folder" }, cat = cat, children = keys.map { Item(Kind.APP, it) }.toMutableList())
            drawerSaved()
        }
    }

    private fun drawerMenu(i: Item, v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val out = mutableListOf<Row>()
        if (i.kind == Kind.FOLDER) out += Row("Choose apps", R.drawable.g_plusapps) {
            // Hidden apps stay in the folder without being listed.
            val unseen = i.children.filter { it.key in Store.hidden }
            pickApps(i.title, folderChoices(i), i.children.map { it.key }.toSet()) { keys ->
                i.children.clear(); i.children += keys.map { Item(Kind.APP, it) } + unseen
                if (i.children.isEmpty()) Store.drawerItems.remove(i)
                drawerSaved()
            }
        }
        out += Row("Rename", R.drawable.g_pencil) { ask("Rename", i.title) { if (it.isNotBlank()) { i.title = it; drawerSaved() } } }
        if (i.kind == Kind.SHORTCUT) out += Row("Change icon", R.drawable.g_image) { changeIcon(i.key) }
        out += Row("Add to home", R.drawable.g_home) {
            layout.placeAnywhere(Item(i.kind, i.key, title = i.title, children = i.children.map { Item(it.kind, it.key) }.toMutableList()), pager.page, cols, rows)
            save(); toast("Added to home")
        }
        out += Row(if (i.kind == Kind.FOLDER) "Remove folder" else "Remove", R.drawable.g_close) { Store.drawerItems.remove(i); drawerSaved(); letGo(this, i) }
        menu(i.title, rectOf(v), out)
    }

    // region changing one icon

    private fun changeIcon(key: String) = IconPicker(this, key, {
        photoFor = key
        start(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), REQ_PHOTO)
    }) { iconChanged(key) }.show()

    private fun iconChanged(key: String) { shortcutIcons.remove(key); rebuild(); drawer?.refresh(); Apps.reload() }

    /** Keeps only a small square copy, without the photo's location or other details. */
    private fun usePhoto(key: String, uri: Uri) = Apps.io.execute {
        val b = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val k = Store.ICON / minOf(info.size.width, info.size.height).toFloat()
                val w = maxOf(Store.ICON, (info.size.width * k).roundToInt()); val h = maxOf(Store.ICON, (info.size.height * k).roundToInt())
                d.setTargetSize(w, h)
                d.crop = Rect((w - Store.ICON) / 2, (h - Store.ICON) / 2, (w + Store.ICON) / 2, (h + Store.ICON) / 2)
            }
        } catch (_: Exception) { null }
        runOnUiThread { if (b == null) toast("Couldn't use that picture") else { Store.setIcon(key, b, true); iconChanged(key) } }
    }

    // endregion
    // region swipe up on an icon

    private fun describe(s: String) = when (s.substringBefore(':')) {
        "" -> "None"
        "app" -> "Open ${Apps[s.removePrefix("app:")]?.label ?: "missing app"}"
        "cut" -> Apps.shortcut(s.removePrefix("cut:"))?.let { (it.shortLabel ?: it.longLabel)?.toString() } ?: "Shortcut"
        "dial" -> "Call ${s.substringAfter('|')}"
        else -> s
    }

    private fun chooseSwipe(i: Item) {
        fun set(s: String) {
            val old = Item(Kind.APP, swipe = i.swipe)
            i.swipe = s; save(); letGo(this, old)
            if (s.isNotEmpty()) toast("Swipe up on ${nameOf(i)}: ${describe(s)}")
        }
        val plain = listOf("App page", "Search", "Notifications", "Quick settings", "Lock screen", "Guest mode")
        val rows = listOf("None", "Call someone…", "Open an app…", "Use an app's shortcut…") + plain
        AlertDialog.Builder(this).setTitle("Swipe up on ${nameOf(i)}").setItems(rows.toTypedArray()) { _, n ->
            when (n) {
                0 -> set("")
                1 -> { dialFor = i; start(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI), REQ_CONTACT) }
                2 -> Apps.byName().let { a -> AlertDialog.Builder(this).setTitle("Open an app").setItems(a.map { it.label }.toTypedArray()) { _, k -> set("app:" + a[k].key) }.show() }
                3 -> pickShortcut { key, _, _ -> set("cut:$key") }
                else -> set(rows[n])
            }
        }.show()
    }

    /** Android grants access to the one number that was picked, so this needs no contacts permission. */
    private fun useContact(uri: Uri) {
        val i = dialFor ?: return toast("Please pick the contact again")
        dialFor = null
        val found = try {
            contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) to (it.getString(1) ?: it.getString(0)) else null }
        } catch (_: Exception) { null } ?: return toast("Couldn't read that contact")
        i.swipe = "dial:${found.first.replace("|", "")}|${found.second}"; save()
        toast("Swipe up on ${nameOf(i)}: Call ${found.second}")
    }

    // endregion

    private fun hiddenPage() = authenticate("Show hidden apps") { closeAll(); openDrawer(true) }

    /** Tick the apps that belong in [name]. */
    private fun fillCategory(name: String) {
        val apps = Apps.visible().filter { it.profile == Profile.MAIN }.sortedBy { it.label.lowercase() }
        val on = BooleanArray(apps.size) { apps[it].category == name }
        AlertDialog.Builder(this).setTitle(name).setMultiChoiceItems(apps.map { it.label }.toTypedArray(), on) { _, n, v -> on[n] = v }
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                apps.forEachIndexed { n, a ->
                    // Unticking sends an app back to its automatic category, or to Utilities if that is this one.
                    if (on[n] && a.category != name) Store.setCategory(a.key, name)
                    else if (!on[n] && a.category == name) Store.setCategory(a.key, if (a.autoCategory == name) "Utilities" else null)
                }
                drawer?.refresh(); drawer?.let { d -> if (on.any { it }) d.select(name) }
            }.show()
    }

    private fun openSearch() {
        search = SearchPanel(this, { a, v -> launch(a, v) }, { a, v -> startDrag(Drag(Item(Kind.APP, a.key), null, a, v, true)) },
            { i -> if (tryStart(i)) closeAll() }) { search?.let(::close) }
        show(search!!)
        search!!.focus()
    }

    /** Centered glass panel; tapping outside closes it. */
    private fun panel(title: String, body: View, onTitle: (() -> Unit)? = null): FrameLayout {
        val outer = FrameLayout(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = fill(Theme.card, 36); elevation = 12 * density; isClickable = true
            setPadding(14.dp, 22.dp, 14.dp, 16.dp)
            addView(text(title, 26f).apply {
                typeface = Theme.weight(500); setPadding(10.dp, 0, 10.dp, 14.dp)
                onTitle?.let { f -> setOnClickListener { f() } }
            })
            addView(body)
        }
        outer.addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(24.dp, 24.dp, 24.dp, 24.dp) })
        outer.setOnClickListener { close(outer) }
        show(outer)
        return outer
    }

    private fun openFolder(f: Item, onPage: Boolean = false) {
        val g = GridLayout(this).apply { columnCount = 4 }
        val w = (resources.displayMetrics.widthPixels - 76.dp) / 4
        for (c in shown(f)) {
            if (c.kind == Kind.APP && Apps[c.key] == null) continue
            g.addView(IconView(this).apply {
                icon(iconOf(c), nameOf(c), true, Theme.text, Apps[c.key]?.let(Badges::of) ?: 0, Apps[c.key]?.profile == Profile.PRIVATE)
                setOnClickListener { activate(c, this) }
                setOnLongClickListener { startDrag(if (onPage) Drag(Item(Kind.APP, c.key), null, Apps[c.key], this, true) else Drag(c, f, Apps[c.key], this, false)); true }
            }, GridLayout.LayoutParams().apply { width = w; height = (Store.iconSize + 40).dp })
        }
        lateinit var p: View
        p = panel(f.title, ScrollView(this).apply { addView(g) }) { close(p); if (onPage) ask("Folder name", f.title) { f.title = it.ifBlank { "Folder" }; drawerSaved() } else renameFolder(f) }
    }

    private fun renameFolder(f: Item) = ask("Folder name", f.title) { f.title = it.ifBlank { "Folder" }; save() }

    private fun openStack(s: Item) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (c in s.children) list.addView(text(nameOf(c), 16f).apply {
            setPadding(18.dp, 18.dp, 18.dp, 18.dp); background = ripple(Theme.surface, 20)
            setOnLongClickListener { startDrag(Drag(c, s, null, this, false)); true }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dp })
        list.addView(text("Hold a widget and drag it out. To add one, drop a widget onto the stack.", 13f, Theme.dim)
            .apply { setPadding(8.dp, 8.dp, 8.dp, 0) })
        panel("Widget stack", list)
    }

    private fun ask(title: String, value: String, done: (String) -> Unit) {
        val e = EditText(this).apply {
            setText(value); setSelectAllOnFocus(true); isSingleLine = true
            imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val d = AlertDialog.Builder(this).setTitle(title)
            .setView(FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(e) })
            .setPositiveButton("Save") { _, _ -> done(e.text.toString().trim()) }.setNegativeButton("Cancel", null).create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); e.requestFocus()
    }

    private class Row(val label: String, val icon: Int = 0, val bmp: Bitmap? = null, val act: () -> Unit)

    /** Popup menu next to [at]. App shortcuts and launcher actions sit on separate cards. */
    private fun menu(title: String, at: Rect, rows: List<Row>) {
        val outer = FrameLayout(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16.dp, 16.dp, 16.dp, 20.dp); clipToPadding = false }
        val (shortcuts, actions) = rows.partition { it.icon == 0 }
        for ((n, group) in listOf(shortcuts, actions).filter { it.isNotEmpty() }.withIndex()) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; isClickable = true; elevation = 10 * density
                background = fill(Theme.card, 26); clipToOutline = true; setPadding(0, 6.dp, 0, 6.dp)
                if (n == 0 && title.isNotEmpty()) addView(text(title, 13.5f, Theme.dim).apply {
                    typeface = Theme.weight(500); setPadding(20.dp, 10.dp, 20.dp, 6.dp); maxLines = 1
                })
            }
            for (r in group) box.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(20.dp, 0, 20.dp, 0); minimumHeight = 48.dp; background = ripple(0, 0)
                addView(ImageView(context).apply {
                    if (r.bmp != null) setImageBitmap(r.bmp) else setImageDrawable(glyph(if (r.icon != 0) r.icon else R.drawable.g_apps, Theme.accent))
                }, LinearLayout.LayoutParams(if (r.bmp != null) 28.dp else 22.dp, if (r.bmp != null) 28.dp else 22.dp).apply { marginEnd = 16.dp })
                addView(text(r.label, 16f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                setOnClickListener { close(outer); r.act() }
            })
            col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { if (n > 0) topMargin = 6.dp })
        }
        val sc = ScrollView(this).apply { addView(col); isVerticalScrollBarEnabled = false; clipToPadding = false }
        outer.addView(sc, FrameLayout.LayoutParams(282.dp, -2))
        outer.setOnClickListener { close(outer) }
        show(outer, false)
        outer.visibility = View.INVISIBLE
        outer.post {
            val maxY = outer.height - outer.paddingBottom - sc.height
            sc.x = (at.centerX() - sc.width / 2f).coerceIn(0f, (outer.width - sc.width).toFloat())
            val below = at.bottom - 8.dp
            val under = below <= maxY
            sc.y = (if (under) below else at.top - sc.height + 12.dp).toFloat()
                .coerceIn(insets.top.toFloat(), maxOf(maxY, insets.top).toFloat())
            // Grows out of the thing that was held.
            sc.pivotX = at.centerX() - sc.x; sc.pivotY = if (under) 0f else sc.height.toFloat()
            sc.scaleX = .82f; sc.scaleY = .82f; sc.alpha = 0f
            sc.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(280).setInterpolator(Theme.ease).start()
            outer.visibility = View.VISIBLE
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun homeMenu(x: Float, y: Float) = sheet("Home screen", listOf(
        Quick("Add widget", R.drawable.g_widget) { pickWidget() },
        Quick("Add clock", R.drawable.g_clock) { layout.placeAnywhere(Item(Kind.CLOCK, w = cols, h = 2), pager.page, cols, rows); save() },
        Quick("Add search", R.drawable.g_search) { layout.placeAnywhere(Item(Kind.SEARCH, w = cols), pager.page, cols, rows); save() },
    ), listOf(
        Line("App names", R.drawable.g_tag, { Store.labelsHome }) { Store.labelsHome = !Store.labelsHome; rebuild() },
        Line("Wallpaper", R.drawable.g_image) { tryStart(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) },
        Line("App page", R.drawable.g_apps) { openDrawer(false) },
        Line("Gestures", R.drawable.g_gesture) { openSettings("Gestures") },
        Line("Switch home screen", R.drawable.g_clock) { homesMenu() },
        Line("Guest mode", R.drawable.g_person) { startGuest() },
    ), null)

    private class Quick(val label: String, val icon: Int, val act: () -> Unit)
    private class Line(val label: String, val icon: Int, val on: (() -> Boolean)? = null, val act: () -> Unit)
    private class Sheet(c: Activity) : FrameLayout(c) { lateinit var card: View }

    /** Bottom sheet: quick actions across the top, then settings that apply right behind it. */
    private fun sheet(title: String, quick: List<Quick>, lines: List<Line>, settings: String?) {
        val outer = Sheet(this).apply { setBackgroundColor(0x80000000.toInt()) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true
            background = GradientDrawable().apply { setColor(Theme.card); val r = 26 * density; cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(0, 18.dp, 0, insets.bottom + 10.dp)
        }
        col.addView(text("Show all settings", 16f, Color.WHITE).apply {
            typeface = Theme.weight(500); gravity = Gravity.CENTER_VERTICAL; setPadding(16.dp, 0, 20.dp, 0)
            setCompoundDrawables(glyph(R.drawable.g_up, Color.WHITE, 22), null, null, null); compoundDrawablePadding = 10.dp
            background = ripple(0xF20A0B0D.toInt(), 99); setOnClickListener { close(outer); openSettings(settings) }
        }, LinearLayout.LayoutParams(-2, 40.dp).apply { bottomMargin = 16.dp })
        col.addView(card, LinearLayout.LayoutParams(-1, -2))
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(25.dp, 0, 16.dp, 0)
            addView(text(title, 19f).apply { typeface = Theme.title }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(context).apply {
                fun bind() {
                    setImageDrawable(glyph(if (Store.layoutLocked) R.drawable.g_lock else R.drawable.g_unlock, Color.WHITE))
                    contentDescription = if (Store.layoutLocked) "Unlock layout" else "Lock layout"
                }
                bind(); scaleType = ImageView.ScaleType.CENTER; background = ripple(Theme.raised, 99)
                setOnClickListener {
                    Store.layoutLocked = !Store.layoutLocked; bind()
                    toast(if (Store.layoutLocked) "Layout locked. Icons and widgets can't be moved" else "Layout unlocked")
                }
            }, LinearLayout.LayoutParams(38.dp, 38.dp))
        })
        card.addView(LinearLayout(this).apply {
            setPadding(12.dp, 16.dp, 12.dp, 20.dp)
            for (q in quick) addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(10.dp, 8.dp, 10.dp, 8.dp); minimumWidth = 84.dp
                background = ripple(0, 16)
                addView(ImageView(context).apply { setImageDrawable(glyph(q.icon, Theme.accent)) }, LinearLayout.LayoutParams(26.dp, 26.dp))
                addView(text(q.label, 13f, Theme.dim).apply { typeface = Theme.weight(500); setPadding(0, 8.dp, 0, 0) }, LinearLayout.LayoutParams(-2, -2))
                setOnClickListener { close(outer); q.act() }
            })
        })
        card.addView(View(this).apply { setBackgroundColor(Color.WHITE.alpha(.12f)) }, LinearLayout.LayoutParams(-1, 1.dp).apply { setMargins(24.dp, 0, 24.dp, 14.dp) })
        for (l in lines) card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(24.dp, 0, 20.dp, 0); background = ripple(0, 0)
            addView(ImageView(context).apply { setImageDrawable(glyph(l.icon, Color.WHITE)) }, LinearLayout.LayoutParams(24.dp, 24.dp).apply { marginEnd = 24.dp })
            addView(text(l.label, 16.5f, Color.WHITE).apply { typeface = Theme.weight(500) }, LinearLayout.LayoutParams(0, -2, 1f))
            val state = l.on
            if (state != null) addView(Toggle(context, state()))
            setOnClickListener {
                l.act()
                if (state == null) close(outer)
                else { removeViewAt(childCount - 1); addView(Toggle(context, state())); stateDescription = if (state()) "On" else "Off" }
            }
        }, LinearLayout.LayoutParams(-1, 56.dp))
        outer.card = col
        outer.addView(ScrollView(this).apply { isFillViewport = false; isVerticalScrollBarEnabled = false; addView(col) },
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { topMargin = insets.top })
        outer.setOnClickListener { close(outer) }
        show(outer, false)
        outer.alpha = 0f; outer.animate().alpha(1f).setDuration(200).start()
        col.translationY = 420 * density
        col.animate().translationY(0f).setDuration(460).setInterpolator(Theme.ease).start()
    }

    private fun rectOf(v: View) = Rect().also { r ->
        val a = IntArray(2); v.getLocationInWindow(a); r.set(a[0], a[1], a[0] + v.width, a[1] + v.height)
    }

    private fun appMenu(a: AppEntry, item: Item?, parent: Item?, v: View) {
        val out = mutableListOf<Row>()
        val at = rectOf(v)
        val isHidden = a.key in Store.hidden
        val isLocked = a.key in Store.locked
        for (s in Apps.shortcuts(a)) out += Row((s.shortLabel ?: s.longLabel ?: "Shortcut").toString(), bmp = shortcutIcon(s)) { startShortcut(s, null) }
        if (item != null) out += Row("Remove from home", R.drawable.g_close) { remove(item, parent) }
        else if (!isHidden) out += Row("Add to home", R.drawable.g_home) { layout.placeAnywhere(Item(Kind.APP, a.key), pager.page, cols, rows); save(); toast("Added to home") }
        out += Row(if (isLocked) "Remove app lock" else "Lock with fingerprint", R.drawable.g_lock) {
            if (isLocked) authenticate("Remove lock from ${a.label}") { Store.toggle("locked", a.key) }
            else { Store.toggle("locked", a.key); toast("Locked when opened from Quiet") }
        }
        out += Row(if (isHidden) "Unhide" else "Hide", if (isHidden) R.drawable.g_eye else R.drawable.g_eyeoff) {
            Store.toggle("hidden", a.key)
            if (!isHidden) toast("Hidden. Open with: ${Store.GESTURES.keys.firstOrNull { Store.gesture(it) == "Hidden apps" } ?: "Settings"}")
            rebuild(); drawer?.refresh()
        }
        out += Row("Customize", R.drawable.g_pencil) {
            val more = mutableListOf(
                Row("Rename", R.drawable.g_pencil) { ask("Rename", a.label) { Store.setRename(a.key, it); rebuild(); Apps.reload() } },
                Row("Change icon", R.drawable.g_image) { changeIcon(a.key) })
            if (a.profile == Profile.MAIN) more += Row("Change category", R.drawable.g_tag) { chooseCategory(a) }
            if (item != null && parent == null) more += swipeRow(item)
            menu(a.label, at, more)
        }
        if (Store.layoutLocked) out += unlockRow()
        out += Row("App info", R.drawable.g_info) { try { Apps.la.startAppDetailsActivity(a.cn, a.user, null, null) } catch (_: Exception) { } }
        out += Row("Uninstall", R.drawable.g_trash) { uninstall(a) }
        menu(a.label, at, out)
    }

    private fun unlockRow() = Row("Unlock layout", R.drawable.g_unlock) { Store.layoutLocked = false; toast("Layout unlocked. Hold and drag to move things") }

    private fun swipeRow(i: Item) = Row(if (i.swipe.isEmpty()) "Swipe up action" else "Swipe up: ${describe(i.swipe)}", R.drawable.g_up) { chooseSwipe(i) }

    private fun chooseCategory(a: AppEntry) {
        val names = (Apps.BASE_CATEGORIES + Apps.all.filter { it.profile == Profile.MAIN }.map { it.category }).distinct()
        val rows = listOf("Automatic") + names + "New category…"
        AlertDialog.Builder(this).setTitle("Category for ${a.label}").setItems(rows.toTypedArray()) { _, n ->
            fun set(c: String?) { Store.setCategory(a.key, c); drawer?.refresh() }
            when (n) {
                0 -> set(null)
                rows.lastIndex -> ask("New category", "") { if (it.isNotBlank()) set(it) }
                else -> set(rows[n])
            }
        }.show()
    }

    private fun uninstall(a: AppEntry) =
        tryStart(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.pkg, null)).putExtra(Intent.EXTRA_USER, a.user))

    private fun itemMenu(d: Drag) {
        val i = d.item
        d.app?.let { appMenu(it, i.takeUnless { d.isNew }, d.parent, d.source); return }
        val out = mutableListOf<Row>()
        if (i.kind == Kind.FOLDER) out += Row("Rename folder", R.drawable.g_pencil) { renameFolder(i) }
        if (i.kind == Kind.SHORTCUT) {
            out += Row("Rename", R.drawable.g_pencil) { ask("Rename", i.title) { if (it.isNotBlank()) { i.title = it; save() } } }
            out += Row("Change icon", R.drawable.g_image) { changeIcon(i.key) }
        }
        if (d.parent == null && (i.kind == Kind.FOLDER || i.kind == Kind.SHORTCUT)) out += swipeRow(i)
        if (i.kind == Kind.STACK) out += Row("Edit stack", R.drawable.g_widget) { openStack(i) }
        if (d.parent == null && (i.isWidgetLike || i.kind == Kind.STACK)) out += Row("Resize", R.drawable.g_resize) { resize(i) }
        if (i.kind == Kind.WIDGET) awm.getAppWidgetInfo(i.widgetId)?.let { info ->
            if (info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0)
                out += Row("Widget settings", R.drawable.g_gear) { configure(i.widgetId, REQ_RECONFIGURE) }
        }
        if (Store.layoutLocked) out += unlockRow()
        out += Row("Remove", R.drawable.g_close) { remove(i, d.parent) }
        menu(nameOf(i).ifEmpty { "Widget stack" }, rectOf(d.source), out)
    }

    private fun resize(i: Item) {
        val g = pager.getChildAt(i.page) as? CellGrid ?: return
        lateinit var r: Resizer
        r = Resizer(this, g, i, layout, { g.requestLayout() }) { close(r); save() }
        show(r, false)
    }

    private fun remove(i: Item, parent: Item?) {
        if (parent != null) layout.takeOut(parent, i) else layout.items.remove(i)
        layout.dropEmptyPages()
        save()
        letGo(this, i)
    }

    // endregion
    // region drag and drop

    private var flipDir = 0
    private val flipper = Runnable {
        if (drag == null) return@Runnable
        if (flipDir > 0 && pager.page == pager.childCount - 1) {
            // An extra page to drop on; it disappears again if unused.
            if ((pager.getChildAt(pager.page) as CellGrid).childCount > 0) {
                pager.addView(CellGrid(this, cols, rows).also(::padPage)); dots.count = pager.childCount
                pager.post { pager.go(pager.childCount - 1) }
            }
        } else pager.go(pager.page + flipDir)
        flipDir = 0
    }

    private var touching = false
    private var lastX = 0f; private var lastY = 0f
    private var shadow: ImageView? = null

    /** A held icon or widget: its menu opens at once, and moving the finger picks it up instead. */
    private fun startDrag(d: Drag) {
        if (drag != null) return
        d.source.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        itemMenu(d)
        // Held by an accessibility service, not a finger: the menu is all there is.
        if (!touching) return
        val r = rectOf(d.source)
        d.x0 = lastX; d.y0 = lastY; d.dx = r.exactCenterX() - lastX; d.dy = r.exactCenterY() - lastY
        drag = d
        root.releaseTouch() // from here on the finger belongs to the drag
    }

    private fun onDrag(d: Drag, e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> dragTo(d, e.x, e.y)
            MotionEvent.ACTION_UP -> { endDrag(d); if (d.moved) drop(d, e.x, e.y) }
            MotionEvent.ACTION_CANCEL -> cancelDrag()
        }
    }

    private fun cancelDrag() { drag?.let { endDrag(it); if (it.moved) rebuild() } }

    private fun endDrag(d: Drag) {
        drag = null
        root.removeCallbacks(flipper); flipDir = 0
        shadow?.let(root::removeView); shadow = null
        d.source.alpha = 1f
        dropBar.visibility = View.GONE
        preview(null)
    }

    private fun pickUp(d: Drag) {
        d.moved = true
        val v = d.source
        val pic = try { Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) } } catch (_: Exception) { null }
        shadow = ImageView(this).apply {
            if (pic != null) setImageBitmap(pic) else background = Glass(24.dp.toFloat(), .3f) // some widgets can't be drawn into a picture
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleX = 1f; scaleY = 1f
            animate().scaleX(1.08f).scaleY(1.08f).setDuration(160).start()
        }
        root.addView(shadow, FrameLayout.LayoutParams(v.width, v.height))
        closeAll()
        if (!d.isNew && d.parent == null) v.alpha = .15f
        showDropBar(d)
    }

    private fun dragTo(d: Drag, x: Float, y: Float) {
        if (!d.moved) {
            if (d.refused || hypot(x - d.x0, y - d.y0) < 12.dp) return
            if (Store.layoutLocked) { d.refused = true; toast("Your layout is locked. Choose “Unlock layout” to move things"); return }
            pickUp(d)
        }
        shadow?.let { it.translationX = x + d.dx - it.layoutParams.width / 2f; it.translationY = y + d.dy - it.layoutParams.height / 2f }
        val dir = if (x < 22.dp) -1 else if (x > root.width - 22.dp) 1 else 0
        if (dir != flipDir) {
            flipDir = dir; root.removeCallbacks(flipper)
            if (dir != 0) root.postDelayed(flipper, 550)
        }
        for (n in 0 until dropBar.childCount) dropBar.getChildAt(n).alpha = if (overBar(dropBar.getChildAt(n), x, y)) 1f else .7f
        preview(if (y < dropBar.height) null else target(d, x, y), d)
    }

    /** Shows where a drop would land: icons in the way slide aside, and an icon about to become a folder grows. */
    private fun preview(t: Target?, d: Drag? = null) {
        val moves = t?.moves.orEmpty().associateBy { it.item }
        for (g in grids()) {
            g.clearGhost()
            for (n in 0 until g.childCount) {
                val v = g.getChildAt(n); val i = v.tag as Item; val m = moves[i]
                // An icon trading places with one on another page or in the dock just fades.
                val here = m != null && m.page == i.page
                val tx = if (here) (m!!.x - i.x) * g.cw else 0f; val ty = if (here) (m!!.y - i.y) * g.ch else 0f
                val k = if (i === t?.onto) 1.14f else 1f
                val al = if (d != null && v === d.source) .15f else if (m != null && !here) .35f else 1f
                val want = listOf(tx, ty, k, al)
                if (v.getTag(R.id.preview) == want || (v.getTag(R.id.preview) == null && want == REST)) continue
                v.setTag(R.id.preview, want)
                v.animate().translationX(tx).translationY(ty).scaleX(k).scaleY(k).alpha(al).setDuration(200).setInterpolator(Theme.ease).start()
            }
        }
        if (t == null || d == null) return
        if (t.onto != null) t.grid.ghost(t.onto.x, t.onto.y, t.onto.w, t.onto.h)
        else if (t.x >= 0) size(d).let { (w, h) -> t.grid.ghost(t.x, t.y, w, h) }
    }

    private class Target(val grid: CellGrid, val page: Int, val x: Int, val y: Int, val onto: Item?, val moves: List<Move> = emptyList())

    private fun size(d: Drag) = if (d.parent?.kind == Kind.STACK) d.parent.w to d.parent.h else d.item.w to d.item.h

    /** Where a drop would go: onto an item, into a cell (moving what's there), or the nearest free cells. */
    private fun target(d: Drag, x: Float, y: Float): Target? {
        val inDock = Store.dockOn && y >= dock.top && !d.item.isWidgetLike && d.item.kind != Kind.STACK
        val g = if (inDock) dock else pager.getChildAt(pager.page) as? CellGrid ?: return null
        val p = if (inDock) Item.DOCK else pager.page
        // Measured from the middle of what's being carried, which is what the eye lines up.
        val gx = x + d.dx - (if (inDock) dock.left else 0) - g.paddingLeft; val gy = y + d.dy - (if (inDock) dock.top else 0) - g.paddingTop
        val fx = (gx / g.cw).toInt().coerceIn(0, g.cols - 1); val fy = (gy / g.ch).toInt().coerceIn(0, g.rows - 1)
        val except = if (d.parent == null) d.item else null
        val under = layout.at(p, fx, fy, except)
        if (under != null && under !== d.parent) {
            // Squarely on top of an icon makes a folder; anywhere else in its cell takes its place.
            val central = d.item.isWidgetLike || (abs(gx / g.cw - fx - .5f) < .24f && abs(gy / g.ch - fy - .5f) < .24f)
            val merges = (d.item.isIconLike && (under.isIconLike || under.kind == Kind.FOLDER)) ||
                (d.item.isWidgetLike && (under.isWidgetLike || under.kind == Kind.STACK))
            if (merges && central) return Target(g, p, under.x, under.y, under)
        }
        val (w, h) = size(d)
        val cx = (gx / g.cw - w / 2f).roundToInt().coerceIn(0, (g.cols - w).coerceAtLeast(0))
        val cy = (gy / g.ch - h / 2f).roundToInt().coerceIn(0, (g.rows - h).coerceAtLeast(0))
        if (under == null || under !== d.parent) layout.makeRoom(p, cx, cy, w, h, g.cols, g.rows, d.item)?.let { return Target(g, p, cx, cy, null, it) }
        val spot = layout.nearest(p, cx, cy, w, h, g.cols, g.rows, except) ?: return Target(g, p, -1, -1, null)
        return Target(g, p, spot.first, spot.second, null)
    }

    private fun overBar(v: View, x: Float, y: Float) = y < dropBar.height && x >= v.left && x < v.right

    private fun showDropBar(d: Drag) {
        dropBar.removeAllViews()
        fun add(s: String, icon: Int) = dropBar.addView(text(s, 15f).apply {
            typeface = Theme.weight(500); gravity = Gravity.CENTER_VERTICAL; setPadding(16.dp, 13.dp, 20.dp, 13.dp); alpha = .8f; tag = s
            setCompoundDrawables(glyph(icon, Theme.accent, 20), null, null, null); compoundDrawablePadding = 8.dp
            background = fill(Theme.card, 99); elevation = 6 * density
        }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(5.dp, 0, 5.dp, 0) })
        add(if (d.isNew) "Cancel" else "Remove", R.drawable.g_close)
        if (d.app != null) { add("App info", R.drawable.g_info); add("Uninstall", R.drawable.g_trash) }
        dropBar.visibility = View.VISIBLE
        dropBar.translationY = -40f * density; dropBar.animate().translationY(0f).setDuration(300).setInterpolator(Theme.ease).start()
    }

    private fun drop(d: Drag, x: Float, y: Float) {
        val bar = (0 until dropBar.childCount).map { dropBar.getChildAt(it) }.firstOrNull { overBar(it, x, y) }?.tag
        when (bar) {
            "Remove" -> { remove(d.item, d.parent); return }
            "Cancel" -> { rebuild(); return }
            "App info" -> { rebuild(); d.app?.let { Apps.la.startAppDetailsActivity(it.cn, it.user, null, null) }; return }
            "Uninstall" -> { rebuild(); d.app?.let(::uninstall); return }
        }
        val t = target(d, x, y)
        if (t == null || (t.onto == null && t.x < 0)) { toast("No room here"); rebuild(); return }
        val (w, h) = size(d)
        if (d.parent != null) layout.takeOut(d.parent, d.item)
        if (t.onto != null && t.onto in layout.items) {
            layout.merge(t.onto, d.item)
        } else {
            for (m in t.moves) { m.item.page = m.page; m.item.x = m.x; m.item.y = m.y }
            d.item.page = t.page; d.item.x = t.x; d.item.y = t.y
            d.item.w = w; d.item.h = h
            if (d.item !in layout.items) layout.items += d.item
        }
        layout.dropEmptyPages()
        save()
    }

    // endregion
    // region widgets

    private fun pickWidget() {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pm = packageManager
        val groups = Apps.la.profiles.filterNot { Apps.um.isQuietModeEnabled(it) }
            .flatMap { awm.getInstalledProvidersForProfile(it) }
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .filterNot { w -> Apps.hidden().any { it.pkg == w.provider.packageName } }
            .groupBy { w ->
                Apps.all.firstOrNull { it.pkg == w.provider.packageName }?.label
                    ?: runCatching { pm.getApplicationLabel(pm.getApplicationInfo(w.provider.packageName, 0)).toString() }.getOrDefault(w.provider.packageName)
            }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
        lateinit var p: View
        for ((app, widgets) in groups) {
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            list.addView(text(app, 17f).apply {
                setPadding(10.dp, 12.dp, 10.dp, 12.dp); gravity = Gravity.CENTER_VERTICAL; compoundDrawablePadding = 14.dp
                val icon = Apps.all.firstOrNull { it.pkg == widgets[0].provider.packageName }?.icon
                val d = icon?.let { android.graphics.drawable.BitmapDrawable(resources, it) } ?: glyph(R.drawable.g_widget, Theme.dim)
                d.setBounds(0, 0, 40.dp, 40.dp); setCompoundDrawables(d, null, null, null)
                background = ripple(0, 20)
                setOnClickListener {
                    // Previews load only when a group is opened.
                    if (body.childCount == 0) for (w in widgets) {
                        val (cw, ch) = cells(w)
                        body.addView(LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL; background = ripple(Theme.surface, 24); setPadding(16.dp, 16.dp, 16.dp, 14.dp)
                            val img = runCatching { w.loadPreviewImage(context, 0) ?: w.loadIcon(context, 0) }.getOrNull()
                            if (img != null) addView(ImageView(context).apply { setImageDrawable(img); adjustViewBounds = true; maxHeight = 130.dp }, LinearLayout.LayoutParams(-1, -2))
                            addView(text("${w.loadLabel(pm)}   $cw × $ch", 14f).apply { gravity = Gravity.CENTER; setPadding(0, 8.dp, 0, 0) })
                            setOnClickListener { close(p); addWidget(w) }
                        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dp })
                    }
                    body.visibility = if (body.visibility == View.GONE) View.VISIBLE else View.GONE
                }
            })
            list.addView(body)
        }
        if (groups.isEmpty()) list.addView(text("No widgets found"))
        p = panel("Add widget", ScrollView(this).apply { addView(list) })
    }

    private fun cells(w: AppWidgetProviderInfo): Pair<Int, Int> {
        val g = pager.getChildAt(0) as CellGrid
        val x = if (w.targetCellWidth > 0) w.targetCellWidth else ceil(w.minWidth / g.cw).toInt()
        val y = if (w.targetCellHeight > 0) w.targetCellHeight else ceil(w.minHeight / g.ch).toInt()
        return x.coerceIn(1, cols) to y.coerceIn(1, rows)
    }

    private fun addWidget(w: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        val (cw, ch) = cells(w)
        pendingWidget = id to Item(Kind.WIDGET, widgetId = id, w = cw, h = ch)
        if (awm.bindAppWidgetIdIfAllowed(id, w.profile, w.provider, null)) bound(id)
        else start(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, w.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, w.profile), REQ_BIND)
    }

    @Suppress("DEPRECATION")
    private fun start(i: Intent, req: Int) = try { startActivityForResult(i, req) } catch (_: Exception) { if (req < REQ_PHOTO) cancelWidget() else toast("No app can open that") }

    private fun bound(id: Int) {
        val info = awm.getAppWidgetInfo(id) ?: return cancelWidget()
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
        if (info.configure != null && info.widgetFeatures and optional != optional) configure(id, REQ_CONFIGURE) else finishWidget()
    }

    private fun configure(id: Int, req: Int) {
        try {
            host.startAppWidgetConfigureActivityForResult(this, id, 0, req, ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle())
        } catch (_: Exception) { if (req == REQ_CONFIGURE) finishWidget() else toast("This widget has no settings") }
    }

    private fun finishWidget() {
        val (id, known) = pendingWidget ?: return
        pendingWidget = null
        val info = awm.getAppWidgetInfo(id) ?: return
        val item = known ?: cells(info).let { (w, h) -> Item(Kind.WIDGET, widgetId = id, w = w, h = h) }
        layout.placeAnywhere(item, pager.page, cols, rows)
        save(); pager.go(item.page)
    }

    private fun cancelWidget() { pendingWidget?.let { host.deleteAppWidgetId(it.first) }; pendingWidget = null }

    private fun dropWidget(id: Int) {
        for (i in layout.items.toList()) {
            if (i.kind == Kind.WIDGET && i.widgetId == id) layout.items.remove(i)
            else i.children.firstOrNull { it.kind == Kind.WIDGET && it.widgetId == id }?.let { layout.takeOut(i, it) }
        }
        save()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, result: Int, data: Intent?) {
        val id = pendingWidget?.first
        when (req) {
            REQ_BIND -> if (result == RESULT_OK && id != null) bound(id) else cancelWidget()
            REQ_CONFIGURE -> if (result == RESULT_OK) finishWidget() else cancelWidget()
            REQ_PHOTO -> { val key = photoFor; photoFor = null; val uri = data?.data; if (result == RESULT_OK && key != null && uri != null) usePhoto(key, uri) }
            REQ_CONTACT -> data?.data?.takeIf { result == RESULT_OK }?.let(::useContact)
        }
    }

    // endregion

    companion object {
        const val HOST_ID = 1024
        private val REST = listOf(0f, 0f, 1f, 1f)
        private const val REQ_BIND = 1
        private const val REQ_CONFIGURE = 2
        private const val REQ_RECONFIGURE = 3
        private const val REQ_PHOTO = 4
        private const val REQ_CONTACT = 5
    }
}
