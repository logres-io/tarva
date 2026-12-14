description = "Seroni test harness: in-memory requests, response assertions and a mutable clock."

dependencies {
    api(project(":seroni-core"))

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}
