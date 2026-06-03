import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.changelog")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    // JNA is bundled in the IntelliJ Platform at runtime; declare compileOnly
    // so we compile against the same surface without shipping a duplicate
    // copy in the plugin distribution.
    compileOnly("net.java.dev.jna:jna:5.19.0")
    compileOnly("net.java.dev.jna:jna-platform:5.19.0")
    testCompileOnly("net.java.dev.jna:jna:5.19.0")
    testCompileOnly("net.java.dev.jna:jna-platform:5.19.0")

    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        intellijIdea("2025.2.6.2")
        testFramework(TestFrameworkType.Platform)
    }
}
