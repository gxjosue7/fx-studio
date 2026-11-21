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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.fxstudio.app.MainActivity
import com.fxstudio.app.R
import com.fxstudio.app.engine.NativeEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SourceKind(val label: String) {
    TEST("Sinal de teste interno"),
    CAPTURE("Captura de outros apps"),
    MIC("Microfone"),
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
 * Foreground service that owns the audio engine lifecycle so processing continues while the
 * user is in Spotify. Service types: mediaPlayback always; mediaProjection for capture; microphone
 * for the mic source.
 */
class FxAudioService : LifecycleService() {
    private var projection: MediaProjection? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // The user revoked the capture (status bar chip / quick settings) or the system ended it.
            stopEngine("A captura foi encerrada pelo Android (permissão revogada ou sessão expirada).")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> { stopEngine(null); stopSelfCompat() }
            ACTION_START -> handleStart(intent)
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val src = SourceKind.valueOf(intent.getStringExtra(EXTRA_SOURCE) ?: SourceKind.TEST.name)
        releaseCurrent()
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (src == SourceKind.CAPTURE) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (src == SourceKind.MIC) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(src), types)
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
            SourceKind.TEST -> startNative(NativeEngine.SOURCE_TEST)
            SourceKind.MIC -> startNative(NativeEngine.SOURCE_MIC)
            SourceKind.CAPTURE -> startCapture(intent)
        }
        if (error != null) {
            releaseCurrent()
            AudioRuntime.update(RuntimeState(error = error))
            stopSelfCompat()
        } else {
            AudioRuntime.update(RuntimeState(running = true, source = src, startedAtMs = System.currentTimeMillis()))
        }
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

    private fun releaseCurrent() {
        AudioRuntime.capture?.stop()
        AudioRuntime.capture = null
        if (NativeEngine.loaded) NativeEngine.nativeStop()
        projection?.let { runCatching { it.unregisterCallback(projectionCallback); it.stop() } }
        projection = null
    }

    private fun stopEngine(reason: String?) {
        releaseCurrent()
        AudioRuntime.update(RuntimeState(running = false, error = reason))
        if (reason != null) stopSelfCompat()
    }

    private fun stopSelfCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseCurrent()
        if (AudioRuntime.state.value.running) AudioRuntime.update(RuntimeState(running = false))
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    private fun buildNotification(src: SourceKind): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Motor de áudio", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, FxAudioService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fx)
            .setContentTitle("FX Studio ativo")
            .setContentText(src.label)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Parar", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val ACTION_START = "com.fxstudio.app.START"
        const val ACTION_STOP = "com.fxstudio.app.STOP"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        private const val CHANNEL_ID = "fx_engine"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context, source: SourceKind, resultCode: Int = 0, data: Intent? = null) {
            val i = Intent(context, FxAudioService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_SOURCE, source.name)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
            if (data != null) i.putExtra(EXTRA_RESULT_DATA, data)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, FxAudioService::class.java).setAction(ACTION_STOP))
        }
    }
}
