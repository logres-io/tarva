description = "Larajava annotation processor: writes model metadata as plain source during javac."

dependencies {
    testImplementation(project(":larajava-database"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}
