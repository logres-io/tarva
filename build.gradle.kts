// Shared settings for every module. Java 27, no preview features.
//
// Planned: move to Java 28 when it ships (March 2027). Value classes (JEP 401) stay out of the
// shipped jars until they leave preview; see docs/threads-and-memory.md.

plugins {
    base
}

val javaVersion = 27

subprojects {
    apply(plugin = "java-library")

    group = "io.belac.larajava"
    version = "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(javaVersion))
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(javaVersion)
        options.compilerArgs.addAll(
            listOf("-Xlint:all,-serial,-processing,-try,-classfile", "-parameters"),
        )
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // The same memory settings the example app ships with (docs/threads-and-memory.md).
        jvmArgs("-XX:+UseSerialGC")
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}
