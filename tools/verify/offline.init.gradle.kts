// Verification only (not shipped): resolve from local jars, compile on JDK 21 with preview.
allprojects {
    repositories {
        flatDir { dirs("/home/claude/m2flat") }
    }
    afterEvaluate {
        if (plugins.hasPlugin("java")) {
            extensions.configure<JavaPluginExtension> {
                toolchain { languageVersion.set(JavaLanguageVersion.of(21)) }
            }
            tasks.withType<JavaCompile>().configureEach { options.release.set(21); options.compilerArgs.addAll(listOf("--enable-preview", "-Xlint:-preview")) }
            tasks.withType<Test>().configureEach { jvmArgs("--enable-preview"); setJvmArgs(jvmArgs!!.filter { it != "-XX:+UseCompactObjectHeaders" }) }
            val jars = fileTree("/home/claude/m2flat") { include("*.jar") }
            dependencies {
                add("compileOnly", jars)
                add("testCompileOnly", jars)
                add("testRuntimeOnly", jars)
            }
        }
    }
}
