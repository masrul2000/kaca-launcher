package id.masrul.kaca

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Import susunan home dari launcher sebelumnya (ikon/app, folder, widget, dock, nama kustom, icon pack).
 *
 * Dua jalur:
 *  1. Langsung dari ContentProvider "favorites" milik launcher lama (jika izinnya diberikan sistem).
 *  2. Dari file backup (.novabackup / .lawnchairbackup / ZIP berisi launcher.db, atau file .db mentah).
 */
object LauncherImport {
    data class Item(
        val id: Long, val type: Int, val container: Int, val screen: Int,
        val cellX: Int, val cellY: Int, val spanX: Int, val spanY: Int, val rank: Int,
        val title: String?, val component: ComponentName?, val widgetProvider: ComponentName?,
    )

    data class Parsed(
        val desktop: List<Item>,
        val hotseat: List<Item>,
        val folderChildren: Map<Long, List<Item>>,
        val iconPack: String?,
    )

    data class Result(
        val apps: Int, val folders: Int, val widgets: Int,
        val widgetsSkipped: Int, val skipped: Int, val iconPack: String?,
    )

    data class Source(val label: String, val authority: String, val count: Int)

    private val KNOWN_AUTHORITIES = listOf(
        "com.android.launcher3.settings",
        "com.android.launcher2.settings",
        "com.android.launcher.settings",
        "com.google.android.apps.nexuslauncher.settings",
        "com.google.android.launcher.settings",
        "com.teslacoilsw.launcher.settings",
        "com.sec.android.app.launcher.settings",
        "com.miui.home.launcher.settings",
        "com.huawei.android.launcher.settings",
        "net.oneplus.launcher.settings",
        "com.oppo.launcher.settings",
        "com.transsion.hilauncher.settings",
        "app.lawnchair.settings",
        "ch.deletescape.lawnchair.settings",
        "ch.deletescape.lawnchair.plah.settings",
        "com.microsoft.launcher.settings",
        "com.actionlauncher.playstore.settings",
    )

    /** Cari launcher lama yang bisa dibaca langsung. Jalankan di thread IO. */
    fun findSources(ctx: Context): List<Source> {
        val pm = ctx.packageManager
        val auths = LinkedHashSet<String>(KNOWN_AUTHORITIES)
        runCatching {
            @Suppress("DEPRECATION")
            pm.queryContentProviders(null, 0, 0).forEach { p ->
                val a = p.authority ?: return@forEach
                val perm = p.readPermission.orEmpty()
                if (perm.contains("READ_SETTINGS", true) || a.endsWith(".settings")) {
                    a.split(";").forEach { s -> if (s.endsWith(".settings")) auths.add(s) }
                }
            }
        }
        val out = ArrayList<Source>()
        for (a in auths) {
            if (a.startsWith(ctx.packageName)) continue
            val n = runCatching { queryProvider(ctx, a) { it.count } }.getOrNull() ?: continue
            if (n <= 0) continue
            val label = runCatching {
                val pkg = pm.resolveContentProvider(a, 0)?.packageName ?: a
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(a)
            out.add(Source(label, a, n))
        }
        return out
    }

    private fun <T> queryProvider(ctx: Context, authority: String, block: (Cursor) -> T): T? {
        val c = try {
            ctx.contentResolver.query(Uri.parse("content://$authority/favorites"), null, null, null, null)
        } catch (e: Exception) { null } ?: return null
        return c.use(block)
    }

    fun fromProvider(ctx: Context, authority: String): Parsed? =
        queryProvider(ctx, authority) { parseCursor(it, null) }

    /** Baca file backup / db yang dipilih pengguna. Jalankan di thread IO. */
    fun fromFile(ctx: Context, uri: Uri): Parsed? {
        val dir = File(ctx.cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        val dbFile = File(dir, "launcher.db")
        var packFromPrefs: String? = null
        val input = ctx.contentResolver.openInputStream(uri) ?: return null
        val buf = java.io.BufferedInputStream(input)
        buf.mark(4)
        val magic = ByteArray(2)
        val n = buf.read(magic)
        buf.reset()
        val isZip = n == 2 && magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte()
        buf.use {
            if (isZip) {
                var gotDb = false
                val installed = IconPack.installed(ctx).map { it.packageName }.toSet()
                ZipInputStream(buf).use { z ->
                    var total = 0L
                    while (true) {
                        val e = z.nextEntry ?: break
                        val name = e.name.lowercase()
                        if (e.isDirectory) continue
                        if (name.endsWith(".db") && !gotDb && (name.contains("launcher") || !name.contains("/"))) {
                            dbFile.outputStream().use { o -> total += z.copyTo(o) }
                            gotDb = true
                        } else if (name.endsWith(".xml") && packFromPrefs == null) {
                            val text = z.readBytes().toString(Charsets.UTF_8)
                            packFromPrefs = findIconPack(text, installed)
                        }
                        if (total > 300L * 1024 * 1024) return null
                    }
                }
                if (!gotDb) return null
            } else {
                dbFile.outputStream().use { o -> buf.copyTo(o) }
            }
        }
        return try {
            val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
            db.use { d ->
                d.query("favorites", null, null, null, null, null, null).use { parseCursor(it, packFromPrefs) }
            }
        } catch (e: Exception) {
            null
        } finally {
            dir.deleteRecursively()
        }
    }

    private val PACK_REGEX = Regex("""name="[^"]*icon_?pack[^"]*"[^>]*>([^<]+)<""", RegexOption.IGNORE_CASE)
    private val PACK_ATTR_REGEX = Regex("""name="[^"]*icon_?pack[^"]*"\s+value="([^"]+)"""", RegexOption.IGNORE_CASE)

    private fun findIconPack(xml: String, installed: Set<String>): String? {
        val cands = PACK_REGEX.findAll(xml).map { it.groupValues[1].trim() } +
            PACK_ATTR_REGEX.findAll(xml).map { it.groupValues[1].trim() }
        return cands.firstOrNull { it in installed }
    }

    private fun parseCursor(c: Cursor, iconPack: String?): Parsed {
        fun col(n: String) = c.getColumnIndex(n)
        val iId = col("_id"); val iTitle = col("title"); val iIntent = col("intent")
        val iCont = col("container"); val iScreen = col("screen")
        val iCx = col("cellX"); val iCy = col("cellY"); val iSx = col("spanX"); val iSy = col("spanY")
        val iType = col("itemType"); val iProv = col("appWidgetProvider"); val iRank = col("rank")
        val iProfile = col("profileId")
        fun int(i: Int, def: Int) = if (i >= 0 && !c.isNull(i)) runCatching { c.getInt(i) }.getOrDefault(def) else def
        fun str(i: Int): String? = if (i >= 0 && !c.isNull(i)) runCatching { c.getString(i) }.getOrNull() else null

        val desktop = ArrayList<Item>()
        val hotseat = ArrayList<Item>()
        val kids = HashMap<Long, MutableList<Item>>()
        while (c.moveToNext()) {
            if (iProfile >= 0 && int(iProfile, 0) != 0) continue // profil kerja/klon
            val comp = str(iIntent)?.let { s ->
                runCatching {
                    val it = Intent.parseUri(s, 0)
                    it.component ?: it.`package`?.let { p -> ComponentName(p, "") }
                }.getOrNull()
            }
            val prov = str(iProv)?.let { runCatching { ComponentName.unflattenFromString(it) }.getOrNull() }
            val item = Item(
                id = if (iId >= 0) c.getLong(iId) else 0L,
                type = int(iType, 0), container = int(iCont, -100), screen = int(iScreen, 0),
                cellX = int(iCx, 0), cellY = int(iCy, 0),
                spanX = int(iSx, 1).coerceAtLeast(1), spanY = int(iSy, 1).coerceAtLeast(1),
                rank = int(iRank, 0), title = str(iTitle), component = comp, widgetProvider = prov,
            )
            when {
                item.container == -100 -> desktop.add(item)
                item.container == -101 -> hotseat.add(item)
                item.container > 0 -> kids.getOrPut(item.container.toLong()) { ArrayList() }.add(item)
            }
        }
        desktop.sortWith(compareBy({ it.screen }, { it.cellY }, { it.cellX }))
        hotseat.sortWith(compareBy({ it.screen }, { it.cellX }, { it.cellY }))
        kids.values.forEach { l -> l.sortWith(compareBy({ it.rank }, { it.cellY }, { it.cellX })) }
        return Parsed(desktop, hotseat, kids, iconPack)
    }
}
