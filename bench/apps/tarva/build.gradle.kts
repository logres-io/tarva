plugins {
    application
}

description = "The Tarva app in the cross-framework benchmark (docs/design/benchmarks.md)."

val javaVersion = 27
val javaRelease = providers.gradleProperty("tarva.release").map(String::toInt).getOrElse(javaVersion)

if (javaRelease != javaVersion) {
    layout.buildDirectory.set(layout.projectDirectory.dir("build/release$javaRelease"))
}

repositories {
    mavenCentral()
}

java {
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

dependencies {
    implementation(platform("io.logres.tarva:tarva-bom:0.1.0-SNAPSHOT"))
    implementation("io.logres.tarva:tarva-core")
    implementation("io.logres.tarva:tarva-http-vertx")
    implementation("io.logres.tarva:tarva-console")
    implementation("io.logres.tarva:tarva-database")
    implementation("io.logres.tarva:tarva-database-vertx")
    annotationProcessor("io.logres.tarva:tarva-processor:0.1.0-SNAPSHOT")
    runtimeOnly("org.postgresql:postgresql:42.7.5")
    runtimeOnly("io.logres.tarva:tarva-logging")
    // Netty's native transports for Linux, used only when IO_TRANSPORT asks for one.
    for (arch in listOf("linux-aarch_64", "linux-x86_64")) {
        runtimeOnly("io.netty:netty-transport-native-epoll:4.2.20.Final:$arch")
        runtimeOnly("io.netty:netty-transport-native-io_uring:4.2.20.Final:$arch")
    }
}

application {
    mainClass.set("app.Main")
    applicationName = "tarva-bench"
}
