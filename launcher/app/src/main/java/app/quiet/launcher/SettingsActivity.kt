package app.quiet.launcher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.reflect.KMutableProperty0

@Suppress("DEPRECATION") // startActivityForResult keeps this app free of any library
class SettingsActivity : Activity() {
    private companion object {
        val PAGES = listOf(
            Triple("Home screen", R.drawable.g_home, "Grid, dock, status bar"),
            Triple("Look", R.drawable.g_palette, "Icons, font, glass and blur"),
            Triple("App page", R.drawable.g_apps, "Columns, categories, sorting"),
            Triple("Gestures", R.drawable.g_gesture, "Swipes, taps and pinch"),
            Triple("Privacy", R.drawable.g_shield, "Hidden apps, screenshots, search, badges"),
            Triple("Backup", R.drawable.g_archive, "Save or restore your setup"),
        )
    }

    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private var page: String? = null
    private var group: LinearLayout? = null
    private val onBack = android.window.OnBackInvokedCallback { open(null) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.palette(this)
        page = if (b != null) b.getString("page") else intent.getStringExtra("page")?.takeIf { p -> PAGES.any { it.first == p } }
        window.setDecorFitsSystemWindows(false)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply { addView(list); setBackgroundColor(Theme.surface); clipToPadding = false; isVerticalScrollBarEnabled = false }
        scroll.setOnApplyWindowInsetsListener { v, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(s.left, s.top, s.right, s.bottom + 24.dp); WindowInsets.CONSUMED
        }
        setContentView(scroll) // must come before insetsController, which needs the decor view
        window.insetsController?.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("page", page) }
    override fun onResume() { super.onResume(); open(page) }

    private fun open(p: String?) {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(onBack)
        if (p != null) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, onBack)
        val moved = p != page
        page = p
        build()
        if (moved) {
            scroll.scrollTo(0, 0); scroll.post { scroll.scrollTo(0, 0) }
            list.alpha = 0f; list.translationX = (if (p != null) 48 else -48) * density
            list.animate().alpha(1f).translationX(0f).setDuration(380).setInterpolator(Theme.ease).start()
        }
    }

    private fun build() {
        val at = scroll.scrollY
        list.removeAllViews(); group = null
        if (page != null) list.addView(android.widget.ImageView(this).apply {
            setImageDrawable(glyph(R.drawable.g_back, Theme.text)); scaleType = android.widget.ImageView.ScaleType.CENTER
            background = ripple(Theme.card, 99); contentDescription = "Back"; setOnClickListener { open(null) }
        }, LinearLayout.LayoutParams(48.dp, 48.dp).apply { setMargins(16.dp, 12.dp, 0, 0) })
        list.addView(text(page ?: "Quiet", 32f).apply {
            typeface = Theme.title; isAccessibilityHeading = true
            setPadding(26.dp, if (page == null) 72.dp else 28.dp, 26.dp, if (page == null) 2.dp else 20.dp)
        })
        if (page == null) {
            list.addView(text("No internet permission. Everything stays on this phone.", 16f, Theme.dim).apply { setPadding(26.dp, 0, 26.dp, 22.dp) })
            val roles = getSystemService(RoleManager::class.java)
            if (!roles.isRoleHeld(RoleManager.ROLE_HOME)) list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = ripple(Theme.accent, 28); setPadding(22.dp, 18.dp, 22.dp, 18.dp)
                addView(text("Set as default home app", 18f, Theme.onAccent, true))
                addView(text("App shortcuts and Private Space need this", 14.5f, Theme.onAccent))
                setOnClickListener { startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1) }
            }, LinearLayout.LayoutParams(-1, -2).apply { setMargins(16.dp, 0, 16.dp, 16.dp) })
            group()
            for ((name, icon, about) in PAGES) row(name, about, icon = icon) { open(name) }
        } else rows(page!!)
        polish()
        scroll.post { scroll.scrollTo(0, at) }
    }

    /** Rounds the outer corners of each card group and keeps the inner ones tight. */
    private fun polish() {
        for (i in 0 until list.childCount) {
            val g = list.getChildAt(i) as? LinearLayout ?: continue
            if (g.tag != "group") continue
            for (n in 0 until g.childCount)
                g.getChildAt(n).background = ripple(Theme.card, if (n == 0) 26 else 6, if (n == g.childCount - 1) 26 else 6)
        }
    }

    private fun rows(p: String) {
        group()
        when (p) {
            "Home screen" -> {
        number("Columns", Store::columns, 3..8, ::refit)
        number("Rows", Store::rows, 4..12, ::refit)
        toggle("Dock", null, Store::dockOn)
        if (Store.dockOn) number("Dock icons", Store::dockColumns, 3..7, ::refit)
        toggle("App names", null, Store::labelsHome)
        toggle("Lock layout", "Stops icons and widgets from being moved", Store::layoutLocked)
        toggle("Hide status bar", null, Store::immersive)

            }
            "Look" -> {
        number("Icon size", Store::iconSize, 42..74, ::reloadIcons, 4)
        choice("Icon shape", Store::iconShape, Icons.SHAPES, ::reloadIcons)
        val packs = Icons.packs(this)
        row("Icon pack", packs.firstOrNull { it.first == Store.iconPack }?.second ?: "None") {
            pick("Icon pack", listOf("None") + packs.map { it.second }) { n -> Store.iconPack = if (n == 0) "" else packs[n - 1].first; reloadIcons() }
        }
        toggle("Themed icons", "Colors icons from your wallpaper, where the app supports it", Store::themedIcons, ::reloadIcons)
        choice("Font", Store::font, listOf("plex", "google-sans", "sans-serif", "sans-serif-condensed", "serif", "monospace", "casual"))
        toggle("Wallpaper colors", "Buttons and menus use your wallpaper's colors instead of blue", Store::wallpaperAccent) { Theme.palette(this) }
        toggle("Edge light", "A fine lit edge on the dock and search bar", Store::edgeLight)
        toggle("Blur", "Behind the app page, search and folders", Store::blur)

            }
            "App page" -> {
        number("Columns", Store::drawerColumns, 3..7)
        toggle("App names", null, Store::labelsDrawer)
        toggle("Category bar", null, Store::categoriesOn)
        toggle("Show all apps in the bar", null, Store::allTab)
        choice("Sort", Store::sort, listOf("A to Z", "Most used", "Newest")) {
            if (Store.sort == "Most used" && !Store.countLaunches) toast("Turn on “Count app launches” for this to work")
            Apps.reload()
        }

            }
            "Gestures" -> {
        for (g in Store.GESTURES.keys) {
            val v = Store.gesture(g)
            row(g, if (v.startsWith("app:")) Apps[v.removePrefix("app:")]?.label ?: "Missing app" else v) {
                pick(g, Store.ACTIONS) { n ->
                    if (n == Store.ACTIONS.lastIndex) {
                        val apps = Apps.visible()
                        pick("Open an app", apps.map { it.label }) { Store.setGesture(g, "app:" + apps[it].key) }
                    } else Store.setGesture(g, Store.ACTIONS[n])
                }
            }
        }
        group()
        row("Lock and recents service", "Needed for the Lock screen and Recent apps actions") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

            }
            "Privacy" -> {
        row("Hidden apps", "Asks for your fingerprint or screen lock") { authenticate("Hidden apps") { hidden() } }
        group()
        toggle("Block screenshots of home", "Also blanks the launcher in screen recordings and casts", Store::secureWindow)
        toggle("Count app launches", "For “Most used” and search suggestions. Off by default", Store::countLaunches) {
            if (!Store.countLaunches) Store.clearLaunches()
        }
        if (Store.countLaunches) row("Clear launch counts", null) { Store.clearLaunches(); Apps.reload(); toast("Cleared") }
        group()
        toggle("Search contacts", "Reads contacts on this phone only", Store::searchContacts) {
            if (Store.searchContacts && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 2)
        }
        choice("Web search opens", Store::searchEngine, SearchPanel.ENGINES.keys.toList())
        group()
        row("Notification badges", "Needs notification access. Only a count per app is kept, in memory") {
            open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, BadgeService::class.java).flattenToString()))
        }
        toggle("Numbers on badges", null, Store::badgeNumbers)

            }
            "Backup" -> {
        row("Import from Smart Launcher", "Choose a .slbk backup. Moves your home screen, categories and hidden apps") {
            authenticate("Import setup") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 5)
            }
        }
        if (Store.canUndo) row("Undo last import", "Go back to the setup you had before") {
            authenticate("Undo import") {
                val awm = AppWidgetManager.getInstance(this)
                try { Store.undo { awm.getAppWidgetInfo(it) != null }; Apps.reload(); toast("Your earlier setup is back") }
                catch (_: Exception) { toast("Couldn't undo the import") }
                build()
            }
        }
        group()
        row("Save backup", "An unencrypted file, including your hidden app list") {
            authenticate("Save backup") {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "quiet-launcher-backup.json"), 3)
            }
        }
        row("Restore backup", "Replaces your current setup") {
            authenticate("Restore backup") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 4)
            }
        }
            }
        }
    }

    private fun refit() { Store.layout.refit(Store.columns, Store.rows, Store.dockColumns); Store.saveLayout() }
    private fun reloadIcons() = Apps.reload()
    private fun open(i: Intent) { try { startActivity(i) } catch (_: Exception) { toast("Couldn't open that settings page") } }

    private fun hidden() {
        val apps = Apps.all
        val on = BooleanArray(apps.size) { apps[it].key in Store.hidden }
        AlertDialog.Builder(this).setTitle("Hidden apps")
            .setMultiChoiceItems(apps.map { it.label }.toTypedArray(), on) { _, n, _ -> Store.toggle("hidden", apps[n].key) }
            .setPositiveButton("Done", null).show()
            .window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onRequestPermissionsResult(req: Int, p: Array<out String>, r: IntArray) {
        if (r.firstOrNull() != PackageManager.PERMISSION_GRANTED) { Store.searchContacts = false; build() }
    }

    private fun smartImport(uri: Uri) {
        if (!Apps.loaded) { toast("Still loading your apps. Try again in a moment"); return }
        Apps.io.execute {
            val r = runCatching { SmartImport.read(this, contentResolver.openInputStream(uri)!!) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val found = r.getOrNull() ?: return@runOnUiThread toast("Couldn't read that as a Smart Launcher backup")
                AlertDialog.Builder(this).setTitle("Import this setup?")
                    .setMessage("Found " + found.summary() + "\n\nThis replaces your Quiet home screen. You can undo it here afterwards.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Import") { _, _ -> Store.keepUndo(); found.apply(); Apps.reload(); build(); toast("Imported. Go home to see it") }
                    .show()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, result: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (req == 5) return smartImport(uri)
        try {
            if (req == 3) { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Store.export().toByteArray()) }; toast("Backup saved") }
            if (req == 4) {
                val awm = AppWidgetManager.getInstance(this)
                Store.import(contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) { awm.getAppWidgetInfo(it) != null }
                Apps.reload(); build(); toast("Restored")
            }
        } catch (_: Exception) { toast(if (req == 3) "Couldn't save the backup" else "That file isn't a Quiet Launcher backup") }
    }

    // region rows

    private fun group() {
        group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "group" }
        list.addView(group, LinearLayout.LayoutParams(-1, -2).apply { setMargins(16.dp, 0, 16.dp, 14.dp) })
    }

    private fun row(title: String, sub: String?, end: View? = null, icon: Int = 0, act: (() -> Unit)?) {
        group!!.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(if (icon != 0) 16.dp else 22.dp, 15.dp, 18.dp, 15.dp); minimumHeight = 68.dp
            if (icon != 0) addView(android.widget.ImageView(context).apply {
                setImageDrawable(glyph(icon, Theme.onContainer)); scaleType = android.widget.ImageView.ScaleType.CENTER
                background = fill(Theme.container, 99)
            }, LinearLayout.LayoutParams(42.dp, 42.dp).apply { marginEnd = 16.dp })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 17.5f)); if (sub != null) addView(text(sub, 14.5f, Theme.dim).apply { setPadding(0, 1.dp, 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (end != null) addView(end)
            if (act != null) setOnClickListener { act() }
        }, LinearLayout.LayoutParams(-1, -2).apply { if (group!!.childCount > 0) topMargin = 3.dp })
    }

    private fun toggle(title: String, sub: String?, p: KMutableProperty0<Boolean>, after: () -> Unit = {}) {
        val s = Toggle(this, p.get())
        row(title, sub, s) { p.set(!p.get()); after(); build() }
        (s.parent as View).stateDescription = if (p.get()) "On" else "Off"
    }

    private fun choice(title: String, p: KMutableProperty0<String>, options: List<String>, after: () -> Unit = {}) =
        row(title, nice(p.get())) { pick(title, options.map(::nice)) { p.set(options[it]); after() } }

    private fun nice(v: String) = mapOf("plex" to "Plex and Montserrat", "google-sans" to "Google Sans", "sans-serif" to "Roboto", "sans-serif-condensed" to "Roboto Condensed",
        "serif" to "Serif", "monospace" to "Monospace", "casual" to "Casual")[v] ?: v

    private fun pick(title: String, options: List<String>, done: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(options.toTypedArray()) { _, n -> done(n); build() }.show()
    }

    private fun number(title: String, p: KMutableProperty0<Int>, range: IntRange, after: () -> Unit = {}, step: Int = 1) {
        fun button(s: String, d: Int, name: String): TextView = text(s, 22f, Theme.onContainer).apply {
            gravity = Gravity.CENTER; contentDescription = name; width = 44.dp; height = 44.dp; background = ripple(Theme.container, 99)
            isEnabled = p.get() + d in range; alpha = if (isEnabled) 1f else .3f
            setOnClickListener { p.set(p.get() + d); after(); build() }
        }
        row(title, null, LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(button("−", -step, "Fewer: $title"))
            addView(text("${p.get()}", 18f).apply { typeface = Theme.weight(500); gravity = Gravity.CENTER; minWidth = 44.dp })
            addView(button("+", step, "More: $title"))
        }, act = null)
    }

    // endregion
}
