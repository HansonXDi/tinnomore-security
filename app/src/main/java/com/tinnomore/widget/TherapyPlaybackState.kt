package com.tinnomore.widget

import com.tinnomore.util.NotchProcessor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TherapyAudioConfig(
    val patientId: Long,
    val frequencyHz: Int,
    val widthOctaves: Float = 1f,
    val volumeDb: Float = -6f,
    val noise: NotchProcessor.NoiseType = NotchProcessor.NoiseType.PINK,
    val notchEnabled: Boolean = true,
    val earMode: NotchProcessor.NotchEarMode = NotchProcessor.NotchEarMode.BOTH
) {
    fun valid() = patientId > 0 && frequencyHz in 125..16000 &&
        widthOctaves.isFinite() && widthOctaves in 0.1f..3f &&
        volumeDb.isFinite() && volumeDb in -60f..0f
}

data class TherapyPlaybackSnapshot(
    val config: TherapyAudioConfig? = null,
    val playing: Boolean = false,
    val paused: Boolean = false,
    val generating: Boolean = false,
    val elapsedSeconds: Int = 0,
    val error: String? = null,
    val customTitle: String? = null,
    val durationSeconds: Int = 0
)

/** A single observable player for the full screen, mini player and home widgets. */
object TherapyPlaybackState {
    internal val mutable = MutableStateFlow(TherapyPlaybackSnapshot())
    val state = mutable.asStateFlow()
    internal var sampleProvider: ((Int) -> FloatArray?)? = null
    fun sample(size: Int): FloatArray? = sampleProvider?.invoke(size)
}

/** Monotonic clock: waiting for generation and pauses never count as therapy. */
class AudibleTimer(private val now: () -> Long) {
    private var accumulatedMs = 0L
    private var runningSince: Long? = null
    fun start() { if (runningSince == null) runningSince = now() }
    fun pause() { runningSince?.let { accumulatedMs += (now() - it).coerceAtLeast(0) }; runningSince = null }
    fun elapsedMs(): Long = accumulatedMs + (runningSince?.let { (now() - it).coerceAtLeast(0) } ?: 0L)
    fun reset() { accumulatedMs = 0; runningSince = null }
}
