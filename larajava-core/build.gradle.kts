description = "Larajava core: config, routing, middleware, requests, responses, services and threads."

dependencies {
    api(libs.jspecify)
    api(libs.slf4j.api)
    api(libs.jackson.databind)

    testImplementation(project(":larajava-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
    // Generates the <Name>_ binders for the @Input records in the tests.
    testAnnotationProcessor(project(":larajava-processor"))
}
