description = "Seroni Redis/Valkey client, cache store, atomic locks and rate limiter on virtual threads."

dependencies {
    api(project(":seroni-core"))

    testImplementation(project(":seroni-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}
