package app.quiet.launcher

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent

/** Per-app notification counts. In memory only: no text, title or sender is ever read. */
object Badges {
    var counts: Map<String, Int> = emptyMap()
        private set
    var onChange: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    fun of(app: AppEntry) = counts["${app.pkg}#${app.serial}"] ?: 0
    fun set(c: Map<String, Int>) = main.post { if (c != counts) { counts = c; onChange?.invoke() } }
}

class BadgeService : NotificationListenerService() {
    override fun onListenerConnected() = recount()
    override fun onListenerDisconnected() { Badges.set(emptyMap()) }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = recount()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = recount()

    private fun recount() {
        val active = try { activeNotifications } catch (_: Exception) { null } ?: return
        val um = getSystemService(android.os.UserManager::class.java)
        Badges.set(active
            .filter { !it.isOngoing && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .groupingBy { "${it.packageName}#${um.getSerialNumberForUser(it.user)}" }.eachCount())
    }
}

/** Only used for performGlobalAction. It subscribes to no events and cannot read windows. */
class GestureService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return false }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        private var instance: GestureService? = null
        fun run(action: Int) = instance?.performGlobalAction(action) ?: false
    }
}
