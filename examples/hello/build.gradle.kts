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
    runtimeOnly(libs.logback.classic)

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
        "-XX:+UseStringDeduplication",
    )
}

tasks.named<JavaExec>("run") {
    workingDir = projectDir
    args = listOf("serve")
}
