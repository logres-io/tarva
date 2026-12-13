rootProject.name = "seroni"

include(
    "seroni-bom",
    "seroni-core",
    "seroni-http-vertx",
    "seroni-testing",
    "seroni-console",
    "seroni-database",
    "seroni-database-vertx",
    "seroni-processor",
    "seroni-views",
    "seroni-ui",
    "seroni-redis",
    "seroni-logging",
    "examples:hello",
    "bench:apps:seroni",
)
