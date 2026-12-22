package id.masrul.kaca.ui

import android.os.Bundle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import id.masrul.kaca.LauncherImport
import id.masrul.kaca.widgetId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- folder

/** Ikon folder di home: kotak transparan berisi sampai 4 ikon mini. */
@Composable
fun FolderTile(id: String) {
    val st = LocalLauncher.current
    val p = st.prefs
    val apps = (p.folderApps[id] ?: emptyList()).mapNotNull { st.appByKey(it) }.take(4)
    val size = p.iconSizeDp.dp
    Column(Modifier.padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).background(Color.White.copy(alpha = 0.24f), RoundedCornerShape(size * 0.28f)).padding(size * 0.1f),
        ) {
            val mini = size * 0.36f
            Column(verticalArrangement = Arrangement.spacedBy(size * 0.04f)) {
                apps.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(size * 0.04f)) {
                        row.forEach { AppIcon(it, mini) }
                    }
                }
            }
        }
        if (p.showLabels) {
            Spacer(Modifier.height(5.dp))
            Text(
                p.folderNames[id] ?: "Folder",
                color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                style = androidx.compose.ui.text.TextStyle(fontSize = p.labelSizeSp.sp, shadow = LabelShadow),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderDialog(ui: UiState, id: String) {
    val st = LocalLauncher.current
    val p = st.prefs
    val ctx = LocalContext.current
    val fg = fgColor()
    val apps = (p.folderApps[id] ?: emptyList()).mapNotNull { st.appByKey(it) }
    var name by remember(id) { mutableStateOf(p.folderNames[id] ?: "Folder") }

    fun close() {
        st.renameFolder(id, name)
        ui.openFolder = null
    }

    Overlay(onDismiss = { close() }) {
        GlassSurface(Modifier.widthIn(max = 380.dp).fillMaxWidth(), strength = 2.2f) {
            Column(Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("Nama folder") }, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                if (apps.isEmpty()) {
                    Text("Folder kosong. Seret ikon ke folder ini di Home.", color = fg.copy(alpha = 0.7f), fontSize = 13.sp)
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(apps, key = { it.key }) { app ->
                            Box(
                                Modifier.combinedClickable(
                                    onClick = { close(); st.launch(app, ctx) },
                                    onLongClick = { st.removeFromFolder(id, app.key) },
                                ),
                                contentAlignment = Alignment.Center,
                            ) { AppTile(app, labelColor = fg, shadow = false) }
                        }
                    }
                    Text("Tahan ikon untuk mengeluarkan dari folder", color = fg.copy(alpha = 0.55f), fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { st.dissolveFolder(id); ui.openFolder = null }) { Text("Bubarkan folder") }
                    TextButton(onClick = { close() }) { Text("Selesai") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- widget

@Composable
fun WidgetTile(key: String, ui: UiState, wDp: Int, hDp: Int, modifier: Modifier) {
    val st = LocalLauncher.current
    val id = widgetId(key)
    val tick = st.widgetTick
    val info = remember(id, tick) { runCatching { st.awm.getAppWidgetInfo(id) }.getOrNull() }
    if (info == null) {
        Box(
            modifier
                .padding(4.dp)
                .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                .pointerInput(key) { detectTapGestures(onLongPress = { ui.widgetMenu = key }) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (id in st.pendingWidgets) "Menyiapkan widget…" else "Widget tidak tersedia\n(tahan untuk hapus)",
                color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, textAlign = TextAlign.Center,
            )
        }
        return
    }
    AndroidView(
        modifier = modifier.padding(2.dp),
        factory = { c -> st.widgetHost.createView(c, id, info) },
        update = { v -> runCatching { v.updateAppWidgetSize(Bundle(), wDp, hDp, wDp, hDp) } },
    )
}

@Composable
fun WidgetMenuDialog(ui: UiState, key: String) {
    val st = LocalLauncher.current
    val p = st.prefs
    val fg = fgColor()
    val (sx, sy) = st.spanOf(key)
    val idx = p.home.indexOf(key)

    Overlay(onDismiss = { ui.widgetMenu = null }) {
        GlassSurface(Modifier.widthIn(max = 340.dp).fillMaxWidth(), strength = 2.2f) {
            Column(Modifier.padding(vertical = 10.dp)) {
                Text("Widget", color = fg, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                StepRow("Lebar (kolom)", sx, 1, p.homeColumns) { st.setWidgetSpan(key, it, sy) }
                StepRow("Tinggi (baris)", sy, 1, p.homeRows) { st.setWidgetSpan(key, sx, it) }
                if (idx > 0) ActionRow(Icons.AutoMirrored.Rounded.ArrowBack, "Geser lebih awal") { st.moveInList(p.home, idx, idx - 1) }
                if (idx in 0 until p.home.lastIndex) ActionRow(Icons.AutoMirrored.Rounded.ArrowForward, "Geser lebih akhir") { st.moveInList(p.home, idx, idx + 1) }
                ActionRow(Icons.Rounded.Delete, "Hapus widget", danger = true) { st.removeWidget(key); ui.widgetMenu = null }
            }
        }
    }
}

@Composable
private fun StepRow(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    val fg = fgColor()
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { onChange((value - 1).coerceAtLeast(min)) }) { Text("−", fontSize = 20.sp) }
        Text("$value", color = fg, fontSize = 15.sp, modifier = Modifier.widthIn(min = 20.dp), textAlign = TextAlign.Center)
        TextButton(onClick = { onChange((value + 1).coerceAtMost(max)) }) { Text("+", fontSize = 20.sp) }
    }
}

@Composable
fun WidgetPickerDialog(ui: UiState) {
    val st = LocalLauncher.current
    val ctx = LocalContext.current
    val fg = fgColor()
    var query by remember { mutableStateOf("") }
    val all = remember {
        st.awm.installedProviders.map { info ->
            Triple(info.loadLabel(ctx.packageManager)?.toString() ?: info.provider.className, info.provider, info)
        }.sortedBy { it.first.lowercase() }
    }
    val shown = all.filter { query.isBlank() || it.first.contains(query, true) || it.second.packageName.contains(query, true) }

    Overlay(onDismiss = { ui.widgetPickerOpen = false }) {
        GlassSurface(Modifier.widthIn(max = 400.dp).fillMaxWidth(), strength = 2.4f) {
            Column(Modifier.padding(16.dp)) {
                Text("Tambah widget", color = fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text("Cari widget") }, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(shown, key = { it.second.flattenToString() }) { (label, provider, info) ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                val (sx, sy) = st.defaultSpan(info)
                                ui.widgetPickerOpen = false
                                st.addWidget(provider, sx, sy)
                            }.padding(vertical = 9.dp, horizontal = 4.dp)
                        ) {
                            Text(label, color = fg, fontSize = 15.sp)
                            Text(provider.packageName, color = fg.copy(alpha = 0.5f), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- import

@Composable
fun ImportDialog(ui: UiState, onPickFile: () -> Unit) {
    val st = LocalLauncher.current
    val ctx = LocalContext.current
    val fg = fgColor()
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<LauncherImport.Source>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun startImport(load: () -> LauncherImport.Parsed?) {
        if (busy) return
        busy = true; message = null
        scope.launch {
            val parsed = withContext(Dispatchers.IO) { runCatching { load() }.getOrNull() }
            if (parsed == null || (parsed.desktop.isEmpty() && parsed.hotseat.isEmpty())) {
                message = "Tidak ada data yang bisa dibaca. Pastikan file backup valid (berisi launcher.db) atau coba launcher lain."
            } else {
                val r = st.applyImport(parsed)
                message = buildString {
                    append("Selesai: ${r.apps} aplikasi, ${r.folders} folder")
                    append(", ${r.widgets} widget")
                    if (r.widgets > 0) append(" (konfirmasi izin widget bila diminta)")
                    if (r.widgetsSkipped > 0) append("\n${r.widgetsSkipped} widget dilewati (aplikasi tidak terpasang)")
                    if (r.skipped > 0) append("\n${r.skipped} item dilewati (shortcut/aplikasi tidak ada)")
                    append(if (r.iconPack != null) "\nIcon pack ikut diterapkan." else "\nIcon pack: pilih manual di Pengaturan → Ikon.")
                }
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        sources = withContext(Dispatchers.IO) { runCatching { LauncherImport.findSources(ctx) }.getOrDefault(emptyList()) }
    }
    LaunchedEffect(ui.importUri) {
        val u = ui.importUri ?: return@LaunchedEffect
        ui.importUri = null
        startImport { LauncherImport.fromFile(ctx, u) }
    }

    Overlay(onDismiss = { ui.importOpen = false }) {
        GlassSurface(Modifier.widthIn(max = 400.dp).fillMaxWidth(), strength = 2.4f) {
            Column(Modifier.padding(20.dp)) {
                Text("Import dari launcher lama", color = fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Mengimpor susunan Home & dock, folder, widget, nama kustom, dan icon pack. " +
                        "Susunan Home saat ini akan diganti.",
                    color = fg.copy(alpha = 0.75f), fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                val src = sources
                when {
                    src == null -> Text("Mencari launcher terpasang…", color = fg.copy(alpha = 0.6f), fontSize = 13.sp)
                    src.isEmpty() -> Text(
                        "Tidak ada launcher lama yang bisa dibaca langsung (Android membatasi akses ini). " +
                            "Gunakan file backup dari launcher lama.",
                        color = fg.copy(alpha = 0.6f), fontSize = 13.sp,
                    )
                    else -> src.forEach { s ->
                        Button(
                            onClick = { startImport { LauncherImport.fromProvider(ctx, s.authority) } },
                            enabled = !busy, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        ) { Text("${s.label} (${s.count} item)") }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Button(onClick = onPickFile, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Pilih file backup (.novabackup / .lawnchairbackup / .db)")
                }
                if (busy) Text("Mengimpor…", color = fg.copy(alpha = 0.7f), fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                message?.let { Text(it, color = fg, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp)) }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { ui.importOpen = false }) { Text("Tutup") }
                }
            }
        }
    }
}
