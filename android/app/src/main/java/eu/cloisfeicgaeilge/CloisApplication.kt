package eu.cloisfeicgaeilge

import android.app.Application
import eu.cloisfeicgaeilge.data.SubtitleRepository
import eu.cloisfeicgaeilge.player.RadioPlaybackBridge
import eu.cloisfeicgaeilge.player.RnagHlsPlayer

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
