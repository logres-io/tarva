description = "Tarva Datastar + JTE server-rendered UI component kit, theme system, and static assets."

val jteGenerator by configurations.creating
val jteGeneratedDir = layout.buildDirectory.dir("generated/sources/jte/java/main")
val nativeMetaGeneratedDir = layout.buildDirectory.dir("generated/resources/native-image/main")

dependencies {
    api(project(":tarva-core"))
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

    jteGenerator(project(":tarva-views"))

    testImplementation(project(":tarva-testing"))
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
    mainClass.set("dev.tarva.views.jte.JteSourceGenerator")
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

val generateUiNativeMetadata by tasks.registering {
    group = "build"
    description = "Generates GraalVM reflect-config.json for precompiled JTE kit templates and theme records."
    dependsOn(generateJte)
    val generatedSources = jteGeneratedDir
    val outDir = nativeMetaGeneratedDir
    inputs.dir(generatedSources)
    outputs.dir(outDir)
    doLast {
        val root = generatedSources.get().asFile
        val classes = mutableListOf(
            "dev.tarva.ui.ClientTheme",
            "dev.tarva.ui.theme.ThemeValues",
            "dev.tarva.ui.kit.Props\$Brand",
        )
        root.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
            .forEach { file ->
                val rel = file.relativeTo(root).invariantSeparatorsPath
                val fqn = rel.removeSuffix(".java").replace('/', '.')
                classes.add(fqn)
            }
        val target = outDir.get().file("META-INF/native-image/dev.tarva/tarva-ui/reflect-config.json").asFile
        target.parentFile.mkdirs()
        val json = buildString {
            append("[\n")
            classes.forEachIndexed { idx, name ->
                append("  { \"name\": \"")
                append(name)
                append("\", \"allDeclaredConstructors\": true, \"allDeclaredMethods\": true, \"allDeclaredFields\": true }")
                if (idx + 1 < classes.size) append(",")
                append("\n")
            }
            append("]\n")
        }
        target.writeText(json, Charsets.UTF_8)
    }
}

sourceSets.named("main") {
    java.srcDir(jteGeneratedDir)
    resources.srcDir(nativeMetaGeneratedDir)
}

tasks.named<JavaCompile>("compileJava") {
    dependsOn(generateJte)
    // Generated JTE templates use raw types / unchecked casts internally.
    options.compilerArgs.add("-Xlint:-rawtypes,-unchecked,-deprecation,-cast")
}

tasks.named("processResources") {
    dependsOn(generateUiNativeMetadata)
}
