import java.util.Properties

plugins {
    id("virgil.android.application")
    id("virgil.android.compose")
    alias(libs.plugins.kotlin.serialization)
}

val releaseKey: Pair<File, String>? = run {
    val local = Properties().apply { rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }
    fun value(key: String, env: String) = local.getProperty(key) ?: System.getenv(env)
    val store = value("virgil.keystore", "VIRGIL_KEYSTORE")?.let(::File)?.takeIf { it.isFile }
    val password = value("virgil.keystore.password", "VIRGIL_KEYSTORE_PASSWORD")
    if (store != null && password != null) store to password else null
}

android {
    namespace = "app.virgil"

    defaultConfig {
        applicationId = "app.virgil"
        versionCode = 23
        versionName = "1.5.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // O ONNX Runtime e o llama.cpp só são compilados/empacotados para arm64-v8a.
        // -Pvirgil.abi=x86_64 gera uma versão só para testar em emulador.
        ndk { abiFilters += (findProperty("virgil.abi") as String? ?: "arm64-v8a") }
    }

    // Chave própria, fora do repositório (que é público): caminho e senha em local.properties ou em variáveis de ambiente.
    // Sem ela o APK sai com a chave de depuração da máquina e não instala por cima de uma versão assinada com a chave própria.
    releaseKey?.let { (store, password) ->
        signingConfigs.create("release") {
            storeFile = store
            storePassword = password
            keyAlias = "virgil"
            keyPassword = password
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug")
        }
    }

    testOptions.unitTests.isIncludeAndroidResources = true
    // cada classe roda num processo por vez; dois processos em paralelo (cada um com seus próprios arquivos do Robolectric)
    testOptions.unitTests.all { it.maxParallelForks = 2 }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // As variantes de CPU do ggml são carregadas por caminho (dlopen em nativeLibraryDir),
        // então as bibliotecas nativas precisam ser extraídas na instalação.
        jniLibs.useLegacyPackaging = true
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))
    implementation(project(":core:data"))
    implementation(project(":engine:books"))
    implementation(project(":engine:translation"))
    implementation(project(":engine:speech"))
    implementation(project(":engine:audio"))
    implementation(project(":engine:tts"))
    implementation(project(":core:modelpack"))
    implementation(project(":engine:dictionary"))
    implementation(project(":engine:analysis"))
    implementation(project(":feature:library"))
    implementation(project(":feature:reader"))
    implementation(project(":feature:vocabulary"))
    implementation(project(":feature:review"))
    implementation(project(":feature:progress"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.truth)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.glance.testing)
    testImplementation(libs.androidx.work.runtime)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Capturas de tela das telas reais (Robolectric + gráficos nativos). Saída: app/build/outputs/roborazzi
tasks.withType<Test>().configureEach {
    systemProperty("roborazzi.test.record", "true")
    systemProperty("robolectric.pixelCopyRenderMode", "hardware")
}
