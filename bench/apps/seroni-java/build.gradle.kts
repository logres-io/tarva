plugins {
    application
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(27))
    }
}

repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation(platform("io.logres:seroni-bom:0.1.0-SNAPSHOT"))
    implementation("io.logres:seroni-core")
    implementation("io.logres:seroni-http")
    implementation("io.logres:seroni-data")
    runtimeOnly("io.logres:seroni-logging-logback")
    // Netty native Linux transports (io_uring + epoll) matching Vert.x 5.2.3's Netty 4.2.20.Final
    runtimeOnly("io.netty:netty-transport-native-io_uring:4.2.20.Final:linux-aarch_64")
    runtimeOnly("io.netty:netty-transport-native-io_uring:4.2.20.Final:linux-x86_64")
    runtimeOnly("io.netty:netty-transport-native-epoll:4.2.20.Final:linux-aarch_64")
    runtimeOnly("io.netty:netty-transport-native-epoll:4.2.20.Final:linux-x86_64")
}

application {
    mainClass.set("seronibench.Main")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}
