description = "Tarva Redis/Valkey client, cache store, atomic locks and rate limiter on virtual threads."

dependencies {
    api(project(":tarva-core"))

    testImplementation(project(":tarva-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}
