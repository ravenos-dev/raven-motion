/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first

/**
 * A group of frame-driven weave springs that advance together in one native
 * call per frame.
 *
 * Values are snapshot state, so reading [get] in composition, layout or draw
 * updates the UI. Retargeting keeps each spring's position and velocity, so
 * an interrupted motion bends towards its new target instead of restarting.
 * Not thread-safe: drive it from the frame clock (the main thread).
 */
@Stable
class WeaveSpringGroup(initialValues: FloatArray, config: WeaveSpringConfig) {
    /** Number of springs. */
    val size: Int = initialValues.size

    private val state = DoubleArray(size * NativeMotion.SLOT_LEN)
    private val values = Array(size) { mutableFloatStateOf(initialValues[it]) }
    private var moving by mutableStateOf(false)

    init {
        initialValues.forEachIndexed { i, value ->
            require(value.isFinite()) { "initial value $i is $value" }
            val slot = i * NativeMotion.SLOT_LEN
            state[slot] = value.toDouble()
            state[slot + TARGET] = value.toDouble()
            config.encodeInto(state, slot + CONFIG)
        }
    }

    /** Current value of spring [index] (snapshot state). */
    operator fun get(index: Int): Float = values[index].floatValue

    /** Current velocity of spring [index], in units per second. */
    fun velocity(index: Int): Float = state[slotOf(index) + VELOCITY].toFloat()

    /** Destination of spring [index]. */
    fun target(index: Int): Float = state[slotOf(index) + TARGET].toFloat()

    /** Configuration of spring [index]. */
    fun config(index: Int): WeaveSpringConfig = WeaveSpringConfig.decode(state, slotOf(index) + CONFIG)

    /** Replaces the configuration of spring [index], keeping its motion. */
    fun setConfig(index: Int, config: WeaveSpringConfig) {
        config.encodeInto(state, slotOf(index) + CONFIG)
    }

    /**
     * Points spring [index] at [target], keeping its position and velocity.
     * A finite [velocity] replaces the current one (a fling's release speed,
     * or a kick at rest). Returns false, changing nothing, for a non-finite
     * target.
     */
    fun retarget(index: Int, target: Float, velocity: Float = Float.NaN): Boolean {
        val accepted = NativeMotion.springRetarget(state, checkIndex(index), target.toDouble(), velocity.toDouble())
        if (accepted) moving = true
        return accepted
    }

    /** Jumps spring [index] to [value] and stops it there. */
    fun snap(index: Int, value: Float) {
        require(value.isFinite()) { "cannot snap to $value" }
        val slot = slotOf(index)
        state[slot] = value.toDouble()
        state[slot + VELOCITY] = 0.0
        state[slot + TARGET] = value.toDouble()
        values[index].floatValue = value
    }

    /** True when every spring rests on its target. Snapshot state. */
    val isSettled: Boolean get() = !moving

    /**
     * Advances every spring by [dtSeconds] in one native call. Returns true
     * while any spring still moves. Frame-rate independent: weave evaluates
     * the closed form, so one long step equals many short ones.
     */
    fun step(dtSeconds: Double): Boolean {
        val active = NativeMotion.springStep(state, size, dtSeconds)
        check(active >= 0) { "native step rejected the state buffer" }
        publish()
        moving = active > 0
        return moving
    }

    /**
     * Steps once per frame until every spring has settled. Honours
     * [MotionDurationScale] (the system animator scale): a scale of 0, i.e.
     * animations off, jumps straight to the targets.
     */
    suspend fun animateToRest() {
        val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
        if (scale == 0f) {
            for (i in 0 until size) snap(i, target(i))
            moving = false
            return
        }
        var last = NO_FRAME
        while (moving) {
            withFrameNanos { now ->
                if (last != NO_FRAME) step((now - last) / NANOS_PER_SECOND / scale)
                last = now
            }
        }
    }

    /** Runs forever: waits for a retarget, animates to rest, repeats. */
    suspend fun run(): Nothing {
        while (true) {
            snapshotFlow { moving }.first { it }
            animateToRest()
        }
    }

    private fun publish() {
        for (i in 0 until size) values[i].floatValue = state[i * NativeMotion.SLOT_LEN].toFloat()
    }

    private fun checkIndex(index: Int): Int {
        if (index !in 0 until size) throw IndexOutOfBoundsException("spring $index of $size")
        return index
    }

    private fun slotOf(index: Int) = checkIndex(index) * NativeMotion.SLOT_LEN

    private companion object {
        const val VELOCITY = 1
        const val TARGET = 2
        const val CONFIG = 3
        const val NO_FRAME = Long.MIN_VALUE
        const val NANOS_PER_SECOND = 1e9
    }
}

/** A single frame-driven weave spring; a [WeaveSpringGroup] of one. Its [value] is snapshot state. */
@Stable
class WeaveSpring(initialValue: Float, config: WeaveSpringConfig) : State<Float> {
    private val group = WeaveSpringGroup(floatArrayOf(initialValue), config)

    override val value: Float get() = group[0]
    val velocity: Float get() = group.velocity(0)
    val target: Float get() = group.target(0)
    val isSettled: Boolean get() = group.isSettled

    var config: WeaveSpringConfig
        get() = group.config(0)
        set(value) = group.setConfig(0, value)

    /** See [WeaveSpringGroup.retarget]. */
    fun retarget(target: Float, velocity: Float = Float.NaN): Boolean = group.retarget(0, target, velocity)

    /**
     * Points the spring at [target] unless that already is its target: the first composition of
     * [rememberWeaveSpring] would otherwise start the frame loop for a spring already at rest there.
     */
    internal fun follow(target: Float) {
        if (target != this.target) retarget(target)
    }

    fun snap(value: Float) = group.snap(0, value)

    fun step(dtSeconds: Double): Boolean = group.step(dtSeconds)

    suspend fun animateToRest() = group.animateToRest()

    suspend fun run(): Nothing = group.run()
}

/**
 * A frame-driven weave spring that follows [target]. Changing [target]
 * retargets it with its velocity intact; [WeaveSpring.retarget] with a
 * velocity gives it a kick. The spring runs on the composition's frame clock
 * and idles once settled.
 */
@Composable
fun rememberWeaveSpring(
    target: Float,
    role: MotionRole = MotionRole.SpatialDefault,
    scheme: MotionScheme = MotionScheme.Standard,
    initialValue: Float = target,
): WeaveSpring = rememberWeaveSpring(target, WeaveSpringConfig.forRole(role, scheme), initialValue)

/** [rememberWeaveSpring] with an explicit [config]. */
@Composable
fun rememberWeaveSpring(
    target: Float,
    config: WeaveSpringConfig,
    initialValue: Float = target,
): WeaveSpring {
    val spring = remember { WeaveSpring(initialValue, config) }
    LaunchedEffect(spring, config) { spring.config = config }
    LaunchedEffect(spring, target) { spring.follow(target) }
    LaunchedEffect(spring) { spring.run() }
    return spring
}

/**
 * A remembered [WeaveSpringGroup] running on the composition's frame clock.
 * Drive it imperatively with [WeaveSpringGroup.retarget].
 */
@Composable
fun rememberWeaveSpringGroup(
    initialValues: FloatArray,
    config: WeaveSpringConfig,
): WeaveSpringGroup {
    val group = remember { WeaveSpringGroup(initialValues, config) }
    LaunchedEffect(group) { group.run() }
    return group
}
