package app.quiet.launcher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import kotlin.reflect.KMutableProperty0

@Suppress("DEPRECATION") // startActivityForResult keeps this app free of any library
class SettingsActivity : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private val fg = 0xFFE9EFEC.toInt()
    private val dim = 0xFF9DAAA5.toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setDecorFitsSystemWindows(false)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply { addView(list); setBackgroundColor(0xFF101416.toInt()); clipToPadding = false }
        scroll.setOnApplyWindowInsetsListener { v, i ->
            val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(s.left, s.top, s.right, s.bottom + 24.dp); WindowInsets.CONSUMED
        }
        setContentView(scroll) // must come before insetsController, which needs the decor view
        window.insetsController?.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    override fun onResume() { super.onResume(); build() }

    private fun build() {
        val at = scroll.scrollY
        list.removeAllViews()
        list.addView(text("Quiet Launcher", 28f, fg, true).apply { setPadding(24.dp, 28.dp, 24.dp, 4.dp) })
        list.addView(text("No internet permission. Everything stays on this phone.", 14f, dim).apply { setPadding(24.dp, 0, 24.dp, 8.dp) })

        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleHeld(RoleManager.ROLE_HOME)) row("Set as default home app", "App shortcuts and Private Space need this") {
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
        }

        head("Home screen")
        number("Columns", Store::columns, 4..8, ::refit)
        number("Rows", Store::rows, 5..12, ::refit)
        number("Dock icons", Store::dockColumns, 3..7, ::refit)
        toggle("App names", null, Store::labelsHome)
        toggle("Hide status bar", null, Store::immersive)

        head("Look")
        number("Icon size", Store::iconSize, 40..72, ::reloadIcons, 4)
        choice("Icon shape", Store::iconShape, Icons.SHAPES, ::reloadIcons)
        val packs = Icons.packs(this)
        row("Icon pack", packs.firstOrNull { it.first == Store.iconPack }?.second ?: "None") {
            pick("Icon pack", listOf("None") + packs.map { it.second }) { n -> Store.iconPack = if (n == 0) "" else packs[n - 1].first; reloadIcons() }
        }
        toggle("Themed icons", "Colors icons from your wallpaper, where the app supports it", Store::themedIcons, ::reloadIcons)
        choice("Font", Store::font, listOf("google-sans", "sans-serif", "sans-serif-condensed", "serif", "monospace", "casual"))
        toggle("Edge light", "A glass edge in your wallpaper's colors", Store::edgeLight)
        toggle("Blur", "Behind the app page, search and folders", Store::blur)

        head("App page")
        number("Columns", Store::drawerColumns, 3..7)
        toggle("App names", null, Store::labelsDrawer)
        toggle("Categories", null, Store::categoriesOn)
        choice("Sort", Store::sort, listOf("A to Z", "Most used", "Newest")) {
            if (Store.sort == "Most used" && !Store.countLaunches) toast("Turn on “Count app launches” for this to work")
            Apps.reload()
        }

        head("Gestures")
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
        row("Lock and recents service", "Needed for the Lock screen and Recent apps actions") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        head("Privacy")
        row("Hidden apps", "Asks for your fingerprint or screen lock") { authenticate("Hidden apps") { hidden() } }
        toggle("Block screenshots of home", "Also blanks the launcher in screen recordings and casts", Store::secureWindow)
        toggle("Count app launches", "For “Most used” and search suggestions. Off by default", Store::countLaunches) {
            if (!Store.countLaunches) Store.clearLaunches()
        }
        if (Store.countLaunches) row("Clear launch counts", null) { Store.clearLaunches(); Apps.reload(); toast("Cleared") }
        toggle("Search contacts", "Reads contacts on this phone only", Store::searchContacts) {
            if (Store.searchContacts && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 2)
        }
        choice("Web search opens", Store::searchEngine, SearchPanel.ENGINES.keys.toList())
        row("Notification badges", "Needs notification access. Only a count per app is kept, in memory") {
            open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, BadgeService::class.java).flattenToString()))
        }
        toggle("Numbers on badges", null, Store::badgeNumbers)

        head("Backup")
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
        scroll.post { scroll.scrollTo(0, at) }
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

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, result: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (result != RESULT_OK) return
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

    private fun head(s: String) = list.addView(text(s, 14f, Theme.accent, true).apply {
        setPadding(24.dp, 28.dp, 24.dp, 6.dp); isAccessibilityHeading = true
    })

    private fun row(title: String, sub: String?, end: View? = null, act: (() -> Unit)?) {
        list.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(24.dp, 12.dp, 20.dp, 12.dp); minimumHeight = 56.dp
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 16.5f, fg)); if (sub != null) addView(text(sub, 13.5f, dim))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (end != null) addView(end)
            if (act != null) {
                setBackgroundResource(android.util.TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
                setOnClickListener { act() }
            }
        })
    }

    private fun toggle(title: String, sub: String?, p: KMutableProperty0<Boolean>, after: () -> Unit = {}) {
        val s = Switch(this).apply { isChecked = p.get(); isClickable = false; isFocusable = false }
        row(title, sub, s) { p.set(!p.get()); after(); build() }
    }

    private fun choice(title: String, p: KMutableProperty0<String>, options: List<String>, after: () -> Unit = {}) =
        row(title, p.get()) { pick(title, options) { p.set(options[it]); after() } }

    private fun pick(title: String, options: List<String>, done: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setItems(options.toTypedArray()) { _, n -> done(n); build() }.show()
    }

    private fun number(title: String, p: KMutableProperty0<Int>, range: IntRange, after: () -> Unit = {}, step: Int = 1) {
        fun button(s: String, d: Int, name: String): TextView = text(s, 22f, fg).apply {
            gravity = Gravity.CENTER; contentDescription = name; width = 48.dp; height = 48.dp
            isEnabled = p.get() + d in range; alpha = if (isEnabled) 1f else .3f
            setOnClickListener { p.set(p.get() + d); after(); build() }
        }
        row(title, null, LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(button("−", -step, "Fewer: $title"))
            addView(text("${p.get()}", 17f, fg, true).apply { gravity = Gravity.CENTER; minWidth = 28.dp })
            addView(button("+", step, "More: $title"))
        }, null)
    }

    // endregion
}
