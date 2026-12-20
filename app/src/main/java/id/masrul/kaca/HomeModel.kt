package id.masrul.kaca

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.hypot

const val FOLDER_PREFIX = "folder:"
const val WIDGET_PREFIX = "widget:"

fun isFolderKey(k: String) = k.startsWith(FOLDER_PREFIX)
fun isWidgetKey(k: String) = k.startsWith(WIDGET_PREFIX)
fun isSpecialKey(k: String) = isFolderKey(k) || isWidgetKey(k)
fun folderId(k: String) = k.removePrefix(FOLDER_PREFIX)
fun widgetId(k: String) = k.removePrefix(WIDGET_PREFIX).toIntOrNull() ?: -1

/** Item home yang sudah diberi posisi (halaman, kolom, baris) + span. */
data class Placed(val index: Int, val key: String, val page: Int, val col: Int, val row: Int, val sx: Int, val sy: Int)

/**
 * Susun item home ke grid per halaman, berurutan (first-fit dari posisi item sebelumnya).
 * Aplikasi/folder = 1x1, widget = span sesuai [spanOf].
 */
fun layoutHome(items: List<String>, cols: Int, rows: Int, spanOf: (String) -> Pair<Int, Int>): List<Placed> {
    val out = ArrayList<Placed>(items.size)
    val occ = ArrayList<BooleanArray>()
    fun page(i: Int): BooleanArray {
        while (occ.size <= i) occ.add(BooleanArray(cols * rows))
        return occ[i]
    }
    var curPage = 0
    var curPos = 0
    items.forEachIndexed { idx, key ->
        val (rx, ry) = if (isWidgetKey(key)) spanOf(key) else 1 to 1
        val sx = rx.coerceIn(1, cols)
        val sy = ry.coerceIn(1, rows)
        var pg = curPage
        var pos = curPos
        var placed = false
        while (!placed) {
            val o = page(pg)
            while (pos < cols * rows) {
                val c = pos % cols
                val r = pos / cols
                if (c + sx <= cols && r + sy <= rows) {
                    var free = true
                    loop@ for (dy in 0 until sy) for (dx in 0 until sx) {
                        if (o[(r + dy) * cols + c + dx]) { free = false; break@loop }
                    }
                    if (free) {
                        for (dy in 0 until sy) for (dx in 0 until sx) o[(r + dy) * cols + c + dx] = true
                        out.add(Placed(idx, key, pg, c, r, sx, sy))
                        curPage = pg; curPos = pos
                        placed = true
                        break
                    }
                }
                pos++
            }
            if (!placed) { pg++; pos = 0 }
        }
    }
    return out
}

fun pageCountOf(placed: List<Placed>) = (placed.maxOfOrNull { it.page } ?: 0) + 1

/** AppWidgetHostView yang mendeteksi tekan-lama (supaya widget bisa dihapus/diatur). */
class KacaWidgetView(context: Context) : AppWidgetHostView(context) {
    var onLong: (() -> Unit)? = null
    private var fired = false
    private var dx = 0f
    private var dy = 0f
    private val longRun = Runnable { fired = true; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); onLong?.invoke() }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fired = false; dx = ev.x; dy = ev.y
                postDelayed(longRun, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(ev.x - dx, ev.y - dy) > ViewConfiguration.get(context).scaledTouchSlop) removeCallbacks(longRun)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(longRun)
        }
        return fired
    }
}

class KacaWidgetHost(context: Context) : AppWidgetHost(context, 1024) {
    var onLong: ((Int) -> Unit)? = null
    override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo?): AppWidgetHostView =
        KacaWidgetView(context).also { v -> v.onLong = { onLong?.invoke(appWidgetId) } }
}
