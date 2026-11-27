/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

import androidx.compose.runtime.Immutable

/** A weave-motion easing curve for [weaveTween]. Ids mirror `bridge::easing`. */
@Immutable
@ConsistentCopyVisibility
data class WeaveEasing private constructor(
    internal val id: Int,
    internal val x1: Double = 0.0,
    internal val y1: Double = 0.0,
    internal val x2: Double = 0.0,
    internal val y2: Double = 0.0,
) {
    companion object {
        val Linear = WeaveEasing(0)
        val EaseIn = WeaveEasing(1)
        val EaseOut = WeaveEasing(2)
        val EaseInOut = WeaveEasing(3)

        /** CSS-style cubic bezier through (0,0), ([x1],[y1]), ([x2],[y2]), (1,1). */
        fun cubicBezier(x1: Double, y1: Double, x2: Double, y2: Double) = WeaveEasing(4, x1, y1, x2, y2)
    }
}
