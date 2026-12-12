description = "Larajava console: serve, route:list and about, on picocli."

dependencies {
    api(project(":larajava-core"))
    api(libs.picocli)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}
