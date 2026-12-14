// Shared settings for every module. Java 27, no preview features.
//
// Planned: move to Java 28 when it ships (March 2027). Value classes (JEP 401) stay out of the
// shipped jars until they leave preview; see docs/threads-and-memory.md.

plugins {
    base
}

val javaVersion = 27

// The release the class files target: 27, always. The one exception is the GraalVM native-image
// comparison in bench/ (docs/design/benchmarks.md): the newest GraalVM reads Java 25 class
// files, so `-Pseroni.release=25` compiles to that level into `build/release25`, leaving the
// normal build outputs alone. The compiler is still the JDK 27 one.
val javaRelease = providers.gradleProperty("seroni.release").map(String::toInt).getOrElse(javaVersion)

subprojects {
    group = "dev.seroni"
    version = "0.1.0-SNAPSHOT"

    if (name == "seroni-bom") {
        apply(plugin = "java-platform")
        return@subprojects
    }

    apply(plugin = "java-library")

    if (javaRelease != javaVersion) {
        layout.buildDirectory.set(layout.projectDirectory.dir("build/release$javaRelease"))
    }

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
        options.release.set(javaRelease)
        options.compilerArgs.addAll(
            listOf("-Xlint:all,-serial,-processing,-try,-classfile", "-parameters"),
        )
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // The same memory settings the example app ships with (docs/threads-and-memory.md).
        // Native access as every Seroni launch has it: Netty and sqlite-jdbc both use it.
        jvmArgs("-XX:+UseSerialGC", "--enable-native-access=ALL-UNNAMED")
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}
