description = "Seroni database: connections, raw queries, transactions, query builder, schema builder, migrations."

dependencies {
    api(project(":seroni-core"))
    api(project(":seroni-console"))
    implementation(libs.picocli)

    testImplementation(project(":seroni-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
    testRuntimeOnly(libs.sqlite.jdbc)
    testRuntimeOnly(libs.mysql.connector)
    testAnnotationProcessor(project(":seroni-processor"))
}
