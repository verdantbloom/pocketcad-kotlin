import java.util.Properties

plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":core"))
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.junit)
}

// Use the SDK's CMake when it is installed so host and device builds share one version.
val sdkDir: String? = rootProject.file("local.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) }.getProperty("sdk.dir") }
    ?: System.getenv("ANDROID_HOME")
val sdkCmake = sdkDir?.let { File(it, "cmake/4.1.2/bin/cmake") }?.takeIf { it.exists() }
val cmake = System.getenv("CMAKE") ?: sdkCmake?.path ?: "cmake"
val hostDir = layout.buildDirectory.dir("host-native")
val nativeDir = rootProject.file("native")
val javaHome: String = System.getProperty("java.home")

val configureHostKernel = tasks.register<Exec>("configureHostKernel") {
    description = "Configures the native kernel for this machine."
    dependsOn(":fetchManifold")
    inputs.file(nativeDir.resolve("CMakeLists.txt"))
    inputs.property("cmake", cmake)
    inputs.property("javaHome", javaHome)
    outputs.file(hostDir.map { it.file("CMakeCache.txt") })
    commandLine(
        cmake, "-S", nativeDir.path, "-B", hostDir.get().asFile.path,
        "-DCMAKE_BUILD_TYPE=Release", "-DPOCKETCAD_JAVA_HOME=$javaHome",
    )
}

val buildHostKernel = tasks.register<Exec>("buildHostKernel") {
    description = "Builds libpocketcad_kernel for this machine, used by the host tests."
    dependsOn(configureHostKernel)
    inputs.files(nativeDir.resolve("CMakeLists.txt"), nativeDir.resolve("pocketcad_jni.cpp"))
    inputs.file(nativeDir.resolve("fetch-manifold.sh"))
    outputs.dir(hostDir.map { it.dir("lib") })
    commandLine(cmake, "--build", hostDir.get().asFile.path, "--target", "pocketcad_kernel", "--parallel", "4")
}

tasks.test {
    dependsOn(buildHostKernel)
    inputs.dir(hostDir.map { it.dir("lib") })
    systemProperty("java.library.path", hostDir.get().dir("lib").asFile.path)
}
