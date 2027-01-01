// "Text for an AI" for the clipboard of a computer, with the app's own engine:
//   ./gradlew -p desktop installDist
plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
    application
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

sourceSets { main { kotlin.srcDir("src"); kotlin.srcDir("../app/src/main/java/app/careta/core") } }
dependencies { implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0") }

application { mainClass = "TextKt"; applicationDefaultJvmArgs = listOf("-Xshare:auto", "-XX:TieredStopAtLevel=1", "-Dfile.encoding=UTF-8") }
