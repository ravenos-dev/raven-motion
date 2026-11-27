/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Kotlin enums index into weave's tables by ordinal; prove they have not drifted. */
class NativeParityTest {
    private fun snake(name: String) = name.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()

    @Test
    fun rolesMatchWeave() {
        assertEquals(MotionRole.entries.size, NativeMotion.roleCount())
        MotionRole.entries.forEach { assertEquals(snake(it.name), NativeMotion.roleName(it.ordinal)) }
        assertNull(NativeMotion.roleName(MotionRole.entries.size))
    }

    @Test
    fun schemesMatchWeave() {
        MotionScheme.entries.forEach { assertEquals(snake(it.name), NativeMotion.schemeName(it.ordinal)) }
        assertNull(NativeMotion.schemeName(MotionScheme.entries.size))
    }

    @Test
    fun roleTokensAreWeaves() {
        val fast = WeaveSpringConfig.forRole(MotionRole.SpatialFast)
        assertEquals(1400.0, fast.stiffness, 0.0)
        assertEquals(0.9, fast.dampingRatio, 0.0)
        val bouncy = WeaveSpringConfig.forRole(MotionRole.SpatialFast, MotionScheme.Expressive)
        assertEquals(800.0, bouncy.stiffness, 0.0)
        assertEquals(0.6, bouncy.dampingRatio, 0.0)
        // Effects springs settle at one 8-bit step.
        assertEquals(1.0 / 255.0, WeaveSpringConfig.forRole(MotionRole.EffectsDefault).positionEpsilon, 1e-15)
    }
}
