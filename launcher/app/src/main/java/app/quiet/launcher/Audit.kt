package app.quiet.launcher

import android.Manifest.permission as P
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.provider.Settings

/** Reads which sensitive permissions other apps hold. Worked out on the phone, and never saved. */
object Audit {
    class Topic(val name: String, val icon: Int, vararg val permissions: String)
    class Hit(val name: String, val pkg: String, val icon: Bitmap?, val note: String?)

    const val SCREEN = "Read your screen"
    const val NOTIFICATIONS = "Notifications"
    val TOPICS = listOf(
        Topic("Location", R.drawable.g_pin, P.ACCESS_FINE_LOCATION, P.ACCESS_COARSE_LOCATION),
        Topic("Microphone", R.drawable.g_mic, P.RECORD_AUDIO),
        Topic("Camera", R.drawable.g_camera, P.CAMERA),
        Topic("Contacts", R.drawable.g_person, P.READ_CONTACTS),
        Topic("Photos and videos", R.drawable.g_image, P.READ_MEDIA_IMAGES, P.READ_MEDIA_VIDEO),
        Topic("Texts", R.drawable.g_chat, P.READ_SMS, P.RECEIVE_SMS),
        Topic("Call history", R.drawable.g_phone, P.READ_CALL_LOG),
        Topic("Calendar", R.drawable.g_widget, P.READ_CALENDAR),
        Topic(NOTIFICATIONS, R.drawable.g_info),
        Topic(SCREEN, R.drawable.g_eye),
    )

    fun run(c: Context, withHidden: Boolean): Map<String, List<Hit>> {
        val pm = c.packageManager
        // Android only answers for our own profile, so Private Space and work apps can't be checked.
        val hidden = Apps.hidden().map { it.pkg }.toSet()
        val apps = Apps.all.filter { it.profile == Profile.MAIN && (withHidden || it.pkg !in hidden) }.distinctBy { it.pkg }
        val out = TOPICS.associate { it.name to mutableListOf<Hit>() }
        for (a in apps) {
            val info = try { pm.getPackageInfo(a.pkg, PackageManager.GET_PERMISSIONS) } catch (_: Exception) { continue }
            val has = granted(info)
            for (t in TOPICS) if (t.permissions.any { it in has })
                out.getValue(t.name) += Hit(a.label, a.pkg, a.icon, if (t.name == "Location") where(has) else null)
        }
        fun special(topic: String, setting: String) {
            val on = try { Settings.Secure.getString(c.contentResolver, setting) } catch (_: Exception) { null } ?: return
            for (p in on.split(':').mapNotNull { ComponentName.unflattenFromString(it)?.packageName }.distinct()) {
                if (p == c.packageName || (!withHidden && p in hidden)) continue
                val a = Apps.all.firstOrNull { it.pkg == p && it.profile == Profile.MAIN }
                out.getValue(topic) += Hit(a?.label ?: p, p, a?.icon, null)
            }
        }
        special(NOTIFICATIONS, "enabled_notification_listeners")
        special(SCREEN, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        // The most far-reaching access comes first.
        return out.mapValues { (_, v) -> v.sortedWith(compareBy({ it.note != ALWAYS }, { it.name.lowercase() })) }
    }

    fun granted(i: PackageInfo): Set<String> {
        val names = i.requestedPermissions ?: return emptySet()
        val flags = i.requestedPermissionsFlags ?: return emptySet()
        return names.filterIndexed { n, _ -> flags[n] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }.toSet()
    }

    const val ALWAYS = "All the time, even when closed"
    private fun where(has: Set<String>) = when {
        P.ACCESS_BACKGROUND_LOCATION in has -> ALWAYS
        P.ACCESS_FINE_LOCATION !in has -> "Approximate, while in use"
        else -> "While in use"
    }
}
