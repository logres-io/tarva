// Shared settings for every module. Java 27, no preview features.
//
// Planned: move to Java 28 when it ships (March 2027). Value classes (JEP 401) stay out of the
// shipped jars until they leave preview; see docs/threads-and-memory.md.

import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavaPlatform
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.MavenPublishBaseExtension

plugins {
    base
    id("com.vanniktech.maven.publish.base") version "0.37.0" apply false
}

val javaVersion = 27

// The release the class files target: 27, always. The one exception is the GraalVM native-image
// comparison in bench/ (docs/design/benchmarks.md): the newest GraalVM reads Java 25 class
// files, so `-Ptarva.release=25` compiles to that level into `build/release25`, leaving the
// normal build outputs alone. The compiler is still the JDK 27 one.
val javaRelease = providers.gradleProperty("tarva.release").map(String::toInt).getOrElse(javaVersion)

// The version the modules are built and published as. The release workflow passes the tag
// (`-Ptarva.version=0.6.0` for `v0.6.0`); everything else, `publishToMavenLocal` included, stays
// on the snapshot that local consumers depend on.
val tarvaVersion = providers.gradleProperty("tarva.version").getOrElse("0.1.0-SNAPSHOT")

subprojects {
    group = "io.logres.tarva"
    version = tarvaVersion

    // Only the framework modules are published; examples stay local.
    val published = name.startsWith("tarva-")

    if (name == "tarva-bom") {
        apply(plugin = "java-platform")
    } else {
        apply(plugin = "java-library")
    }

    if (published) {
        // Our own repository (`scripts/publish-maven.sh`, which passes `logresMavenFolder`), Maven
        // Central (`publishToMavenCentral`) and GitHub Packages. Central needs
        // `mavenCentralUsername` / `mavenCentralPassword` (a Central Portal user token) and
        // `signingInMemoryKey` / `signingInMemoryKeyPassword`; GitHub Packages needs
        // `GitHubPackagesUsername` / `GitHubPackagesPassword`. CI sets all of them as
        // `ORG_GRADLE_PROJECT_*` environment variables. Builds without a signing key (local,
        // `publishToMavenLocal`) publish unsigned.
        apply(plugin = "com.vanniktech.maven.publish.base")
        val module = this
        extensions.configure<MavenPublishBaseExtension> {
            configure(
                if (module.name == "tarva-bom") {
                    JavaPlatform()
                } else {
                    JavaLibrary(javadocJar = JavadocJar.Javadoc(), sourcesJar = true)
                },
            )
            publishToMavenCentral(automaticRelease = true)
            if (providers.gradleProperty("signingInMemoryKey").isPresent) {
                signAllPublications()
            }
            pom {
                name.set(module.name)
                description.set(provider { module.description ?: module.name })
                url.set("https://tarva.logres.io")
                inceptionYear.set("2026")
                licenses {
                    license {
                        name.set("Apache-2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("logres-io")
                        name.set("Logres")
                        url.set("https://github.com/logres-io")
                    }
                }
                scm {
                    url.set("https://github.com/logres-io/tarva")
                    connection.set("scm:git:https://github.com/logres-io/tarva.git")
                    developerConnection.set("scm:git:ssh://git@github.com/logres-io/tarva.git")
                }
            }
        }
        extensions.configure<PublishingExtension> {
            repositories {
                providers.gradleProperty("logresMavenFolder").orNull?.let { folder ->
                    maven {
                        name = "Logres"
                        url = file(folder).toURI()
                    }
                }
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/logres-io/tarva")
                    credentials(PasswordCredentials::class)
                }
            }
        }
    }

    if (name == "tarva-bom") {
        return@subprojects
    }

    // Javadoc is published with every module, which Maven Central requires. Markdown `///` comments are read as they are;
    // doclint stays off so a missing `@param` never fails a release.
    tasks.withType<Javadoc>().configureEach {
        (options as StandardJavadocDocletOptions).apply {
            addBooleanOption("Xdoclint:none", true)
            // The fonts are 4 MB, and every module would carry its own copy.
            addBooleanOption("-no-fonts", true)
            addStringOption("-release", javaRelease.toString())
            quiet()
        }
        isFailOnError = true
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
