// SPDX-License-Identifier: MIT
package ing.fuyaoskyrocket.alwave.physics

import kotlin.math.*

/** Characteristic duration in seconds and dimensionless damping ratio (1 is critical). */
data class CapsuleSpring(val duration: Double = .325, val damping: Double = .83) {
    init {
        require(duration in .01..60.0 && damping in 0.0..100.0)
    }
}

/** Single-threaded closed-form follower. Targets are copied, velocity survives retargeting. */
class CapsuleSpringFollower(count: Int = 6) {
    init { require(count in 6..36) }
    private val position = DoubleArray(count)
    private val speed = DoubleArray(count)
    private val target = DoubleArray(count)

    /** Current unclipped position (including any overshoot). */
    operator fun get(index: Int): Double = position[index]

    /** Replace targets in [0,1]. Missing and non-finite values become zero. */
    fun update(values: FloatArray) {
        for (i in target.indices) {
            val v = if (i < values.size) values[i].toDouble() else 0.0
            target[i] = if (v.isFinite()) v.coerceIn(0.0, 1.0) else 0.0
        }
    }

    /** Advance by monotonic seconds. Pausing aims at zero without erasing targets.
     * Returns true while more frames are required. Disable motion to snap immediately. */
    fun step(deltaTime: Double, spring: CapsuleSpring, paused: Boolean = false, animate: Boolean = true): Boolean {
        val omega = 8.95 / spring.duration
        val zeta = spring.damping
        var remaining = if (deltaTime.isFinite()) deltaTime.coerceIn(0.0, 1.0 / 30) else 0.0
        while (animate && remaining > 0) {
            val dt = min(remaining, 1.0 / 120)
            // The analytical solution is linear in initial displacement and velocity.
            // Compute the transition matrix only once per substep for all bars.
            val b: Double
            val a: Double
            when {
                zeta < .9999 -> {
                    val wd = omega * sqrt(1 - zeta * zeta)
                    val e = exp(-zeta * omega * dt)
                    b = e * sin(wd * dt) / wd
                    a = e * cos(wd * dt)
                }
                zeta <= 1.0001 -> {
                    a = exp(-omega * dt)
                    b = dt * a
                }
                else -> {
                    val s = sqrt(zeta * zeta - 1)
                    val e1 = exp(-omega * (zeta - s) * dt)
                    val e2 = exp(-omega * (zeta + s) * dt)
                    a = (e1 + e2) / 2
                    b = (e1 - e2) / (2 * omega * s)
                }
            }
            val c = (if (abs(zeta - 1) <= .0001) 1.0 else zeta) * omega * b
            for (i in target.indices) {
                val goal = if (paused) 0.0 else target[i]
                val d = position[i] - goal
                position[i] = goal + (a + c) * d + b * speed[i]
                speed[i] = -omega * omega * b * d + (a - c) * speed[i]
            }
            remaining -= dt
        }
        var moving = false
        for (i in target.indices) {
            val goal = if (paused) 0.0 else target[i]
            if (animate && (abs(position[i] - goal) > .0008 || abs(speed[i]) > .0016)) {
                moving = true
            } else {
                position[i] = goal
                speed[i] = 0.0
            }
        }
        return moving
    }

    /** Immediately clear positions, velocities and targets. */
    fun reset() {
        position.fill(0.0)
        speed.fill(0.0)
        target.fill(0.0)
    }
}
