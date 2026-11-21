package com.fxstudio.app

import android.Manifest
import android.content.Intent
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
import androidx.lifecycle.lifecycleScope
import com.fxstudio.app.audio.FxAudioService
import com.fxstudio.app.audio.SourceKind
import com.fxstudio.app.sessionfx.SessionRegistry
import com.fxstudio.app.ui.AppRoot
import com.fxstudio.app.ui.Tab
import com.fxstudio.app.ui.UiActions
import com.fxstudio.app.ui.theme.FxTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val navRequest = MutableStateFlow<Tab?>(null)
    private var afterPermissions: ((Boolean) -> Unit)? = null
    private var afterAudioPick: ((android.net.Uri) -> Unit)? = null

    // Storage Access Framework: the user picks one audio file; no storage permission is needed.
    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { afterAudioPick?.invoke(it) }
        afterAudioPick = null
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

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        val actions = UiActions(
            startSource = ::startSource,
            stopEngine = { FxAudioService.stop(this) },
            withMic = { block -> withMicPermission(block) },
            openNotificationSettings = ::openNotificationSettings,
            share = ::shareText,
            openSpotify = ::openSpotify,
            pickAudio = { cb ->
                afterAudioPick = cb
                runCatching { audioPicker.launch(arrayOf("audio/*")) }
                    .onFailure { Toast.makeText(this, "Nenhum seletor de arquivos disponível", Toast.LENGTH_SHORT).show() }
            },
        )
        graph.requestPadsEngineHandler = { startSource(SourceKind.PADS) }
        setContent { FxTheme { AppRoot(graph, actions, navRequest) } }
        lifecycleScope.launch {
            graph.controller.settings.collect { s ->
                if (s.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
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
