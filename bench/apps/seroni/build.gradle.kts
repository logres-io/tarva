plugins {
    application
}

description = "The Seroni app in the cross-framework benchmark (docs/design/benchmarks.md)."

dependencies {
    implementation(project(":seroni-core"))
    implementation(project(":seroni-http-vertx"))
    implementation(project(":seroni-console"))
    implementation(project(":seroni-database"))
    implementation(project(":seroni-database-vertx"))
    annotationProcessor(project(":seroni-processor"))
    runtimeOnly(libs.postgresql)
    runtimeOnly(project(":seroni-logging"))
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
