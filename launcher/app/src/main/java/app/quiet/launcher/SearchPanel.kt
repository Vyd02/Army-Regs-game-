package app.quiet.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** Search on the device. Nothing typed here leaves it unless the user taps a row that opens another app. */
@SuppressLint("ViewConstructor")
class SearchPanel(
    private val a: Activity, private val open: (AppEntry, View) -> Unit, private val hold: (AppEntry, View) -> Unit,
    private val start: (Intent) -> Unit, private val close: () -> Unit,
) : LinearLayout(a) {
    private val results = LinearLayout(a).apply { orientation = VERTICAL; gravity = Gravity.BOTTOM; setPadding(16.dp, 16.dp, 16.dp, 4.dp) }
    // Results sit on top of the search bar, best match closest to the thumb.
    private val scroll = ScrollView(a).apply {
        addView(results); isFillViewport = true
        results.setOnClickListener { close() }
        results.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { fullScroll(View.FOCUS_DOWN) } }
        isFocusable = false; descendantFocusability = FOCUS_BLOCK_DESCENDANTS
    }
    private val contacts = LinearLayout(a).apply { orientation = VERTICAL }
    private var best: AppEntry? = null
    private var token = 0

    private val field = EditText(a).apply {
        hint = "Search apps${if (Store.searchContacts) ", contacts" else ""} or calculate"
        setHintTextColor(Theme.dim); setTextColor(Theme.text); textSize = 18f; typeface = Theme.face
        background = fill(Theme.raised, 99); setPadding(20.dp, 17.dp, 20.dp, 17.dp)
        setCompoundDrawables(a.glyph(R.drawable.g_search, Theme.accent, 22), null, null, null); compoundDrawablePadding = 14.dp; isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // Ask the keyboard not to learn from launcher searches.
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = refresh()
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
        })
        setOnEditorActionListener { v, _, _ ->
            val q = v.text.toString().trim()
            val hit = best
            when {
                hit != null -> open(hit, v)
                q.isEmpty() -> close()
                Calc.eval(q) == null -> web(q)
            }
            true
        }
    }

    init {
        orientation = VERTICAL; gravity = Gravity.BOTTOM
        addView(scroll, LayoutParams(-1, 0, 1f))
        addView(field, LayoutParams(-1, -2).apply { setMargins(16.dp, 8.dp, 16.dp, 12.dp) })
        refresh()
    }

    fun focus() {
        field.requestFocus()
        field.post { a.window.insetsController?.show(WindowInsets.Type.ime()) }
    }

    fun refresh() {
        val q = field.text.toString().trim()
        val mine = ++token
        results.removeAllViews(); contacts.removeAllViews()
        val found = if (q.isEmpty()) {
            val n = Store.launches()
            // Without launch counting, offer the dock: useful, and records nothing.
            Apps.visible().filter { (n[it.key] ?: 0) > 0 && it.profile != Profile.PRIVATE }.sortedByDescending { n[it.key] }.take(5)
                .ifEmpty { Store.layout.on(Item.DOCK).sortedBy { it.x }.mapNotNull { Apps[it.key] }.filter { it.key !in Store.hidden }.take(5) }
        } else Apps.visible().mapNotNull { x -> score(x.label, q)?.let { it to x } }.sortedBy { it.first }.map { it.second }.take(10)
        best = if (q.isEmpty()) null else found.firstOrNull()

        if (q.isEmpty()) {
            if (found.isNotEmpty()) apps(found)
            return
        }
        val sum = Calc.eval(q)
        if (sum != null) best = null
        handoff(q)
        results.addView(contacts)
        if (Store.searchContacts && q.length >= 2 && a.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
            Apps.io.execute {
                val c = contacts(q)
                post { if (mine == token) for ((name, uri) in c) row(name, "Contact", into = contacts) { start(Intent(Intent.ACTION_VIEW, uri)) } }
            }
        if (found.isNotEmpty()) apps(found)
        if (sum != null) row(sum, "Tap to copy", 28f) {
            a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Result", sum))
        }
    }

    /** These leave the launcher, so they are labeled as such and never run on their own. */
    private fun handoff(q: String) {
        results.addView(a.text("Search in another app", 14f, Theme.dim).apply { typeface = Theme.weight(500); setPadding(8.dp, 0, 0, 10.dp) })
        val line = LinearLayout(a)
        fun pill(name: String, icon: Int, act: () -> Unit) = line.addView(LinearLayout(a).apply {
            orientation = VERTICAL; gravity = Gravity.CENTER; setPadding(4.dp, 14.dp, 4.dp, 12.dp)
            background = ripple(Theme.raised, 24); setOnClickListener { act() }
            addView(android.widget.ImageView(a).apply { setImageDrawable(a.glyph(icon, Theme.accent)) }, LayoutParams(24.dp, 24.dp))
            addView(a.text(name, 14f).apply { typeface = Theme.weight(500); gravity = Gravity.CENTER; setPadding(0, 6.dp, 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LayoutParams(0, -2, 1f).apply { if (line.childCount > 0) marginStart = 8.dp })
        pill(Store.searchEngine, R.drawable.g_globe) { web(q) }
        pill("Play Store", R.drawable.g_store) { start(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?c=apps&q=" + Uri.encode(q)))) }
        pill("Maps", R.drawable.g_pin) { start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q)))) }
        results.addView(line, LayoutParams(-1, -2).apply { bottomMargin = 18.dp })
    }

    private fun web(q: String) = start(Intent(Intent.ACTION_VIEW, Uri.parse(ENGINES.getValue(Store.searchEngine) + Uri.encode(q))))

    private fun apps(list: List<AppEntry>) {
        val g = GridLayout(a).apply { columnCount = 5 }
        val w = (resources.displayMetrics.widthPixels - 32.dp) / 5
        for (x in list) g.addView(IconView(a).apply {
            icon(x.icon, x.label, true, Theme.text, Badges.of(x), x.profile == Profile.PRIVATE)
            setOnClickListener { open(x, this) }
            setOnLongClickListener { hold(x, this); true }
        }, GridLayout.LayoutParams().apply { width = w; height = (Store.iconSize + 40).dp })
        results.addView(g)
    }

    private fun row(title: String, sub: String, size: Float = 16f, into: LinearLayout = results, act: () -> Unit) {
        into.addView(LinearLayout(a).apply {
            orientation = VERTICAL; background = ripple(Theme.raised, 24); setPadding(20.dp, 13.dp, 20.dp, 13.dp)
            addView(a.text(title, size).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(a.text(sub, 13.5f, Theme.dim))
            setOnClickListener { act() }
        }, LayoutParams(-1, -2).apply { topMargin = 8.dp })
    }

    private fun contacts(q: String): List<Pair<String, Uri>> = try {
        val out = mutableListOf<Pair<String, Uri>>()
        a.contentResolver.query(
            Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_FILTER_URI, Uri.encode(q)),
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.LOOKUP_KEY, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            null, null, null)?.use {
            while (it.moveToNext() && out.size < 4)
                out += (it.getString(2) ?: continue) to ContactsContract.Contacts.getLookupUri(it.getLong(0), it.getString(1))
        }
        out
    } catch (_: Exception) { emptyList() }

    companion object {
        val ENGINES = linkedMapOf(
            "DuckDuckGo" to "https://duckduckgo.com/?q=", "Startpage" to "https://www.startpage.com/do/search?q=",
            "Brave" to "https://search.brave.com/search?q=", "Google" to "https://www.google.com/search?q=",
        )

        /** Lower is better: prefix, word start, initials, substring. Null means no match. */
        fun score(label: String, query: String): Int? {
            val l = label.lowercase(); val q = query.lowercase()
            val words = l.split(' ', '-', '.', '_').filter { it.isNotEmpty() }
            return when {
                l == q -> 0
                l.startsWith(q) -> 1
                words.any { it.startsWith(q) } -> 2
                words.joinToString("") { it.take(1) }.startsWith(q) -> 3
                q in l -> 4
                else -> null
            }
        }
    }
}
