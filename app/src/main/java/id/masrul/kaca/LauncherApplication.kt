package id.masrul.kaca

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator

data class AppInfo(
    val key: String,          // "paket/kelas"
    val packageName: String,
    val className: String,
    val originalLabel: String,
)

class LauncherApplication : Application() {
    lateinit var state: LauncherState
        private set

    override fun onCreate() {
        super.onCreate()
        state = LauncherState(this)
    }
}

val Context.launcherState: LauncherState
    get() = (applicationContext as LauncherApplication).state

/** Pusat state launcher: daftar aplikasi, pengaturan, icon pack. */
class LauncherState(val context: Context) {
    val prefs = Prefs(context)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val iconCache = IconCache(context, this)
    val wallpaperStore = WallpaperStore(context)

    var apps by mutableStateOf<List<AppInfo>>(emptyList())
        private set
    var iconPack by mutableStateOf<IconPack?>(null)
        private set
    var iconPackLoading by mutableStateOf(false)
        private set

    val widgetHost = KacaWidgetHost(context)
    val awm: AppWidgetManager = AppWidgetManager.getInstance(context)
    /** Naik setiap kali ada widget yang selesai di-bind, supaya UI refresh. */
    var widgetTick by mutableStateOf(0)
    /** Widget yang sedang menunggu bind/konfigurasi (id appWidget). */
    val pendingWidgets = HashSet<Int>()
    /** Diisi MainActivity: minta bind+konfigurasi widget (id, provider). */
    var widgetRequest: ((Int, ComponentName) -> Unit)? = null

    private val pm: PackageManager = context.packageManager
    private val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps

    init {
        reloadApps()
        loadIconPack(prefs.iconPack)
        launcherApps.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) = reloadApps()
            override fun onPackageAdded(packageName: String?, user: UserHandle?) = reloadApps()
            override fun onPackageChanged(packageName: String?, user: UserHandle?) {
                iconCache.clear(); reloadApps()
                if (packageName == prefs.iconPack) loadIconPack(packageName)
            }
            override fun onPackagesAvailable(p: Array<out String>?, u: UserHandle?, r: Boolean) = reloadApps()
            override fun onPackagesUnavailable(p: Array<out String>?, u: UserHandle?, r: Boolean) = reloadApps()
        }, Handler(Looper.getMainLooper()))
    }

    fun label(app: AppInfo): String = prefs.customLabels[app.key] ?: app.originalLabel

    fun appByKey(key: String): AppInfo? = apps.firstOrNull { it.key == key }

    fun reloadApps() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val collator = Collator.getInstance()
                pm.queryIntentActivities(intent, 0)
                    .filter { it.activityInfo.packageName != context.packageName }
                    .map {
                        val ai = it.activityInfo
                        AppInfo(
                            key = "${ai.packageName}/${ai.name}",
                            packageName = ai.packageName,
                            className = ai.name,
                            originalLabel = it.loadLabel(pm).toString(),
                        )
                    }
                    .distinctBy { it.key }
                    .sortedWith { a, b -> collator.compare(a.originalLabel, b.originalLabel) }
            }
            apps = list
            if (!prefs.initialized && list.isNotEmpty()) setupDefaults(list)
            // Buang aplikasi yang sudah di-uninstall dari home/dock
            val keys = list.map { it.key }.toSet()
            var changed = prefs.home.removeAll { !isSpecialKey(it) && it !in keys }
            changed = prefs.dock.removeAll { it !in keys } or changed
            for (id in prefs.folderApps.keys.toList()) {
                val cur = prefs.folderApps[id] ?: continue
                val next = cur.filter { it in keys }
                if (next.size != cur.size) { prefs.folderApps[id] = next; changed = true }
            }
            if (changed) prefs.saveLists()
        }
    }

    private fun setupDefaults(list: List<AppInfo>) {
        fun forIntent(i: Intent): AppInfo? {
            val pkg = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                ?: return null
            return list.firstOrNull { it.packageName == pkg }
        }
        val dockApps = listOfNotNull(
            forIntent(Intent(Intent.ACTION_DIAL)),
            forIntent(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))),
            forIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))),
            forIntent(Intent(MediaStore.ACTION_IMAGE_CAPTURE)),
        ).distinctBy { it.key }
        prefs.dock.clear(); prefs.dock.addAll(dockApps.map { it.key })

        val preferred = listOf(
            "com.whatsapp", "com.google.android.youtube", "com.google.android.gm",
            "com.google.android.apps.maps", "com.google.android.apps.photos",
            "com.android.vending", "com.instagram.android", "org.telegram.messenger",
            "com.google.android.calendar", "com.android.settings", "com.google.android.deskclock",
            "com.spotify.music",
        )
        val homeApps = preferred.mapNotNull { p -> list.firstOrNull { it.packageName == p } }
            .filter { it.key !in prefs.dock }
            .ifEmpty { list.take(8) }
        prefs.home.clear(); prefs.home.addAll(homeApps.map { it.key })
        prefs.saveLists()
        prefs.initialized = true
    }

    fun loadIconPack(pkg: String) {
        if (pkg.isBlank()) { iconPack = null; iconCache.clear(); return }
        iconPackLoading = true
        scope.launch {
            val pack = withContext(Dispatchers.IO) { runCatching { IconPack.load(context, pkg) }.getOrNull() }
            iconPack = pack
            iconPackLoading = false
            iconCache.clear()
        }
    }

    fun setIconPack(pkg: String) {
        prefs.iconPack = pkg
        loadIconPack(pkg)
    }

    // ---------------- aksi aplikasi
    fun launch(app: AppInfo, ctx: Context = context) {
        try {
            val i = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(app.packageName, app.className))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            ctx.startActivity(i)
        } catch (e: Exception) {
            reloadApps()
        }
    }

    fun openAppInfo(app: AppInfo, ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    @Suppress("DEPRECATION")
    fun uninstall(app: AppInfo, ctx: Context) {
        ctx.startActivity(
            Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:${app.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    // ---------------- edit home/dock
    fun addToHome(key: String) {
        if (key !in prefs.home) { prefs.home.add(key); prefs.saveLists() }
    }
    fun removeFromHome(key: String) { prefs.home.remove(key); prefs.saveLists() }
    fun addToDock(key: String) {
        if (key in prefs.dock) return
        prefs.dock.add(key)
        prefs.saveLists()
    }
    fun removeFromDock(key: String) { prefs.dock.remove(key); prefs.saveLists() }
    fun moveInList(list: MutableList<String>, from: Int, to: Int) {
        if (from !in list.indices) return
        val t = to.coerceIn(0, list.lastIndex)
        if (from == t) return
        val item = list.removeAt(from)
        list.add(t, item)
        prefs.saveLists()
    }
    fun setHidden(key: String, hide: Boolean) {
        if (hide) { if (key !in prefs.hidden) prefs.hidden.add(key) } else prefs.hidden.remove(key)
        prefs.saveLists()
    }
    fun rename(key: String, label: String?) {
        if (label.isNullOrBlank()) prefs.customLabels.remove(key) else prefs.customLabels[key] = label.trim()
        prefs.saveLists()
    }
    fun setCustomIcon(key: String, value: String?) {
        if (value == null) prefs.customIcons.remove(key) else prefs.customIcons[key] = value
        prefs.saveLists()
        iconCache.clear()
    }

    // ---------------- folder
    fun spanOf(key: String): Pair<Int, Int> {
        val v = prefs.widgetSpans[key] ?: return 1 to 1
        val p = v.split("x")
        return (p.getOrNull(0)?.toIntOrNull() ?: 1) to (p.getOrNull(1)?.toIntOrNull() ?: 1)
    }

    fun homeLayout(): List<Placed> = layoutHome(prefs.home.toList(), prefs.homeColumns, prefs.homeRows, this::spanOf)

    private fun newFolderId() = java.lang.Long.toString(System.nanoTime(), 36)

    /** Buat folder dari app [key] yang ada di home (menggantikan posisinya). */
    fun createFolderFrom(key: String, name: String = "Folder") {
        val idx = prefs.home.indexOf(key)
        val id = newFolderId()
        prefs.folderNames[id] = name
        prefs.folderApps[id] = listOf(key)
        if (idx >= 0) prefs.home[idx] = FOLDER_PREFIX + id else prefs.home.add(FOLDER_PREFIX + id)
        prefs.saveLists()
    }

    fun addToFolder(id: String, key: String) {
        val cur = prefs.folderApps[id] ?: return
        if (key in cur) return
        prefs.folderApps[id] = cur + key
        prefs.home.remove(key)
        prefs.saveLists()
    }

    fun removeFromFolder(id: String, key: String) {
        val cur = prefs.folderApps[id] ?: return
        prefs.folderApps[id] = cur - key
        if (key !in prefs.home) prefs.home.add(key)
        prefs.saveLists()
    }

    fun renameFolder(id: String, name: String) {
        prefs.folderNames[id] = name.trim().ifBlank { "Folder" }
        prefs.saveLists()
    }

    /** Bubarkan folder: isinya kembali ke home di posisi folder. */
    fun dissolveFolder(id: String) {
        val idx = prefs.home.indexOf(FOLDER_PREFIX + id)
        val apps = (prefs.folderApps[id] ?: emptyList()).filter { it !in prefs.home }
        if (idx >= 0) { prefs.home.removeAt(idx); prefs.home.addAll(idx, apps) } else prefs.home.addAll(apps)
        prefs.folderApps.remove(id); prefs.folderNames.remove(id)
        prefs.saveLists()
    }

    // ---------------- widget
    /** Alokasikan id widget, taruh di home pada [at] (atau akhir), lalu minta bind. */
    fun addWidget(provider: ComponentName, sx: Int, sy: Int, at: Int = -1): Boolean {
        val req = widgetRequest ?: return false
        val id = widgetHost.allocateAppWidgetId()
        val key = WIDGET_PREFIX + id
        prefs.widgetSpans[key] = "${sx.coerceAtLeast(1)}x${sy.coerceAtLeast(1)}"
        if (at in 0..prefs.home.size) prefs.home.add(at, key) else prefs.home.add(key)
        pendingWidgets.add(id)
        prefs.saveLists()
        req(id, provider)
        return true
    }

    fun widgetBound() { widgetTick++ }

    fun removeWidget(key: String) {
        val id = widgetId(key)
        if (id >= 0) { runCatching { widgetHost.deleteAppWidgetId(id) }; pendingWidgets.remove(id) }
        prefs.home.remove(key); prefs.widgetSpans.remove(key)
        prefs.saveLists()
        widgetTick++
    }

    fun setWidgetSpan(key: String, sx: Int, sy: Int) {
        prefs.widgetSpans[key] = "${sx.coerceAtLeast(1)}x${sy.coerceAtLeast(1)}"
        prefs.saveLists()
    }

    /** Ukuran default (kolom, baris) untuk widget baru. */
    fun defaultSpan(info: android.appwidget.AppWidgetProviderInfo): Pair<Int, Int> {
        val d = context.resources.displayMetrics.density
        val cw = context.resources.displayMetrics.widthPixels / d / prefs.homeColumns
        val ch = context.resources.displayMetrics.heightPixels / d * 0.55f / prefs.homeRows
        val w = Math.ceil((info.minWidth / cw).toDouble()).toInt()
        val h = Math.ceil((info.minHeight / ch).toDouble()).toInt()
        return w.coerceIn(1, prefs.homeColumns) to h.coerceIn(1, prefs.homeRows)
    }

    // ---------------- import dari launcher lain
    /**
     * Terapkan hasil parse launcher lama: ganti susunan home/dock, buat folder, bind widget.
     * Dipanggil di main thread.
     */
    fun applyImport(data: LauncherImport.Parsed): LauncherImport.Result {
        val keys = apps.map { it.key }.toSet()
        fun resolve(c: ComponentName?): AppInfo? {
            if (c == null) return null
            val k = "${c.packageName}/${c.className}"
            if (k in keys) return appByKey(k)
            return apps.firstOrNull { it.packageName == c.packageName }
        }
        var nApps = 0; var nFolders = 0; var nWidgets = 0; var nWidgetsSkipped = 0; var nSkipped = 0
        val seen = HashSet<String>()
        val canBind = widgetRequest != null

        // bersihkan widget lama
        prefs.home.filter(::isWidgetKey).forEach { removeWidget(it) }
        prefs.folderApps.clear(); prefs.folderNames.clear()
        prefs.home.clear(); prefs.dock.clear()

        // dock
        data.hotseat.forEach { it ->
            val a = resolve(it.component)
            if (a != null && seen.add(a.key)) { prefs.dock.add(a.key); nApps++ } else nSkipped++
        }
        if (prefs.dock.isNotEmpty()) { prefs.dockCount = prefs.dock.size.coerceIn(2, 6); prefs.showDock = true }

        val widgetJobs = ArrayList<Triple<ComponentName, Int, Int>>() // provider, sx, sy (+ posisi lewat index)
        val widgetAt = ArrayList<Int>()
        for (it in data.desktop) {
            when (it.type) {
                0, 1, 6 -> {
                    val a = resolve(it.component)
                    if (a != null && seen.add(a.key)) {
                        prefs.home.add(a.key); nApps++
                        val t = it.title
                        if (!t.isNullOrBlank() && t != a.originalLabel) prefs.customLabels[a.key] = t
                    } else nSkipped++
                }
                2 -> {
                    val kids = data.folderChildren[it.id].orEmpty().mapNotNull { c ->
                        resolve(c.component)?.takeIf { a -> seen.add(a.key) }
                    }
                    if (kids.isNotEmpty()) {
                        val id = newFolderId() + nFolders
                        prefs.folderNames[id] = it.title?.takeIf { t -> t.isNotBlank() } ?: "Folder"
                        prefs.folderApps[id] = kids.map { a -> a.key }
                        prefs.home.add(FOLDER_PREFIX + id)
                        nFolders++; nApps += kids.size
                    }
                }
                4 -> {
                    val prov = it.widgetProvider
                    val ok = canBind && prov != null && awm.installedProviders.any { p -> p.provider == prov }
                    if (ok) {
                        widgetJobs.add(Triple(prov!!, it.spanX.coerceIn(1, prefs.homeColumns), it.spanY.coerceIn(1, prefs.homeRows)))
                        widgetAt.add(prefs.home.size) // sisipkan di posisi ini (placeholder dibuat di bawah)
                        prefs.home.add("") // penanda posisi, diganti widget:<id>
                        nWidgets++
                    } else nWidgetsSkipped++
                }
                else -> nSkipped++
            }
        }
        // ganti penanda posisi dengan widget sungguhan
        widgetJobs.forEachIndexed { i, (prov, sx, sy) ->
            val at = widgetAt[i]
            val id = widgetHost.allocateAppWidgetId()
            val key = WIDGET_PREFIX + id
            prefs.widgetSpans[key] = "${sx}x$sy"
            prefs.home[at] = key
            pendingWidgets.add(id)
            widgetRequest?.invoke(id, prov)
        }

        var pack: String? = null
        if (data.iconPack != null && IconPack.installed(context).any { it.packageName == data.iconPack }) {
            setIconPack(data.iconPack); pack = data.iconPack
        }
        prefs.initialized = true
        prefs.saveLists()
        iconCache.clear()
        return LauncherImport.Result(nApps, nFolders, nWidgets, nWidgetsSkipped, nSkipped, pack)
    }
}
