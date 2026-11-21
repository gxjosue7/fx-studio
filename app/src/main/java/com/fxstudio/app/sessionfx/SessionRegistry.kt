package com.fxstudio.app.sessionfx

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AudioSessionInfo(
    val sessionId: Int,
    val packageName: String,
    val contentType: Int,
    val openedAtMs: Long,
    val via: String,          // "broadcast" or "painel de efeitos"
    val closedAtMs: Long? = null,
) {
    val isSpotify get() = packageName == SPOTIFY_PACKAGE
    val open get() = closedAtMs == null
}

const val SPOTIFY_PACKAGE = "com.spotify.music"

/**
 * Audio sessions announced by players via the documented AudioEffect intents:
 *  - ACTION_OPEN/CLOSE_AUDIO_EFFECT_CONTROL_SESSION broadcasts;
 *  - ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL (when a player opens FX Studio as its equaliser).
 * Every event is logged with a timestamp: this log is evidence for the Validation Lab (mode C).
 */
object SessionRegistry {
    private val _sessions = MutableStateFlow<List<AudioSessionInfo>>(emptyList())
    val sessions: StateFlow<List<AudioSessionInfo>> = _sessions.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private var lastKey = ""
    private var lastKeyAt = 0L

    private fun stamp() = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun handle(intent: Intent, via: String) {
        val action = intent.action ?: return
        val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR_BAD_VALUE)
        val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: "(sem pacote)"
        val type = intent.getIntExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        // The same broadcast can reach both the manifest and the runtime receiver: de-duplicate.
        val key = "$action/$session/$pkg"
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastKeyAt < 1500) return
        lastKey = key
        lastKeyAt = now
        val short = action.substringAfterLast('.')
        addLog("${stamp()} $short sessão=$session pacote=$pkg via=$via")
        if (session == AudioEffect.ERROR_BAD_VALUE) return
        when (action) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION, AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL -> {
                val others = _sessions.value.filterNot { it.sessionId == session && it.packageName == pkg }
                _sessions.value = listOf(AudioSessionInfo(session, pkg, type, now, via)) + others
            }
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                _sessions.value = _sessions.value.map {
                    if (it.sessionId == session && it.open) it.copy(closedAtMs = now) else it
                }
            }
        }
    }

    fun addLog(line: String) { _log.value = (listOf(line) + _log.value).take(200) }

    /** Most relevant session to target: the newest open Spotify session, else the newest open one. */
    fun bestTarget(): AudioSessionInfo? {
        val open = _sessions.value.filter { it.open }
        return open.firstOrNull { it.isSpotify } ?: open.firstOrNull()
    }
}

class AudioSessionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { SessionRegistry.handle(intent, "broadcast") }
}
