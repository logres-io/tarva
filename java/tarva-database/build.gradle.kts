description = "Tarva database: connections, raw queries, transactions, query builder, schema builder, migrations."

dependencies {
    api(project(":tarva-core"))
    api(project(":tarva-console"))
    implementation(libs.picocli)

    testImplementation(project(":tarva-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
    testRuntimeOnly(libs.sqlite.jdbc)
    testRuntimeOnly(libs.mysql.connector)
    testAnnotationProcessor(project(":tarva-processor"))
}
