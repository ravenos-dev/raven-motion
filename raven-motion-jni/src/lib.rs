//! JNI bridge: lets the raven-motion Kotlin library drive weave-motion.
//!
//! Kotlin owns all state. Springs live in a `DoubleArray` the Kotlin side
//! allocates (see `bridge::SLOT_LEN`) and passes in on every call, so nothing
//! is allocated, freed or leaked across the boundary, and a whole group of
//! springs advances in one call per frame.
//!
//! JNI is spoken directly through the function table instead of a bindings
//! crate, keeping the stack dependency-free. Only the table entries below are
//! used; their indices are fixed by the JNI specification. Every exported
//! function is a thin shim over the safe, unit-tested [`bridge`] module.
//!
//! The Kotlin peer is `dev.ravenos.motion.NativeMotion`.

#![allow(non_snake_case, clippy::missing_safety_doc, clippy::too_many_arguments)]

mod bridge;

use bridge::{CONFIG_LEN, SLOT_LEN};
use core::ffi::{c_char, c_void};
use weaver_motion::{MotionRole, SpringConfig};

type Env = *mut *const *const c_void;
type JObject = *mut c_void;

const NEW_STRING_UTF: usize = 167;
const GET_ARRAY_LENGTH: usize = 171;
const GET_DOUBLE_ARRAY_REGION: usize = 206;
const SET_DOUBLE_ARRAY_REGION: usize = 214;
const GET_PRIMITIVE_ARRAY_CRITICAL: usize = 222;
const RELEASE_PRIMITIVE_ARRAY_CRITICAL: usize = 223;

/// Fetches entry `idx` of the JNI function table as a typed function pointer.
unsafe fn jni<T: Copy>(env: Env, idx: usize) -> T {
    debug_assert_eq!(
        core::mem::size_of::<T>(),
        core::mem::size_of::<*const c_void>()
    );
    core::mem::transmute_copy(&*(*env).add(idx))
}

unsafe fn array_len(env: Env, array: JObject) -> usize {
    if array.is_null() {
        return 0;
    }
    let get_len: unsafe extern "system" fn(Env, JObject) -> i32 = jni(env, GET_ARRAY_LENGTH);
    get_len(env, array).max(0) as usize
}

unsafe fn read_doubles(env: Env, array: JObject, start: usize, out: &mut [f64]) {
    let get: unsafe extern "system" fn(Env, JObject, i32, i32, *mut f64) =
        jni(env, GET_DOUBLE_ARRAY_REGION);
    get(env, array, start as i32, out.len() as i32, out.as_mut_ptr());
}

unsafe fn write_doubles(env: Env, array: JObject, start: usize, data: &[f64]) {
    let set: unsafe extern "system" fn(Env, JObject, i32, i32, *const f64) =
        jni(env, SET_DOUBLE_ARRAY_REGION);
    set(env, array, start as i32, data.len() as i32, data.as_ptr());
}

/// Writes `config` into the first [`CONFIG_LEN`] doubles of `out`.
/// Returns JNI false (0) if there is no config or `out` is too short.
unsafe fn write_config(env: Env, out: JObject, config: Option<SpringConfig>) -> u8 {
    match config {
        Some(config) if array_len(env, out) >= CONFIG_LEN => {
            write_doubles(env, out, 0, &bridge::encode(&config));
            1
        }
        _ => 0,
    }
}

/// Number of motion roles weave knows. Kotlin checks it against `MotionRole`.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_roleCount(
    _env: Env,
    _class: JObject,
) -> i32 {
    MotionRole::ALL.len() as i32
}

/// snake_case name of role `id`, or null.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_roleName(
    env: Env,
    _class: JObject,
    id: i32,
) -> JObject {
    let Some(role) = bridge::role(id) else {
        return core::ptr::null_mut();
    };
    new_string(env, role.name())
}

/// Name of scheme `id`, or null.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_schemeName(
    env: Env,
    _class: JObject,
    id: i32,
) -> JObject {
    let Some(name) = usize::try_from(id)
        .ok()
        .and_then(|i| bridge::SCHEME_NAMES.get(i))
    else {
        return core::ptr::null_mut();
    };
    new_string(env, name)
}

unsafe fn new_string(env: Env, name: &str) -> JObject {
    let mut buf = [0u8; 32];
    let len = name.len().min(buf.len() - 1);
    buf[..len].copy_from_slice(&name.as_bytes()[..len]);
    let new_string: unsafe extern "system" fn(Env, *const c_char) -> JObject =
        jni(env, NEW_STRING_UTF);
    new_string(env, buf.as_ptr() as *const c_char)
}

/// Writes the spring `scheme` uses for `role` into `out`.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_roleSpring(
    env: Env,
    _class: JObject,
    scheme: i32,
    role: i32,
    out: JObject,
) -> u8 {
    write_config(env, out, bridge::role_spring(scheme, role))
}

/// SwiftUI-style `spring(response:dampingFraction:)` into `out`.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_springFromResponse(
    env: Env,
    _class: JObject,
    response_s: f64,
    damping_ratio: f64,
    out: JObject,
) -> u8 {
    write_config(
        env,
        out,
        SpringConfig::from_response(response_s, damping_ratio).ok(),
    )
}

/// Spring from a perceptual duration and a bounce in (-1, 1] into `out`.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_springFromDurationBounce(
    env: Env,
    _class: JObject,
    duration_s: f64,
    bounce: f64,
    out: JObject,
) -> u8 {
    write_config(
        env,
        out,
        SpringConfig::from_duration_bounce(duration_s, bounce).ok(),
    )
}

/// Applies weave's per-unit settle threshold to the config in `config`, in place.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_springWithSettleThreshold(
    env: Env,
    _class: JObject,
    config: JObject,
    threshold: f64,
) -> u8 {
    if array_len(env, config) < CONFIG_LEN {
        return 0;
    }
    let mut encoded = [0.0; CONFIG_LEN];
    read_doubles(env, config, 0, &mut encoded);
    let updated = bridge::decode(&encoded).and_then(|c| c.with_settle_threshold(threshold).ok());
    write_config(env, config, updated)
}

/// Closed-form position after `t` seconds.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_solveValue(
    _env: Env,
    _class: JObject,
    mass: f64,
    stiffness: f64,
    damping_ratio: f64,
    value: f64,
    velocity: f64,
    target: f64,
    t: f64,
) -> f64 {
    bridge::solve_at(
        bridge::physical(mass, stiffness, damping_ratio),
        value,
        velocity,
        target,
        t,
    )
    .0
}

/// Closed-form velocity after `t` seconds.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_solveVelocity(
    _env: Env,
    _class: JObject,
    mass: f64,
    stiffness: f64,
    damping_ratio: f64,
    value: f64,
    velocity: f64,
    target: f64,
    t: f64,
) -> f64 {
    bridge::solve_at(
        bridge::physical(mass, stiffness, damping_ratio),
        value,
        velocity,
        target,
        t,
    )
    .1
}

/// Seconds until the spring is settled for good (0 for an invalid config).
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_settleDuration(
    _env: Env,
    _class: JObject,
    mass: f64,
    stiffness: f64,
    damping_ratio: f64,
    position_epsilon: f64,
    velocity_epsilon: f64,
    value: f64,
    velocity: f64,
    target: f64,
) -> f64 {
    match bridge::decode(&[
        mass,
        stiffness,
        damping_ratio,
        position_epsilon,
        velocity_epsilon,
    ]) {
        Some(config) => bridge::settle_duration(&config, value, velocity, target),
        None => 0.0,
    }
}

/// Advances the first `count` spring slots of `state` by `dt` seconds.
/// Returns how many still move, or -1 if `state` is too short.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_springStep(
    env: Env,
    _class: JObject,
    state: JObject,
    count: i32,
    dt: f64,
) -> i32 {
    let Ok(count) = usize::try_from(count) else {
        return -1;
    };
    let n = count * SLOT_LEN;
    if array_len(env, state) < n {
        return -1;
    }
    if n == 0 {
        return 0;
    }
    // Critical access hands over the array's own memory with no copy.
    // Nothing between get and release calls back into the JVM or blocks.
    let get: unsafe extern "system" fn(Env, JObject, *mut u8) -> *mut c_void =
        jni(env, GET_PRIMITIVE_ARRAY_CRITICAL);
    let release: unsafe extern "system" fn(Env, JObject, *mut c_void, i32) =
        jni(env, RELEASE_PRIMITIVE_ARRAY_CRITICAL);
    let ptr = get(env, state, core::ptr::null_mut());
    if ptr.is_null() {
        return -1;
    }
    let active = bridge::step(core::slice::from_raw_parts_mut(ptr as *mut f64, n), dt);
    release(env, state, ptr, 0);
    active as i32
}

/// Retargets slot `index` of `state`, keeping position and velocity unless
/// `velocity` is finite. Returns false and changes nothing if rejected.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_springRetarget(
    env: Env,
    _class: JObject,
    state: JObject,
    index: i32,
    target: f64,
    velocity: f64,
) -> u8 {
    let Ok(index) = usize::try_from(index) else {
        return 0;
    };
    let start = index * SLOT_LEN;
    if array_len(env, state) < start + SLOT_LEN {
        return 0;
    }
    let mut slot = [0.0; SLOT_LEN];
    read_doubles(env, state, start, &mut slot);
    if !bridge::retarget(&mut slot, target, velocity) {
        return 0;
    }
    write_doubles(env, state, start, &slot);
    1
}

/// Tween value after `elapsed` seconds.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_tweenValue(
    _env: Env,
    _class: JObject,
    from: f64,
    to: f64,
    duration_s: f64,
    delay_s: f64,
    easing: i32,
    x1: f64,
    y1: f64,
    x2: f64,
    y2: f64,
    elapsed_s: f64,
) -> f64 {
    bridge::tween_value(
        from,
        to,
        duration_s,
        delay_s,
        easing,
        [x1, y1, x2, y2],
        elapsed_s,
    )
}

/// Start delay of item `index` in a group of `count`, in seconds.
#[no_mangle]
pub unsafe extern "system" fn Java_dev_ravenos_motion_NativeMotion_staggerDelay(
    _env: Env,
    _class: JObject,
    index: i32,
    count: i32,
) -> f64 {
    bridge::stagger(index, count)
}
