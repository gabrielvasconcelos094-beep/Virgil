plugins {
    id("virgil.android.library")
}

android {
    namespace = "app.virgil.engine.dictionary"
}

dependencies {
    api(project(":core:model"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
