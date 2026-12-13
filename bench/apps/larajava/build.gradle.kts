plugins {
    application
}

description = "The Larajava app in the cross-framework benchmark (docs/design/benchmarks.md)."

dependencies {
    implementation(project(":larajava-core"))
    implementation(project(":larajava-http-vertx"))
    implementation(project(":larajava-console"))
    implementation(project(":larajava-database"))
    implementation(project(":larajava-database-vertx"))
    annotationProcessor(project(":larajava-processor"))
    runtimeOnly(libs.postgresql)
    runtimeOnly(project(":larajava-logging"))
    // Netty's native transports for Linux, used only when IO_TRANSPORT asks for one.
    for (arch in listOf("linux-aarch_64", "linux-x86_64")) {
        runtimeOnly("io.netty:netty-transport-native-epoll:4.2.20.Final:$arch")
        runtimeOnly("io.netty:netty-transport-native-io_uring:4.2.20.Final:$arch")
    }
}

application {
    mainClass.set("app.Main")
    applicationName = "larajava-bench"
}
