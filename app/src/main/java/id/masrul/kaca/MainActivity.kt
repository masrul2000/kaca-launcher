package id.masrul.kaca

import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color as AColor
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import id.masrul.kaca.ui.AppDrawer
import id.masrul.kaca.ui.AppMenu
import id.masrul.kaca.ui.FolderDialog
import id.masrul.kaca.ui.ImportDialog
import id.masrul.kaca.ui.WidgetMenuDialog
import id.masrul.kaca.ui.WidgetPickerDialog
import id.masrul.kaca.ui.EditAppDialog
import id.masrul.kaca.ui.FullWallpaper
import id.masrul.kaca.ui.HomeMenu
import id.masrul.kaca.ui.HomeScreen
import id.masrul.kaca.ui.IconPickerDialog
import id.masrul.kaca.ui.KacaTheme
import id.masrul.kaca.ui.LocalDark
import id.masrul.kaca.ui.LocalLauncher
import id.masrul.kaca.ui.LocalScreenSize
import id.masrul.kaca.ui.SettingsScreen
import id.masrul.kaca.ui.UiState

class MainActivity : ComponentActivity() {
    private val ui = UiState()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val state = launcherState
        state.widgetRequest = { id, prov -> widgetQueue.add(id to prov); nextWidget() }
        state.widgetHost.onLong = { id -> ui.widgetMenu = WIDGET_PREFIX + id }
        handleApplyIconPack(intent)
        setContent {
            val p = state.prefs
            val dark = when (p.themeMode) {
                ThemeMode.AUTO -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            CompositionLocalProvider(LocalLauncher provides state, LocalDark provides dark) {
                KacaTheme(dark, Color(p.accent)) {
                    LauncherRoot(ui)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Tombol Home ditekan saat sudah di launcher -> kembali ke halaman utama
        if (intent.action == Intent.ACTION_MAIN) ui.goHome()
        handleApplyIconPack(intent)
    }

    private fun handleApplyIconPack(intent: Intent?) {
        if (intent?.action != ACTION_APPLY_ICON_PACK) return
        val pkg = intent.getStringExtra("package") ?: return
        val ok = IconPack.installed(this).any { it.packageName == pkg }
        if (ok) {
            launcherState.setIconPack(pkg)
            Toast.makeText(this, "Icon pack diterapkan", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Icon pack tidak ditemukan", Toast.LENGTH_SHORT).show()
        }
        ui.goHome()
    }

    // ---------------- bind & konfigurasi widget (antrian, satu per satu)
    private val widgetQueue = ArrayDeque<Pair<Int, ComponentName>>()
    private var widgetCur: Pair<Int, ComponentName>? = null

    private fun nextWidget() {
        if (widgetCur != null) return
        val job = widgetQueue.removeFirstOrNull() ?: return
        widgetCur = job
        val st = launcherState
        val (id, prov) = job
        if (runCatching { st.awm.bindAppWidgetIdIfAllowed(id, prov) }.getOrDefault(false)) {
            afterBind()
        } else {
            val i = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, prov)
            @Suppress("DEPRECATION")
            try { startActivityForResult(i, REQ_BIND) } catch (e: Exception) { failWidget() }
        }
    }

    private fun afterBind() {
        val st = launcherState
        val id = widgetCur?.first ?: return
        val info = runCatching { st.awm.getAppWidgetInfo(id) }.getOrNull()
        val optional = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info != null &&
            (info.widgetFeatures and android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0
        if (info?.configure != null && !optional) {
            @Suppress("DEPRECATION")
            try { st.widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null) }
            catch (e: Exception) { finishWidget() }
        } else finishWidget()
    }

    private fun finishWidget() {
        val st = launcherState
        widgetCur?.first?.let { st.pendingWidgets.remove(it) }
        st.widgetBound()
        widgetCur = null
        nextWidget()
    }

    private fun failWidget() {
        val st = launcherState
        widgetCur?.first?.let { st.removeWidget(WIDGET_PREFIX + it) }
        widgetCur = null
        nextWidget()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_BIND -> if (resultCode == RESULT_OK) afterBind() else failWidget()
            REQ_CONFIG -> if (resultCode == RESULT_OK) finishWidget() else failWidget()
        }
    }

    override fun onStart() {
        super.onStart()
        runCatching { launcherState.widgetHost.startListening() }
    }

    override fun onStop() {
        super.onStop()
        runCatching { launcherState.widgetHost.stopListening() }
    }

    companion object {
        const val ACTION_APPLY_ICON_PACK = "id.masrul.kaca.APPLY_ICON_PACK"
        private const val REQ_BIND = 9001
        private const val REQ_CONFIG = 9002
    }

    override fun onResume() {
        super.onResume()
        launcherState.reloadApps()
    }
}

@Composable
private fun LauncherRoot(ui: UiState) {
    val st = LocalLauncher.current
    val p = st.prefs
    val ctx = LocalContext.current

    val pickWallpaper = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            st.wallpaperStore.setFromUri(uri) { ok ->
                if (ok) p.wallpaper = "photo"
                else Toast.makeText(ctx, "Gagal memuat foto", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ui.importUri = uri
    }
    val roleRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    val onPickWallpaper: () -> Unit = {
        pickWallpaper.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val onMakeDefault: () -> Unit = {
        var done = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = ctx.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                runCatching { roleRequest.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME)); done = true }
            } else if (rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                Toast.makeText(ctx, "Kaca Launcher sudah jadi launcher default", Toast.LENGTH_SHORT).show()
                done = true
            }
        }
        if (!done) {
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    val onGesture: (GestureAction) -> Unit = { a ->
        when (a) {
            GestureAction.NONE -> {}
            GestureAction.DRAWER -> ui.openDrawer()
            GestureAction.SEARCH -> ui.openDrawer(search = true)
            GestureAction.NOTIFICATIONS -> SystemActions.notifications(ctx)
            GestureAction.QUICK_SETTINGS -> SystemActions.quickSettings(ctx)
            GestureAction.LOCK -> SystemActions.lock(ctx)
            GestureAction.RECENTS -> SystemActions.recents(ctx)
            GestureAction.SETTINGS -> { ui.settingsOpen = true }
        }
    }

    // Launcher tidak boleh "keluar" dengan tombol back
    BackHandler(enabled = true) { }
    BackHandler(enabled = ui.anyOverlay) { ui.back() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = IntSize(constraints.maxWidth, constraints.maxHeight)
        CompositionLocalProvider(LocalScreenSize provides screen) {
            Box(Modifier.fillMaxSize()) {
                FullWallpaper()
                HomeScreen(ui, onGesture)

                if (ui.drawerOpen) AppDrawer(ui)
                if (ui.settingsOpen) SettingsScreen(ui, onPickWallpaper, onMakeDefault)
                if (ui.homeMenuOpen) HomeMenu(ui, onPickWallpaper, onMakeDefault)
                ui.menu?.let { AppMenu(ui, it) }
                ui.editApp?.let { EditAppDialog(ui, it) }
                ui.pickIconFor?.let { IconPickerDialog(ui, it) }
                ui.openFolder?.let { FolderDialog(ui, it) }
                ui.widgetMenu?.let { WidgetMenuDialog(ui, it) }
                if (ui.widgetPickerOpen) WidgetPickerDialog(ui)
                if (ui.importOpen) ImportDialog(ui) { pickBackup.launch(arrayOf("*/*")) }
            }
        }
    }
}
