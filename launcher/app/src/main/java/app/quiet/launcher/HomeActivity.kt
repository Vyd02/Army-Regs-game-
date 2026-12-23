package app.quiet.launcher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.WallpaperManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ClipData
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.util.SizeF
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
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

@SuppressLint("ClickableViewAccessibility")
class HomeActivity : Activity() {
    /** What is being dragged: a new app or an existing item, possibly from inside a folder or stack. */
    private class Drag(val item: Item, val parent: Item?, val app: AppEntry?, val source: View, val isNew: Boolean) {
        var x0 = -1f; var y0 = -1f; var moved = false
    }

    private lateinit var root: FrameLayout
    private lateinit var pager: Pager
    private lateinit var dots: PageDots
    private lateinit var dock: CellGrid
    private lateinit var dropBar: LinearLayout
    private lateinit var overlays: FrameLayout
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
        b?.getInt("pendingWidget", 0)?.takeIf { it != 0 }?.let { pendingWidget = it to null }
        window.setDecorFitsSystemWindows(false)
        window.isNavigationBarContrastEnforced = false
        Theme.update(wallpaper.getWallpaperColors(WallpaperManager.FLAG_SYSTEM))
        wallpaper.addOnColorsChangedListener(colorListener, Apps.main)

        root = FrameLayout(this).apply { clipChildren = false }
        pager = Pager(this, ::gesture, ::homeMenu)
        dots = PageDots(this)
        dock = CellGrid(this, Store.dockColumns, 1)
        overlays = FrameLayout(this)
        dropBar = LinearLayout(this).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        pager.onScroll = { at ->
            dots.at = at
            if (pager.childCount > 1 && root.windowToken != null)
                wallpaper.setWallpaperOffsets(root.windowToken, (at / (pager.childCount - 1)).coerceIn(0f, 1f), .5f)
        }
        root.addView(pager, FrameLayout.LayoutParams(-1, -1))
        root.addView(dots, FrameLayout.LayoutParams(-1, 16.dp, Gravity.BOTTOM))
        root.addView(dock, FrameLayout.LayoutParams(-1, 92.dp, Gravity.BOTTOM))
        root.addView(overlays, FrameLayout.LayoutParams(-1, -1))
        root.addView(dropBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.setOnDragListener { _, e -> onDrag(e) }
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
            firstRun(); rebuild(); drawer?.refresh(); search?.refresh()
        }
        if (Apps.loaded) firstRun()
    }

    override fun onStart() { super.onStart(); try { host.startListening() } catch (_: Exception) { } }
    override fun onStop() { super.onStop(); try { host.stopListening() } catch (_: Exception) { } }

    override fun onResume() {
        super.onResume()
        resumed = true
        Badges.onChange = { rebuildIcons(); drawer?.refresh() }
        if (builtRevision != Store.revision) { applySettings(); rebuild(); drawer?.refresh() }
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
        if (Store.secureWindow) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
            bottomMargin = insets.bottom + 4.dp; leftMargin = 12.dp; rightMargin = 12.dp
            height = (Store.iconSize + 30).dp
        }
        (dots.layoutParams as FrameLayout.LayoutParams).bottomMargin = insets.bottom + (Store.iconSize + 38).dp
        dock.requestLayout(); dots.requestLayout()
        for (i in 0 until pager.childCount) padPage(pager.getChildAt(i))
        dropBar.setPadding(12.dp, insets.top + 8.dp, 12.dp, 8.dp)
        padOverlays()
    }

    private fun padPage(v: View) = v.setPadding(8.dp, insets.top + 8.dp, 8.dp, insets.bottom + (Store.iconSize + 56).dp)
    private fun padOverlays() {
        for (i in 0 until overlays.childCount) overlays.getChildAt(i).let {
            if (it !is Resizer) it.setPadding(0, insets.top, 0, maxOf(insets.bottom, ime))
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
        builtRevision = Store.revision
        val pages = layout.pageCount()
        val at = pager.page
        pager.removeAllViews()
        for (p in 0 until pages) pager.addView(page(p))
        dock.removeAllViews(); dock.cols = Store.dockColumns
        dock.background = Glass(28.dp.toFloat(), .12f, true)
        layout.on(Item.DOCK).forEach { dock.put(viewFor(it), it) }
        dots.count = pages
        pager.go(at, false)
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
        Kind.SHORTCUT -> shortcutIcons[i.key] ?: Apps.shortcut(i.key)?.let(::shortcutIcon)?.also { shortcutIcons[i.key] = it }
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
        else v.icon(iconOf(i), nameOf(i), label, Theme.onWall, Apps[i.key]?.let(Badges::of) ?: 0)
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
            val h = (dm.heightPixels - insets.top - insets.bottom - (Store.iconSize + 64).dp) / rows * frame.h / dm.density - 8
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
            Store.countLaunch(a.key)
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
        when (val a = Store.gesture(name)) {
            "None" -> Unit
            "App page" -> openDrawer(false)
            "Search" -> openSearch()
            "Hidden apps" -> authenticate("Show hidden apps") { openDrawer(true) }
            "Launcher settings" -> openSettings()
            "Notifications" -> panel("expandNotificationsPanel", AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "Quick settings" -> panel("expandSettingsPanel", AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            "Lock screen" -> global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            "Recent apps" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            else -> Apps[a.removePrefix("app:")]?.let { launch(it, null) }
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

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    // endregion
    // region overlays

    private fun show(v: View, scrim: Boolean = true) {
        if (scrim) v.setBackgroundColor(Theme.scrim)
        v.isClickable = true
        overlays.addView(v, FrameLayout.LayoutParams(-1, -1))
        padOverlays()
        if (scrim) {
            v.alpha = 0f; v.animate().alpha(1f).setDuration(160).start()
            pager.animate().alpha(0f).setDuration(120).start(); dock.animate().alpha(0f).setDuration(120).start()
            dots.alpha = 0f
            blur(true)
        }
        bars()
    }

    private fun closeTop() { if (overlays.childCount > 0) close(overlays.getChildAt(overlays.childCount - 1)) }

    private fun close(v: View) {
        if (v.parent !== overlays) return
        overlays.removeView(v)
        if (v === drawer) drawer = null
        if (v === search) { search = null; window.insetsController?.hide(WindowInsets.Type.ime()) }
        if (overlays.childCount == 0) {
            pager.animate().alpha(1f).setDuration(160).start(); dock.animate().alpha(1f).setDuration(160).start()
            dots.alpha = 1f
            blur(false)
        }
        bars()
    }

    private fun closeAll() { while (overlays.childCount > 0) closeTop() }

    private fun blur(on: Boolean) {
        val use = on && Store.blur && windowManager.isCrossWindowBlurEnabled
        if (use) window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND) else window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = if (use) 24.dp else 0 }
    }

    private fun openDrawer(hidden: Boolean) {
        val open = { a: AppEntry, v: View -> launch(a, v) }
        val hold = { a: AppEntry, v: View ->
            // Hidden apps get a menu only: dragging one home would reveal it.
            if (hidden) appMenu(a, null, null, v)
            else startDrag(Drag(Item(Kind.APP, a.key), null, a, v, true))
        }
        drawer = Drawer(this, if (hidden) Apps::hidden else Apps::visible, if (hidden) "Hidden apps" else null,
            open, hold, if (hidden) null else ::privateRow) { drawer?.let(::close) }
        show(drawer!!)
    }

    private fun privateRow(): Pair<String, () -> Unit>? {
        val u = Apps.privateSpace() ?: return null
        val locked = Apps.um.isQuietModeEnabled(u)
        return (if (locked) "Unlock Private Space" else "Lock Private Space") to {
            try { Apps.um.requestQuietModeEnabled(!locked, u) } catch (_: Exception) { toast("Set Quiet as your default home app first") }
            Apps.reload(600)
        }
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
            orientation = LinearLayout.VERTICAL; background = Glass(28.dp.toFloat()); isClickable = true
            setPadding(16.dp, 16.dp, 16.dp, 16.dp)
            addView(text(title, 20f, bold = true).apply {
                setPadding(8.dp, 0, 8.dp, 12.dp)
                onTitle?.let { f -> setOnClickListener { f() } }
            })
            addView(body)
        }
        outer.addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(24.dp, 24.dp, 24.dp, 24.dp) })
        outer.setOnClickListener { close(outer) }
        show(outer)
        return outer
    }

    private fun openFolder(f: Item) {
        val g = GridLayout(this).apply { columnCount = 4 }
        val w = (resources.displayMetrics.widthPixels - 80.dp) / 4
        for (c in shown(f)) {
            if (c.kind == Kind.APP && Apps[c.key] == null) continue
            g.addView(IconView(this).apply {
                icon(iconOf(c), nameOf(c), true, Color.WHITE, Apps[c.key]?.let(Badges::of) ?: 0)
                setOnClickListener { activate(c, this) }
                setOnLongClickListener { startDrag(Drag(c, f, Apps[c.key], this, false)); true }
            }, GridLayout.LayoutParams().apply { width = w; height = (Store.iconSize + 40).dp })
        }
        lateinit var p: View
        p = panel(f.title, ScrollView(this).apply { addView(g) }) { close(p); renameFolder(f) }
    }

    private fun renameFolder(f: Item) = ask("Folder name", f.title) { f.title = it.ifBlank { "Folder" }; save() }

    private fun openStack(s: Item) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (c in s.children) list.addView(text(nameOf(c), 16f).apply {
            setPadding(16.dp, 16.dp, 16.dp, 16.dp); background = Glass(16.dp.toFloat(), .08f)
            setOnLongClickListener { startDrag(Drag(c, s, null, this, false)); true }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8.dp })
        list.addView(text("Hold a widget and drag it out. To add one, drop a widget onto the stack.", 13f, Color.WHITE.alpha(.7f))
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

    /** Popup menu next to [at]. Rows are icon, label, action. */
    private fun menu(title: String, at: Rect, rows: List<Triple<Bitmap?, String, () -> Unit>>) {
        val outer = FrameLayout(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(8.dp, 12.dp, 8.dp, 8.dp); isClickable = true
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.GradientDrawable().apply { setColor(Theme.scrim or (0xFF shl 24)); cornerRadius = 24.dp.toFloat() },
                Glass(24.dp.toFloat(), .08f)))
            addView(text(title, 13f, Theme.accent, true).apply { setPadding(16.dp, 0, 16.dp, 6.dp); maxLines = 1 })
        }
        for ((icon, label, act) in rows) box.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(16.dp, 0, 16.dp, 0); minimumHeight = 46.dp
            if (icon != null) addView(ImageView(context).apply { setImageBitmap(icon) }, LinearLayout.LayoutParams(26.dp, 26.dp).apply { marginEnd = 12.dp })
            addView(text(label, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            setOnClickListener { close(outer); act() }
        })
        val sc = ScrollView(this).apply { addView(box); isVerticalScrollBarEnabled = false }
        outer.addView(sc, FrameLayout.LayoutParams(250.dp, -2))
        outer.setOnClickListener { close(outer) }
        show(outer, false)
        outer.visibility = View.INVISIBLE
        outer.post {
            val maxY = outer.height - outer.paddingBottom - sc.height - 8.dp
            sc.x = (at.centerX() - sc.width / 2f).coerceIn(12f * density, (outer.width - sc.width - 12.dp).toFloat())
            val below = at.bottom + 8.dp
            sc.y = (if (below <= maxY) below else at.top - sc.height - 8.dp).toFloat()
                .coerceIn((insets.top + 8.dp).toFloat(), maxOf(maxY, insets.top + 8.dp).toFloat())
            outer.visibility = View.VISIBLE
        }
    }

    private fun homeMenu(x: Float, y: Float) = menu("Home screen", Rect(x.toInt(), y.toInt(), x.toInt(), y.toInt()), listOf(
        Triple(null, "Add widget") { pickWidget() },
        Triple(null, "Add clock") { layout.placeAnywhere(Item(Kind.CLOCK, w = cols, h = 2), pager.page, cols, rows); save() },
        Triple(null, "Add search bar") { layout.placeAnywhere(Item(Kind.SEARCH, w = cols), pager.page, cols, rows); save() },
        Triple(null, "App page") { openDrawer(false) },
        Triple(null, "Wallpaper") { tryStart(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")); Unit },
        Triple(null, "Launcher settings") { openSettings() },
    ))

    private fun rectOf(v: View) = Rect().also { r ->
        val a = IntArray(2); v.getLocationInWindow(a); r.set(a[0], a[1], a[0] + v.width, a[1] + v.height)
    }

    private fun appMenu(a: AppEntry, item: Item?, parent: Item?, v: View) {
        val out = mutableListOf<Triple<Bitmap?, String, () -> Unit>>()
        val isHidden = a.key in Store.hidden
        val isLocked = a.key in Store.locked
        for (s in Apps.shortcuts(a)) out += Triple(shortcutIcon(s), (s.shortLabel ?: s.longLabel ?: "Shortcut").toString()) { startShortcut(s, null) }
        if (item != null) out += Triple(null, "Remove from home") { remove(item, parent) }
        else if (!isHidden) out += Triple(null, "Add to home") { layout.placeAnywhere(Item(Kind.APP, a.key), pager.page, cols, rows); save(); toast("Added to home") }
        out += Triple(null, if (isLocked) "Remove app lock" else "Lock with fingerprint") {
            if (isLocked) authenticate("Remove lock from ${a.label}") { Store.toggle("locked", a.key) }
            else { Store.toggle("locked", a.key); toast("Locked when opened from Quiet") }
        }
        out += Triple(null, if (isHidden) "Unhide" else "Hide") {
            Store.toggle("hidden", a.key)
            if (!isHidden) toast("Hidden. Open with: ${Store.GESTURES.keys.firstOrNull { Store.gesture(it) == "Hidden apps" } ?: "Settings"}")
            rebuild(); drawer?.refresh()
        }
        out += Triple(null, "Rename") { ask("Rename", a.label) { Store.setRename(a.key, it); rebuild(); Apps.reload() } }
        if (a.profile == Profile.MAIN) out += Triple(null, "Change category") { chooseCategory(a) }
        out += Triple(null, "App info") { try { Apps.la.startAppDetailsActivity(a.cn, a.user, null, null) } catch (_: Exception) { } }
        out += Triple(null, "Uninstall") { uninstall(a) }
        menu(a.label, rectOf(v), out)
    }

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
        val out = mutableListOf<Triple<Bitmap?, String, () -> Unit>>()
        if (i.kind == Kind.FOLDER) out += Triple(null, "Rename folder") { renameFolder(i) }
        if (i.kind == Kind.STACK) out += Triple(null, "Edit stack") { openStack(i) }
        if (d.parent == null && (i.isWidgetLike || i.kind == Kind.STACK)) out += Triple(null, "Resize") { resize(i) }
        if (i.kind == Kind.WIDGET) awm.getAppWidgetInfo(i.widgetId)?.let { info ->
            if (info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0)
                out += Triple(null, "Widget settings") { configure(i.widgetId, REQ_RECONFIGURE) }
        }
        out += Triple(null, "Remove") { remove(i, d.parent) }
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
        release(i)
        layout.dropEmptyPages()
        save()
    }

    /** Lets go of system resources held by an item that is leaving the home screen. */
    private fun release(i: Item) {
        when (i.kind) {
            Kind.WIDGET -> host.deleteAppWidgetId(i.widgetId)
            Kind.SHORTCUT -> Apps.unpin(i.key)
            else -> i.children.forEach(::release)
        }
    }

    // endregion
    // region drag and drop

    private var flipDir = 0
    private var grabX = 0f; private var grabY = 0f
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

    private fun startDrag(d: Drag) {
        if (drag != null) return
        drag = d
        d.source.isPressed = false
        d.source.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        // Local state only, no DRAG_FLAG_GLOBAL: other apps never see this drag.
        val ok = d.source.startDragAndDrop(ClipData.newPlainText("", ""), View.DragShadowBuilder(d.source), d, 0)
        if (!ok) { drag = null; itemMenu(d) }
    }

    private fun onDrag(e: DragEvent): Boolean {
        val d = drag ?: return false
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> return e.localState === d
            DragEvent.ACTION_DRAG_LOCATION -> dragTo(d, e.x, e.y)
            DragEvent.ACTION_DROP -> {
                root.removeCallbacks(flipper)
                val moved = d.moved
                endDrag(d)
                if (moved) drop(d, e.x, e.y) else itemMenu(d)
            }
            DragEvent.ACTION_DRAG_ENDED -> { root.removeCallbacks(flipper); endDrag(d); rebuild() }
        }
        return true
    }

    private fun endDrag(d: Drag) {
        if (drag == null) return
        drag = null
        d.source.alpha = 1f
        dropBar.visibility = View.GONE
        grids().forEach { it.clearGhost() }
    }

    private fun dragTo(d: Drag, x: Float, y: Float) {
        if (d.x0 < 0) { d.x0 = x; d.y0 = y; return }
        if (!d.moved) {
            if (hypot(x - d.x0, y - d.y0) < 20.dp) return
            d.moved = true
            // The shadow is centered on the finger.
            grabX = 0f; grabY = 0f
            if (d.item.isIconLike || d.item.kind == Kind.FOLDER) Unit else {
                val g = pager.getChildAt(0) as CellGrid
                grabX = (d.item.w - 1) * g.cw / 2; grabY = (d.item.h - 1) * g.ch / 2
            }
            if (overlays.childCount > 0) closeAll()
            if (!d.isNew && d.parent == null) d.source.alpha = .25f
            showDropBar(d)
        }
        grids().forEach { it.clearGhost() }
        val dir = if (x < 22.dp) -1 else if (x > root.width - 22.dp) 1 else 0
        if (dir != flipDir) {
            flipDir = dir; root.removeCallbacks(flipper)
            if (dir != 0) root.postDelayed(flipper, 550)
        }
        for (n in 0 until dropBar.childCount) dropBar.getChildAt(n).alpha = if (overBar(dropBar.getChildAt(n), x, y)) 1f else .7f
        if (y < dropBar.height) return
        val t = target(d, x, y) ?: return
        if (t.onto == null && t.x >= 0) t.grid.ghost(t.x, t.y, if (t.page == Item.DOCK) 1 else size(d).first, if (t.page == Item.DOCK) 1 else size(d).second)
        else t.onto?.let { t.grid.ghost(it.x, it.y, it.w, it.h) }
    }

    private class Target(val grid: CellGrid, val page: Int, val x: Int, val y: Int, val onto: Item?)

    private fun size(d: Drag) = if (d.parent?.kind == Kind.STACK) d.parent.w to d.parent.h else d.item.w to d.item.h

    /** Works out where a drop at (x, y) would go: onto an item, or into the nearest free cells. */
    private fun target(d: Drag, x: Float, y: Float): Target? {
        val inDock = y >= dock.top && !d.item.isWidgetLike && d.item.kind != Kind.STACK
        val g = if (inDock) dock else pager.getChildAt(pager.page) as? CellGrid ?: return null
        val p = if (inDock) Item.DOCK else pager.page
        val gx = x - (if (inDock) dock.left else 0) - g.paddingLeft; val gy = y - (if (inDock) dock.top else 0) - g.paddingTop
        val fx = (gx / g.cw).toInt().coerceIn(0, g.cols - 1); val fy = (gy / g.ch).toInt().coerceIn(0, g.rows - 1)
        val except = if (d.parent == null) d.item else null
        val under = layout.at(p, fx, fy, except)
        if (under != null && under !== d.parent) {
            // Middle of an icon merges; its edges mean "next to it".
            val central = d.item.isWidgetLike || abs(gx / g.cw - fx - .5f) < .32f
            val merges = (d.item.isIconLike && (under.isIconLike || under.kind == Kind.FOLDER)) ||
                (d.item.isWidgetLike && (under.isWidgetLike || under.kind == Kind.STACK))
            if (merges && central) return Target(g, p, under.x, under.y, under)
        }
        val (w, h) = size(d)
        val cx = ((gx - grabX) / g.cw - .5f).roundToInt(); val cy = ((gy - grabY) / g.ch - .5f).roundToInt()
        val spot = layout.nearest(p, cx, cy, w, h, g.cols, g.rows, except) ?: return Target(g, p, -1, -1, null)
        return Target(g, p, spot.first, spot.second, null)
    }

    private fun overBar(v: View, x: Float, y: Float) = y < dropBar.height && x >= v.left && x < v.right

    private fun showDropBar(d: Drag) {
        dropBar.removeAllViews()
        fun add(s: String) = dropBar.addView(text(s, 14f, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(20.dp, 14.dp, 20.dp, 14.dp); alpha = .7f; tag = s
            background = android.graphics.drawable.GradientDrawable().apply { setColor(Theme.scrim or (0xE6 shl 24)); cornerRadius = 99.dp.toFloat() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(6.dp, 0, 6.dp, 0) })
        add(if (d.isNew) "Cancel" else "Remove")
        if (d.app != null) { add("App info"); add("Uninstall") }
        dropBar.visibility = View.VISIBLE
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
            list.addView(text("$app  (${widgets.size})", 16f).apply {
                setPadding(8.dp, 14.dp, 8.dp, 14.dp)
                setOnClickListener {
                    // Previews load only when a group is opened.
                    if (body.childCount == 0) for (w in widgets) {
                        val (cw, ch) = cells(w)
                        body.addView(LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL; background = Glass(18.dp.toFloat(), .08f); setPadding(14.dp, 14.dp, 14.dp, 14.dp)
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
    private fun start(i: Intent, req: Int) = try { startActivityForResult(i, req) } catch (_: Exception) { cancelWidget() }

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
        }
    }

    // endregion

    companion object {
        const val HOST_ID = 1024
        private const val REQ_BIND = 1
        private const val REQ_CONFIGURE = 2
        private const val REQ_RECONFIGURE = 3
    }
}
