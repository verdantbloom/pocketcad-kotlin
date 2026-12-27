import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
}

// Manifold is fetched at a pinned commit instead of being committed to this repository.
val fetchManifold = tasks.register<Exec>("fetchManifold") {
    description = "Fetches the Manifold source at the pinned v4.0.0 commit."
    commandLine("sh", "native/fetch-manifold.sh")
    inputs.file("native/fetch-manifold.sh")
    outputs.file("native/third_party/manifold/.pocketcad-commit")
}

subprojects {
    // The plain JVM modules are also packaged into the Android app, so they target Java 17.
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget.set(JvmTarget.JVM_17)
                freeCompilerArgs.add("-Xjdk-release=17")
            }
        }
        tasks.withType<JavaCompile>().configureEach { options.release.set(17) }
    }
    tasks.withType<Test>().configureEach {
        useJUnit()
        testLogging {
            events("failed", "skipped")
            showStandardStreams = true
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}
