// Compiles and tests the part of Careta that isn't tied to Android, so it needs no Android SDK:
//   ./gradlew -p core-tests test
// The same files are also part of the app, which runs these tests again.
plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

sourceSets {
    main { kotlin.srcDir("../app/src/main/java/app/careta/core") }
    test {
        kotlin.srcDir("../app/src/test/java"); kotlin.include("**/CoreTest.kt", "**/SwapTest.kt", "**/StyleTest.kt", "**/VoiceTest.kt", "**/MeterTest.kt", "**/VideoTest.kt", "**/WordsTest.kt", "**/JpegTest.kt", "**/VisionTest.kt", "**/HiddenTest.kt", "**/MovingTest.kt", "**/FacesMissed.kt", "**/Copies.kt", "**/Voices.kt") // JpegTest, VisionTest and FacesMissed need a decoder only desktop Java has, so they live here
        resources.srcDir("../app/src/test/resources"); resources.include("videos/**", "heic/**", "moving/**", "crew.jpg", "signs.png")
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.9.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.test { maxParallelForks = 2; systemProperty("user.language", "en"); systemProperty("user.country", "US"); testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }

tasks.register<JavaExec>("faces") {
    description = "Counts the faces Careta misses in marked photos: tools/fetch_faces.py gets them. -Pevery=1 looks at all of them."
    classpath = sourceSets.test.get().runtimeClasspath; mainClass.set("app.careta.FacesMissedKt"); maxHeapSize = "3g"
    args((findProperty("every") ?: "6").toString())
}

tasks.register<JavaExec>("copies") {
    description = "Makes copies for tools/lab.py to attack, in build/copies. See lab/LABORATORIO.md."
    classpath = sourceSets.test.get().runtimeClasspath; mainClass.set("app.careta.CopiesKt"); maxHeapSize = "3g"
    args(file("../lab").path, layout.buildDirectory.dir("copies").get().asFile.path)
}

tasks.register<JavaExec>("voices") {
    description = "Changes the voice of the WAVs in a folder, for tools/voices.py: -Pfrom=folder -Pto=folder -Ptimes=3"
    classpath = sourceSets.test.get().runtimeClasspath; mainClass.set("app.careta.VoicesKt")
    args((findProperty("from") ?: "").toString(), (findProperty("to") ?: "").toString(), (findProperty("times") ?: "1").toString())
}
