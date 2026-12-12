description = "Larajava database: connections, raw queries, transactions, query builder, schema builder, migrations."

dependencies {
    api(project(":larajava-core"))
    api(project(":larajava-console"))
    implementation(libs.hikaricp)
    implementation(libs.picocli)

    testImplementation(project(":larajava-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
    testRuntimeOnly(libs.sqlite.jdbc)
    testAnnotationProcessor(project(":larajava-processor"))
}
