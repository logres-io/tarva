description = "Tarva JTE template engine: compiled, contextually escaped HTML views."

dependencies {
    api(project(":tarva-core"))
    api(libs.jte)
    api(libs.jte.runtime)

    testImplementation(project(":tarva-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}
