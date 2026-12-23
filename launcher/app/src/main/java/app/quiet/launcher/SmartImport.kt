package app.quiet.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Reads a Smart Launcher backup (.slbk: a zip with a database and a settings file).
 * Only the layout, categories and hidden apps are used. The backup also holds things like the last
 * weather location, contacts and a screenshot; those entries are skipped without being unpacked.
 */
class SmartImport private constructor(
    private val home: List<Item>, private val hidden: Set<String>, private val categories: Map<String, String>,
    private val grid: JSONObject?, private val drawer: JSONObject?, private val iconPack: String,
    /** Things that can't be moved, in words for the user. */
    val skipped: List<String>,
) {
    private fun count(k: Kind) = home.sumOf { i -> (if (i.kind == k) 1 else 0) + i.children.count { it.kind == k } }

    fun summary() = buildString {
        append("${count(Kind.APP)} apps on your home screen, ${categories.size} app categories, ${hidden.size} hidden apps")
        if (grid != null) append(", and your ${grid.optInt("columns")} × ${grid.optInt("rows")} grid")
        append(".")
        if (skipped.isNotEmpty()) append("\n\nCan't be moved:\n" + skipped.joinToString("\n") { "• $it" })
    }

    fun apply() {
        val e = Store.sp.edit()
        grid?.let {
            e.putInt("columns", it.optInt("columns", 5).coerceIn(3, 8)).putInt("rows", it.optInt("rows", 7).coerceIn(4, 12))
            e.putBoolean("labelsHome", it.optBoolean("hasLabel", true))
        }
        drawer?.let {
            e.putInt("drawerColumns", it.optInt("portraitColumns", 3).coerceIn(3, 7)).putBoolean("labelsDrawer", it.optBoolean("hasLabel", true))
        }
        // Smart Launcher has no separate dock: its bottom row is part of the grid.
        e.putBoolean("dockOn", false).putBoolean("firstRunDone", true).putString("iconPack", iconPack)
        e.putStringSet("hidden", Store.hidden + hidden)
        val cats = JSONObject(Store.sp.getString("cats", "{}")!!)
        for ((k, v) in categories) cats.put(k, v)
        e.putString("cats", cats.toString()).commit()
        Store.layout.items.clear()
        Store.layout.items += home
        Store.layout.refit(Store.columns, Store.rows, Store.dockColumns)
        Store.saveLayout()
        Store.revision++
    }

    companion object {
        private const val DB = "databases/ginlemon.flower.db"
        private const val PREFS = "shared_prefs/ginlemon.flowerfree.xml"
        private const val LIMIT = 48 * 1024 * 1024
        private val NAMES = mapOf("phone" to "Contacts", "internet" to "Internet", "games" to "Games",
            "media" to "Media", "utility" to "Utilities", "settings" to "Settings")

        fun read(c: Context, input: InputStream): SmartImport {
            var db: ByteArray? = null; var prefs: ByteArray? = null
            ZipInputStream(input).use { z ->
                while (true) when ((z.nextEntry ?: break).name) {
                    DB -> db = z.capped()
                    PREFS -> prefs = z.capped()
                }
            }
            val tmp = File(c.cacheDir, "slbk-import.db")
            try {
                tmp.writeBytes(requireNotNull(db) { "Not a Smart Launcher backup" })
                return SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READWRITE).use { parse(it, prefs) }
            } finally { SQLiteDatabase.deleteDatabase(tmp) }
        }

        private fun InputStream.capped(): ByteArray {
            val out = ByteArrayOutputStream(); val b = ByteArray(65536)
            while (true) { val n = read(b); if (n < 0) break; out.write(b, 0, n); require(out.size() <= LIMIT) { "File too large" } }
            return out.toByteArray()
        }

        private fun Cursor.str(n: String) = getColumnIndex(n).let { if (it < 0 || isNull(it)) null else getString(it) }
        private fun Cursor.num(n: String) = getColumnIndex(n).let { if (it < 0 || isNull(it)) null else getDouble(it).toInt() }
        private fun <T> SQLiteDatabase.rows(sql: String, f: (Cursor) -> T?): List<T> = rawQuery(sql, null).use { q ->
            buildList { while (q.moveToNext()) f(q)?.let(::add) }
        }

        /** Android user number to this launcher's profile serial. Null if that profile isn't visible to us. */
        private fun serial(user: Int): Long? =
            if (user <= 0) Apps.um.getSerialNumberForUser(Process.myUserHandle())
            else Apps.la.profiles.firstOrNull { it.hashCode() == user }?.let(Apps.um::getSerialNumberForUser)

        private fun key(cn: ComponentName, serial: Long) = "${cn.flattenToShortString()}#$serial"

        /** The exact app entry, or the same app under a different entry point. */
        private fun resolve(cn: ComponentName, serial: Long): String? {
            val k = key(cn, serial)
            return if (Apps[k] != null) k else Apps.all.firstOrNull { it.pkg == cn.packageName && it.serial == serial }?.key
        }

        private fun parse(db: SQLiteDatabase, prefs: ByteArray?): SmartImport {
            val skipped = mutableListOf<String>()

            class Act(val id: Int, val item: Item?, val label: String)
            val actions = db.rows("SELECT * FROM Action ORDER BY actionId") { q ->
                val id = q.num("idLaunchable") ?: return@rows null
                val label = q.str("label") ?: "App"
                val cn = q.str("intentUri")?.let { runCatching { Intent.parseUri(it, 0).component }.getOrNull() }
                val serial = serial(q.num("userId") ?: 0)
                val deep = q.str("deepShortcutId")
                val item = when {
                    cn == null || serial == null -> null
                    deep != null -> pin(cn.packageName, serial, deep)?.let { Item(Kind.SHORTCUT, it, title = label) }
                    else -> resolve(cn, serial)?.let { Item(Kind.APP, it) }
                }
                Act(id, item, if (deep != null) "$label (shortcut: add it again from the app that made it)" else label)
            }.groupBy { it.id }.mapValues { it.value.first() }

            val inFolder = db.rows("SELECT id, idParentFolderLaunchable p FROM Launchable WHERE idParentFolderLaunchable IS NOT NULL ORDER BY position") {
                it.num("p")!! to it.num("id")!!
            }.groupBy({ it.first }, { it.second })
            val widgets = db.rows("SELECT id, provider FROM Widget WHERE parentId IS NULL") { it.num("id")!! to (it.str("provider") ?: "") }.toMap()

            val home = db.rows("SELECT * FROM HomeItem ORDER BY screen, cellY, cellX") { q ->
                val launchable = q.num("idLaunchable"); val widget = q.num("idWidget")
                val item: Item? = if (launchable != null) {
                    val kids = inFolder[launchable].orEmpty().mapNotNull { k -> actions[k]?.item.also { if (it == null) actions[k]?.let { a -> skipped += a.label } } }
                    when {
                        kids.size > 1 -> Item(Kind.FOLDER, title = actions[launchable]?.label ?: "Folder", children = kids.toMutableList())
                        kids.size == 1 -> kids[0]
                        else -> actions[launchable]?.let { a -> a.item.also { if (it == null) skipped += a.label } }
                    }
                } else {
                    val p = widgets[widget] ?: ""
                    when {
                        p.endsWith(".ClockWidget") -> Item(Kind.CLOCK)
                        "SearchBar" in p -> Item(Kind.SEARCH)
                        else -> { skipped += "Widget: ${p.substringBefore('/').ifEmpty { "stack or built-in" }}"; null }
                    }
                }
                item?.apply {
                    page = q.num("screen") ?: 0
                    x = (q.num("cellX") ?: 0).coerceAtLeast(0); y = (q.num("cellY") ?: 0).coerceAtLeast(0)
                    w = (q.num("spanX") ?: 1).coerceAtLeast(1); h = (q.num("spanY") ?: 1).coerceAtLeast(1)
                }
            }
            // Pages may be numbered from anywhere; ours count from zero.
            val pages = home.map { it.page }.distinct().sorted()
            home.forEach { it.page = pages.indexOf(it.page) }

            val names = NAMES + db.rows("SELECT id, customLabel FROM Category") { q -> q.str("customLabel")?.takeIf { it.isNotBlank() }?.let { q.str("id")!! to it } }
            val hidden = mutableSetOf<String>(); val cats = mutableMapOf<String, String>()
            var unseen = 0
            db.rows("SELECT packageName, activityName, userId, categoryId, hidden FROM DrawerItem WHERE packageName IS NOT NULL AND activityName IS NOT NULL") { q ->
                val cn = ComponentName(q.str("packageName")!!, q.str("activityName")!!)
                val user = q.num("userId") ?: 0
                val isHidden = q.num("hidden") == 1
                val serial = serial(user)
                if (serial == null) { if (isHidden) unseen++; return@rows null }
                if (isHidden) hidden += key(cn, serial)
                if (user == 0 && Apps[key(cn, serial)] != null) (names[q.str("categoryId")] ?: q.str("categoryId"))?.let { cats[key(cn, serial)] = it }
            }
            if (unseen > 0) skipped += "$unseen hidden Private Space or work app${if (unseen > 1) "s" else ""} (make Quiet your default home app, then import again)"

            val text = prefs?.let(::strings).orEmpty()
            val profile = text["launcher_profile_#0"]?.let { runCatching { JSONObject(it) }.getOrNull() }
            val pack = Regex("icPk:([^;]*);").find(text["homeIconAppearanceKey"] ?: "")?.groupValues?.get(1).orEmpty()
            return SmartImport(home, hidden, cats, profile?.optJSONObject("gridUserSettings"), profile?.optJSONObject("drawerSettings"), pack, skipped)
        }

        /** Android lets a launcher pin only shortcuts it can already see, so this often fails. */
        private fun pin(pkg: String, serial: Long, id: String): String? = try {
            val key = "$pkg|$serial|$id"
            Apps.pin(key)
            key.takeIf { Apps.shortcut(it) != null }
        } catch (_: Exception) { null }

        /** The two layout settings we need, and nothing else from the file. */
        private fun strings(xml: ByteArray): Map<String, String> {
            val want = setOf("launcher_profile_#0", "homeIconAppearanceKey")
            val x = android.util.Xml.newPullParser().apply { setInput(xml.inputStream(), null) }
            return buildMap {
                while (x.next() != XmlPullParser.END_DOCUMENT)
                    if (x.eventType == XmlPullParser.START_TAG && x.name == "string") {
                        val n = x.getAttributeValue(null, "name")
                        if (n in want) put(n, x.nextText())
                    }
            }
        }
    }
}
