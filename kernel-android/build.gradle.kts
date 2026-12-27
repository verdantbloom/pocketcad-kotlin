plugins { alias(libs.plugins.android.library) }

android {
    namespace = "bar.verdantbloom.pocketcad.kernel.android"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "30.0.16248370"
    defaultConfig {
        minSdk = 29
        // -Ppocketcad.abis=x86_64 builds for an emulator instead of a phone.
        ndk { abiFilters += providers.gradleProperty("pocketcad.abis").getOrElse("arm64-v8a").split(",") }
        externalNativeBuild {
            cmake {
                // Always optimised: an unoptimised kernel is too slow to be useful, even in debug apps.
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DCMAKE_JOB_POOLS=compile=4",
                    "-DCMAKE_JOB_POOL_COMPILE=compile",
                )
                targets += "pocketcad_kernel"
            }
        }
    }
    externalNativeBuild {
        cmake {
            path = rootProject.file("native/CMakeLists.txt")
            version = "4.1.2"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies { api(project(":kernel-jni")) }

tasks.matching { it.name.startsWith("configureCMake") }.configureEach { dependsOn(":fetchManifold") }
