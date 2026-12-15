description = "Tarva Bill of Materials (BOM) aligning all Tarva modules and core dependencies."

javaPlatform {
    allowDependencies()
}

dependencies {
    constraints {
        api(project(":tarva-core"))
        api(project(":tarva-http-vertx"))
        api(project(":tarva-database"))
        api(project(":tarva-database-vertx"))
        api(project(":tarva-processor"))
        api(project(":tarva-console"))
        api(project(":tarva-views"))
        api(project(":tarva-ui"))
        api(project(":tarva-redis"))
        api(project(":tarva-logging"))
        api(project(":tarva-testing"))
    }
}
