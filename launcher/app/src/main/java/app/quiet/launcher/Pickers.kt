package app.quiet.launcher

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout

/** Tick any number of apps. */
fun Activity.pickApps(title: String, apps: List<AppEntry>, on: Set<String>, done: (List<String>) -> Unit) {
    val sorted = apps.sortedBy { it.label.lowercase() }
    val ticks = BooleanArray(sorted.size) { sorted[it].key in on }
    AlertDialog.Builder(this).setTitle(title)
        .setMultiChoiceItems(sorted.map { it.label }.toTypedArray(), ticks) { _, n, v -> ticks[n] = v }
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save") { _, _ -> done(sorted.filterIndexed { n, _ -> ticks[n] }.map { it.key }) }.show()
}

/** Pick an app, then one of its shortcuts. The chosen shortcut is pinned so it keeps working. */
fun Activity.pickShortcut(done: (key: String, name: String, app: AppEntry) -> Unit) {
    val byApp = Apps.allShortcuts()
    if (byApp.isEmpty()) return toast(if (Apps.la.hasShortcutHostPermission()) "None of your apps offer shortcuts" else "Set Quiet as your default home app first")
    val apps = byApp.keys.sortedBy { it.label.lowercase() }
    AlertDialog.Builder(this).setTitle("Shortcut from").setItems(apps.map { it.label }.toTypedArray()) { _, n ->
        val list = byApp.getValue(apps[n])
        val names = list.map { (it.shortLabel ?: it.longLabel ?: "Shortcut").toString() }
        AlertDialog.Builder(this).setTitle(apps[n].label).setItems(names.toTypedArray()) { _, k ->
            val key = Apps.shortcutKey(list[k])
            try { Apps.pin(key); done(key, names[k], apps[n]) } catch (_: Exception) { toast("Couldn't add that shortcut") }
        }.show()
    }.show()
}

/** Changes one icon: a photo, a symbol on a color, or anything from an installed icon pack. */
class IconPicker(private val a: Activity, private val key: String, private val photo: () -> Unit, private val done: () -> Unit) {
    fun show() {
        val acts = mutableListOf<Pair<String, () -> Unit>>("Photo" to photo, "Symbol" to ::symbols)
        for ((pkg, name) in Icons.packs(a)) acts += name to { pack(pkg, name) }
        if (Store.hasIcon(key)) acts += "Use the original icon" to { Store.setIcon(key, null, false); done() }
        AlertDialog.Builder(a).setTitle("Icon from").setItems(acts.map { it.first }.toTypedArray()) { _, n -> acts[n].second() }.show()
    }

    private fun save(b: Bitmap, whole: Boolean) { Store.setIcon(key, b, whole); done() }

    private fun grid(size: Int, items: () -> List<Drawable?>, pick: (Int) -> Unit) = GridView(a).apply {
        numColumns = 5; verticalSpacing = 6.dp; setPadding(12.dp, 8.dp, 12.dp, 8.dp)
        adapter = object : BaseAdapter() {
            override fun getCount() = items().size
            override fun getItem(p: Int) = p
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, v: View?, parent: ViewGroup) = ((v as? ImageView) ?: ImageView(a)).apply {
                setImageDrawable(items()[p]); setPadding(8.dp, 8.dp, 8.dp, 8.dp); layoutParams = ViewGroup.LayoutParams(-1, size.dp)
            }
        }
        setOnItemClickListener { _, _, n, _ -> pick(n) }
    }

    fun symbol(res: Int, color: Int): Bitmap = Bitmap.createBitmap(Store.ICON, Store.ICON, Bitmap.Config.ARGB_8888).also {
        val m = Store.ICON / 4
        val c = Canvas(it); c.drawColor(color)
        a.getDrawable(res)!!.mutate().apply { setTint(Color.WHITE); setBounds(m, m, Store.ICON - m, Store.ICON - m); draw(c) }
    }

    private fun symbols() {
        var color = COLORS[0]
        lateinit var d: AlertDialog
        var items = emptyList<Drawable?>()
        val g = grid(64, { items }) { d.dismiss(); save(symbol(SYMBOLS[it], color), true) }
        val row = LinearLayout(a).apply { gravity = Gravity.CENTER; setPadding(12.dp, 12.dp, 12.dp, 4.dp) }
        fun paint() {
            items = SYMBOLS.map { a.glyph(it, color) }
            for (n in COLORS.indices) row.getChildAt(n).apply { alpha = if (COLORS[n] == color) 1f else .4f; isSelected = COLORS[n] == color }
            (g.adapter as BaseAdapter).notifyDataSetChanged()
        }
        COLORS.forEachIndexed { n, c -> row.addView(View(a).apply {
            background = fill(c, 99); contentDescription = NAMES[n]; setOnClickListener { color = c; paint() }
        }, LinearLayout.LayoutParams(30.dp, 30.dp).apply { setMargins(4.dp, 0, 4.dp, 0) }) }
        paint()
        d = AlertDialog.Builder(a).setTitle("Symbol").setView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; addView(row); addView(g, LinearLayout.LayoutParams(-1, 380.dp))
        }).setNegativeButton("Cancel", null).show()
    }

    private fun pack(pkg: String, name: String) {
        val p = runCatching { Icons.Pack(a, pkg) }.getOrNull() ?: return a.toast("Couldn't read $name")
        var found = p.all
        lateinit var d: AlertDialog
        val g = GridView(a).apply {
            numColumns = 5; verticalSpacing = 6.dp; setPadding(12.dp, 8.dp, 12.dp, 8.dp)
            // Packs hold thousands of icons, so each is loaded only as it scrolls into view.
            adapter = object : BaseAdapter() {
                override fun getCount() = found.size
                override fun getItem(n: Int) = found[n]
                override fun getItemId(n: Int) = n.toLong()
                override fun getView(n: Int, v: View?, parent: ViewGroup) = ((v as? ImageView) ?: ImageView(a)).apply {
                    setImageDrawable(p.drawable(found[n])); contentDescription = found[n]; setPadding(6.dp, 6.dp, 6.dp, 6.dp); layoutParams = ViewGroup.LayoutParams(-1, 64.dp)
                }
            }
            setOnItemClickListener { _, _, n, _ ->
                p.drawable(found[n])?.let { i ->
                    d.dismiss()
                    save(Bitmap.createBitmap(Store.ICON, Store.ICON, Bitmap.Config.ARGB_8888).also { i.setBounds(0, 0, Store.ICON, Store.ICON); i.draw(Canvas(it)) }, false)
                }
            }
        }
        val find = EditText(a).apply {
            hint = "Find an icon"; isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { found = p.all.filter { "$s".trim().replace(' ', '_') in it }; (g.adapter as BaseAdapter).notifyDataSetChanged() }
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) = Unit
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
            })
        }
        d = AlertDialog.Builder(a).setTitle(name).setView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(find, LinearLayout.LayoutParams(-1, -2).apply { setMargins(20.dp, 4.dp, 20.dp, 4.dp) }); addView(g, LinearLayout.LayoutParams(-1, 380.dp))
        }).setNegativeButton("Cancel", null).show()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    companion object {
        val COLORS = listOf(0xFF2A8BFF, 0xFF21A67A, 0xFFE8590C, 0xFFD6336C, 0xFF7048E8, 0xFFE0A100, 0xFF495057, 0xFF111317).map { it.toInt() }
        private val NAMES = listOf("Blue", "Green", "Orange", "Pink", "Purple", "Yellow", "Gray", "Black")
        val SYMBOLS = listOf(R.drawable.g_phone, R.drawable.g_chat, R.drawable.g_mail, R.drawable.g_person, R.drawable.g_camera, R.drawable.g_image,
            R.drawable.g_media, R.drawable.g_globe, R.drawable.g_nodes, R.drawable.g_pin, R.drawable.g_game, R.drawable.g_store, R.drawable.g_work,
            R.drawable.g_home, R.drawable.g_folder, R.drawable.g_archive, R.drawable.g_tools, R.drawable.g_gear, R.drawable.g_shapes, R.drawable.g_clock,
            R.drawable.g_alarm, R.drawable.g_pencil, R.drawable.g_tag, R.drawable.g_lock, R.drawable.g_shield, R.drawable.g_eye, R.drawable.g_search,
            R.drawable.g_widget, R.drawable.g_mic, R.drawable.g_apps)
    }
}
