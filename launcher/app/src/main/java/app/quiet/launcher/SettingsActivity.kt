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
        const val CHECK = "check:"
        const val DAY = 86_400_000L
        const val LIMIT = 64 * 1024 * 1024
        val PAGES = listOf(
            Triple("Home screen", R.drawable.g_home, "Grid, dock, status bar"),
            Triple("Schedule", R.drawable.g_clock, "Different home screens by day and time"),
            Triple("Look", R.drawable.g_palette, "Icons, font, glass and blur"),
            Triple("App page", R.drawable.g_apps, "Columns, categories, sorting"),
            Triple("Gestures", R.drawable.g_gesture, "Swipes, taps and pinch"),
            Triple("Privacy", R.drawable.g_shield, "Hidden apps, guests, screenshots, badges"),
            Triple("Privacy check", R.drawable.g_eye, "Which apps can use your location, camera and more"),
            Triple("App cleanup", R.drawable.g_trash, "Find and remove apps you don't open"),
            Triple("Backup", R.drawable.g_archive, "Save or restore your setup"),
        )
    }

    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private var page: String? = null
    private var group: LinearLayout? = null
    private val onBack = android.window.OnBackInvokedCallback { open(parent()) }
    private fun parent() = if (page?.startsWith(CHECK) == true) "Privacy check" else null

    private var audit: Map<String, List<Audit.Hit>>? = null
    private var auditHidden = false
    /** Apps ticked for removal, and those still waiting for Android's confirmation. */
    private val doomed = linkedSetOf<String>()
    private val queue = ArrayDeque<String>()
    /** The encrypted backup or the password it needs, while Android's file picker is open. */
    private var password: CharArray? = null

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
    override fun onResume() {
        super.onResume()
        // Settings would show a guest everything guest mode hides.
        if (Store.guest) { list.removeAllViews(); toast("End guest mode first"); finish(); return }
        open(page)
        if (page == "Privacy check" || page?.startsWith(CHECK) == true) runAudit()
    }

    private fun open(p: String?) {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(onBack)
        if (p != null) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, onBack)
        val moved = p != page
        page = p
        // Hidden apps go back out of the privacy check once you leave it.
        if (p != "Privacy check" && p?.startsWith(CHECK) != true) { auditHidden = false; audit = null }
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
            background = ripple(Theme.card, 99); contentDescription = "Back"; setOnClickListener { open(parent()) }
        }, LinearLayout.LayoutParams(48.dp, 48.dp).apply { setMargins(16.dp, 12.dp, 0, 0) })
        list.addView(text(page?.removePrefix(CHECK) ?: "Quiet", 32f).apply {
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
        when {
            p == "Schedule" -> return schedule()
            p == "Privacy check" -> return check()
            p.startsWith(CHECK) -> return topic(p.removePrefix(CHECK))
            p == "App cleanup" -> return cleanup()
        }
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
        choice("Sort", Store::sort, Store.SORTS) {
            Store.tidyUsage()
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
                        val apps = Apps.byName()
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
        val guests = GuestView.allowed()
        row("Apps guests can use", if (guests.isEmpty()) "Guest mode shows only the apps you pick here" else guests.joinToString { it.label }) {
            pickApps("Apps guests can use", GuestView.choices(), Store.guestApps) { Store.setGuestApps(it); build() }
        }
        group()
        toggle("Block screenshots of home", "Also blanks the launcher in screen recordings and casts", Store::secureWindow)
        toggle("Count app launches", "For “Most used”, search suggestions and App cleanup. Off by default", Store::countLaunches) {
            if (Store.countLaunches) Store.countSince() else Store.tidyUsage()
        }
        if (Store.remembersUse) row("Clear app use", "Forgets when and how often you opened each app from Quiet") { Store.clearLaunches(); Apps.reload(); toast("Cleared") }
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
        row("Save backup", "Encrypted with a password you choose") { authenticate("Save backup") { newPassword { saveTo("application/octet-stream", "quiet-launcher-backup.quiet", 6) } } }
        row("Save without a password", "Anyone with the file can read your app list, including hidden apps") {
            authenticate("Save backup") { saveTo("application/json", "quiet-launcher-backup.json", 3) }
        }
        row("Restore backup", "Replaces your current setup") {
            authenticate("Restore backup") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 4)
            }
        }
            }
        }
    }

    // region schedule

    private fun schedule() {
        group()
        row("Everyday", "Shown whenever nothing below applies" + if (Store.homeId.isEmpty()) ". In use now" else "") { useHome("") }
        val days = java.text.DateFormatSymbols.getInstance().shortWeekdays
        fun time(m: Int) = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Calendar.getInstance().apply { set(2000, 0, 1, m / 60, m % 60) }.time)
        for (h in Store.homes()) {
            group()
            row(h.name, if (Store.homeId == h.id) "In use now" else "Tap to use it now, for example to arrange it") { useHome(h.id) }
            row("Days", when (h.days) {
                (1..7).toSet() -> "Every day"; setOf(2, 3, 4, 5, 6) -> "Monday to Friday"; setOf(1, 7) -> "Weekends"; emptySet<Int>() -> "Never on its own"
                else -> h.days.sorted().joinToString { days[it] }
            }) {
                val on = BooleanArray(7) { it + 1 in h.days }
                AlertDialog.Builder(this).setTitle("Days").setMultiChoiceItems(java.text.DateFormatSymbols.getInstance().weekdays.drop(1).toTypedArray(), on) { _, n, v -> on[n] = v }
                    .setPositiveButton("Save") { _, _ -> h.days = (1..7).filter { on[it - 1] }.toSet(); Store.saveHome(h); build() }.setNegativeButton("Cancel", null).show()
            }
            fun clock(title: String, m: Int, set: (Int) -> Unit) = row(title, time(m)) {
                android.app.TimePickerDialog(this, { _, hour, min -> set(hour * 60 + min); Store.saveHome(h); build() }, m / 60, m % 60, android.text.format.DateFormat.is24HourFormat(this)).show()
            }
            clock("From", h.from) { h.from = it }
            clock("Until", h.to) { h.to = it }
            if (h.from == h.to) row("All day", "The start and end times are the same", act = null)
            row("Rename", null) { type("Name", h.name) { h.name = it; Store.saveHome(h); build() } }
            row("Remove", null) {
                AlertDialog.Builder(this).setTitle("Remove “${h.name}”?").setMessage("Its icons and widgets go with it. Your apps are not affected.")
                    .setPositiveButton("Remove") { _, _ -> Store.removeHome(h.id).forEach { letGo(this, it) }; build() }.setNegativeButton("Cancel", null).show()
            }
        }
        group()
        row("Add a home screen", "It takes over at the times you set") {
            type("Name, such as Work or Evening", "") { name ->
                AlertDialog.Builder(this).setTitle("Start “$name” from").setItems(arrayOf("A copy of the current home screen", "Just a clock and search")) { _, n ->
                    Store.addHome(name, n == 0); build()
                }.show()
            }
        }
        note("Each one has its own pages and dock. The grid size and look are shared. If two overlap, the one higher up wins.")
    }

    private fun useHome(id: String) { Store.chooseHome(id); build(); toast("In use until the next scheduled change") }

    private fun type(title: String, value: String, done: (String) -> Unit) {
        val e = field(title).apply { setText(value); setSelectAllOnFocus(true) }
        AlertDialog.Builder(this).setTitle(title).setView(android.widget.FrameLayout(this).apply { setPadding(20.dp, 8.dp, 20.dp, 0); addView(e) })
            .setPositiveButton("Save") { _, _ -> e.text.toString().trim().let { if (it.isNotEmpty()) done(it) } }.setNegativeButton("Cancel", null).show()
    }

    // endregion
    // region privacy check

    private fun runAudit() = Apps.io.execute {
        val r = Audit.run(this, auditHidden)
        runOnUiThread { if (!isFinishing) { audit = r; if (page == "Privacy check" || page?.startsWith(CHECK) == true) build() } }
    }

    private fun check() {
        val found = audit
        if (found == null) runAudit()
        group()
        for (t in Audit.TOPICS) {
            val n = found?.getValue(t.name)?.size
            val always = found?.getValue(t.name)?.count { it.note == Audit.ALWAYS } ?: 0
            row(t.name, when (n) { null -> "Checking"; 0 -> "No apps"; 1 -> "1 app"; else -> "$n apps" } + if (always > 0) ", $always all the time" else "", icon = t.icon,
                act = if (n != null && n > 0) ({ open(CHECK + t.name) }) else null)
        }
        if (!auditHidden && Apps.hidden().isNotEmpty()) {
            group()
            row("Include hidden apps", "They're left out until you unlock them") { authenticate("Include hidden apps") { auditHidden = true; runAudit() } }
        }
        note("Checked on this phone and never saved. Android doesn't let Quiet check Private Space, work apps, or apps without an icon.")
    }

    private fun topic(name: String) {
        val hits = audit?.get(name)
        if (hits == null) { runAudit(); note("Checking"); return }
        note(when (name) {
            Audit.SCREEN -> "These accessibility services can be allowed to see what's on your screen and act for you. Keep only the ones you rely on."
            Audit.NOTIFICATIONS -> "These can read every notification, including message previews. To turn one off, tap it."
            else -> "To turn one off, tap it, then Permissions."
        })
        group()
        for (h in hits) row(h.name, h.note, bmp = h.icon) {
            open(when (name) {
                Audit.SCREEN -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                Audit.NOTIFICATIONS -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", h.pkg, null))
            })
        }
        if (hits.isEmpty()) row("No apps", null, act = null)
    }

    // endregion
    // region cleanup

    /** Apps you installed that haven't been opened from Quiet in [days] days, longest unused first. */
    private fun stale(days: Int): List<Pair<AppEntry, Long?>> {
        val opened = Store.opened(); val now = System.currentTimeMillis()
        // Until counting has run that long, the best available answer is "not since counting began".
        val cutoff = maxOf(now - days * DAY, Store.countSince())
        return Apps.visible().filter { it.profile == Profile.MAIN && it.info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }
            .distinctBy { it.pkg }
            .map { a -> a to Apps.all.filter { it.pkg == a.pkg && it.serial == a.serial }.mapNotNull { opened[it.key] }.maxOrNull() }
            .filter { (a, last) -> (last ?: 0) < cutoff && a.info.firstInstallTime < cutoff }
            .sortedWith(compareBy({ it.second ?: 0L }, { it.first.label.lowercase() }))
    }

    private fun cleanup() {
        if (!Store.remembersUse) {
            note("To know what you don't use, Quiet has to note when you open each app. That stays on this phone, is left out of backups, and can be cleared at any time.")
            group()
            toggle("Count app launches", "Off by default", Store::countLaunches) { Store.countSince() }
            return
        }
        val choices = listOf(30, 90, 180)
        group()
        row("Not opened in", "${Store.cleanupDays} days") { pick("Not opened in", choices.map { "$it days" }) { Store.cleanupDays = choices[it]; doomed.clear() } }
        val age = ((System.currentTimeMillis() - Store.countSince()) / DAY).toInt()
        val apps = stale(Store.cleanupDays)
        note(when {
            age < Store.cleanupDays -> "Counting began ${if (age == 0) "today" else if (age == 1) "yesterday" else "$age days ago"}, so for now this lists apps you haven't opened from Quiet since then. It gets more useful with time."
            else -> "Not opened from Quiet in that time."
        } + " An app you only use from notifications, or that works in the background, can show up here too.")
        doomed.retainAll(apps.map { it.first.key }.toSet())
        if (doomed.isNotEmpty()) list.addView(text("Uninstall ${doomed.size} app${if (doomed.size > 1) "s" else ""}", 17.5f, Theme.onAccent).apply {
            typeface = Theme.weight(500); gravity = Gravity.CENTER; background = ripple(Theme.accent, 26)
            setOnClickListener { queue.clear(); queue += doomed; uninstallNext() }
        }, LinearLayout.LayoutParams(-1, 60.dp).apply { setMargins(16.dp, 0, 16.dp, 14.dp) })
        group()
        for ((a, last) in apps) {
            val on = a.key in doomed
            row(a.label, if (last == null) "Not opened since counting began" else "Last opened " + android.text.format.DateUtils.formatDateTime(this, last, android.text.format.DateUtils.FORMAT_SHOW_DATE),
                Toggle(this, on), bmp = a.icon) { if (!doomed.remove(a.key)) doomed += a.key; build() }
            group!!.getChildAt(group!!.childCount - 1).stateDescription = if (on) "Selected" else "Not selected"
        }
        if (apps.isEmpty()) row("Nothing to clean up", null, act = null)
    }

    /** Android asks you to confirm each app. Saying no stops the rest. */
    private fun uninstallNext() {
        val a = Apps[queue.removeFirstOrNull() ?: return] ?: return uninstallNext()
        try {
            startActivityForResult(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.pkg, null))
                .putExtra(Intent.EXTRA_USER, a.user).putExtra(Intent.EXTRA_RETURN_RESULT, true), 7)
        } catch (_: Exception) { queue.clear(); toast("Couldn't uninstall ${a.label}") }
    }

    // endregion
    // region encrypted backup

    private fun saveTo(type: String, name: String, req: Int) =
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, name), req)

    private fun field(name: String, secret: Boolean = false) = android.widget.EditText(this).apply {
        hint = name; isSingleLine = true
        if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    }
    private fun chars(e: android.widget.EditText) = CharArray(e.text.length).also { e.text.getChars(0, it.size, it, 0) }

    private fun passwordBox(title: String, message: String, ok: String, vararg fields: android.widget.EditText, check: () -> String?, done: () -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20.dp, 8.dp, 20.dp, 0); fields.forEach { addView(it, LinearLayout.LayoutParams(-1, -2)) } }
        val d = AlertDialog.Builder(this).setTitle(title).setMessage(message).setView(box).setPositiveButton(ok, null).setNegativeButton("Cancel", null).create()
        d.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        d.show()
        // Set here so a mistake keeps the dialog open.
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { val wrong = check(); if (wrong != null) fields.last().error = wrong else { d.dismiss(); done() } }
    }

    private fun newPassword(done: () -> Unit) {
        val a = field("Password", true); val b = field("Password again", true)
        passwordBox("Protect this backup", "You'll need this password to restore it. If you forget it, nobody can open the file, including you.", "Continue", a, b,
            check = { if (a.text.length < 8) "Use at least 8 characters" else if (!chars(a).contentEquals(chars(b))) "The passwords don't match" else null }) {
            password = chars(a); done()
        }
    }

    private fun saveLocked(uri: Uri) {
        val pw = password ?: return toast("Please start the backup again")
        password = null
        toast("Encrypting")
        val text = Store.export()
        Thread {
            val ok = try { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Vault.lock(text, pw)) }; true } catch (_: Exception) { false }
            pw.fill('0')
            runOnUiThread { toast(if (ok) "Encrypted backup saved" else "Couldn't save the backup") }
        }.start()
    }

    private fun openLocked(b: ByteArray, again: Boolean = false) {
        val e = field("Password", true)
        passwordBox("Backup password", if (again) "That password didn't open the file. Try again." else "This backup is encrypted.", "Restore", e, check = { if (e.text.isEmpty()) "Enter the password" else null }) {
            val pw = chars(e)
            toast("Opening")
            Thread {
                val text = try { Vault.unlock(b, pw) } catch (_: Exception) { null }
                pw.fill('0')
                runOnUiThread { if (!isFinishing) { if (text == null) openLocked(b, true) else restore(text) } }
            }.start()
        }
    }

    private fun restore(text: String) = try {
        val awm = AppWidgetManager.getInstance(this)
        Store.import(text) { awm.getAppWidgetInfo(it) != null }
        Apps.reload(); build(); toast("Restored")
    } catch (_: Exception) { toast("That file isn't a Quiet Launcher backup") }

    // endregion

    private fun refit() { Store.layout.refit(Store.columns, Store.rows, Store.dockColumns); Store.saveLayout() }
    private fun reloadIcons() = Apps.reload()
    private fun open(i: Intent) { try { startActivity(i) } catch (_: Exception) { toast("Couldn't open that settings page") } }

    private fun hidden() {
        val apps = Apps.all.sortedBy { it.label.lowercase() }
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
        if (req == 7) {
            if (result == RESULT_OK) uninstallNext() else queue.clear()
            Apps.reload(300); list.postDelayed({ if (page == "App cleanup") build() }, 1200)
            return
        }
        val uri: Uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (req == 5) return smartImport(uri)
        if (req == 6) return saveLocked(uri)
        try {
            if (req == 3) { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Store.export().toByteArray()) }; toast("Backup saved") }
            if (req == 4) {
                val b = contentResolver.openInputStream(uri)!!.use { it.readNBytes(LIMIT + 1) }
                require(b.size <= LIMIT)
                if (Vault.isLocked(b)) openLocked(b) else restore(b.decodeToString())
            }
        } catch (_: Exception) { toast(if (req == 3) "Couldn't save the backup" else "That file isn't a Quiet Launcher backup") }
    }

    // region rows

    private fun group() {
        group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; tag = "group" }
        list.addView(group, LinearLayout.LayoutParams(-1, -2).apply { setMargins(16.dp, 0, 16.dp, 14.dp) })
    }

    private fun row(title: String, sub: String?, end: View? = null, icon: Int = 0, bmp: android.graphics.Bitmap? = null, act: (() -> Unit)?) {
        group!!.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(if (icon != 0) 16.dp else 22.dp, 15.dp, 18.dp, 15.dp); minimumHeight = 68.dp
            if (icon != 0) addView(android.widget.ImageView(context).apply {
                setImageDrawable(glyph(icon, Theme.onContainer)); scaleType = android.widget.ImageView.ScaleType.CENTER
                background = fill(Theme.container, 99)
            }, LinearLayout.LayoutParams(42.dp, 42.dp).apply { marginEnd = 16.dp })
            if (bmp != null) addView(android.widget.ImageView(context).apply { setImageBitmap(bmp) }, LinearLayout.LayoutParams(48.dp, 48.dp).apply { marginEnd = 14.dp })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title, 17.5f)); if (sub != null) addView(text(sub, 14.5f, Theme.dim).apply { setPadding(0, 1.dp, 0, 0) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (end != null) addView(end)
            if (act != null) setOnClickListener { act() }
        }, LinearLayout.LayoutParams(-1, -2).apply { if (group!!.childCount > 0) topMargin = 3.dp })
    }

    private fun note(s: String) = list.addView(text(s, 15f, Theme.dim).apply { setPadding(26.dp, 0, 26.dp, 18.dp) })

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
