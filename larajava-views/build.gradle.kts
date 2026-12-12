description = "Larajava JTE template engine: compiled, contextually escaped HTML views."

dependencies {
    api(project(":larajava-core"))
    api(libs.jte)
    api(libs.jte.runtime)

    testImplementation(project(":larajava-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}
