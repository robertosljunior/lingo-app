import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin/JVM domain: speech scoring, prosody, grammar, learner model, content.
// No Android dependency, so everything here is covered by fast JVM tests.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    // The voices are written against the interface of ONNX Runtime alone. The app brings its Android library, the tests and the
    // laboratory the one for computers: the very code of the app speaks there as well.
    compileOnly(libs.onnxruntime.jvm)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.onnxruntime.jvm) // the second ear of the app also runs in the tests
}

tasks.test {
    useJUnit()
    // The tests read the real files of the app: without this, a changed dictionary would not run them again.
    inputs.dir("../app/src/main/assets")
    inputs.dir("../tools/lab/data")
}

// The laboratory measures the very code of the app: this puts it in one folder that only needs Java.
val benchJar = tasks.register<Jar>("benchJar") {
    archiveClassifier = "bench"
    from(sourceSets.main.get().output, sourceSets.test.get().output)
}
tasks.register<Sync>("bench") {
    from(benchJar, configurations.testRuntimeClasspath)
    into(layout.buildDirectory.dir("bench"))
}
