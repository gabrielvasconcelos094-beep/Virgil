plugins {
    id("virgil.android.feature")
}

android {
    namespace = "app.virgil.feature.reader"
}

dependencies {
    implementation(project(":engine:books"))
    implementation(project(":core:text"))
    implementation(project(":core:database"))
    implementation(project(":engine:translation"))
    implementation(project(":engine:speech"))
    implementation(project(":engine:audio"))
    implementation(libs.androidx.work.runtime)
    implementation(project(":engine:dictionary"))
    implementation(project(":engine:analysis"))

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
