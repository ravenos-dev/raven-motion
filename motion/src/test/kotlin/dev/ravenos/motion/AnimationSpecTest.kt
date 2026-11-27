/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Compose adapter, exercised through Compose's own animation driver. */
class AnimationSpecTest {
    private val role = MotionRole.SpatialDefault
    private val scheme = MotionScheme.Expressive
    private val config = WeaveSpringConfig.forRole(role, scheme)

    private fun animation(from: Float, to: Float, velocity: Float = 0f) = TargetBasedAnimation(
        animationSpec = weaveSpring(role, scheme),
        typeConverter = Float.VectorConverter,
        initialValue = from,
        targetValue = to,
        initialVelocityVector = AnimationVector1D(velocity),
    )

    @Test
    fun followsTheRustSpringAndEndsOnTarget() {
        val anim = animation(0f, 100f)
        val seconds = anim.durationNanos / 1e9
        assertTrue("duration=$seconds", seconds in 0.2..1.5)
        for (ms in listOf(16L, 50L, 120L, 300L)) {
            val expected = NativeMotion.solveValue(1.0, config.stiffness, config.dampingRatio, 0.0, 0.0, 100.0, ms / 1000.0)
            assertEquals(expected.toFloat(), anim.getValueFromNanos(ms * 1_000_000), 1e-3f)
        }
        assertEquals(100f, anim.getValueFromNanos(anim.durationNanos))
        // Settled at the reported duration, by weave's own tolerances.
        val last = anim.durationNanos - 1
        assertEquals(100f, anim.getValueFromNanos(last), config.positionEpsilon.toFloat())
    }

    @Test
    fun interruptionCarriesVelocity() {
        val first = animation(0f, 100f)
        val t = 80_000_000L
        val value = first.getValueFromNanos(t)
        val velocity = (first.getVelocityVectorFromNanos(t) as AnimationVector1D).value
        assertTrue(velocity > 0f)
        // What animateFloatAsState does when the target flips mid-flight.
        val second = animation(value, 0f, velocity)
        assertEquals(value, second.getValueFromNanos(0))
        assertEquals(velocity, (second.getVelocityVectorFromNanos(0) as AnimationVector1D).value, 1e-3f)
        assertTrue("still moving forwards right after the flip", second.getValueFromNanos(4_000_000) > value)
    }

    @Test
    fun multiDimensionalUsesTheSlowestDimension() {
        val pair = TwoWayConverter<Pair<Float, Float>, AnimationVector2D>(
            convertToVector = { AnimationVector2D(it.first, it.second) },
            convertFromVector = { it.v1 to it.v2 },
        )
        val both = TargetBasedAnimation(weaveSpring(role, scheme), pair, 0f to 0f, 10f to 400f)
        val near = animation(0f, 10f)
        val far = animation(0f, 400f)
        assertEquals(maxOf(near.durationNanos, far.durationNanos), both.durationNanos)
        assertEquals(10f to 400f, both.getValueFromNanos(both.durationNanos))
    }

    @Test
    fun tweenFollowsWeaveEasing() {
        val anim = TargetBasedAnimation(
            weaveTween(durationMillis = 100, delayMillis = 20, easing = WeaveEasing.Linear),
            Float.VectorConverter, 0f, 10f,
        )
        assertEquals(120_000_000L, anim.durationNanos)
        assertEquals(0f, anim.getValueFromNanos(10_000_000))
        assertEquals(5f, anim.getValueFromNanos(70_000_000), 1e-4f)
        assertEquals(100f, (anim.getVelocityVectorFromNanos(70_000_000) as AnimationVector1D).value, 0.5f)
        assertEquals(10f, anim.getValueFromNanos(anim.durationNanos))
    }

    @Test
    fun specsCompareByValue() {
        assertEquals(weaveSpring<Float>(role, scheme), weaveSpring<Float>(role, scheme))
        assertEquals(weaveTween<Float>(150), weaveTween<Float>(150))
    }

    @Test
    fun factoriesValidateThroughWeave() {
        val c = WeaveSpringConfig.fromResponse(0.5, 0.7)
        assertEquals(1.0, c.mass, 0.0)
        assertEquals(0.7, c.dampingRatio, 0.0)
        assertEquals(0.5, 2 * Math.PI / kotlin.math.sqrt(c.stiffness), 1e-12)
        assertEquals(0.7, WeaveSpringConfig.fromDurationBounce(0.5, 0.3).dampingRatio, 1e-12)
        assertThrows(IllegalArgumentException::class.java) { WeaveSpringConfig.fromResponse(-1.0, 0.5) }
        assertThrows(IllegalArgumentException::class.java) { WeaveSpringConfig.fromDurationBounce(0.3, 1.5) }
        assertThrows(IllegalArgumentException::class.java) { c.withSettleThreshold(Double.NaN) }
        val px = c.withSettleThreshold(0.5)
        assertEquals(0.5, px.positionEpsilon, 0.0)
        assertEquals(0.5 * kotlin.math.sqrt(c.stiffness), px.velocityEpsilon, 1e-9)
    }

    @Test
    fun staggerFollowsWeave() {
        assertEquals(0L, weaveStaggerDelayMillis(0, 5))
        assertEquals(30L, weaveStaggerDelayMillis(1, 5))
        assertEquals(weaveStaggerDelayMillis(7, 20), weaveStaggerDelayMillis(15, 20))
    }
}
