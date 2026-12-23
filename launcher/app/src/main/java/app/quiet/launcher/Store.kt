package app.quiet.launcher

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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

    companion object {
        const val DOCK = -1
        fun fromJson(o: JSONObject): Item {
            val item = Item(
                Kind.valueOf(o.getString("kind")), o.optString("key"), o.optInt("widgetId"),
                o.optString("title"), o.optInt("page"), o.optInt("x"), o.optInt("y"),
                o.optInt("w", 1).coerceAtLeast(1), o.optInt("h", 1).coerceAtLeast(1),
            )
            val a = o.optJSONArray("children") ?: JSONArray()
            for (i in 0 until a.length()) item.children += fromJson(a.getJSONObject(i))
            return item
        }
    }
}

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
        layout = try {
            Layout.fromJson(JSONArray(file.readText()))
        } catch (_: Exception) { Layout() }
    }

    private val file get() = File(ctx.filesDir, "home.json")

    fun saveLayout() {
        val tmp = File(ctx.filesDir, "home.json.tmp")
        tmp.writeText(layout.toJson().toString())
        tmp.renameTo(file)
    }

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
    var sort by Pref("A to Z")
    var categoriesOn by Pref(true)
    var countLaunches by Pref(false)
    var searchContacts by Pref(false)
    var searchEngine by Pref("DuckDuckGo")
    var secureWindow by Pref(true)
    var badgeNumbers by Pref(false)

    fun gesture(name: String): String = sp.getString("g_$name", GESTURES[name]) ?: "None"
    fun setGesture(name: String, action: String) { sp.edit().putString("g_$name", action).apply(); revision++ }

    val GESTURES = linkedMapOf(
        "Swipe up" to "App page", "Swipe down" to "Search", "Double tap" to "Lock screen",
        "Two-finger swipe up" to "Hidden apps", "Two-finger swipe down" to "Notifications",
        "Pinch in" to "Launcher settings", "Home button" to "None",
    )
    val ACTIONS = listOf("None", "App page", "Search", "Notifications", "Quick settings", "Lock screen",
        "Recent apps", "Hidden apps", "Launcher settings", "Open an app…")

    private fun set(name: String): Set<String> = sp.getStringSet(name, emptySet())!!
    val hidden get() = set("hidden")
    val locked get() = set("locked")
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
        if (!countLaunches) return
        val o = map("launches")
        sp.edit().putString("launches", o.put(key, o.optInt(key) + 1).toString()).apply()
    }
    fun clearLaunches() = sp.edit().remove("launches").apply()

    private val undoFile get() = File(ctx.filesDir, "before-import.json")
    val canUndo get() = undoFile.exists()
    fun keepUndo() = undoFile.writeText(export())
    fun undo(widgetAlive: (Int) -> Boolean) { import(undoFile.readText(), widgetAlive); undoFile.delete() }

    /** A plain JSON file the user saves wherever they choose. Launch counts are left out. */
    fun export(): String {
        val prefs = JSONObject()
        for ((k, v) in sp.all) {
            if (k == "launches") continue
            prefs.put(k, if (v is Set<*>) JSONArray(v) else v)
        }
        return JSONObject().put("quiet", 1).put("settings", prefs).put("home", layout.toJson()).toString(2)
    }

    /** Parses everything before touching saved state, so a bad file changes nothing. */
    fun import(text: String, widgetAlive: (Int) -> Boolean) {
        val o = JSONObject(text)
        require(o.optInt("quiet") == 1) { "Not a Quiet Launcher backup" }
        val home = Layout.fromJson(o.getJSONArray("home"))
        fun ok(i: Item) = i.kind != Kind.WIDGET || widgetAlive(i.widgetId)
        for (i in home.items.toList()) {
            for (c in i.children.toList()) if (!ok(c)) home.takeOut(i, c)
        }
        home.items.removeAll { !ok(it) }
        val prefs = o.getJSONObject("settings")
        val e = sp.edit().clear()
        for (k in prefs.keys()) when (val v = prefs.get(k)) {
            is Boolean -> e.putBoolean(k, v)
            is Int -> e.putInt(k, v)
            is String -> e.putString(k, v)
            is JSONArray -> e.putStringSet(k, (0 until v.length()).map { v.getString(it) }.toSet())
        }
        e.commit()
        layout = home
        layout.refit(columns, rows, dockColumns)
        saveLayout()
        revision++
    }
}
