package com.cloisgaeilge.radio

import android.app.Application
import com.cloisgaeilge.radio.data.SubtitleRepository
import com.cloisgaeilge.radio.player.RadioPlaybackBridge
import com.cloisgaeilge.radio.player.RnagHlsPlayer

/**
 * Application-scoped owner of the live HLS player and subtitle repository so foreground
 * background-audio playback survives Activity/ViewModel recreation cleanly.
 */
class CloisApplication : Application() {
    val subtitleRepository: SubtitleRepository by lazy { SubtitleRepository() }
    val hlsPlayer: RnagHlsPlayer by lazy { RnagHlsPlayer(this) }

    fun bindDetachedPlaybackControls(streamUrl: String) {
        RadioPlaybackBridge.onPlay = {
            hlsPlayer.play(streamUrl)
            RadioPlaybackBridge.syncService(this, active = true, playing = true)
        }
        RadioPlaybackBridge.onPause = {
            hlsPlayer.pause()
            RadioPlaybackBridge.syncService(this, active = true, playing = false)
        }
        RadioPlaybackBridge.onStop = {
            hlsPlayer.stop()
            RadioPlaybackBridge.syncService(this, active = false, playing = false)
        }
    }
}
