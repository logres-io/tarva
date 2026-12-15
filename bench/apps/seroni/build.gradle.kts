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
    implementation(platform("dev.tarva:tarva-bom:0.1.0-SNAPSHOT"))
    implementation("dev.tarva:tarva-core")
    implementation("dev.tarva:tarva-http-vertx")
    implementation("dev.tarva:tarva-console")
    implementation("dev.tarva:tarva-database")
    implementation("dev.tarva:tarva-database-vertx")
    annotationProcessor("dev.tarva:tarva-processor:0.1.0-SNAPSHOT")
    runtimeOnly("org.postgresql:postgresql:42.7.5")
    runtimeOnly("dev.tarva:tarva-logging")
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
