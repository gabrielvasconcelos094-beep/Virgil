plugins {
    id("virgil.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api(project(":core:model"))
    api(project(":core:modelpack"))
    implementation(project(":core:text"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // A API Java do ONNX Runtime é a mesma no Android e no desktop. Aqui só se compila contra ela; no app entra o
    // artefato Android (onnxruntime-android) e, nos testes de host, o artefato desktop com a biblioteca nativa x86-64.
    compileOnly(libs.onnxruntime.desktop)
    testImplementation(libs.onnxruntime.desktop)
}

tasks.withType<Test>().configureEach {
    // Testes com o modelo real (pasta com <idioma>/vocab.json e <idioma>/onnx/model.onnx); sem a variável, são ignorados.
    System.getenv("VIRGIL_TEST_TTS_DIR")?.let { systemProperty("virgil.test.tts.dir", it) }
    System.getenv("VIRGIL_TEST_TTS_OUT")?.let { systemProperty("virgil.test.tts.out", it) }
}
