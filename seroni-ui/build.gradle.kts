description = "Seroni Datastar + JTE server-rendered UI component kit, theme system, and static assets."

val jteGenerator by configurations.creating
val jteGeneratedDir = layout.buildDirectory.dir("generated/sources/jte/java/main")

dependencies {
    api(project(":seroni-core"))
    api(libs.jte.runtime)
    api(libs.jspecify)
    implementation(libs.slf4j.api)
    implementation(libs.jackson.databind)
    implementation(libs.commonmark)
    implementation(libs.commonmark.gfm.tables)
    implementation(libs.commonmark.gfm.strikethrough)
    implementation(libs.commonmark.task.list)
    implementation(libs.commonmark.autolink)
    implementation(libs.commonmark.heading.anchor)
    implementation(libs.owasp.html.sanitizer)

    jteGenerator(project(":seroni-views"))

    testImplementation(project(":seroni-testing"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testImplementation(libs.jsoup)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.slf4j.simple)
}

val generateJte by tasks.registering(JavaExec::class) {
    group = "build"
    description = "Precompiles JTE UI kit templates to Java source files."
    val sourceDir = layout.projectDirectory.dir("src/main/jte")
    val outDir = jteGeneratedDir
    inputs.dir(sourceDir)
    outputs.dir(outDir)
    classpath = jteGenerator
    mainClass.set("dev.seroni.views.jte.JteSourceGenerator")
    doFirst {
        val dir = outDir.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
    }
    args(
        sourceDir.asFile.absolutePath,
        outDir.get().asFile.absolutePath,
    )
}

sourceSets.named("main") {
    java.srcDir(jteGeneratedDir)
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateJte)
    // Generated JTE templates use raw types / unchecked casts internally.
    options.compilerArgs.add("-Xlint:-rawtypes,-unchecked,-deprecation,-cast")
}
