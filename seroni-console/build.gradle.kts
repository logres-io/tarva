description = "Seroni console: serve, route:list and about, on picocli."

dependencies {
    api(project(":seroni-core"))
    api(libs.picocli)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}
