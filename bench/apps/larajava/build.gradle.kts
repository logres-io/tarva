plugins {
    application
}

description = "The Larajava app in the cross-framework benchmark (docs/design/benchmarks.md)."

dependencies {
    implementation(project(":larajava-core"))
    implementation(project(":larajava-http-vertx"))
    implementation(project(":larajava-console"))
    implementation(project(":larajava-database"))
    implementation(project(":larajava-database-vertx"))
    annotationProcessor(project(":larajava-processor"))
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.logback.classic)
}

application {
    mainClass.set("app.Main")
    applicationName = "larajava-bench"
}
