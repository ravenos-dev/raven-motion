/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

/**
 * The Rust bridge (`raven-motion-jni`) over weave-motion.
 *
 * Stateless: springs live in a `DoubleArray` owned by Kotlin and passed in on
 * every call ([SLOT_LEN] doubles per spring), so nothing is allocated or freed
 * across the boundary and a whole group advances in one call. Booleans report
 * whether weave accepted the input. Layouts are mirrored in `bridge.rs`.
 */
internal object NativeMotion {
    /**
     * Why the library could not be loaded, or null. Packaged per ABI by cargoBuildAndroid (arm64-v8a, x86_64); host
     * JVM tests get it from java.library.path (target/release). Recorded rather than thrown, so a missing ABI is a
     * catchable [IllegalStateException] from [requireLoaded] instead of an ExceptionInInitializerError.
     */
    val loadError: Throwable? = try {
        System.loadLibrary("raven_motion_jni")
        null
    } catch (e: UnsatisfiedLinkError) {
        e
    }

    /** Called by every public entry point before its first native call. */
    fun requireLoaded() {
        loadError?.let {
            throw IllegalStateException(
                "raven_motion_jni is not loadable on this device; raven-motion ships arm64-v8a and x86_64 only " +
                    "(set the app's abiFilters to those). Check weaveMotionAvailable to fall back.",
                it,
            )
        }
    }

    /** `[mass, stiffness, dampingRatio, positionEpsilon, velocityEpsilon]`. */
    const val CONFIG_LEN: Int = 5

    /** `[value, velocity, target]` followed by the config. */
    const val SLOT_LEN: Int = 3 + CONFIG_LEN

    @JvmStatic external fun roleCount(): Int

    @JvmStatic external fun roleName(id: Int): String?

    @JvmStatic external fun schemeName(id: Int): String?

    @JvmStatic external fun roleSpring(scheme: Int, role: Int, out: DoubleArray): Boolean

    @JvmStatic external fun springFromResponse(responseS: Double, dampingRatio: Double, out: DoubleArray): Boolean

    @JvmStatic external fun springFromDurationBounce(durationS: Double, bounce: Double, out: DoubleArray): Boolean

    @JvmStatic external fun springWithSettleThreshold(config: DoubleArray, threshold: Double): Boolean

    @JvmStatic external fun solveValue(
        mass: Double, stiffness: Double, dampingRatio: Double,
        value: Double, velocity: Double, target: Double, t: Double,
    ): Double

    @JvmStatic external fun solveVelocity(
        mass: Double, stiffness: Double, dampingRatio: Double,
        value: Double, velocity: Double, target: Double, t: Double,
    ): Double

    @JvmStatic external fun settleDuration(
        mass: Double, stiffness: Double, dampingRatio: Double,
        positionEpsilon: Double, velocityEpsilon: Double,
        value: Double, velocity: Double, target: Double,
    ): Double

    /** Advances `count` slots by [dt] seconds; returns how many still move, -1 on bad input. */
    @JvmStatic external fun springStep(state: DoubleArray, count: Int, dt: Double): Int

    /** Retargets slot [index]; a NaN [velocity] keeps the current one. */
    @JvmStatic external fun springRetarget(state: DoubleArray, index: Int, target: Double, velocity: Double): Boolean

    @JvmStatic external fun tweenValue(
        from: Double, to: Double, durationS: Double, delayS: Double,
        easing: Int, x1: Double, y1: Double, x2: Double, y2: Double,
        elapsedS: Double,
    ): Double

    @JvmStatic external fun staggerDelay(index: Int, count: Int): Double
}
