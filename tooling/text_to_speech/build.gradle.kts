plugins {
    alias(libs.plugins.dreamora.android.library)
    alias(libs.plugins.dreamora.android.compose)
}

android {
    namespace = "my.dreamora.tooling.texttospeech"
}

dependencies {
    implementation(projects.strings)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    testImplementation(libs.test.junit)

    implementation(libs.timber)

    implementation(libs.onnxruntime.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    // Host CPU verification uses the matching desktop JNI binaries. Never packaged into the APK.
    if (providers.environmentVariable("SUPERTONIC_SMOKE_MODELS").isPresent) {
        testRuntimeOnly(libs.onnxruntime.jvm)
    }
}

tasks.withType<Test>().configureEach {
    inputs.property("supertonicSmoke", providers.environmentVariable("SUPERTONIC_SMOKE_MODELS").orElse(""))
}
