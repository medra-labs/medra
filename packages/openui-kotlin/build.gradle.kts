plugins {
    kotlin("jvm") version "2.3.20"
    kotlin("plugin.serialization") version "2.3.20"
}

group = "dev.openui"
version = "0.1.0"

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    // The fixtures are read from spec/fixtures; OPENUI_FIXTURES points the tests at another folder.
    environment("OPENUI_FIXTURES", System.getenv("OPENUI_FIXTURES") ?: file("spec/fixtures/1.0").absolutePath)
    testLogging { events("failed"); showStandardStreams = false }
}
