package app.quiet.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.LauncherApps
import android.os.Bundle

/** Handles "Add to Home screen" from browsers and other apps, always with a confirmation. */
class PinShortcutActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val r = Apps.la.getPinItemRequest(intent)
        val s = r?.shortcutInfo
        if (r == null || s == null || r.requestType != LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) { finish(); return }
        val name = (s.shortLabel ?: s.longLabel ?: "Shortcut").toString()
        AlertDialog.Builder(this).setTitle("Add “$name” to home?")
            .setPositiveButton("Add") { _, _ ->
                if (r.isValid && r.accept()) {
                    Store.layout.placeAnywhere(Item(Kind.SHORTCUT, Apps.shortcutKey(s), title = name), 0, Store.columns, Store.rows)
                    Store.saveLayout(); Store.revision++
                }
            }
            .setNegativeButton("Cancel", null).setOnDismissListener { finish() }.show()
    }
}
