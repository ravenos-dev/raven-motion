plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.ravenos.motion"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions.unitTests.isReturnDefaultValues = true
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(platform(libs.compose.bom))
    api(libs.compose.animation.core)
    api(libs.compose.runtime)
    implementation(libs.compose.ui)

    testImplementation(libs.junit)
}

// ------------------------------------------------------------------ Rust core
//
// The motion maths is weave-motion (git submodule at libs/weave-motion),
// reached through the raven-motion-jni bridge in the Cargo workspace at the
// repository root. These tasks build it and put the library where each
// consumer looks for it.
//
// Needs `cargo` on the PATH. The Android build also needs the NDK
// (ANDROID_NDK_HOME), `cargo install cargo-ndk` and the Rust targets:
//   rustup target add aarch64-linux-android x86_64-linux-android

val rustRoot = rootProject.layout.projectDirectory
val rustSources = files(
    rustRoot.file("Cargo.toml"),
    rustRoot.file("Cargo.lock"),
    rustRoot.dir("raven-motion-jni"),
    rustRoot.dir("libs/weave-motion/crates/weaver-motion"),
)

// arm64-v8a for devices (Pixel 10 and other 64-bit phones), x86_64 for emulators.
val androidAbis = listOf("arm64-v8a", "x86_64")
val androidJniLibs = layout.buildDirectory.dir("rust/jniLibs")

val cargoBuildAndroid by tasks.registering(Exec::class) {
    group = "rust"
    description = "Builds raven-motion-jni for every Android ABI (needs the NDK and cargo-ndk)."
    workingDir = rustRoot.asFile
    commandLine(
        listOf("cargo", "ndk") + androidAbis.flatMap { listOf("-t", it) } +
            listOf("-o", androidJniLibs.get().asFile.absolutePath, "build", "--release", "-p", "raven-motion-jni")
    )
    inputs.files(rustSources)
    outputs.dir(androidJniLibs)
}

android.sourceSets.getByName("main").jniLibs.srcDir(androidJniLibs)

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(cargoBuildAndroid)
}

// JVM unit tests run on the build machine, so they load a host build of the
// same bridge from target/release.
val cargoBuildHost by tasks.registering(Exec::class) {
    group = "rust"
    description = "Builds raven-motion-jni for this machine (used by the JVM unit tests)."
    workingDir = rustRoot.asFile
    // No declared outputs: target/release is cargo's whole build dir, and an
    // up-to-date cargo build is a sub-second no-op anyway.
    commandLine("cargo", "build", "--release", "-p", "raven-motion-jni")
}

tasks.withType<Test>().configureEach {
    dependsOn(cargoBuildHost)
    systemProperty("java.library.path", rustRoot.dir("target/release").asFile.absolutePath)
}
