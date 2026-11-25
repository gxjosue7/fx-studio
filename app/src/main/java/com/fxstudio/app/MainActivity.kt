package com.fxstudio.app

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.media.audiofx.AudioEffect
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.fxstudio.app.audio.FxAudioService
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.sessionfx.SessionRegistry
import com.fxstudio.app.ui.AppRoot
import com.fxstudio.app.ui.Tab
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.theme.FxTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val navRequest = MutableStateFlow<Tab?>(null)
    private var afterPermissions: ((Boolean) -> Unit)? = null
    private var afterAudioPick: ((android.net.Uri) -> Unit)? = null
    private var afterFilesPick: ((List<android.net.Uri>) -> Unit)? = null
    private var afterFolderPick: ((android.net.Uri) -> Unit)? = null

    // Storage Access Framework: the user picks one audio file; no storage permission is needed.
    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { afterAudioPick?.invoke(it) }
        afterAudioPick = null
    }

    // DJ library: several files / a whole folder, still through the system picker (no storage permission).
    private val filesPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) afterFilesPick?.invoke(uris)
        afterFilesPick = null
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { afterFolderPick?.invoke(it) }
        afterFolderPick = null
    }

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK && res.data != null) {
            FxAudioService.start(this, SourceKind.CAPTURE, res.resultCode, res.data)
        } else {
            Toast.makeText(this, "Captura não autorizada", Toast.LENGTH_SHORT).show()
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val micOk = result[Manifest.permission.RECORD_AUDIO] ?: hasMic()
        afterPermissions?.invoke(micOk)
        afterPermissions = null
        refreshNotificationState()
    }

    private var afterBt: ((Boolean) -> Unit)? = null
    private val btLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        afterBt?.invoke(result.values.all { it })
        afterBt = null
    }
    private fun btPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun withBluetoothScan(block: (Boolean) -> Unit) {
        val missing = btPermissions().filter { ContextCompat.checkSelfPermission(this, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { block(true); return }
        afterBt = block
        btLauncher.launch(missing.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        val actions = UiActions(
            startSource = ::startSource,
            stopEngine = { FxAudioService.stop(this) },
            withMic = { block -> withMicPermission(block) },
            withBluetoothScan = { block -> withBluetoothScan(block) },
            openNotificationSettings = ::openNotificationSettings,
            share = ::shareText,
            openSpotify = ::openSpotify,
            pickAudio = { cb ->
                afterAudioPick = cb
                runCatching { audioPicker.launch(arrayOf("audio/*")) }
                    .onFailure { Toast.makeText(this, "Nenhum seletor de arquivos disponível", Toast.LENGTH_SHORT).show() }
            },
            pickAudioFiles = { cb ->
                afterFilesPick = cb
                runCatching { filesPicker.launch(arrayOf("audio/*")) }
                    .onFailure { Toast.makeText(this, "Nenhum seletor de arquivos disponível", Toast.LENGTH_SHORT).show() }
            },
            shareFile = { path ->
                runCatching { startActivity(com.fxstudio.app.audio.RecordingExport.shareIntent(this, java.io.File(path))) }
                    .onFailure { Toast.makeText(this, "Não foi possível compartilhar: ${it.message}", Toast.LENGTH_SHORT).show() }
            },
            saveToMusic = { path, done ->
                lifecycleScope.launch {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.fxstudio.app.audio.RecordingExport.saveToMusic(this@MainActivity, java.io.File(path))
                    }
                    done(r.fold({ "Salvo em Música/FX Studio" }, { "Não foi possível salvar: ${it.message}" }))
                }
            },
            pickFolder = { cb ->
                afterFolderPick = cb
                runCatching { folderPicker.launch(null) }
                    .onFailure { Toast.makeText(this, "Nenhum seletor de pastas disponível", Toast.LENGTH_SHORT).show() }
            },
        )
        graph.requestPadsEngineHandler = { startSource(SourceKind.PADS) }
        graph.requestDjEngineHandler = { startSource(SourceKind.DJ) }
        graph.requestStudioEngineHandler = { startSource(SourceKind.STUDIO) }
        setContent { FxTheme { AppRoot(graph, actions, navRequest) } }
        lifecycleScope.launch {
            // The screen stays on in the DJ Mode (a set must not lock the phone) or when the user asked for it.
            combine(graph.controller.settings, graph.djVisible) { s, dj -> s.keepScreenOn || dj }.collect { on ->
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        lifecycleScope.launch { graph.djVisible.collect(::applyDjWindow) }
    }

    /**
     * DJ Mode: landscape (either side, following the sensor) and immersive. On exit the orientation
     * the app had before is restored. configChanges in the manifest keeps the Activity (and the
     * audio/UI state) alive through the rotation.
     */
    private fun applyDjWindow(dj: Boolean) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (dj) {
            if (graph.orientationBeforeDj == null) graph.orientationBeforeDj = requestedOrientation
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            graph.orientationBeforeDj?.let { requestedOrientation = it }
            graph.orientationBeforeDj = null
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() { super.onStart(); graph.uiVisible = true }
    override fun onResume() { super.onResume(); refreshNotificationState() }

    /** Notifications allowed at app level AND the engine channel not blocked by the user. */
    private fun refreshNotificationState() {
        val nmc = NotificationManagerCompat.from(this)
        val channel = nmc.getNotificationChannel(FxAudioService.CHANNEL_ID)
        graph.notificationsVisible.value = nmc.areNotificationsEnabled() &&
            (channel == null || channel.importance != android.app.NotificationManager.IMPORTANCE_NONE)
    }

    private fun openNotificationSettings() {
        val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        runCatching { startActivity(i) }.onFailure {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
        }
    }
    override fun onStop() { graph.uiVisible = false; super.onStop() }

    /** A player (e.g. Spotify's Equalizer setting) opened FX Studio as its effect panel. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action == AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL) {
            SessionRegistry.handle(intent, "painel de efeitos")
            navRequest.value = Tab.DIRECT
            setResult(RESULT_OK)
        }
    }

    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun needsNotificationPermission() = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    /** Microphone (+ notifications) — only for sources/measurements that really record audio. */
    private fun withMicPermission(block: (Boolean) -> Unit) {
        val needed = buildList {
            if (!hasMic()) add(Manifest.permission.RECORD_AUDIO)
            if (needsNotificationPermission()) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isEmpty()) { block(true); return }
        afterPermissions = block
        permissionLauncher.launch(needed.toTypedArray())
    }

    /** Notifications only (the service runs either way; without it the notice is hidden from the shade). */
    private fun withNotificationPermission(block: () -> Unit) {
        if (!needsNotificationPermission()) { block(); return }
        afterPermissions = { block() }
        permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
    }

    private fun startSource(kind: SourceKind) {
        when (kind) {
            SourceKind.PADS -> withNotificationPermission { FxAudioService.start(this, SourceKind.PADS) }
            SourceKind.TEST -> withNotificationPermission { FxAudioService.start(this, SourceKind.TEST) }
            SourceKind.DJ -> withNotificationPermission { FxAudioService.start(this, SourceKind.DJ) }
            SourceKind.STUDIO -> withNotificationPermission { FxAudioService.start(this, SourceKind.STUDIO) }
            SourceKind.MIC -> withMicPermission { ok ->
                if (ok) FxAudioService.start(this, SourceKind.MIC)
                else Toast.makeText(this, "Permissão de microfone necessária", Toast.LENGTH_SHORT).show()
            }
            SourceKind.CAPTURE -> withMicPermission { ok ->
                // AudioPlaybackCapture requires RECORD_AUDIO plus the MediaProjection consent.
                if (!ok) { Toast.makeText(this, "A captura exige a permissão de áudio", Toast.LENGTH_SHORT).show(); return@withMicPermission }
                val mpm = getSystemService(MediaProjectionManager::class.java)
                val intent = if (Build.VERSION.SDK_INT >= 34) {
                    // Whole-screen projection: app-only sharing could restrict which apps' audio is captured.
                    mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                } else mpm.createScreenCaptureIntent()
                projectionLauncher.launch(intent)
            }
        }
    }

    private fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_SUBJECT, "FX Studio — relatório de validação")
        startActivity(Intent.createChooser(send, "Compartilhar relatório"))
    }

    private fun openSpotify() {
        val launch = packageManager.getLaunchIntentForPackage("com.spotify.music")
        if (launch != null) startActivity(launch) else Toast.makeText(this, "Spotify não está instalado", Toast.LENGTH_SHORT).show()
    }
}
