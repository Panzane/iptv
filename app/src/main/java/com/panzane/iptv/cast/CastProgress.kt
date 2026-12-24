package com.panzane.iptv.cast

/**
 * Reports how far the TV is, whatever the screen shown on the phone. After switching to another title, the TV may still
 * send the position of the previous one: a title can only be over if it was seen before its end.
 */
class CastProgress(
    private val isOver: (positionMs: Long, durationMs: Long) -> Boolean,
    private val save: (url: String, positionMs: Long, durationMs: Long) -> Unit,
) {
    private var url: String? = null
    private var seenBeforeEnd = false

    fun update(remote: RemoteState) {
        if (remote.entryUrl != url) {
            url = remote.entryUrl
            seenBeforeEnd = false
        }
        val current = url ?: return
        if (remote.isLive || remote.isBuffering || remote.durationMs <= 0) return
        val over = isOver(remote.positionMs, remote.durationMs)
        if (!over) seenBeforeEnd = true
        // Back to 0 once stopped: that isn't where the user was
        if (remote.positionMs < 10_000 || (over && !seenBeforeEnd)) return
        save(current, remote.positionMs, remote.durationMs)
    }
}
