package app.quiet.launcher

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.MediaStore
import java.text.Collator
import java.util.concurrent.Executors

class AppEntry(val info: LauncherActivityInfo, val serial: Long, val profile: Profile, val icon: Bitmap, val autoCategory: String) {
    val cn: ComponentName = info.componentName
    val pkg: String = cn.packageName
    val user: UserHandle = info.user
    val key = "${cn.flattenToShortString()}#$serial"
    private val sysLabel = info.label.toString()
    val label get() = Store.rename(key) ?: sysLabel
    val category get() = when (profile) {
        Profile.PRIVATE -> "Private"
        Profile.WORK -> "Work"
        else -> Store.category(key) ?: autoCategory
    }
    val letter: Char get() = label.trim().firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() } ?: '#'
}

enum class Profile { MAIN, WORK, PRIVATE }

@SuppressLint("StaticFieldLeak")
object Apps {
    private lateinit var ctx: Context
    lateinit var la: LauncherApps
        private set
    lateinit var um: UserManager
        private set
    val io = Executors.newSingleThreadExecutor()
    val main = Handler(Looper.getMainLooper())

    var all: List<AppEntry> = emptyList()
        private set
    private var byKey: Map<String, AppEntry> = emptyMap()
    var loaded = false
        private set
    var onChange: (() -> Unit)? = null
    private var generation = 0

    fun init(c: Context) {
        ctx = c.applicationContext
        la = ctx.getSystemService(LauncherApps::class.java)
        um = ctx.getSystemService(UserManager::class.java)
        la.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(p: String, u: UserHandle) = reload(300)
            override fun onPackageAdded(p: String, u: UserHandle) = reload(300)
            override fun onPackageChanged(p: String, u: UserHandle) = reload(1000)
            override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload(300)
            override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = reload(300)
        }, main)
        // Work profile pausing, and Private Space locking itself (for example when the screen locks).
        ctx.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                // Drop locked apps at once instead of waiting for the reload.
                val shown = all.filter { !um.isQuietModeEnabled(it.user) }
                if (shown.size != all.size) { all = shown; byKey = shown.associateBy { it.key }; onChange?.invoke() }
                reload()
            }
        }, IntentFilter().apply {
            addAction("android.intent.action.PROFILE_AVAILABLE"); addAction("android.intent.action.PROFILE_UNAVAILABLE")
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE); addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
        }, Context.RECEIVER_NOT_EXPORTED)
        reload(0)
    }

    operator fun get(key: String) = byKey[key]
    fun visible() = all.filter { it.key !in Store.hidden }
    fun hidden() = all.filter { it.key in Store.hidden }

    private val reloadTask = Runnable { load() }
    fun reload(delay: Long = 0) { main.removeCallbacks(reloadTask); main.postDelayed(reloadTask, delay) }

    private fun load() {
        val gen = ++generation
        io.execute {
            val icons = Icons(ctx)
            val special = roles()
            val list = mutableListOf<AppEntry>()
            for (user in la.profiles) {
                val profile = profileOf(user)
                // A locked Private Space must leave no trace here.
                if (profile == Profile.PRIVATE && um.isQuietModeEnabled(user)) continue
                val serial = um.getSerialNumberForUser(user)
                for (a in la.getActivityList(null, user)) {
                    if (a.componentName.packageName == ctx.packageName) continue
                    try { list += AppEntry(a, serial, profile, icons.forApp(a, "${a.componentName.flattenToShortString()}#$serial"), categorize(a, special)) }
                    catch (_: Exception) { /* app vanished mid-load; the callback reloads */ }
                }
            }
            val sorted = order(list)
            main.post {
                if (gen != generation) return@post
                all = sorted
                byKey = sorted.associateBy { it.key }
                loaded = true
                onChange?.invoke()
            }
        }
    }

    private fun order(list: List<AppEntry>): List<AppEntry> {
        val collator = Collator.getInstance()
        val name = compareBy<AppEntry, String>(collator) { it.label }
        return list.sortedWith(when (Store.sort) {
            "Last used" -> { val at = Store.opened() + privateUse.toMap(); compareByDescending<AppEntry> { at[it.key] ?: 0L }.then(name) }
            "Most used" -> { val n = Store.launches(); compareByDescending<AppEntry> { n[it.key] ?: 0 }.then(name) }
            "Newest" -> compareByDescending { it.info.firstInstallTime }
            // '#' first, matching the letter index.
            else -> compareBy<AppEntry> { it.letter != '#' }.then(name)
        })
    }

    /** Private Space use is held in memory only, so nothing about those apps is written down. */
    private val privateUse = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun opened(a: AppEntry) {
        if (a.profile == Profile.PRIVATE) { if (Store.sort == "Last used") privateUse[a.key] = System.currentTimeMillis() }
        else Store.countLaunch(a.key)
        all = order(all)
    }

    /** For lists you look something up in. */
    fun byName(): List<AppEntry> = visible().sortedWith(compareBy(Collator.getInstance()) { it.label })

    private fun profileOf(user: UserHandle): Profile {
        if (user == Process.myUserHandle()) return Profile.MAIN
        if (Build.VERSION.SDK_INT >= 35 &&
            la.getLauncherUserInfo(user)?.userType == UserManager.USER_TYPE_PROFILE_PRIVATE) return Profile.PRIVATE
        return Profile.WORK
    }

    /** The Private Space profile, if this phone has one and we are the default home app. */
    fun privateSpace(): UserHandle? = la.profiles.firstOrNull { profileOf(it) == Profile.PRIVATE }

    private fun roles(): Map<String, String> {
        val out = HashMap<String, String>()
        fun add(cat: String, i: Intent) = ctx.packageManager.queryIntentActivities(i, 0)
            .forEach { out.putIfAbsent(it.activityInfo.packageName, cat) }
        fun app(c: String) = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, c)
        add("Contacts", Intent(Intent.ACTION_DIAL))
        add("Contacts", app(Intent.CATEGORY_APP_MESSAGING))
        add("Contacts", app(Intent.CATEGORY_APP_EMAIL))
        add("Contacts", app(Intent.CATEGORY_APP_CONTACTS))
        add("Internet", Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE))
        add("Media", app(Intent.CATEGORY_APP_MUSIC))
        add("Media", app(Intent.CATEGORY_APP_GALLERY))
        add("Media", Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        return out
    }

    private fun categorize(a: LauncherActivityInfo, roles: Map<String, String>): String {
        val p = a.componentName.packageName
        // Messaging and social apps often file themselves under video or photos.
        if (PEOPLE.any { it in p }) return "Contacts"
        return when (a.applicationInfo.category) {
            ApplicationInfo.CATEGORY_GAME -> "Games"
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> "Media"
            ApplicationInfo.CATEGORY_SOCIAL -> "Contacts"
            ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_MAPS -> "Internet"
            else -> roles[p] ?: guess(p)
        }
    }

    private val PEOPLE = listOf("musically", "instagram", "snapchat", "life360", "whatsapp", "telegram", "securesms", "facebook", "discord", "twitter")

    private val WORDS = listOf(
        "Games" to listOf("game", "chess", "puzzle", "supercell", "roblox", "minecraft"),
        "Contacts" to listOf("messag", "whatsapp", "telegram", "signal", "mail", ".gm", "discord", "slack", "teams", "zoom", "snapchat", "instagram", "facebook", "twitter", "reddit", "contacts", "dialer"),
        "Media" to listOf("music", "video", "photo", "camera", "gallery", "spotify", "netflix", "youtube", "disney", "hulu", "player", "podcast", "audible", "kindle", ".books"),
        "Settings" to listOf("com.android.settings", "com.android.vending", "tips", "safety", "supportapps"),
        "Internet" to listOf("browser", "chrome", "firefox", "news", "maps", "amazon", "ebay", "shop", "weather", "uber", "lyft", "bank", "wallet", "paypal"),
    )
    fun guess(pkg: String): String =
        WORDS.firstOrNull { (_, w) -> w.any { it in pkg.lowercase() } }?.first ?: "Utilities"

    val BASE_CATEGORIES = listOf("Contacts", "Internet", "Games", "Media", "Utilities", "Settings")

    /** The store, opened inside Private Space when [private] so installs land there. */
    fun openStore(c: Context, private: Boolean): Boolean = try {
        val user = privateSpace()
        if (private && user != null && Build.VERSION.SDK_INT >= 35) {
            la.getAppMarketActivityIntent(null, user)?.let { c.startIntentSender(it, null, 0, 0, 0); true } ?: false
        } else {
            c.startActivity(ctx.packageManager.getLaunchIntentForPackage("com.android.vending") ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        }
    } catch (_: Exception) { false }

    /** Long-press shortcuts. Android only answers when we are the default home app. */
    fun shortcuts(app: AppEntry): List<ShortcutInfo> = query(app.pkg, app.user, null,
        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        .filter { it.activity == null || it.activity == app.cn }.take(5)

    /** Every shortcut your main-profile apps offer, by app. */
    fun allShortcuts(): Map<AppEntry, List<ShortcutInfo>> {
        val found = query(null, Process.myUserHandle(), null, LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        val apps = visible().filter { it.profile == Profile.MAIN }.groupBy { it.pkg }
        return found.filter { it.isEnabled }.groupBy { s -> apps[s.`package`]?.let { l -> l.firstOrNull { it.cn == s.activity } ?: l.first() } }
            .mapNotNull { (a, s) -> a?.let { it to s } }.toMap()
    }

    private fun query(pkg: String?, user: UserHandle, ids: List<String>?, flags: Int): List<ShortcutInfo> = try {
        if (!la.hasShortcutHostPermission()) emptyList()
        else la.getShortcuts(LauncherApps.ShortcutQuery().setPackage(pkg).setQueryFlags(flags)
            .apply { if (ids != null) setShortcutIds(ids) }, user).orEmpty()
    } catch (_: Exception) { emptyList() }

    fun shortcutKey(s: ShortcutInfo) = "${s.`package`}|${um.getSerialNumberForUser(s.userHandle)}|${s.id}"
    fun shortcut(key: String): ShortcutInfo? {
        val (pkg, serial, id) = key.split("|", limit = 3)
        val user = um.getUserForSerialNumber(serial.toLong()) ?: return null
        return query(pkg, user, listOf(id), LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED).firstOrNull()
    }

    fun pin(key: String) {
        val (pkg, serial, id) = key.split("|", limit = 3)
        val user = um.getUserForSerialNumber(serial.toLong()) ?: return
        la.pinShortcuts(pkg, query(pkg, user, null, LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED).map { it.id } + id, user)
    }

    fun unpin(key: String) {
        val (pkg, serial, id) = key.split("|", limit = 3)
        val user = um.getUserForSerialNumber(serial.toLong()) ?: return
        val keep = query(pkg, user, null, LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED).map { it.id } - id
        try { la.pinShortcuts(pkg, keep, user) } catch (_: Exception) { }
    }
}
