/*
 * raven-motion: weave-motion springs and tweens for Jetpack Compose.
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.ravenos.motion

/**
 * The kind of movement a spring is used for (weave-motion's `MotionRole`).
 *
 * Spatial roles move things (position, size, scale) and may overshoot in the
 * expressive scheme; effects roles change how things look (opacity, colour)
 * and never overshoot. Order matches weave's `MotionRole::ALL`.
 */
enum class MotionRole {
    /** Small parts and direct feedback: presses, toggles. */
    SpatialFast,

    /** Everyday movement: cards, tiles, menus, layout changes. */
    SpatialDefault,

    /** Large surfaces: sheets, panels, full-screen transitions. */
    SpatialSlow,

    /** Quick opacity and colour changes on small parts. */
    EffectsFast,

    /** Everyday opacity and colour changes. */
    EffectsDefault,

    /** Opacity and colour changes on large surfaces. */
    EffectsSlow,
}

/**
 * A complete set of springs, one per [MotionRole] (weave-motion's `MotionScheme`).
 * Swapping the scheme changes the feel of a whole surface consistently.
 */
enum class MotionScheme {
    /** Brisk, barely overshooting (Material 3 standard). The default. */
    Standard,

    /** Visible bounce on spatial motion (Material 3 expressive). For rare, user-initiated moments. */
    Expressive,

    /** No overshoot anywhere. */
    Calm,
}

/** Start delay of item [index] in a group of [count] items (weave's stagger rule), in milliseconds. */
fun weaveStaggerDelayMillis(index: Int, count: Int): Long {
    NativeMotion.requireLoaded()
    return Math.round(NativeMotion.staggerDelay(index, count) * 1000.0)
}

/**
 * True when the native weave-motion library loaded on this device. False on an ABI raven-motion does not ship; every
 * raven-motion API then throws [IllegalStateException], so a consumer that cannot rule that out uses Compose's own
 * `spring()`/`tween()` instead.
 */
val weaveMotionAvailable: Boolean get() = NativeMotion.loadError == null
