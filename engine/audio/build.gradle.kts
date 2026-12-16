plugins {
    id("virgil.android.library")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.virgil.engine.audio"
}

dependencies {
    api(project(":core:model"))
    api(project(":core:modelpack"))
    api(project(":engine:tts"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":engine:books"))
    implementation(project(":engine:speech"))
    // Runtime do ONNX Runtime no aparelho (arm64-v8a); o engine:tts compila contra a API Java, igual no desktop.
    implementation(libs.onnxruntime.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.documentfile)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
}
