description = "Larajava's SLF4J backend: one line per event to stderr or stdout, as text or JSON, set up from LOG_* variables with no configuration file."

dependencies {
    api(libs.slf4j.api)
    implementation(project(":larajava-core"))

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
}
