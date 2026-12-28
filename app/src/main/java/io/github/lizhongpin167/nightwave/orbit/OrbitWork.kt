package io.github.lizhongpin167.nightwave.orbit

import androidx.compose.runtime.mutableStateMapOf

/** Main-thread admission. A blocked catalog request must never swallow a pause. */
internal enum class Lane { ACCOUNT, BROWSE, SAVE, FOLLOW, DEVICES, PLAYBACK, PAUSE, TRANSFER }

internal class OrbitWork {
    private val active = mutableStateMapOf<Lane, Unit>()
    val any get() = active.isNotEmpty()
    val playing get() = Lane.PLAYBACK in active || Lane.PAUSE in active || Lane.TRANSFER in active
    val devices get() = Lane.DEVICES in active || Lane.TRANSFER in active
    operator fun contains(lane: Lane) = active.containsKey(lane)

    fun acquire(lane: Lane): Boolean {
        if (lane in active) return false
        when (lane) {
            Lane.TRANSFER -> if (playing || devices) return false
            Lane.PLAYBACK -> if (playing) return false
            Lane.DEVICES -> if (devices) return false
            else -> Unit
        }
        active[lane] = Unit
        return true
    }

    fun finish(lane: Lane) { active.remove(lane) }
}
