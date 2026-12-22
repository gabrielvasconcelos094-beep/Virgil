import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")
        extensions.configure<LibraryExtension> {
            configureAndroidCommon(this)
            testOptions.unitTests.isIncludeAndroidResources = true
            defaultConfig.consumerProguardFiles("consumer-rules.pro")
        }
        if (providers.gradleProperty("virgil.deviceTests").isPresent) deviceTests()
        dependencies {
            add("testImplementation", catalog.findLibrary("junit").get())
            add("testImplementation", catalog.findLibrary("truth").get())
            add("testImplementation", catalog.findLibrary("kotlinx-coroutines-test").get())
        }
    }

    /** Os testes de src/test, adaptados por tools/testes-no-aparelho.py, compilados para rodar no Android (e não na JVM do computador). */
    private fun Project.deviceTests() {
        extensions.configure<LibraryExtension> {
            defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            sourceSets.getByName("androidTest").kotlin.directories.add("build/device-tests")
            packaging.resources.excludes += setOf("META-INF/*", "META-INF/versions/9/previous-compilation-data.bin")
        }
        dependencies {
            listOf("junit", "truth", "kotlinx-coroutines-test", "androidx-test-core", "androidx-test-runner", "androidx-room-testing", "kotlinx-serialization-json")
                .forEach { add("androidTestImplementation", catalog.findLibrary(it).get()) }
        }
    }
}
