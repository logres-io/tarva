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
// files, so `-Ptarva.release=25` compiles to that level into `build/release25`, leaving the
// normal build outputs alone. The compiler is still the JDK 27 one.
val javaRelease = providers.gradleProperty("tarva.release").map(String::toInt).getOrElse(javaVersion)

// The version the modules are built and published as. The release workflow passes the tag
// (`-Ptarva.version=0.5.0` for `v0.5.0`); everything else, `publishToMavenLocal` included, stays
// on the snapshot that local consumers depend on.
val tarvaVersion = providers.gradleProperty("tarva.version").getOrElse("0.1.0-SNAPSHOT")

subprojects {
    group = "dev.tarva"
    version = tarvaVersion

    // Only the framework modules are published; examples stay local.
    val published = name.startsWith("tarva-")
    if (published) {
        apply(plugin = "maven-publish")
        // `./gradlew publish` pushes to GitHub Packages. Credentials come from the Gradle
        // properties `GitHubPackagesUsername` / `GitHubPackagesPassword`, which CI sets as
        // `ORG_GRADLE_PROJECT_*` environment variables.
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/logres-io/tarva")
                    credentials(PasswordCredentials::class)
                }
            }
        }
    }

    if (name == "tarva-bom") {
        apply(plugin = "java-platform")
        extensions.configure<PublishingExtension> {
            publications.create<MavenPublication>("maven") { from(components["javaPlatform"]) }
        }
        return@subprojects
    }

    apply(plugin = "java-library")

    if (published) {
        extensions.configure<JavaPluginExtension> { withSourcesJar() }
        extensions.configure<PublishingExtension> {
            publications.create<MavenPublication>("maven") { from(components["java"]) }
        }
    }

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
        // Native access as every Tarva launch has it: Netty and sqlite-jdbc both use it.
        jvmArgs("-XX:+UseSerialGC", "--enable-native-access=ALL-UNNAMED")
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }
}
