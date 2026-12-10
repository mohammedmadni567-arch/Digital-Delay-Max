package com.ddm.digitaldelaymax.presets

import kotlin.math.roundToInt

enum class DelaySubdivision(val label: String, val multiplier: Float) {
    QUARTER("1/4", 1.0f),
    DOTTED_EIGHTH("1/8D", 0.75f),
    EIGHTH("1/8", 0.5f)
}

data class TapTempoState(
    val bpm: Float = 150.0f,
    val delayTimeMs: Float = 400.0f,
    val isLocked: Boolean = false,
    val subdivision: DelaySubdivision = DelaySubdivision.QUARTER,
    val tapCount: Int = 0
)

class TapTempoManager(
    private val minDelayMs: Float = 20.0f,
    private val maxDelayMs: Float = 2400.0f,
    private val defaultDelayMs: Float = 400.0f
) {
    private val tapTimestamps = ArrayDeque<Long>()
    private val maxTapHistory = 4
    private val tapTimeoutMs = 2500L

    var state: TapTempoState = TapTempoState(
        bpm = delayMsToBpm(defaultDelayMs, DelaySubdivision.QUARTER),
        delayTimeMs = defaultDelayMs
    )
        private set

    /**
     * Called from Screen Tap Button or External Footswitch.
     * Returns updated Delay Time in milliseconds if tempo changed, or null if locked / waiting for 2nd tap.
     */
    fun registerTap(nowMillis: Long = System.currentTimeMillis()): Float? {
        if (state.isLocked) return null

        // Reset tap history if too much time passed since the last tap
        if (tapTimestamps.isNotEmpty() && (nowMillis - tapTimestamps.last()) > tapTimeoutMs) {
            tapTimestamps.clear()
        }

        tapTimestamps.addLast(nowMillis)
        while (tapTimestamps.size > maxTapHistory) {
            tapTimestamps.removeFirst()
        }

        if (tapTimestamps.size < 2) {
            state = state.copy(tapCount = tapTimestamps.size)
            return null
        }

        val totalIntervalMs = (tapTimestamps.last() - tapTimestamps.first()).toFloat()
        val avgBeatIntervalMs = totalIntervalMs / (tapTimestamps.size - 1)

        if (avgBeatIntervalMs <= 0f) return null

        val rawBpm = (60000.0f / avgBeatIntervalMs).coerceIn(25.0f, 300.0f)
        val computedDelayMs = bpmToDelayMs(rawBpm, state.subdivision)

        state = state.copy(
            bpm = (rawBpm * 10f).roundToInt() / 10f,
            delayTimeMs = computedDelayMs,
            tapCount = tapTimestamps.size
        )
        return computedDelayMs
    }

    /**
     * Called when user turns the Manual Delay Time knob.
     */
    fun setManualDelayMs(delayMs: Float): TapTempoState {
        if (state.isLocked) return state

        val clampedMs = delayMs.coerceIn(minDelayMs, maxDelayMs)
        val calculatedBpm = delayMsToBpm(clampedMs, state.subdivision)
        tapTimestamps.clear()

        state = state.copy(
            bpm = (calculatedBpm * 10f).roundToInt() / 10f,
            delayTimeMs = clampedMs,
            tapCount = 0
        )
        return state
    }

    fun setSubdivision(subdivision: DelaySubdivision): TapTempoState {
        if (state.isLocked) return state

        val updatedDelayMs = bpmToDelayMs(state.bpm, subdivision)
        state = state.copy(
            subdivision = subdivision,
            delayTimeMs = updatedDelayMs
        )
        return state
    }

    fun toggleLock(): TapTempoState {
        state = state.copy(isLocked = !state.isLocked)
        return state
    }

    fun setLocked(locked: Boolean): TapTempoState {
        state = state.copy(isLocked = locked)
        return state
    }

    fun resetTempo(): TapTempoState {
        tapTimestamps.clear()
        val resetBpm = delayMsToBpm(defaultDelayMs, DelaySubdivision.QUARTER)
        state = TapTempoState(
            bpm = (resetBpm * 10f).roundToInt() / 10f,
            delayTimeMs = defaultDelayMs,
            isLocked = false,
            subdivision = DelaySubdivision.QUARTER,
            tapCount = 0
        )
        return state
    }

    companion object {
        fun bpmToDelayMs(bpm: Float, subdivision: DelaySubdivision = DelaySubdivision.QUARTER): Float {
            val safeBpm = bpm.coerceIn(25.0f, 300.0f)
            val quarterMs = 60000.0f / safeBpm
            return (quarterMs * subdivision.multiplier).coerceIn(20.0f, 2400.0f)
        }

        fun delayMsToBpm(delayMs: Float, subdivision: DelaySubdivision = DelaySubdivision.QUARTER): Float {
            val safeMs = delayMs.coerceIn(20.0f, 2400.0f)
            val quarterMs = safeMs / subdivision.multiplier
            return (60000.0f / quarterMs).coerceIn(25.0f, 300.0f)
        }
    }
}
