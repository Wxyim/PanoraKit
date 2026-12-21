@file:Suppress("UnstableApiUsage")

plugins {
    id("com.android.test")
    // On a com.android.test module the baseline profile plugin takes its "producer" role: it
    // registers the profile collection tasks and the consumable variant that the app resolves
    // through `baselineProfile(project(":performance:baselineprofile"))`. Without it the app's
    // per-build-type configuration has no matching variant and the task graph fails to resolve.
    id("androidx.baselineprofile")
}

android {
    namespace = "${providers.gradleProperty("project.namespace.base").get()}.baselineprofile"
    compileSdk = providers.gradleProperty("android.compileSdk").get().toInt()
    buildToolsVersion = providers.gradleProperty("android.buildToolsVersion").get()
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    defaultConfig {
        minSdk = 28
        targetSdk = providers.gradleProperty("android.targetSdk").get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] =
            "EMULATOR,LOW-BATTERY"
    }

    buildTypes { create("benchmark") { isDebuggable = true } }

    testOptions { animationsDisabled = true }
}

val profileGeneratorTestClass =
    "com.github.nomadboxlab.monadbox.performance.BaselineProfileGenerator"

androidComponents {
    onVariants { variant ->
        // Profile collection variants must only run the profile generator. Without a class filter
        // the instrumentation runner also discovers StartupBenchmarks; MacrobenchmarkRule skips it
        // through a JUnit assumption, which the connected-test XML records as a failure even though
        // Gradle stays green. Macrobenchmarks remain available in the benchmark variants.
        if (variant.buildType?.startsWith("nonMinified") == true) {
            variant.instrumentationRunnerArguments.put("class", profileGeneratorTestClass)
        }
    }
}

dependencies {
    implementation(libs.benchmark.macro.junit4)
    implementation(libs.test.ext.junit)
    implementation(libs.test.runner)
    implementation(libs.test.uiautomator)
}
