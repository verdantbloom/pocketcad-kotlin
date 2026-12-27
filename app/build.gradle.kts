plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "bar.verdantbloom.pocketcad.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "30.0.16248370"
    defaultConfig {
        applicationId = "bar.verdantbloom.cad"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0-m0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // -Ppocketcad.abis=x86_64 builds for an emulator instead of a phone.
        ndk { abiFilters += providers.gradleProperty("pocketcad.abis").getOrElse("arm64-v8a").split(",") }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":feedback"))
    implementation(project(":kernel-android"))
    implementation(project(":render"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(project(":conformance"))
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
}

// The licence notice shown in the app is the repository's own notice file.
abstract class CopyAssets : DefaultTask() {
    @get:Internal abstract val sources: MapProperty<String, File>
    @get:InputFiles abstract val inputFiles: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @TaskAction fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        sources.get().forEach { (target, source) ->
            require(source.exists()) { "Not found: $source (set POCKETCAD_FIXTURES to the shared fixtures/cad folder)" }
            source.copyRecursively(File(out, target), overwrite = true)
        }
    }
}

val sharedFixtures = System.getenv("POCKETCAD_FIXTURES")?.let(::File) ?: rootProject.file("../fixtures/cad")
val copyNotices = tasks.register<CopyAssets>("copyNotices") {
    sources.put("licences/THIRD-PARTY.md", rootProject.file("THIRD-PARTY.md"))
    sources.put("licences/LICENSE", rootProject.file("LICENSE"))
    inputFiles.from(rootProject.file("THIRD-PARTY.md"), rootProject.file("LICENSE"))
}
val copyFixtures = tasks.register<CopyAssets>("copyFixtures") {
    sources.put("fixtures/shared", sharedFixtures)
    sources.put("fixtures/shared-v2", sharedFixtures.resolveSibling("cad-v2"))
    sources.put("fixtures/solve", sharedFixtures.resolveSibling("cad-v2-solve"))
    sources.put("fixtures/rims", sharedFixtures.resolveSibling("cad-v2-rims"))
    sources.put("fixtures/corners", sharedFixtures.resolveSibling("cad-v2-corners"))
    sources.put("fixtures/local", rootProject.file("fixtures-local"))
    inputFiles.from(sharedFixtures, rootProject.file("fixtures-local"))
    for (name in listOf("cad-v2", "cad-v2-solve", "cad-v2-rims", "cad-v2-corners")) inputFiles.from(sharedFixtures.resolveSibling(name))
}
androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyNotices, CopyAssets::outputDir)
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(copyFixtures, CopyAssets::outputDir)
    }
}
