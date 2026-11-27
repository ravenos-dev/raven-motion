/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import androidx.compose.animation.core.FloatSpringSpec
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sqrt

/**
 * Rust spring output against two independent references: Compose's own
 * spring solver (same physical model: unit mass, stiffness, damping ratio)
 * and a classic RK4 integration of x'' = -k x - c x'.
 */
class SpringReferenceTest {
    private val cases = listOf(
        1400.0 to 0.9, // M3 standard spatial fast
        380.0 to 0.8, // M3 expressive spatial default
        800.0 to 0.6, // M3 expressive spatial fast (bouncy)
        500.0 to 1.0, // critically damped
        200.0 to 3.0, // overdamped
    )
    private val startVelocities = listOf(0.0, 900.0, -1500.0)

    private fun rust(k: Double, z: Double, v0: Double, t: Double) = Pair(
        NativeMotion.solveValue(1.0, k, z, 0.0, v0, 100.0, t),
        NativeMotion.solveVelocity(1.0, k, z, 0.0, v0, 100.0, t),
    )

    @Test
    fun matchesComposeSpringSolver() {
        for ((k, z) in cases) for (v0 in startVelocities) {
            val compose = FloatSpringSpec(dampingRatio = z.toFloat(), stiffness = k.toFloat(), visibilityThreshold = 0.01f)
            for (ms in 0..800 step 8) {
                val nanos = ms * 1_000_000L
                val (value, velocity) = rust(k, z, v0, ms / 1000.0)
                val label = "k=$k z=$z v0=$v0 t=${ms}ms"
                // Compose works in Float: allow float rounding on a 100-unit move.
                assertEquals(label, compose.getValueFromNanos(nanos, 0f, 100f, v0.toFloat()).toDouble(), value, 0.02)
                assertEquals(label, compose.getVelocityFromNanos(nanos, 0f, 100f, v0.toFloat()).toDouble(), velocity, 0.5)
            }
        }
    }

    @Test
    fun matchesRk4Integration() {
        for ((k, z) in cases) for (v0 in startVelocities) {
            val c = 2.0 * z * sqrt(k)
            var x = -100.0 // displacement from the target
            var v = v0
            val h = 1e-4
            val accel = { px: Double, pv: Double -> -k * px - c * pv }
            for (step in 1..6000) {
                val (k1x, k1v) = v to accel(x, v)
                val (k2x, k2v) = (v + h / 2 * k1v) to accel(x + h / 2 * k1x, v + h / 2 * k1v)
                val (k3x, k3v) = (v + h / 2 * k2v) to accel(x + h / 2 * k2x, v + h / 2 * k2v)
                val (k4x, k4v) = (v + h * k3v) to accel(x + h * k3x, v + h * k3v)
                x += h / 6 * (k1x + 2 * k2x + 2 * k3x + k4x)
                v += h / 6 * (k1v + 2 * k2v + 2 * k3v + k4v)
                if (step % 500 == 0) {
                    val (value, velocity) = rust(k, z, v0, step * h)
                    val label = "k=$k z=$z v0=$v0 t=${step * h}"
                    assertEquals(label, x + 100.0, value, 1e-6)
                    assertEquals(label, v, velocity, 1e-5)
                }
            }
        }
    }
}
