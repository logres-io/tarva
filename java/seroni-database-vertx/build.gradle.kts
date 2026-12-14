description = "Seroni Vert.x 5 SQL backend: non-blocking PostgreSQL, MySQL and MariaDB behind SqlExecutor."

dependencies {
    api(project(":seroni-database"))
    api(libs.vertx.core)
    implementation(libs.vertx.pg.client)
    implementation(libs.vertx.mysql.client)

    testImplementation(project(":seroni-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
    testRuntimeOnly(libs.postgresql)
    testAnnotationProcessor(project(":seroni-processor"))
}

tasks.named<Test>("test") {
    val runBenchmark = System.getProperty("seroni.benchmark") == "true"
    systemProperty("seroni.benchmark", runBenchmark.toString())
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
