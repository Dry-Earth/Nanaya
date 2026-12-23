package io.github.dryearth.Nanaya.workspace.island

/** A close request may be followed by more playing callbacks before stop takes effect. */
internal class MediaSelection<T : Any> {
    private val dismissed = mutableSetOf<T>()
    private val awaitingStop = mutableSetOf<T>()

    fun close(token: T, playing: Boolean) {
        dismissed.add(token)
        if (playing) awaitingStop.add(token)
    }

    fun observe(token: T, playing: Boolean) {
        if (!playing) awaitingStop.remove(token)
        else if (token !in awaitingStop) dismissed.remove(token)
    }

    fun forget(token: T) {
        dismissed.remove(token)
        awaitingStop.remove(token)
    }

    fun visible(token: T, playing: Boolean, hasMetadata: Boolean) =
        token !in dismissed && (playing || hasMetadata)

    fun select(visible: List<T>, current: T?, step: Int, playing: (T) -> Boolean): T? {
        if (visible.isEmpty()) return null
        val index = visible.indexOfFirst { it == current }
        if (step != 0 && index >= 0) return visible[(index + step + visible.size) % visible.size]
        val retained = visible.getOrNull(index)
        return retained?.takeIf(playing) ?: visible.firstOrNull(playing) ?: retained ?: visible.first()
    }
}

internal fun mediaPosition(base: Long, updated: Long, now: Long, speed: Float, duration: Long): Long {
    if (base < 0) return 0L
    val elapsed = if (updated in 1L..now) now - updated else 0L
    val position = (base + elapsed * speed.toDouble()).toLong().coerceAtLeast(0L)
    return if (duration > 0L) position.coerceAtMost(duration) else position
}
