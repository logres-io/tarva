description = "Larajava HTTP server on Vert.x 5: one event loop for I/O, one virtual thread per request."

dependencies {
    api(project(":larajava-core"))
    implementation(libs.vertx.core)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}
