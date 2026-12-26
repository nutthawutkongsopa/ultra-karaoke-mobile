plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 32-bit first of all: many TVs with 2 GB run a 32-bit Android. x86_64 is for the emulator.
val abis = (providers.gradleProperty("abis").orNull ?: "armeabi-v7a,arm64-v8a").split(",")

android {
    namespace = "io.github.nutthawutkongsopa.ultrakaraoke.player"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "io.github.nutthawutkongsopa.ultrakaraoke.player"
        minSdk = 26
        // 29 is the last one that may read song folders and USB drives by path after one permission question;
        // later ones need "all files access", whose settings page many TVs do not have
        targetSdk = 29
        versionName = Regex("(?m)^version = \"(.+?)\"").find(rootProject.file("Cargo.toml").readText())!!.groupValues[1]
        versionCode = versionName!!.split(".").fold(0) { n, p -> n * 1000 + p.toInt() }
        ndk { abiFilters += abis }
    }
    // the release key is only on the maintainer's computer (~/.gradle/gradle.properties); without it, the debug key
    val store = providers.gradleProperty("ULTRAKARAOKE_STORE_FILE").orNull
    if (store != null) signingConfigs.create("release") {
        storeFile = file(store)
        storePassword = providers.gradleProperty("ULTRAKARAOKE_STORE_PASSWORD").get()
        keyAlias = "ultrakaraoke"
        keyPassword = storePassword
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard.pro")
            signingConfig = signingConfigs.getByName(if (store != null) "release" else "debug")
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true // NewPipe Extractor uses java.time
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets["main"].jniLibs.srcDir(rootProject.file("avfilter/libs"))
    packaging.jniLibs.pickFirsts += "**/libavfilter.so" // ours before the package's
    lint { abortOnError = false }
}

kotlin.compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17

// the player itself: ../player's Rust code, built by cargo-ndk (`cargo install cargo-ndk`)
val rust by tasks.registering(Exec::class) {
    workingDir = rootDir
    environment("ANDROID_NDK_HOME", android.ndkDirectory.path)
    commandLine(listOf("cargo", "ndk", "-P", "26") + abis.flatMap { listOf("-t", it) } +
        listOf("-o", file("src/main/jniLibs").path, "build", "--release"))
}
// the libavfilter of libmpv's package has no filters
val avfilter by tasks.registering(Exec::class) {
    workingDir = rootDir
    environment("ANDROID_NDK_HOME", android.ndkDirectory.path)
    commandLine(listOf("avfilter/build.sh") + abis)
}
tasks.named("preBuild") { dependsOn(rust, avfilter) }

// libmpv is only here for its .so files, so the SDK its Java half was compiled with does not matter
tasks.matching { it.name.endsWith("AarMetadata") }.configureEach { enabled = false }

dependencies {
    runtimeOnly("dev.jdtech.mpv:libmpv:1.1.0") { isTransitive = false }
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // Android has it built in
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.4")
}
