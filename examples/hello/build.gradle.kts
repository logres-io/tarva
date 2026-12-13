plugins {
    application
}

description = "Example app, laid out like a Laravel Go app: bootstrap, services, routes, handlers."

dependencies {
    implementation(project(":larajava-core"))
    implementation(project(":larajava-http-vertx"))
    implementation(project(":larajava-console"))
    implementation(project(":larajava-database"))
    annotationProcessor(project(":larajava-processor"))
    runtimeOnly(libs.sqlite.jdbc)
    runtimeOnly(project(":larajava-logging"))

    testImplementation(project(":larajava-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testAnnotationProcessor(project(":larajava-processor"))
}

application {
    mainClass.set("app.Main")
    // Low-memory defaults (docs/threads-and-memory.md). Override with JAVA_OPTS.
    applicationDefaultJvmArgs = listOf(
        "-XX:+UseSerialGC",
        "-XX:MaxRAMPercentage=75",
        // Serial GC starts with a young generation of 3 MB and keeps it while little
        // survives; under load that is hundreds of collections a second.
        "-XX:NewSize=32m",
        "-XX:+UseCompactObjectHeaders",
        "-XX:CICompilerCount=2",
        "-XX:+UseStringDeduplication",
        // Without this Netty frees its buffers the slow way on Java 25 and later
        // (docs/performance.md, "Native access").
        "--enable-native-access=ALL-UNNAMED",
    )
}

tasks.named<JavaExec>("run") {
    workingDir = projectDir
    args = listOf("serve")
}
