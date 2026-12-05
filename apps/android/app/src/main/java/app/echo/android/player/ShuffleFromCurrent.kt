package app.echo.android.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import kotlin.random.Random

/**
 * Turning shuffle on starts a new order with the current track first. ExoPlayer's own order leaves the current track
 * anywhere in it, and the tracks before it would never play.
 */
@OptIn(UnstableApi::class)
class ShuffleFromCurrent(private val player: ExoPlayer) : Player.Listener {
    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        val count = player.mediaItemCount
        if (!shuffleModeEnabled || count == 0) return
        val current = player.currentMediaItemIndex
        val order = intArrayOf(current) + (0 until count).filter { it != current }.shuffled()
        player.setShuffleOrder(DefaultShuffleOrder(order, Random.nextLong()))
    }
}
