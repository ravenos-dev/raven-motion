# raven-motion

weave-motion springs and tweens for Jetpack Compose, for smooth, interruption-safe
animation across Raven OS apps.

The motion maths is [weave-motion](https://github.com/maxmaster55/weave-motion)
(exact-time damped springs, tweens, Material 3 motion roles, velocity-preserving
retargeting), linked as a pinned git submodule and reached through a small
hand-rolled JNI bridge. Kotlin owns all state; nothing is allocated across the
boundary.

```
libs/weave-motion/       git submodule, pinned (weaver-motion crate is used)
raven-motion-jni/        Rust cdylib: JNI shim over weaver-motion (no `jni` crate)
motion/                  Android library dev.ravenos.motion (Compose API)
sample/                  demo app: list enter, sheet expand, mascot bounce
```

## Use

```kotlin
// 1. As a Compose AnimationSpec (animate*AsState, Animatable, transitions)
val offset by animateFloatAsState(target, weaveSpring(MotionRole.SpatialDefault, MotionScheme.Expressive))
val height by animateDpAsState(h, weaveSpring(role = MotionRole.SpatialSlow))
val alpha by animateFloatAsState(a, weaveTween(durationMillis = 180, easing = WeaveEasing.EaseInOut))
animatable.animateTo(1f, weaveSpring(WeaveSpringConfig.fromResponse(0.4, 0.7)))

// 2. Frame-driven springs stepped in Rust via withFrameNanos
val scale = rememberWeaveSpring(if (pressed) 0.96f else 1f, MotionRole.SpatialFast)
Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }
scale.retarget(scale.target, velocity = -600f)      // kick, momentum kept

// Several springs, one JNI call per frame
val body = rememberWeaveSpringGroup(floatArrayOf(0f, 1f), WeaveSpringConfig.forRole(MotionRole.SpatialFast))
body.retarget(0, 0f, velocity = -900f)

// Stagger groups by weave's rule
delay(weaveStaggerDelayMillis(index, count))
```

Consuming apps must set `ndk { abiFilters += listOf("arm64-v8a", "x86_64") }`: the
library ships the native code for those two ABIs only (the Pixel 10 is arm64-v8a)
and the filter does not propagate from a library. On any other ABI every API throws
`IllegalStateException`; `weaveMotionAvailable` tells a consumer to use Compose's
own specs instead.

Roles and schemes are weave's: `SpatialFast/Default/Slow` move things,
`EffectsFast/Default/Slow` fade and recolour (never overshoot);
`MotionScheme.Standard` (default), `Expressive` (bouncy, for rare moments),
`Calm` (no overshoot). Frame-driven springs honour the system animator scale
(`MotionDurationScale`): animations off jumps straight to the target.

Interruption: weave evaluates the spring in closed form, so `weaveSpring` hands
Compose the exact current velocity when a target changes mid-flight, and
frame-driven springs keep position and velocity across `retarget`.

## Build

```sh
git clone --recurse-submodules https://github.com/ravenos-dev/raven-motion
# or, in an existing clone:
git submodule update --init --recursive

rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk            # needs ANDROID_NDK_HOME (NDK r27c tested)
./gradlew build                    # Rust for arm64-v8a + x86_64, library, sample, JVM tests
./gradlew :sample:assembleDebug    # sample/build/outputs/apk/debug/sample-debug.apk
cargo test                         # Rust bridge tests
```

The library ships `arm64-v8a` and `x86_64` only; apps should set
`ndk { abiFilters += listOf("arm64-v8a", "x86_64") }` so they never install on a
device the native library cannot serve.

The Gradle `cargoBuildAndroid` task runs `cargo ndk` into `motion/build/rust/jniLibs`;
`cargoBuildHost` builds the host library the JVM unit tests load.

## Tests

- `cargo test`: batch stepping equals single springs, frame-rate independence,
  retarget keeps velocity, invalid input, settle duration matches the stepper.
- `./gradlew :motion:testDebugUnitTest` (JVM, real Rust library): Rust spring
  output against Compose's own `FloatSpringSpec` and an RK4 integration;
  AnimationSpec adapter through Compose's `TargetBasedAnimation` (interruption
  carries velocity, multi-dimensional durations, tween easing); frame loop on a
  fake frame clock (lands exactly, animator scale 0 and 2); Kotlin/Rust role
  table parity.

## Updating weave-motion

```sh
git -C libs/weave-motion fetch && git -C libs/weave-motion checkout <commit>
cargo test && ./gradlew build
git add libs/weave-motion && git commit -m "chore: bump weave-motion to <commit>"
```

weave-motion's crates depend on each other by path only, so one copy of each is
built. If it ever pulls weave crates over git, add a `[patch]` section in the
root `Cargo.toml` pointing back into `libs/weave-motion` (see the comment there).

## License

Apache-2.0. weave-motion is MIT OR Apache-2.0.
