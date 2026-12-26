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
        kotlin.srcDir("../app/src/test/java"); kotlin.include("**/CoreTest.kt", "**/VideoTest.kt", "**/JpegTest.kt") // JpegTest needs a decoder only desktop Java has, so it lives here
        resources.srcDir("../app/src/test/resources"); resources.include("videos/**")
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.9.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.test { maxParallelForks = 2; testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
