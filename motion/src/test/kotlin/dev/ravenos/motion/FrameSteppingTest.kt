/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FrameSteppingTest {
    private val bouncy = WeaveSpringConfig.forRole(MotionRole.SpatialFast, MotionScheme.Expressive)

    /** A frame clock that ticks a fixed interval per frame, without a UI. */
    private class FakeFrameClock(private val frameNanos: Long) : MonotonicFrameClock {
        var frames = 0
        private var now = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frames++
            now += frameNanos
            return onFrame(now)
        }
    }

    @Test
    fun followingTheTargetItRestsOnStartsNothing() {
        // rememberWeaveSpring's first composition: initialValue == target. No retarget, no frame loop.
        val spring = WeaveSpring(5f, bouncy)
        spring.follow(5f)
        assertTrue(spring.isSettled)
        spring.follow(6f)
        assertFalse(spring.isSettled)
        assertEquals(6f, spring.target)
    }

    @Test
    fun nativeLibraryLoadedOnTheHost() {
        assertTrue(weaveMotionAvailable)
        NativeMotion.requireLoaded()
    }

    @Test
    fun stepMatchesClosedForm() {
        val spring = WeaveSpring(0f, bouncy)
        spring.retarget(100f)
        repeat(6) { spring.step(1.0 / 60) }
        val expected = NativeMotion.solveValue(1.0, bouncy.stiffness, bouncy.dampingRatio, 0.0, 0.0, 100.0, 0.1)
        assertEquals(expected, spring.value.toDouble(), 1e-4)
    }

    @Test
    fun frameRateIndependent() {
        val at60 = WeaveSpring(0f, bouncy).apply { retarget(100f) }
        val at120 = WeaveSpring(0f, bouncy).apply { retarget(100f) }
        repeat(9) { at60.step(1.0 / 60) }
        repeat(18) { at120.step(1.0 / 120) }
        assertEquals(at60.value, at120.value, 1e-3f)
        assertEquals(at60.velocity, at120.velocity, 1e-2f)
    }

    @Test
    fun retargetKeepsPositionAndVelocity() {
        val spring = WeaveSpring(0f, bouncy).apply { retarget(100f) }
        repeat(4) { spring.step(1.0 / 60) }
        val (value, velocity) = spring.value to spring.velocity
        assertTrue(velocity > 0f)
        assertTrue(spring.retarget(-50f))
        assertEquals(value, spring.value)
        assertEquals(velocity, spring.velocity)
        assertEquals(-50f, spring.target)
        spring.step(1.0 / 240)
        assertTrue("momentum must carry through the retarget", spring.value > value)
    }

    @Test
    fun kickAtRestStartsMotionAndRejectsNaN() {
        val spring = WeaveSpring(10f, bouncy)
        assertTrue(spring.isSettled)
        assertFalse(spring.retarget(Float.NaN))
        assertTrue(spring.isSettled)
        assertTrue(spring.retarget(10f, velocity = -600f))
        assertFalse(spring.isSettled)
        assertTrue(spring.step(1.0 / 60))
        assertTrue(spring.value < 10f)
    }

    @Test
    fun groupStepsLikeIndividualSprings() {
        val slow = WeaveSpringConfig.forRole(MotionRole.SpatialSlow)
        val group = WeaveSpringGroup(floatArrayOf(0f, 50f), bouncy).apply {
            setConfig(1, slow)
            retarget(0, 100f)
            retarget(1, 0f, velocity = 300f)
        }
        val a = WeaveSpring(0f, bouncy).apply { retarget(100f) }
        val b = WeaveSpring(50f, slow).apply { retarget(0f, velocity = 300f) }
        repeat(7) {
            group.step(1.0 / 90)
            a.step(1.0 / 90)
            b.step(1.0 / 90)
        }
        assertEquals(a.value, group[0])
        assertEquals(b.value, group[1])
        assertEquals(b.velocity, group.velocity(1))
    }

    @Test
    fun animateToRestRunsOnFramesAndLandsExactly() {
        val clock = FakeFrameClock(frameNanos = 8_333_333L) // 120 Hz
        val spring = WeaveSpring(0f, bouncy).apply { retarget(100f) }
        var overshoot = 0f
        runBlocking(clock) {
            spring.animateToRest()
        }
        assertTrue(spring.isSettled)
        assertEquals(100f, spring.value)
        assertEquals(0f, spring.velocity)
        // Duration is the spring's, not a frame count: well under a second at 120 Hz.
        assertTrue("frames=${clock.frames}", clock.frames in 20..120)

        // The expressive fast spring overshoots ~9.5%: check it actually bounced.
        val probe = WeaveSpring(0f, bouncy).apply { retarget(100f) }
        repeat(60) { probe.step(1.0 / 120); overshoot = maxOf(overshoot, probe.value - 100f) }
        assertTrue("overshoot=$overshoot", abs(overshoot - 9.5f) < 1.5f)
    }

    @Test
    fun animationsOffSnapsWithoutFrames() {
        val clock = FakeFrameClock(16_666_667L)
        val off = object : MotionDurationScale {
            override val scaleFactor = 0f
        }
        val spring = WeaveSpring(0f, bouncy).apply { retarget(42f) }
        runBlocking(clock + off) { spring.animateToRest() }
        assertEquals(0, clock.frames)
        assertEquals(42f, spring.value)
        assertTrue(spring.isSettled)
    }

    @Test
    fun durationScaleSlowsTheSpring() {
        val normal = FakeFrameClock(16_666_667L)
        val slow = FakeFrameClock(16_666_667L)
        val doubled = object : MotionDurationScale {
            override val scaleFactor = 2f
        }
        runBlocking(normal) { WeaveSpring(0f, bouncy).apply { retarget(100f) }.animateToRest() }
        runBlocking(slow + doubled) { WeaveSpring(0f, bouncy).apply { retarget(100f) }.animateToRest() }
        assertTrue("${slow.frames} vs ${normal.frames}", slow.frames > normal.frames * 3 / 2)
    }
}
