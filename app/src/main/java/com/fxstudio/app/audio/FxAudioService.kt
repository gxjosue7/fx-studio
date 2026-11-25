package com.fxstudio.app.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.fxstudio.app.MainActivity
import com.fxstudio.app.R
import com.fxstudio.app.engine.NativeEngine
import com.fxstudio.app.graph
import com.fxstudio.app.state.DjRecorder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class SourceKind(val label: String) {
    PADS("Modo Independente"),
    TEST("Sinal de teste interno"),
    CAPTURE("Captura de outros apps"),
    MIC("Microfone"),
    DJ("DJ Mode"),
    STUDIO("Estúdio (Remix)");

    /** Only these sources need the RECORD_AUDIO permission. */
    val needsMicrophone: Boolean get() = this == CAPTURE || this == MIC
}

data class RuntimeState(
    val running: Boolean = false,
    val source: SourceKind? = null,
    val error: String? = null,
    val startedAtMs: Long = 0L,
)

/** Process-wide audio runtime shared by the service, the UI and the Validation Lab. */
object AudioRuntime {
    private val _state = MutableStateFlow(RuntimeState())
    val state: StateFlow<RuntimeState> = _state.asStateFlow()

    @Volatile var capture: PlaybackCapture? = null
        internal set

    internal fun update(s: RuntimeState) { _state.value = s }
}

/**
 * Foreground service that owns the audio engine lifecycle so processing continues while the user
 * is in another app. Service types: mediaPlayback always; mediaProjection for capture; microphone
 * for the mic source.
 *
 * Notification: own, identifiable, silent, updated from the REAL engine state (active /
 * reconnecting / failed). FX Studio deliberately creates NO MediaSession, so it never competes with
 * Spotify's media controls or headset buttons.
 */
class FxAudioService : LifecycleService() {
    private var projection: MediaProjection? = null
    private var source: SourceKind? = null
    private var syncJob: Job? = null
    private var lastContent: NotificationContent? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The user revoked the capture (status bar chip / quick settings) or the system ended it.
            fail("A captura foi encerrada pelo Android (permissão revogada ou sessão expirada).")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> { stopDrumMachine(); leaveDj(); releaseCurrent(); AudioRuntime.update(RuntimeState()); stopSelfCompat() }
            ACTION_ALL_OFF -> {
                graph.controller.allOff(); graph.controller.padsAllOff()
                graph.drums.stop(); graph.drums.stopAll()  // drum machine and drum pads too
                graph.dj.pauseAll()
            }
            ACTION_START -> handleStart(intent)
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val src = SourceKind.valueOf(intent.getStringExtra(EXTRA_SOURCE) ?: SourceKind.PADS.name)
        if (source == SourceKind.DJ && src != SourceKind.DJ) leaveDj()
        if (source == SourceKind.STUDIO && src != SourceKind.STUDIO) leaveStudio()
        if (src == SourceKind.DJ) stopDrumMachine()  // the DJ source does not render the drums: never leave them "playing" silently
        releaseCurrent()
        source = src
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (src == SourceKind.CAPTURE) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (src == SourceKind.MIC) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        val initial = EngineNotificationText.build(src, com.fxstudio.app.engine.EngineStatus(), 0, "", false)
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(initial), types)
            lastContent = initial
        } catch (t: Throwable) {
            AudioRuntime.update(RuntimeState(error = "Não foi possível iniciar o serviço: ${t.message}"))
            stopSelfCompat()
            return
        }
        if (!NativeEngine.load()) {
            AudioRuntime.update(RuntimeState(error = "Biblioteca nativa não carregou"))
            stopSelfCompat()
            return
        }
        val error: String? = when (src) {
            SourceKind.PADS -> startNative(NativeEngine.SOURCE_PADS).also { if (it == null) graph.warmUpPads() }
            SourceKind.TEST -> startNative(NativeEngine.SOURCE_TEST)
            SourceKind.MIC -> startNative(NativeEngine.SOURCE_MIC)
            SourceKind.CAPTURE -> startCapture(intent)
            SourceKind.DJ -> startDj()
            SourceKind.STUDIO -> startStudio()
        }
        if (error != null) {
            if (src == SourceKind.DJ) leaveDj()
            if (src == SourceKind.STUDIO) leaveStudio()
            releaseCurrent()
            AudioRuntime.update(RuntimeState(error = error))
            stopSelfCompat()
        } else {
            AudioRuntime.update(RuntimeState(running = true, source = src, startedAtMs = System.currentTimeMillis()))
            startSync()
        }
    }

    /** DJ Mode: takes the audio focus (Spotify pauses) and starts the two-deck engine. */
    private fun startDj(): String? {
        if (!graph.djFocus.request()) return "Outro app está usando o áudio agora (ligação em andamento?). Tente de novo em seguida."
        return startNative(NativeEngine.SOURCE_DJ)
    }

    /** Leaving the DJ source: decks paused (never resume by themselves) and the audio focus given back. */
    private fun leaveDj() {
        runCatching { graph.djRecorder.stop() }  // the recording is finalised (never left half-written)
        runCatching { graph.dj.pauseAll() }
        runCatching { graph.djFocus.abandon() }
    }

    private fun startStudio(): String? {
        if (!graph.djFocus.request()) return "Outro app está usando o áudio agora (ligação em andamento?). Tente de novo em seguida."
        return startNative(NativeEngine.SOURCE_STUDIO)
    }

    /** Leaving the Studio source: remix paused, drum machine stopped, recording finalised, focus given back. */
    private fun leaveStudio() {
        runCatching { graph.djRecorder.stop() }
        runCatching { graph.remix.onEngineStopped() }
        runCatching { graph.djFocus.abandon() }
    }

    private fun startNative(source: Int): String? {
        val rc = NativeEngine.nativeStart(source, 48000)
        return if (rc == 0) null else "Falha ao abrir o fluxo de áudio (Oboe $rc)"
    }

    private fun startCapture(intent: Intent): String? {
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_RESULT_DATA)
        if (data == null) return "Sem autorização de captura"
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = runCatching { mpm.getMediaProjection(code, data) }.getOrNull() ?: return "Autorização de captura recusada ou expirada"
        p.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
        projection = p
        startNative(NativeEngine.SOURCE_EXTERNAL)?.let { return it }
        val cap = PlaybackCapture(p)
        val r = cap.start()
        if (r.isFailure) return "AudioPlaybackCapture falhou: ${r.exceptionOrNull()?.message}"
        AudioRuntime.capture = cap
        return null
    }

    /**
     * Keeps the notification in sync with the engine (once per second, only when the content
     * changes) and detects an engine that stopped on its own (route change that could not be
     * recovered, stream error) so the service never stays "active" without audio.
     */
    private fun startSync() {
        syncJob?.cancel()
        syncJob = lifecycleScope.launch {
            val g = graph
            val started = SystemClock.elapsedRealtime()
            var notRunningSince = 0L
            while (isActive) {
                delay(1000)
                val st = g.status.value
                val content = EngineNotificationText.build(
                    source, st,
                    activeEffects = g.controller.activeChain().size,
                    routeLabel = g.routes.route.value.label,
                    bypass = g.controller.globals.value.bypass,
                    drumMachineBpm = if (g.drums.playing.value) g.drums.state.value.seq.bpm.toInt() else 0,
                    drumVoices = g.drumPoll.value.voices,
                    djText = if (source == SourceKind.DJ) g.dj.notificationText() + g.djRecorder.state.value.let { r ->
                        if (r.state == DjRecorder.REC || r.state == DjRecorder.PAUSED)
                            " · ● REC " + com.fxstudio.app.state.DjLibrary.time(r.seconds) + if (r.state == DjRecorder.PAUSED) " (pausa)" else "" else ""
                    } else "",
                )
                if (content != lastContent) {
                    lastContent = content
                    runCatching { NotificationManagerCompat.from(this@FxAudioService).notify(NOTIFICATION_ID, buildNotification(content)) }
                }
                val now = SystemClock.elapsedRealtime()
                if (st.failed) { fail("O áudio foi interrompido: a saída não pôde ser reaberta após a troca de rota."); return@launch }
                if (!st.running && !st.restarting && now - started > 3000) {
                    if (notRunningSince == 0L) notRunningSince = now
                    if (now - notRunningSince > 2500) { fail("O fluxo de áudio parou inesperadamente."); return@launch }
                } else notRunningSince = 0L
            }
        }
    }

    /** Engine died: release, tell the UI, leave a dismissible notice and stop the foreground service. */
    private fun fail(reason: String) {
        stopDrumMachine()
        if (source == SourceKind.DJ) leaveDj()
        releaseCurrent()
        AudioRuntime.update(RuntimeState(running = false, error = reason))
        postStoppedNotice(reason)
        stopSelfCompat()
    }

    private fun releaseCurrent() {
        syncJob?.cancel()
        syncJob = null
        AudioRuntime.capture?.stop()
        AudioRuntime.capture = null
        if (NativeEngine.loaded) NativeEngine.nativeStop()
        projection?.let { runCatching { it.unregisterCallback(projectionCallback); it.stop() } }
        projection = null
    }

    private fun stopSelfCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** The drum machine must not resume by itself the next time the engine starts (not called on a source switch). */
    private fun stopDrumMachine() { runCatching { graph.drums.stop() } }

    override fun onDestroy() {
        stopDrumMachine()
        if (source == SourceKind.DJ) leaveDj()
        if (source == SourceKind.STUDIO) leaveStudio()
        releaseCurrent()
        if (AudioRuntime.state.value.running) AudioRuntime.update(RuntimeState(running = false))
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    private fun ensureChannel(): NotificationManager {
        val nm = getSystemService(NotificationManager::class.java)
        // The first version used an IMPORTANCE_LOW channel, which HyperOS can fold into the silent
        // group. A channel's importance cannot be changed after creation, so a new id is used.
        if (nm.getNotificationChannel(LEGACY_CHANNEL_ID) != null) nm.deleteNotificationChannel(LEGACY_CHANNEL_ID)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(CHANNEL_ID, "Motor de áudio", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Mostra que o FX Studio está ativo, o estado do motor e permite parar."
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
        return nm
    }

    private fun buildNotification(c: NotificationContent): Notification {
        ensureChannel()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, FxAudioService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val allOff = PendingIntent.getService(this, 2, Intent(this, FxAudioService::class.java).setAction(ACTION_ALL_OFF), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fx)
            .setContentTitle(c.title)
            .setContentText(c.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(c.text))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setColor(0xFF2F7BFF.toInt())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(0, "Parar", stop)
            .addAction(0, "All Off", allOff)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun postStoppedNotice(reason: String) {
        val nmc = NotificationManagerCompat.from(this)
        if (!nmc.areNotificationsEnabled()) return
        ensureChannel()
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fx)
            .setContentTitle("FX Studio parou")
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(open)
            .build()
        runCatching { nmc.notify(STOPPED_NOTIFICATION_ID, n) }
    }

    companion object {
        const val ACTION_START = "com.fxstudio.app.START"
        const val ACTION_STOP = "com.fxstudio.app.STOP"
        const val ACTION_ALL_OFF = "com.fxstudio.app.ALL_OFF"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        const val CHANNEL_ID = "fx_engine_v2"
        private const val LEGACY_CHANNEL_ID = "fx_engine"
        private const val NOTIFICATION_ID = 42
        private const val STOPPED_NOTIFICATION_ID = 43

        fun start(context: Context, source: SourceKind, resultCode: Int = 0, data: Intent? = null) {
            NotificationManagerCompat.from(context).cancel(STOPPED_NOTIFICATION_ID)
            val i = Intent(context, FxAudioService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_SOURCE, source.name)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
            if (data != null) i.putExtra(EXTRA_RESULT_DATA, data)
            ContextCompat.startForegroundService(context, i)
        }

        /** Stops the service if it is running; never starts it just to stop it. */
        fun stop(context: Context) {
            context.stopService(Intent(context, FxAudioService::class.java))
            AudioRuntime.update(RuntimeState())
        }
    }
}
