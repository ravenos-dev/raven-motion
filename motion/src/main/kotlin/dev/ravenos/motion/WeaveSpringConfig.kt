/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import androidx.compose.runtime.Immutable

/**
 * A damped spring, validated by weave-motion.
 *
 * Built only through the factories, so every instance is a configuration
 * weave accepted. Mass is 1 for every factory; stiffness and damping ratio
 * follow weave (and Material 3) conventions.
 */
@Immutable
@ConsistentCopyVisibility
data class WeaveSpringConfig internal constructor(
    val mass: Double,
    val stiffness: Double,
    val dampingRatio: Double,
    /** Distance to the target that still counts as arrived. */
    val positionEpsilon: Double,
    /** Speed that still counts as arrived, in units per second. */
    val velocityEpsilon: Double,
) {
    /**
     * This spring with weave's per-unit settle threshold: positions within
     * [threshold] and speeds within `threshold * omega` count as arrived.
     * Use 0.5 for pixels, 0.001 for scale, 1/255 for opacity.
     */
    fun withSettleThreshold(threshold: Double): WeaveSpringConfig {
        NativeMotion.requireLoaded()
        val encoded = encode()
        require(NativeMotion.springWithSettleThreshold(encoded, threshold)) { "invalid settle threshold $threshold" }
        return decode(encoded)
    }

    internal fun encode(): DoubleArray = doubleArrayOf(mass, stiffness, dampingRatio, positionEpsilon, velocityEpsilon)

    internal fun encodeInto(out: DoubleArray, offset: Int) {
        out[offset] = mass
        out[offset + 1] = stiffness
        out[offset + 2] = dampingRatio
        out[offset + 3] = positionEpsilon
        out[offset + 4] = velocityEpsilon
    }

    companion object {
        private val roleTable: List<WeaveSpringConfig> by lazy {
            NativeMotion.requireLoaded()
            MotionScheme.entries.flatMap { scheme ->
                MotionRole.entries.map { role ->
                    val out = DoubleArray(NativeMotion.CONFIG_LEN)
                    check(NativeMotion.roleSpring(scheme.ordinal, role.ordinal, out)) { "weave has no $scheme/$role" }
                    decode(out)
                }
            }
        }

        /** The spring [scheme] uses for [role]. */
        fun forRole(role: MotionRole, scheme: MotionScheme = MotionScheme.Standard): WeaveSpringConfig =
            roleTable[scheme.ordinal * MotionRole.entries.size + role.ordinal]

        /**
         * SwiftUI-style spring: [responseSeconds] is the perceptual duration
         * (`2π/ω`), [dampingRatio] < 1 overshoots.
         */
        fun fromResponse(responseSeconds: Double, dampingRatio: Double): WeaveSpringConfig =
            build("response=$responseSeconds, dampingRatio=$dampingRatio") {
                NativeMotion.springFromResponse(responseSeconds, dampingRatio, it)
            }

        /** Spring from a perceptual duration and a bounce in (-1, 1]; 0 is critically damped. */
        fun fromDurationBounce(durationSeconds: Double, bounce: Double): WeaveSpringConfig =
            build("duration=$durationSeconds, bounce=$bounce") {
                NativeMotion.springFromDurationBounce(durationSeconds, bounce, it)
            }

        private inline fun build(what: String, native: (DoubleArray) -> Boolean): WeaveSpringConfig {
            NativeMotion.requireLoaded()
            val out = DoubleArray(NativeMotion.CONFIG_LEN)
            require(native(out)) { "weave rejected spring ($what)" }
            return decode(out)
        }

        internal fun decode(encoded: DoubleArray, offset: Int = 0) = WeaveSpringConfig(
            encoded[offset], encoded[offset + 1], encoded[offset + 2], encoded[offset + 3], encoded[offset + 4],
        )
    }
}
