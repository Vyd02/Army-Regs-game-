package app.quiet.launcher

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Calendar
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class QuietApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Apps.init(this)
    }
}

enum class Kind { APP, SHORTCUT, FOLDER, WIDGET, STACK, CLOCK, SEARCH }

/** One thing on the home screen. [page] is [DOCK] for the dock. */
class Item(
    val kind: Kind,
    var key: String = "",
    var widgetId: Int = 0,
    var title: String = "",
    var page: Int = 0,
    var x: Int = 0,
    var y: Int = 0,
    var w: Int = 1,
    var h: Int = 1,
    val children: MutableList<Item> = mutableListOf(),
    /** What an upward swipe on this icon does; see HomeActivity.run. */
    var swipe: String = "",
    /** App page category, for folders and shortcuts that live there. */
    var cat: String = "",
) {
    val isWidgetLike get() = kind == Kind.WIDGET || kind == Kind.CLOCK || kind == Kind.SEARCH
    val isIconLike get() = kind == Kind.APP || kind == Kind.SHORTCUT

    fun covers(cx: Int, cy: Int) = cx in x until x + w && cy in y until y + h
    fun overlaps(ox: Int, oy: Int, ow: Int, oh: Int) =
        ox < x + w && x < ox + ow && oy < y + h && y < oy + oh

    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind.name).put("key", key).put("widgetId", widgetId).put("title", title)
        .put("page", page).put("x", x).put("y", y).put("w", w).put("h", h)
        .put("children", JSONArray().also { a -> children.forEach { a.put(it.toJson()) } })
        .apply { if (swipe.isNotEmpty()) put("swipe", swipe); if (cat.isNotEmpty()) put("cat", cat) }

    companion object {
        const val DOCK = -1
        fun fromJson(o: JSONObject): Item {
            val item = Item(
                Kind.valueOf(o.getString("kind")), o.optString("key"), o.optInt("widgetId"),
                o.optString("title"), o.optInt("page"), o.optInt("x"), o.optInt("y"),
                o.optInt("w", 1).coerceAtLeast(1), o.optInt("h", 1).coerceAtLeast(1),
                swipe = o.optString("swipe"), cat = o.optString("cat"),
            )
            val a = o.optJSONArray("children") ?: JSONArray()
            for (i in 0 until a.length()) item.children += fromJson(a.getJSONObject(i))
            return item
        }
    }
}

/** A new place for something that has to make way. */
class Move(val item: Item, val page: Int, val x: Int, val y: Int)

/** Pure layout rules, kept free of Android views so they can be unit tested. */
class Layout(val items: MutableList<Item> = mutableListOf()) {
    fun on(page: Int) = items.filter { it.page == page }
    fun pageCount() = (items.maxOfOrNull { it.page } ?: 0).coerceAtLeast(0) + 1
    fun at(page: Int, x: Int, y: Int, except: Item? = null) =
        items.firstOrNull { it !== except && it.page == page && it.covers(x, y) }

    fun free(page: Int, x: Int, y: Int, w: Int, h: Int, cols: Int, rows: Int, except: Item? = null) =
        x >= 0 && y >= 0 && x + w <= cols && y + h <= rows &&
            items.none { it !== except && it.page == page && it.overlaps(x, y, w, h) }

    /** Closest free spot on [page] to (nx, ny), or null if the page is full. */
    fun nearest(page: Int, nx: Int, ny: Int, w: Int, h: Int, cols: Int, rows: Int, except: Item? = null): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestD = Int.MAX_VALUE
        for (y in 0..rows - h) for (x in 0..cols - w) {
            val d = (x - nx) * (x - nx) + (y - ny) * (y - ny)
            if (d < bestD && free(page, x, y, w, h, cols, rows, except)) { best = x to y; bestD = d }
        }
        return best
    }

    /**
     * What has to move for [dragged] to land at (x, y): nothing, a straight swap, or a shuffle into free cells.
     * Null if it can't be done, or if something bigger than [dragged] is in the way.
     */
    fun makeRoom(page: Int, x: Int, y: Int, w: Int, h: Int, cols: Int, rows: Int, dragged: Item): List<Move>? {
        if (x < 0 || y < 0 || x + w > cols || y + h > rows) return null
        val hit = items.filter { it !== dragged && it.page == page && it.overlaps(x, y, w, h) }
        if (hit.isEmpty()) return emptyList()
        if (hit.any { it.w > w || it.h > h }) return null
        val one = hit.singleOrNull()
        if (one != null && dragged in items && !(dragged.page == page && dragged.overlaps(x, y, w, h)) &&
            (dragged.page != Item.DOCK || one.isIconLike || one.kind == Kind.FOLDER)) return listOf(Move(one, dragged.page, dragged.x, dragged.y))
        val rest = Layout(items.filter { it !== dragged && it !in hit && it.page == page }.toMutableList())
        rest.items += Item(dragged.kind, page = page, x = x, y = y, w = w, h = h)
        return hit.map { i ->
            val (nx, ny) = rest.nearest(page, i.x, i.y, i.w, i.h, cols, rows) ?: return null
            rest.items += Item(i.kind, page = page, x = nx, y = ny, w = i.w, h = i.h)
            Move(i, page, nx, ny)
        }
    }

    /** Puts [item] on the first page from [from] with room, adding a page if needed. */
    fun placeAnywhere(item: Item, from: Int, cols: Int, rows: Int) {
        item.w = item.w.coerceAtMost(cols); item.h = item.h.coerceAtMost(rows)
        var p = from.coerceAtLeast(0)
        while (true) {
            val spot = nearest(p, 0, 0, item.w, item.h, cols, rows, item)
            if (spot != null) {
                item.page = p; item.x = spot.first; item.y = spot.second
                if (item !in items) items += item
                return
            }
            p++
        }
    }

    /** Re-homes anything that no longer fits after a grid change. */
    fun refit(cols: Int, rows: Int, dockCols: Int) {
        val all = items.toList()
        items.clear()
        val homeless = mutableListOf<Item>()
        for (i in all) {
            val dock = i.page == Item.DOCK
            if (!dock) { i.w = i.w.coerceAtMost(cols); i.h = i.h.coerceAtMost(rows) }
            if (free(i.page, i.x, i.y, i.w, i.h, if (dock) dockCols else cols, if (dock) 1 else rows)) items += i
            else homeless += i
        }
        homeless.forEach { placeAnywhere(it, it.page, cols, rows) }
    }

    /** Removes [child] from [parent]; a container left with one entry becomes that entry. */
    fun takeOut(parent: Item, child: Item) {
        parent.children.remove(child)
        when (parent.children.size) {
            0 -> items.remove(parent)
            1 -> {
                val last = parent.children[0]
                last.page = parent.page; last.x = parent.x; last.y = parent.y
                last.w = parent.w; last.h = parent.h
                items[items.indexOf(parent)] = last
            }
        }
    }

    /** Merges [dragged] into [target] if they make a folder or a widget stack. */
    fun merge(target: Item, dragged: Item): Boolean {
        val container = when {
            dragged.isIconLike && target.isIconLike -> Kind.FOLDER
            dragged.isWidgetLike && target.isWidgetLike -> Kind.STACK
            dragged.isIconLike && target.kind == Kind.FOLDER -> null
            dragged.isWidgetLike && target.kind == Kind.STACK -> null
            else -> return false
        }
        items.remove(dragged)
        if (container == null) { target.children += dragged; return true }
        val box = Item(container, title = if (container == Kind.FOLDER) "Folder" else "",
            page = target.page, x = target.x, y = target.y, w = target.w, h = target.h)
        box.children += target
        box.children += dragged
        items[items.indexOf(target)] = box
        return true
    }

    fun dropEmptyPages() {
        val used = items.map { it.page }.filter { it >= 0 }.distinct().sorted()
        items.forEach { if (it.page >= 0) it.page = used.indexOf(it.page) }
    }

    fun toJson() = JSONArray().also { a -> items.forEach { a.put(it.toJson()) } }

    companion object {
        fun fromJson(a: JSONArray) =
            Layout(MutableList(a.length()) { Item.fromJson(a.getJSONObject(it)) })
    }
}

/** An extra home screen that takes over at set times. Days use Calendar numbers, Sunday = 1; times are minutes from midnight. */
class Home(val id: String, var name: String, var days: Set<Int>, var from: Int, var to: Int) {
    /** A span that crosses midnight belongs to the day it starts on. Equal times mean the whole day. */
    fun covers(day: Int, minute: Int): Boolean {
        val yesterday = if (day == 1) 7 else day - 1
        return when {
            from == to -> day in days
            from < to -> day in days && minute in from until to
            else -> (day in days && minute >= from) || (yesterday in days && minute < to)
        }
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("days", JSONArray(days.sorted())).put("from", from).put("to", to)

    companion object {
        fun fromJson(o: JSONObject): Home {
            val d = o.getJSONArray("days")
            val id = o.getString("id"); require(id.matches(Regex("[a-z0-9]{1,24}"))) // becomes part of a file name
            return Home(id, o.getString("name"), (0 until d.length()).map { d.getInt(it) }.toSet(), o.getInt("from"), o.getInt("to"))
        }
    }
}

/** Everything persisted, all of it in this app's private storage. */
@SuppressLint("StaticFieldLeak")
object Store {
    private lateinit var ctx: Context
    lateinit var sp: SharedPreferences
        private set

    /** Bumped on every settings change so the home screen knows to rebuild. */
    var revision = 0

    var layout = Layout()
        private set

    fun init(c: Context) {
        ctx = c.applicationContext
        sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        layout = read(homeId)
        drawerItems = load(File(ctx.filesDir, "drawer.json")).items
    }

    private fun file(home: String) = File(ctx.filesDir, if (home.isEmpty()) "home.json" else "home-$home.json")
    private fun load(f: File) = try { Layout.fromJson(JSONArray(f.readText())) } catch (_: Exception) { Layout() }
    private fun read(home: String) = load(file(home))
    private fun write(f: File, l: Layout) {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(l.toJson().toString())
        tmp.renameTo(f)
    }

    fun saveLayout() = write(file(homeId), layout)

    /** Folders and shortcuts on the app page. */
    var drawerItems: MutableList<Item> = mutableListOf()
        private set
    fun saveDrawer() { write(File(ctx.filesDir, "drawer.json"), Layout(drawerItems)); revision++ }

    // region home screens by time of day

    /** The home screen in use; empty is the everyday one. */
    var homeId by Pref("")
        private set
    private var homesJson by Pref("[]")
    /** A home screen picked by hand holds until the schedule next changes. */
    private var manualHome by Pref(AUTO)
    private var manualAt by Pref("")

    fun homes(): List<Home> = try { JSONArray(homesJson).let { a -> List(a.length()) { Home.fromJson(a.getJSONObject(it)) } } } catch (_: Exception) { emptyList() }
    fun saveHome(h: Home) { val all = homes(); saveHomes(if (all.any { it.id == h.id }) all.map { if (it.id == h.id) h else it } else all + h) }
    private fun saveHomes(l: List<Home>) { homesJson = JSONArray().also { a -> l.forEach { a.put(it.toJson()) } }.toString() }

    fun addHome(name: String, copy: Boolean): Home {
        val h = Home(System.currentTimeMillis().toString(36), name, setOf(2, 3, 4, 5, 6), 9 * 60, 17 * 60)
        write(file(h.id), if (copy) layout else Layout(mutableListOf(Item(Kind.CLOCK, w = columns, h = 2), Item(Kind.SEARCH, y = rows - 1, w = columns))))
        saveHome(h)
        return h
    }

    /** Returns what was on it, so widgets and shortcuts can be let go. */
    fun removeHome(id: String): List<Item> {
        val had = if (id == homeId) layout.items.toList() else read(id).items
        saveHomes(homes().filter { it.id != id })
        if (id == homeId) use("")
        file(id).delete()
        pickHome()
        return had
    }

    private fun scheduled(now: Calendar) = homes().firstOrNull { it.covers(now.get(Calendar.DAY_OF_WEEK), now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)) }?.id ?: ""

    fun chooseHome(id: String, now: Calendar = Calendar.getInstance()) { manualHome = id; manualAt = scheduled(now); pickHome(now) }

    /** Switches to the home screen for [now]. Returns true if it changed. */
    fun pickHome(now: Calendar = Calendar.getInstance()): Boolean {
        val due = scheduled(now)
        if (manualHome != AUTO && (manualAt != due || (manualHome.isNotEmpty() && homes().none { it.id == manualHome }))) manualHome = AUTO
        val want = if (manualHome == AUTO) due else manualHome
        if (want == homeId) return false
        use(want)
        return true
    }

    private fun use(id: String) {
        homeId = id
        layout = read(id)
        layout.refit(columns, rows, dockColumns) // the grid may have changed since this one was last shown
    }

    /** Everything placed anywhere: all home screens, the app page, and the contents of folders and stacks. */
    private fun placed(): List<Item> = (layout.items + (homes().map { it.id } + "").filter { it != homeId }.flatMap { read(it).items } + drawerItems)
        .flatMap { listOf(it) + it.children }
    fun usesShortcut(key: String) = placed().any { (it.kind == Kind.SHORTCUT && it.key == key) || it.swipe == "cut:$key" }
    fun usesWidget(id: Int) = placed().any { it.kind == Kind.WIDGET && it.widgetId == id }

    // endregion
    // region custom icons

    /** Side of a stored icon in pixels. */
    const val ICON = 324
    private fun iconFile(key: String) = File(File(ctx.filesDir, "icons").apply { mkdirs() },
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(12).joinToString("") { "%02x".format(it) } + ".webp")
    fun hasIcon(key: String) = map("icons").has(key)
    /** The picture, and whether it fills the icon shape (a photo) or has its own outline (from an icon pack). */
    fun icon(key: String): Pair<Bitmap, Boolean>? {
        val mode = map("icons").optString(key).ifEmpty { return null }
        return BitmapFactory.decodeFile(iconFile(key).path)?.let { it to (mode == "whole") }
    }
    fun setIcon(key: String, b: Bitmap?, whole: Boolean) {
        if (b == null) iconFile(key).delete()
        else iconFile(key).outputStream().use { b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it) }
        put("icons", key, if (b == null) null else if (whole) "whole" else "cut")
    }

    // endregion

    private class Pref<T : Any>(val def: T) : ReadWriteProperty<Any?, T> {
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = when (def) {
            is Boolean -> sp.getBoolean(property.name, def)
            is Int -> sp.getInt(property.name, def)
            else -> sp.getString(property.name, def as String)
        } as T

        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            sp.edit().apply {
                when (value) {
                    is Boolean -> putBoolean(property.name, value)
                    is Int -> putInt(property.name, value)
                    else -> putString(property.name, value as String)
                }
            }.apply()
            revision++
        }
    }

    var firstRunDone by Pref(false)
    var columns by Pref(5)
    var rows by Pref(7)
    var dockOn by Pref(true)
    var dockColumns by Pref(5)
    var drawerColumns by Pref(3)
    var allTab by Pref(false)
    var layoutLocked by Pref(false)
    var wallpaperAccent by Pref(false)
    var iconSize by Pref(62)
    var iconShape by Pref("Circle")
    var iconPack by Pref("")
    var themedIcons by Pref(false)
    var labelsHome by Pref(true)
    var labelsDrawer by Pref(true)
    var font by Pref("plex")
    var edgeLight by Pref(true)
    var blur by Pref(false)
    var immersive by Pref(false)
    var sort by Pref("Last used")
    val SORTS = listOf("Last used", "A to Z", "Most used", "Newest")
    var categoriesOn by Pref(true)
    var countLaunches by Pref(false)
    var searchContacts by Pref(false)
    var searchEngine by Pref("DuckDuckGo")
    var secureWindow by Pref(true)
    var badgeNumbers by Pref(false)
    /** Kept across restarts, so rebooting the phone is not a way out. */
    var guest by Pref(false)
    var cleanupDays by Pref(90)

    fun gesture(name: String): String = sp.getString("g_$name", GESTURES[name]) ?: "None"
    fun setGesture(name: String, action: String) { sp.edit().putString("g_$name", action).apply(); revision++ }

    val GESTURES = linkedMapOf(
        "Swipe up" to "App page", "Swipe down" to "Search", "Double tap" to "Lock screen",
        "Two-finger swipe up" to "Hidden apps", "Two-finger swipe down" to "Notifications",
        "Pinch in" to "Launcher settings", "Home button" to "None",
    )
    val ACTIONS = listOf("None", "App page", "Search", "Notifications", "Quick settings", "Lock screen",
        "Recent apps", "Hidden apps", "Guest mode", "Launcher settings", "Open an app…")

    private fun set(name: String): Set<String> = sp.getStringSet(name, emptySet())!!
    val hidden get() = set("hidden")
    val locked get() = set("locked")
    val guestApps get() = set("guestApps")
    fun setGuestApps(keys: Collection<String>) { sp.edit().putStringSet("guestApps", keys.toSet()).apply(); revision++ }
    fun toggle(name: String, key: String) {
        val s = set(name)
        sp.edit().putStringSet(name, if (key in s) s - key else s + key).apply()
        revision++
    }

    private fun map(name: String) = JSONObject(sp.getString(name, "{}")!!)
    private fun put(name: String, key: String, value: Any?) {
        sp.edit().putString(name, map(name).put(key, value).toString()).apply()
        revision++
    }

    fun rename(key: String) = map("renames").optString(key).ifEmpty { null }
    fun setRename(key: String, v: String?) = put("renames", key, v?.ifBlank { null })
    fun category(key: String) = map("cats").optString(key).ifEmpty { null }?.let { if (it == "Communication") "Contacts" else it }
    fun setCategory(key: String, v: String?) = put("cats", key, v)

    fun launches(): Map<String, Int> = map("launches").let { o -> o.keys().asSequence().associateWith { o.optInt(it) } }
    fun countLaunch(key: String) {
        if (!remembersUse) return
        countSince()
        val e = sp.edit().putString("opened", map("opened").put(key, System.currentTimeMillis()).toString())
        if (countLaunches) map("launches").let { e.putString("launches", it.put(key, it.optInt(key) + 1).toString()) }
        e.apply()
    }
    /** Whether the time each app was last opened is kept, on this phone only. */
    val remembersUse get() = countLaunches || sort == "Last used"
    /** Forgets whatever the current settings no longer need. */
    fun tidyUsage() {
        if (!remembersUse) clearLaunches() else if (!countLaunches) sp.edit().remove("launches").apply()
    }
    fun clearLaunches() = sp.edit().remove("launches").remove("opened").remove("countSince").apply()

    fun opened(): Map<String, Long> = map("opened").let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }
    /** When launch counting began, starting the clock now if it hasn't been yet. */
    fun countSince(): Long = sp.getLong("countSince", 0).takeIf { it > 0 }
        ?: System.currentTimeMillis().also { sp.edit().putLong("countSince", it).apply() }

    private val undoFile get() = File(ctx.filesDir, "before-import.json")
    val canUndo get() = undoFile.exists()
    fun keepUndo() = undoFile.writeText(export())
    fun undo(widgetAlive: (Int) -> Boolean) { import(undoFile.readText(), widgetAlive); undoFile.delete() }

    /** A plain JSON file the user saves wherever they choose. Usage records are left out. */
    fun export(): String {
        val prefs = JSONObject()
        for ((k, v) in sp.all) {
            if (k in PERSONAL) continue
            prefs.put(k, if (v is Set<*>) JSONArray(v) else v)
        }
        val icons = JSONObject()
        for (k in map("icons").keys()) iconFile(k).takeIf { it.exists() }?.let { icons.put(k, Base64.getEncoder().encodeToString(it.readBytes())) }
        fun json(id: String) = (if (id == homeId) layout else read(id)).toJson()
        return JSONObject().put("quiet", 1).put("settings", prefs).put("home", json(""))
            .put("homes", JSONObject().also { o -> homes().forEach { o.put(it.id, json(it.id)) } })
            .put("drawer", Layout(drawerItems).toJson()).put("pictures", icons).toString(2)
    }

    private const val AUTO = "auto"
    /** Never leaves the phone in a backup. */
    private val PERSONAL = setOf("launches", "opened", "countSince", "guest", "homeId", "manualHome", "manualAt")

    /** Parses everything before touching saved state, so a bad file changes nothing. */
    fun import(text: String, widgetAlive: (Int) -> Boolean) {
        val o = JSONObject(text)
        require(o.optInt("quiet") == 1) { "Not a Quiet Launcher backup" }
        fun ok(i: Item) = i.kind != Kind.WIDGET || widgetAlive(i.widgetId)
        fun parse(a: JSONArray) = Layout.fromJson(a).also { l ->
            for (i in l.items.toList()) for (c in i.children.toList()) if (!ok(c)) l.takeOut(i, c)
            l.items.removeAll { !ok(it) }
        }
        val home = parse(o.getJSONArray("home"))
        val extra = o.optJSONObject("homes")?.let { h -> h.keys().asSequence().associateWith { parse(h.getJSONArray(it)) } }.orEmpty()
        val known = JSONArray(o.getJSONObject("settings").optString("homesJson", "[]")).let { a -> List(a.length()) { Home.fromJson(a.getJSONObject(it)).id } }
        require(known.toSet() == extra.keys) { "Damaged backup" }
        val drawer = o.optJSONArray("drawer")?.let { Layout.fromJson(it).items } ?: mutableListOf()
        val pictures = o.optJSONObject("pictures")?.let { p -> p.keys().asSequence().associateWith { Base64.getDecoder().decode(p.getString(it)) } }.orEmpty()
        val prefs = o.getJSONObject("settings")
        val e = sp.edit().clear()
        for (k in prefs.keys()) if (k !in PERSONAL) when (val v = prefs.get(k)) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is String -> e.putString(k, v)
            is JSONArray -> e.putStringSet(k, (0 until v.length()).map { v.getString(it) }.toSet())
        }
        e.commit()
        ctx.filesDir.listFiles { f -> f.name.startsWith("home-") }?.forEach { it.delete() }
        File(ctx.filesDir, "icons").deleteRecursively()
        for ((k, b) in pictures) iconFile(k).writeBytes(b)
        for ((id, l) in extra) write(file(id), l)
        drawerItems = drawer; saveDrawer()
        layout = home
        layout.refit(columns, rows, dockColumns)
        saveLayout()
        pickHome()
        revision++
    }
}
