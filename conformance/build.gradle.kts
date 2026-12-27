plugins { alias(libs.plugins.kotlin.jvm) }

dependencies {
    api(project(":kernel-jni"))
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.junit)
}

val hostLib = project(":kernel-jni").layout.buildDirectory.dir("host-native/lib")
val sharedFixtures = System.getenv("POCKETCAD_FIXTURES")?.let(::File)
    ?: rootProject.file("../fixtures/cad")

tasks.test {
    dependsOn(":kernel-jni:buildHostKernel")
    inputs.dir(hostLib)
    for (name in listOf("cad", "cad-v2", "cad-v2-solve", "cad-v2-rims", "cad-v2-corners")) inputs.dir(sharedFixtures.resolveSibling(name)).optional()
    inputs.dir(rootProject.file("fixtures-local"))
    inputs.dir(rootProject.file("app/src/main/assets/samples"))
    systemProperty("java.library.path", hostLib.get().asFile.path)
    systemProperty("pocketcad.fixtures", sharedFixtures.path)
    systemProperty("pocketcad.fixtures.local", rootProject.file("fixtures-local").path)
    systemProperty("pocketcad.samples", rootProject.file("app/src/main/assets/samples").path)
}

// ./gradlew -q :conformance:tool --args="eval part.pcad out.stl"
// ./gradlew -q :conformance:tool --args="stl out.stl"
tasks.register<JavaExec>("tool") {
    description = "Evaluates a document or reads back an STL file on this machine."
    dependsOn(":kernel-jni:buildHostKernel")
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("bar.verdantbloom.pocketcad.conformance.ToolKt")
    workingDir = rootProject.projectDir
    systemProperty("java.library.path", hostLib.get().asFile.path)
}
