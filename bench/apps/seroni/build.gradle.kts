plugins {
    application
}

description = "The Seroni app in the cross-framework benchmark (docs/design/benchmarks.md)."

val javaVersion = 27
val javaRelease = providers.gradleProperty("seroni.release").map(String::toInt).getOrElse(javaVersion)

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
    implementation(platform("dev.seroni:seroni-bom:0.1.0-SNAPSHOT"))
    implementation("dev.seroni:seroni-core")
    implementation("dev.seroni:seroni-http-vertx")
    implementation("dev.seroni:seroni-console")
    implementation("dev.seroni:seroni-database")
    implementation("dev.seroni:seroni-database-vertx")
    annotationProcessor("dev.seroni:seroni-processor:0.1.0-SNAPSHOT")
    runtimeOnly("org.postgresql:postgresql:42.7.5")
    runtimeOnly("dev.seroni:seroni-logging")
    // Netty's native transports for Linux, used only when IO_TRANSPORT asks for one.
    for (arch in listOf("linux-aarch_64", "linux-x86_64")) {
        runtimeOnly("io.netty:netty-transport-native-epoll:4.2.20.Final:$arch")
        runtimeOnly("io.netty:netty-transport-native-io_uring:4.2.20.Final:$arch")
    }
}

application {
    mainClass.set("app.Main")
    applicationName = "seroni-bench"
}
