description = "Seroni Bill of Materials (BOM) aligning all Seroni modules and core dependencies."

javaPlatform {
    allowDependencies()
}

dependencies {
    constraints {
        api(project(":seroni-core"))
        api(project(":seroni-http-vertx"))
        api(project(":seroni-database"))
        api(project(":seroni-database-vertx"))
        api(project(":seroni-processor"))
        api(project(":seroni-console"))
        api(project(":seroni-views"))
        api(project(":seroni-ui"))
        api(project(":seroni-redis"))
        api(project(":seroni-logging"))
        api(project(":seroni-testing"))
    }
}
