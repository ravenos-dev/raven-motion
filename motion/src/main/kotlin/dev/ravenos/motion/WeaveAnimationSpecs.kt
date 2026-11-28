/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.VectorizedFloatAnimationSpec
import androidx.compose.runtime.Immutable

/**
 * A weave-motion spring as a Compose [FiniteAnimationSpec], for
 * `animate*AsState`, `Animatable.animateTo`, `updateTransition` and friends:
 *
 * ```
 * val offset by animateFloatAsState(target, weaveSpring(MotionRole.SpatialDefault, MotionScheme.Expressive))
 * ```
 *
 * Values come from weave's exact closed form, so interrupting an animation
 * hands the true current velocity to the next one (Compose passes it on), and
 * the duration is the time weave's own settle test passes for good.
 */
fun <T> weaveSpring(
    role: MotionRole = MotionRole.SpatialDefault,
    scheme: MotionScheme = MotionScheme.Standard,
): FiniteAnimationSpec<T> = weaveSpring(WeaveSpringConfig.forRole(role, scheme))

/** A spring spec for an explicit [config]. */
fun <T> weaveSpring(config: WeaveSpringConfig): FiniteAnimationSpec<T> = WeaveSpec(WeaveFloatSpringSpec(config))

/**
 * A weave-motion tween as a Compose spec. Tweens carry no velocity: an
 * interrupted tween restarts from the current value, which suits effects
 * (opacity, colour) rather than spatial motion.
 */
fun <T> weaveTween(
    durationMillis: Int = 200,
    delayMillis: Int = 0,
    easing: WeaveEasing = WeaveEasing.EaseInOut,
): FiniteAnimationSpec<T> {
    NativeMotion.requireLoaded()
    return WeaveSpec(WeaveFloatTweenSpec(durationMillis, delayMillis, easing))
}

/** Lifts a per-dimension [FloatAnimationSpec] to any type, like Compose's own specs do. */
@Immutable
private data class WeaveSpec<T>(private val perDimension: FloatAnimationSpec) : FiniteAnimationSpec<T> {
    override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<T, V>): VectorizedFiniteAnimationSpec<V> =
        VectorizedFloatAnimationSpec(perDimension)
}

private const val NANOS_PER_SECOND = 1e9

internal data class WeaveFloatSpringSpec(val config: WeaveSpringConfig) : FloatAnimationSpec {
    override fun getValueFromNanos(playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float) =
        with(config) {
            NativeMotion.solveValue(
                mass, stiffness, dampingRatio,
                initialValue.toDouble(), initialVelocity.toDouble(), targetValue.toDouble(),
                playTimeNanos / NANOS_PER_SECOND,
            ).toFloat()
        }

    override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float) =
        with(config) {
            NativeMotion.solveVelocity(
                mass, stiffness, dampingRatio,
                initialValue.toDouble(), initialVelocity.toDouble(), targetValue.toDouble(),
                playTimeNanos / NANOS_PER_SECOND,
            ).toFloat()
        }

    override fun getDurationNanos(initialValue: Float, targetValue: Float, initialVelocity: Float): Long =
        with(config) {
            val seconds = NativeMotion.settleDuration(
                mass, stiffness, dampingRatio, positionEpsilon, velocityEpsilon,
                initialValue.toDouble(), initialVelocity.toDouble(), targetValue.toDouble(),
            )
            (seconds * NANOS_PER_SECOND).toLong()
        }

    /** Settled means at rest. */
    override fun getEndVelocity(initialValue: Float, targetValue: Float, initialVelocity: Float): Float = 0f
}

internal data class WeaveFloatTweenSpec(
    val durationMillis: Int,
    val delayMillis: Int,
    val easing: WeaveEasing,
) : FloatAnimationSpec {
    override fun getValueFromNanos(playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float) =
        NativeMotion.tweenValue(
            initialValue.toDouble(), targetValue.toDouble(),
            durationMillis / 1000.0, delayMillis / 1000.0,
            easing.id, easing.x1, easing.y1, easing.x2, easing.y2,
            playTimeNanos / NANOS_PER_SECOND,
        ).toFloat()

    /** Backward difference over one millisecond, as Compose's own tween does. */
    override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: Float, targetValue: Float, initialVelocity: Float): Float {
        if (playTimeNanos <= 0L) return initialVelocity
        val earlier = (playTimeNanos - NANOS_PER_MILLI).coerceAtLeast(0L)
        val delta = getValueFromNanos(playTimeNanos, initialValue, targetValue, initialVelocity) -
            getValueFromNanos(earlier, initialValue, targetValue, initialVelocity)
        return (delta * NANOS_PER_SECOND / (playTimeNanos - earlier)).toFloat()
    }

    override fun getDurationNanos(initialValue: Float, targetValue: Float, initialVelocity: Float): Long =
        (delayMillis.coerceAtLeast(0) + durationMillis.coerceAtLeast(0)) * NANOS_PER_MILLI

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
