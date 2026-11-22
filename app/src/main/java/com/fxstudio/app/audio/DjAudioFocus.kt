package com.fxstudio.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.fxstudio.app.state.DjFocusPolicy

/**
 * Audio focus for the DJ Mode only (the Independent Mode keeps mixing with Spotify and never asks
 * for focus). Requesting AUDIOFOCUS_GAIN makes Spotify pause; changes are translated by
 * [DjFocusPolicy] and applied by the DJ controller.
 */
class DjAudioFocus(context: Context, private val onChange: (Int) -> Unit) {
    private val am = context.getSystemService(AudioManager::class.java)
    @Volatile var held = false
        private set

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        val c = when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> { held = true; DjFocusPolicy.GAIN }
            AudioManager.AUDIOFOCUS_LOSS -> { held = false; DjFocusPolicy.LOSS }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> DjFocusPolicy.LOSS_TRANSIENT
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> DjFocusPolicy.LOSS_TRANSIENT_CAN_DUCK
            else -> 0
        }
        onChange(c)
    }

    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener(listener)
        .setWillPauseWhenDucked(false)
        .build()

    /** True when granted (Spotify and other players get a focus loss and pause). */
    fun request(): Boolean {
        if (held) return true
        held = am?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return held
    }

    fun abandon() {
        if (!held) return
        am?.abandonAudioFocusRequest(request)
        held = false
    }
}
