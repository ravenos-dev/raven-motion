//! Safe half of the bridge: plain numbers and slices in, plain numbers out.
//!
//! Every function here is a thin translation onto `weaver-motion`; no motion
//! maths lives in this crate. Keeping it free of JNI types lets it be unit
//! tested with `cargo test` on the host.

use weaver_motion::{
    solve, stagger_delay, Easing, MotionRole, MotionScheme, Spring, SpringConfig, Tween,
    TweenConfig,
};

/// Doubles per encoded spring configuration:
/// `[mass, stiffness, damping_ratio, position_epsilon, velocity_epsilon]`.
pub const CONFIG_LEN: usize = 5;

/// Doubles per spring slot in a state buffer: `[value, velocity, target]`
/// followed by the encoded configuration. Mirrored in `SpringBuffer.kt`.
pub const SLOT_LEN: usize = 3 + CONFIG_LEN;

const VALUE: usize = 0;
const VELOCITY: usize = 1;
const TARGET: usize = 2;
const CONFIG: usize = 3;

/// Schemes in id order. Mirrored by `MotionScheme.kt` (checked by its tests).
pub const SCHEME_NAMES: [&str; 3] = ["standard", "expressive", "calm"];

/// Longest a settle-duration search runs before giving up, in seconds.
const MAX_SETTLE_S: f64 = 60.0;

/// The scheme with id `id` (its index in [`SCHEME_NAMES`]).
pub fn scheme(id: i32) -> Option<MotionScheme> {
    match id {
        0 => Some(MotionScheme::standard()),
        1 => Some(MotionScheme::expressive()),
        2 => Some(MotionScheme::calm()),
        _ => None,
    }
}

/// The role with id `id` (its index in `MotionRole::ALL`).
pub fn role(id: i32) -> Option<MotionRole> {
    MotionRole::ALL.get(usize::try_from(id).ok()?).copied()
}

/// The spring `scheme` uses for `role`.
pub fn role_spring(scheme_id: i32, role_id: i32) -> Option<SpringConfig> {
    Some(scheme(scheme_id)?.spring(role(role_id)?))
}

/// Flattens a configuration for the JVM side.
pub fn encode(config: &SpringConfig) -> [f64; CONFIG_LEN] {
    [
        config.mass,
        config.stiffness,
        config.damping_ratio,
        config.position_epsilon,
        config.velocity_epsilon,
    ]
}

/// Rebuilds a configuration, validated by weaver-motion. `None` if
/// `encoded` is too short or holds an invalid value.
pub fn decode(encoded: &[f64]) -> Option<SpringConfig> {
    let c = encoded.get(..CONFIG_LEN)?;
    SpringConfig::new(c[0], c[1], c[2])
        .and_then(|config| config.with_position_epsilon(c[3]))
        .and_then(|config| config.with_velocity_epsilon(c[4]))
        .ok()
}

/// Physical part only (mass, stiffness, damping); default tolerances. Used
/// where tolerances do not matter, such as evaluating the closed form.
pub fn physical(mass: f64, stiffness: f64, damping_ratio: f64) -> Option<SpringConfig> {
    SpringConfig::new(mass, stiffness, damping_ratio).ok()
}

/// Position and velocity after `t` seconds, or the target at rest if the
/// spring is invalid (Kotlin validates every config it builds, so this is
/// only a guard).
pub fn solve_at(
    config: Option<SpringConfig>,
    value: f64,
    velocity: f64,
    target: f64,
    t: f64,
) -> (f64, f64) {
    match config {
        Some(config) => solve(&config, value, velocity, target, t),
        None => (target, 0.0),
    }
}

/// Advances every slot of `state` by `dt` seconds, in place. Returns how
/// many springs are still moving.
///
/// A slot with an invalid configuration finishes at its target at once, so
/// one bad spring can neither stall a frame loop nor emit NaN.
pub fn step(state: &mut [f64], dt: f64) -> usize {
    let mut active = 0;
    for slot in state.chunks_exact_mut(SLOT_LEN) {
        let Some(config) = decode(&slot[CONFIG..]) else {
            slot[VALUE] = slot[TARGET];
            slot[VELOCITY] = 0.0;
            continue;
        };
        let mut spring = Spring::with_velocity(slot[VALUE], slot[VELOCITY], slot[TARGET], config);
        if spring.advance(dt) {
            active += 1;
        }
        slot[VALUE] = spring.value();
        slot[VELOCITY] = spring.velocity();
    }
    active
}

/// Points a spring slot at `target` keeping its position and velocity
/// (weave's interruption rule). A finite `velocity` replaces the current
/// one, e.g. a fling's release speed; NaN keeps it.
///
/// Returns `false` and changes nothing for a non-finite target or an
/// invalid slot.
pub fn retarget(slot: &mut [f64], target: f64, velocity: f64) -> bool {
    if slot.len() < SLOT_LEN || !target.is_finite() {
        return false;
    }
    let Some(config) = decode(&slot[CONFIG..]) else {
        return false;
    };
    let current = if velocity.is_finite() {
        velocity
    } else {
        slot[VELOCITY]
    };
    let mut spring = Spring::with_velocity(slot[VALUE], current, slot[TARGET], config);
    spring.set_target(target);
    slot[VALUE] = spring.value();
    slot[VELOCITY] = spring.velocity();
    slot[TARGET] = spring.target();
    true
}

/// Time in seconds after which a spring starting at (`value`, `velocity`)
/// is settled for good under its own tolerances, i.e. the same
/// `Spring::is_settled` test the frame stepper uses.
///
/// An underdamped spring can pass the test for an instant (at a turning
/// point) and fail it again, so the search walks the closed form in steps
/// of 1/64 of the natural period, takes the first sample of a run that stays
/// settled for a whole period, and bisects the crossing before it. Returns 0
/// if already settled and caps at [`MAX_SETTLE_S`].
pub fn settle_duration(config: &SpringConfig, value: f64, velocity: f64, target: f64) -> f64 {
    if !(value.is_finite() && velocity.is_finite() && target.is_finite()) {
        return 0.0;
    }
    let settled = |t: f64| {
        let (x, v) = solve(config, value, velocity, target, t);
        Spring::with_velocity(x, v, target, *config).is_settled()
    };
    if settled(0.0) {
        return 0.0;
    }

    let period = config.natural_period();
    let h = period / 64.0;
    let (mut t, mut last_unsettled, mut streak) = (0.0, 0.0, 0.0);
    while streak < period {
        t += h;
        if t > MAX_SETTLE_S {
            return MAX_SETTLE_S;
        }
        if settled(t) {
            streak += h;
        } else {
            last_unsettled = t;
            streak = 0.0;
        }
    }

    let (mut lo, mut hi) = (last_unsettled, last_unsettled + h);
    for _ in 0..48 {
        let mid = 0.5 * (lo + hi);
        if settled(mid) {
            hi = mid;
        } else {
            lo = mid;
        }
    }
    hi
}

/// Easing with id `id`: 0 linear, 1 ease-in, 2 ease-out, 3 ease-in-out,
/// 4 cubic bezier (`x1, y1, x2, y2`). Mirrored in `WeaveEasing.kt`.
pub fn easing(id: i32, x1: f64, y1: f64, x2: f64, y2: f64) -> Option<Easing> {
    Some(match id {
        0 => Easing::Linear,
        1 => Easing::EaseIn,
        2 => Easing::EaseOut,
        3 => Easing::EaseInOut,
        4 => Easing::CubicBezier(x1, y1, x2, y2),
        _ => return None,
    })
}

/// Value of a tween from `from` to `to` after `elapsed` seconds. An
/// unknown easing falls back to linear.
#[allow(clippy::too_many_arguments)]
pub fn tween_value(
    from: f64,
    to: f64,
    duration: f64,
    delay: f64,
    easing_id: i32,
    bezier: [f64; 4],
    elapsed: f64,
) -> f64 {
    let easing = easing(easing_id, bezier[0], bezier[1], bezier[2], bezier[3]).unwrap_or_default();
    let config = TweenConfig::new(duration)
        .with_delay(delay)
        .with_easing(easing);
    let mut tween = Tween::new(from, to, config);
    tween.advance(elapsed);
    tween.value()
}

/// Start delay of item `index` in a group of `count`, in seconds.
pub fn stagger(index: i32, count: i32) -> f64 {
    stagger_delay(index.max(0) as usize, count.max(0) as usize)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn slot(value: f64, velocity: f64, target: f64, config: &SpringConfig) -> [f64; SLOT_LEN] {
        let mut slot = [0.0; SLOT_LEN];
        slot[..3].copy_from_slice(&[value, velocity, target]);
        slot[CONFIG..].copy_from_slice(&encode(config));
        slot
    }

    fn expressive_fast() -> SpringConfig {
        role_spring(1, 0).unwrap()
    }

    #[test]
    fn ids_follow_weave_order() {
        assert_eq!(role(0), Some(MotionRole::SpatialFast));
        assert_eq!(role(5), Some(MotionRole::EffectsSlow));
        assert_eq!(role(6), None);
        assert_eq!(role(-1), None);
        assert!(scheme(3).is_none());
        let standard_fast = role_spring(0, 0).unwrap();
        assert_eq!(
            (standard_fast.stiffness, standard_fast.damping_ratio),
            (1400.0, 0.9)
        );
    }

    #[test]
    fn config_round_trips_and_rejects_invalid() {
        let config = role_spring(0, 4).unwrap();
        assert_eq!(decode(&encode(&config)), Some(config));
        assert!(decode(&[1.0, -5.0, 0.5, 0.01, 0.01]).is_none());
        assert!(decode(&[1.0, 100.0, f64::NAN, 0.01, 0.01]).is_none());
        assert!(decode(&[1.0, 100.0]).is_none());
    }

    #[test]
    fn batch_step_matches_single_springs() {
        let a = expressive_fast();
        let b = role_spring(0, 2).unwrap();
        let mut state = [slot(0.0, 0.0, 100.0, &a), slot(50.0, -300.0, 0.0, &b)].concat();
        let mut sa = Spring::new(0.0, 100.0, a);
        let mut sb = Spring::with_velocity(50.0, -300.0, 0.0, b);
        for _ in 0..10 {
            step(&mut state, 1.0 / 90.0);
            sa.advance(1.0 / 90.0);
            sb.advance(1.0 / 90.0);
        }
        assert_eq!((state[0], state[1]), (sa.value(), sa.velocity()));
        assert_eq!(
            (state[SLOT_LEN], state[SLOT_LEN + 1]),
            (sb.value(), sb.velocity())
        );
    }

    #[test]
    fn stepping_is_frame_rate_independent() {
        let config = expressive_fast();
        let mut coarse = slot(0.0, 0.0, 1.0, &config);
        let mut fine = coarse;
        step(&mut coarse, 0.1);
        for _ in 0..12 {
            step(&mut fine, 0.1 / 12.0);
        }
        assert!(
            (coarse[0] - fine[0]).abs() < 1e-9,
            "{} vs {}",
            coarse[0],
            fine[0]
        );
        assert!((coarse[1] - fine[1]).abs() < 1e-7);
    }

    #[test]
    fn step_settles_on_target_and_reports_idle() {
        let mut state = slot(0.0, 0.0, 1.0, &role_spring(0, 3).unwrap());
        let mut frames = 0;
        while step(&mut state, 1.0 / 60.0) > 0 {
            frames += 1;
            assert!(frames < 600, "never settled");
        }
        assert_eq!((state[0], state[1]), (1.0, 0.0));
    }

    #[test]
    fn invalid_slot_finishes_at_target() {
        let mut state = slot(0.0, 3.0, 7.0, &expressive_fast());
        state[CONFIG + 1] = -1.0; // negative stiffness
        assert_eq!(step(&mut state, 1.0 / 60.0), 0);
        assert_eq!((state[0], state[1]), (7.0, 0.0));
    }

    #[test]
    fn retarget_keeps_position_and_velocity() {
        let mut state = slot(0.0, 0.0, 100.0, &expressive_fast());
        for _ in 0..5 {
            step(&mut state, 1.0 / 60.0);
        }
        let (value, velocity) = (state[0], state[1]);
        assert!(velocity > 0.0);
        assert!(retarget(&mut state, -40.0, f64::NAN));
        assert_eq!((state[0], state[1], state[2]), (value, velocity, -40.0));
        // The next frame still moves forwards: momentum carries through.
        step(&mut state, 1.0 / 120.0);
        assert!(state[0] > value);
    }

    #[test]
    fn retarget_can_inject_velocity_and_rejects_nan() {
        let mut state = slot(1.0, 0.0, 1.0, &expressive_fast());
        assert!(retarget(&mut state, 1.0, -8.0));
        assert_eq!(state[1], -8.0);
        assert!(
            step(&mut state, 1.0 / 60.0) > 0,
            "kick at rest must start motion"
        );
        let before = state;
        assert!(!retarget(&mut state, f64::NAN, 0.0));
        assert!(!retarget(&mut state, f64::INFINITY, 0.0));
        assert_eq!(state, before);
    }

    #[test]
    fn settle_duration_matches_frame_stepper() {
        for (config, v0) in [
            (expressive_fast(), 0.0),
            (expressive_fast(), 2500.0),
            (role_spring(0, 1).unwrap(), -400.0),
            (role_spring(2, 2).unwrap(), 0.0),
            (SpringConfig::unit_mass(200.0, 4.0).unwrap(), 0.0),
            (SpringConfig::unit_mass(300.0, 0.1).unwrap(), 0.0),
        ] {
            let d = settle_duration(&config, 0.0, v0, 100.0);
            assert!(d > 0.0 && d < MAX_SETTLE_S, "{config:?}: {d}");
            // Settled at d and at every later sample; not settled just before.
            let at = |t: f64| {
                let (x, v) = solve(&config, 0.0, v0, 100.0, t);
                Spring::with_velocity(x, v, 100.0, config).is_settled()
            };
            assert!(!at(d - 1e-4), "{config:?} settled before {d}");
            for i in 0..2000 {
                assert!(at(d + i as f64 * 1e-3), "{config:?} unsettled after {d}");
            }
        }
    }

    #[test]
    fn settle_duration_edge_cases() {
        let config = expressive_fast();
        assert_eq!(settle_duration(&config, 5.0, 0.0, 5.0), 0.0);
        assert_eq!(settle_duration(&config, f64::NAN, 0.0, 5.0), 0.0);
    }

    #[test]
    fn tween_follows_weave_easing() {
        let linear = |t| tween_value(0.0, 10.0, 1.0, 0.0, 0, [0.0; 4], t);
        assert_eq!(linear(0.0), 0.0);
        assert!((linear(0.25) - 2.5).abs() < 1e-12);
        assert_eq!(linear(2.0), 10.0);
        // Delay holds the start value.
        assert_eq!(tween_value(0.0, 10.0, 1.0, 0.5, 0, [0.0; 4], 0.4), 0.0);
        // Ease-in-out is symmetric around the midpoint.
        assert!((tween_value(0.0, 1.0, 1.0, 0.0, 3, [0.0; 4], 0.5) - 0.5).abs() < 1e-12);
        // Unknown easing falls back to linear rather than failing.
        assert!((tween_value(0.0, 10.0, 1.0, 0.0, 99, [0.0; 4], 0.5) - 5.0).abs() < 1e-12);
    }

    #[test]
    fn stagger_clamps_inputs() {
        assert_eq!(stagger(-3, 5), 0.0);
        assert_eq!(stagger(0, 0), 0.0);
        assert!((stagger(1, 4) - 0.030).abs() < 1e-12);
    }
}
