description = "Tarva Vert.x 5 SQL backend: non-blocking PostgreSQL, MySQL and MariaDB behind SqlExecutor."

dependencies {
    api(project(":tarva-database"))
    api(libs.vertx.core)
    implementation(libs.vertx.pg.client)
    implementation(libs.vertx.mysql.client)

    testImplementation(project(":tarva-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
    testRuntimeOnly(libs.postgresql)
    testAnnotationProcessor(project(":tarva-processor"))
}

tasks.named<Test>("test") {
    val runBenchmark = System.getProperty("tarva.benchmark") == "true"
    systemProperty("tarva.benchmark", runBenchmark.toString())
    useJUnitPlatform {
        if (runBenchmark) {
            includeTags("benchmark")
        } else {
            excludeTags("benchmark")
        }
    }
    if (runBenchmark) {
        testLogging {
            showStandardStreams = true
        }
    }
}
