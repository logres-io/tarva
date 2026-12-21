package scaffold

import (
	"crypto/rand"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"strings"
)

// Options configures `tarva new <name>`.
type Options struct {
	Name        string
	TargetDir   string
	BasePackage string
	Database    string // "sqlite" (default) or "postgres"
	Frontend    string // "react" (default), "vue", "svelte", or "datastar"
	Auth        bool   // include pre-built auth starter pages & handlers
	TypeScript  bool   // scaffold a Tarva TypeScript project instead of Java
	Runtime     string // "bun" (default) or "node" when TypeScript is true
	TarvaDir    string // optional local Tarva checkout for includeBuild / local TS package links
	// Version of the CLI. A release build (x.y.z) pins new Java projects to the Tarva release of
	// the same tag on Maven Central; any other build pins the snapshot a local checkout builds.
	CLIVersion string
	Force      bool
}

// Result summarizes what `tarva new` created.
type Result struct {
	Dir         string
	AppName     string
	BasePackage string
	AppKey      string
	Files       []string
}

var validAppNameRe = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_-]*$`)
var validPkgRe = regexp.MustCompile(`^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)*$`)

// ArtisanShim is the POSIX shell wrapper written to `./artisan` in every Tarva project.
const ArtisanShim = `#!/usr/bin/env sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

if [ -n "${TARVA_CLI:-}" ] && [ -x "$TARVA_CLI" ]; then
  exec "$TARVA_CLI" "$@"
fi

if command -v tarva >/dev/null 2>&1; then
  exec tarva "$@"
fi

if [ -x "$SCRIPT_DIR/../../cli/tarva" ]; then
  exec "$SCRIPT_DIR/../../cli/tarva" "$@"
fi

GRADLE_ROOT="$SCRIPT_DIR"
GRADLE_TASK="run"
if [ -x "$SCRIPT_DIR/gradlew" ]; then
  GRADLE="$SCRIPT_DIR/gradlew"
elif [ -x "$SCRIPT_DIR/../../gradlew" ]; then
  GRADLE="$SCRIPT_DIR/../../gradlew"
  GRADLE_ROOT=$(CDPATH= cd -- "$SCRIPT_DIR/../.." && pwd)
  REL="${SCRIPT_DIR#$GRADLE_ROOT/}"
  MOD=":$(printf '%s' "$REL" | tr '/' ':')"
  GRADLE_TASK="$MOD:run"
else
  echo "Error: neither 'tarva' nor './gradlew' was found." >&2
  exit 1
fi

ARGS=""
for arg in "$@"; do
  if [ -n "$ARGS" ]; then
    ARGS="$ARGS $arg"
  else
    ARGS="$arg"
  fi
done

cd "$GRADLE_ROOT"
if [ -n "$ARGS" ]; then
  exec "$GRADLE" -q --console=plain "$GRADLE_TASK" --args="$ARGS"
else
  exec "$GRADLE" -q --console=plain "$GRADLE_TASK"
fi
`

// GenerateAppKey creates a cryptographically random 256-bit base64: APP_KEY.
func GenerateAppKey() (string, error) {
	buf := make([]byte, 32)
	if _, err := rand.Read(buf); err != nil {
		return "", err
	}
	return "base64:" + base64.StdEncoding.EncodeToString(buf), nil
}

// Create scaffolds a complete, runnable, testable Tarva Java 27 application.
func Create(opts Options) (*Result, error) {
	name := strings.TrimSpace(opts.Name)
	if name == "" || !validAppNameRe.MatchString(name) {
		return nil, fmt.Errorf("invalid project name %q (use letters, digits, hyphens, or underscores)", name)
	}
	pkg := strings.TrimSpace(opts.BasePackage)
	if pkg == "" {
		pkg = "app"
	}
	if !validPkgRe.MatchString(pkg) {
		return nil, fmt.Errorf("invalid Java base package %q (e.g. app or com.acme.blog)", pkg)
	}
	db := strings.ToLower(strings.TrimSpace(opts.Database))
	if db == "" {
		db = "sqlite"
	}
	if db != "sqlite" && db != "postgres" {
		return nil, fmt.Errorf("unsupported database %q (expected sqlite or postgres)", db)
	}
	frontend := strings.ToLower(strings.TrimSpace(opts.Frontend))
	if frontend == "" {
		frontend = "react"
	}
	if frontend != "react" && frontend != "vue" && frontend != "svelte" && frontend != "datastar" {
		return nil, fmt.Errorf("unsupported frontend %q (expected react, vue, svelte, or datastar)", frontend)
	}

	dir := opts.TargetDir
	if dir == "" {
		dir = name
	}
	absDir, err := filepath.Abs(dir)
	if err != nil {
		return nil, err
	}
	if info, err := os.Stat(absDir); err == nil {
		if !info.IsDir() {
			return nil, fmt.Errorf("target path exists and is not a directory: %s", absDir)
		}
		entries, err := os.ReadDir(absDir)
		if err != nil {
			return nil, err
		}
		if len(entries) > 0 && !opts.Force {
			return nil, fmt.Errorf("directory %s is not empty (pass --force to overwrite)", absDir)
		}
	}

	appKey, err := GenerateAppKey()
	if err != nil {
		return nil, err
	}
	appTitle := titleCase(name)
	pkgDir := filepath.FromSlash(strings.ReplaceAll(pkg, ".", "/"))

	var tarvaAbs string
	if strings.TrimSpace(opts.TarvaDir) != "" {
		tarvaAbs, err = filepath.Abs(opts.TarvaDir)
		if err != nil {
			return nil, err
		}
		if _, err := os.Stat(filepath.Join(tarvaAbs, "java", "settings.gradle.kts")); err == nil {
			tarvaAbs = filepath.Join(tarvaAbs, "java")
		}
	}

	files := map[string]string{
		"settings.gradle.kts":       settingsGradle(name, tarvaAbs),
		"build.gradle.kts":          buildGradle(pkg, db, frontend, javaTarvaVersion(opts.CLIVersion)),
		"gradle.properties":         gradleProperties(),
		"gradle/libs.versions.toml": libsVersionsToml(),
		"mise.toml":                 "[tools]\njava = \"temurin-27\"\n",
		".gitignore":                gitignore(),
		".env":                      envFile(appTitle, appKey, db, name),
		".env.example":              envFile(appTitle, "", db, name),
		"tarva":                     ArtisanShim,
		"artisan":                   ArtisanShim,
		"database/.gitkeep":         "",
		filepath.Join("src/main/java", pkgDir, "package-info.java"):                            packageInfo(pkg),
		filepath.Join("src/main/java", pkgDir, "Main.java"):                                    mainJava(pkg),
		filepath.Join("src/main/java", pkgDir, "bootstrap", "package-info.java"):               packageInfo(pkg + ".bootstrap"),
		filepath.Join("src/main/java", pkgDir, "bootstrap", "App.java"):                        appJava(pkg),
		filepath.Join("src/main/java", pkgDir, "routes", "package-info.java"):                  packageInfo(pkg + ".routes"),
		filepath.Join("src/main/java", pkgDir, "routes", "Web.java"):                           webRoutesJava(pkg, appTitle),
		filepath.Join("src/main/java", pkgDir, "routes", "Api.java"):                           apiRoutesJava(pkg),
		filepath.Join("src/main/java", pkgDir, "handlers", "package-info.java"):                packageInfo(pkg + ".handlers"),
		filepath.Join("src/main/java", pkgDir, "handlers", "Home.java"):                        homeHandlerJava(pkg, appTitle),
		filepath.Join("src/main/java", pkgDir, "models", "package-info.java"):                  packageInfo(pkg + ".models"),
		filepath.Join("src/main/java", pkgDir, "models", "User.java"):                          userModelJava(pkg),
		filepath.Join("src/main/java", pkgDir, "database/migrations", "package-info.java"):     packageInfo(pkg + ".database.migrations"),
		filepath.Join("src/main/java", pkgDir, "database/migrations", "CreateUsersTable.java"): createUsersMigrationJava(pkg),
		filepath.Join("src/main/java", pkgDir, "database/migrations", "Migrations.java"):       migrationsJava(pkg),
		filepath.Join("src/main/java", pkgDir, "services", "package-info.java"):                packageInfo(pkg + ".services"),
		filepath.Join("src/main/java", pkgDir, "services", "Services.java"):                    servicesJava(pkg),
		filepath.Join("src/test/java", pkgDir, "AppTest.java"):                                 appTestJava(pkg),
	}

	if frontend == "datastar" {
		files[filepath.Join("src/main/java", pkgDir, "routes", "Web.java")] = datastarWebRoutesJava(pkg, appTitle)
		files[filepath.Join("src/main/java", pkgDir, "handlers", "Home.java")] = datastarHomeHandlerJava(pkg, appTitle)
		files[filepath.Join("src/test/java", pkgDir, "AppTest.java")] = datastarAppTestJava(pkg, appTitle)
		files[filepath.FromSlash("public/robots.txt")] = "User-agent: *\nDisallow:\n"
	} else {
		for rel, content := range frontendFiles(frontend) {
			files[filepath.FromSlash(rel)] = content
		}
		if opts.Auth {
			addAuthFiles(files, pkg, pkgDir, appTitle, frontend)
		}
	}

	var written []string
	for rel, content := range files {
		full := filepath.Join(absDir, rel)
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			return nil, err
		}
		mode := os.FileMode(0o644)
		if rel == "artisan" || rel == "tarva" {
			mode = 0o755
		}
		if err := os.WriteFile(full, []byte(content), mode); err != nil {
			return nil, err
		}
		written = append(written, rel)
	}

	if tarvaAbs != "" {
		if err := copyGradleWrapper(tarvaAbs, absDir); err != nil {
			return nil, err
		}
	}

	return &Result{
		Dir:         absDir,
		AppName:     appTitle,
		BasePackage: pkg,
		AppKey:      appKey,
		Files:       written,
	}, nil
}

func copyGradleWrapper(srcRoot, dstRoot string) error {
	wrapperFiles := []string{
		"gradlew",
		"gradlew.bat",
		filepath.Join("gradle", "wrapper", "gradle-wrapper.jar"),
		filepath.Join("gradle", "wrapper", "gradle-wrapper.properties"),
	}
	for _, rel := range wrapperFiles {
		src := filepath.Join(srcRoot, rel)
		info, err := os.Stat(src)
		if err != nil {
			if errors.Is(err, os.ErrNotExist) {
				continue
			}
			return err
		}
		dst := filepath.Join(dstRoot, rel)
		if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
			return err
		}
		if err := copyFile(src, dst, info.Mode()); err != nil {
			return err
		}
	}
	return nil
}

func copyFile(src, dst string, mode os.FileMode) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, mode)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		out.Close()
		return err
	}
	return out.Close()
}

func titleCase(name string) string {
	parts := strings.FieldsFunc(name, func(r rune) bool { return r == '-' || r == '_' })
	for i, p := range parts {
		if len(p) > 0 {
			parts[i] = strings.ToUpper(p[:1]) + p[1:]
		}
	}
	return strings.Join(parts, " ")
}

func settingsGradle(name, tarvaAbs string) string {
	var b strings.Builder
	fmt.Fprintf(&b, "rootProject.name = %q\n", name)
	if tarvaAbs != "" {
		fmt.Fprintf(&b, "\nincludeBuild(%q)\n", filepath.ToSlash(tarvaAbs))
	}
	return b.String()
}

var releaseVersionRe = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+$`)

// javaTarvaVersion is the io.logres.tarva version a new Java project depends on: the CLI's own
// version for a release build, since one tag publishes both, otherwise the local snapshot.
func javaTarvaVersion(cliVersion string) string {
	if releaseVersionRe.MatchString(cliVersion) {
		return cliVersion
	}
	return "0.1.0-SNAPSHOT"
}

func buildGradle(pkg, db, frontend, tarvaVersion string) string {
	driver := "libs.sqlite.jdbc"
	if db == "postgres" {
		driver = "libs.postgresql"
	}
	uiDep := ""
	if frontend == "datastar" {
		uiDep = "\n    implementation(\"io.logres.tarva:tarva-ui\")"
	}
	return strings.ReplaceAll(fmt.Sprintf(`plugins {
    application
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(27))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform("io.logres.tarva:tarva-bom:@TARVA_VERSION@"))
    implementation("io.logres.tarva:tarva-core")
    implementation("io.logres.tarva:tarva-http-vertx")
    implementation("io.logres.tarva:tarva-console")
    implementation("io.logres.tarva:tarva-database")
    implementation("io.logres.tarva:tarva-views")%s
    annotationProcessor(platform("io.logres.tarva:tarva-bom:@TARVA_VERSION@"))
    annotationProcessor("io.logres.tarva:tarva-processor")
    runtimeOnly(%s)
    runtimeOnly("io.logres.tarva:tarva-logging")

    testImplementation("io.logres.tarva:tarva-testing")
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testAnnotationProcessor(platform("io.logres.tarva:tarva-bom:@TARVA_VERSION@"))
    testAnnotationProcessor("io.logres.tarva:tarva-processor")
}

application {
    mainClass.set("%s.Main")
    applicationDefaultJvmArgs = listOf(
        "-XX:+UseSerialGC",
        "-XX:MaxRAMPercentage=75",
        // Serial GC starts with a young generation of 3 MB and keeps it while little
        // survives; under load that is hundreds of collections a second.
        "-XX:NewSize=32m",
        "-XX:+UseCompactObjectHeaders",
        "-XX:CICompilerCount=2",
        "-XX:+UseStringDeduplication",
        // Without this Netty frees its buffers the slow way on Java 25 and later
        // (docs/performance.md, "Native access").
        "--enable-native-access=ALL-UNNAMED",
    )
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(27)
    options.compilerArgs.addAll(
        listOf("-Xlint:all,-serial,-processing,-try,-classfile", "-parameters"),
    )
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    jvmArgs("-XX:+UseSerialGC", "--enable-native-access=ALL-UNNAMED")
}

tasks.named<JavaExec>("run") {
    workingDir = projectDir
    args = listOf("serve")
}
`, uiDep, driver, pkg), "@TARVA_VERSION@", tarvaVersion)
}

func gradleProperties() string {
	return `org.gradle.caching=true
org.gradle.configuration-cache=true
org.gradle.parallel=true
`
}

func libsVersionsToml() string {
	return `[versions]
sqlite = "3.47.2.0"
postgresql = "42.7.14"
junit = "6.1.3"
assertj = "3.27.7"

[libraries]
sqlite-jdbc = { module = "org.xerial:sqlite-jdbc", version.ref = "sqlite" }
postgresql = { module = "org.postgresql:postgresql", version.ref = "postgresql" }
junit-jupiter = { module = "org.junit.jupiter:junit-jupiter", version.ref = "junit" }
junit-platform-launcher = { module = "org.junit.platform:junit-platform-launcher", version.ref = "junit" }
assertj-core = { module = "org.assertj:assertj-core", version.ref = "assertj" }
`
}

func gitignore() string {
	return `.gradle/
.tarva/
build/
node_modules/
public/build/
public/hot
bootstrap/ssr/
.env
*.sqlite
*.sqlite-journal
*.sqlite-wal
*.sqlite-shm
.DS_Store
`
}

func envFile(appTitle, appKey, db, slug string) string {
	dbURL := "sqlite:database/database.sqlite"
	if db == "postgres" {
		dbName := strings.ReplaceAll(strings.ToLower(slug), "-", "_")
		dbURL = "postgres://postgres:postgres@127.0.0.1:5432/" + dbName
	}
	return fmt.Sprintf(`APP_NAME=%s
APP_ENV=local
APP_DEBUG=true
APP_KEY=%s
APP_URL=http://127.0.0.1:8000

LOG_CHANNEL=stderr
LOG_LEVEL=info

HTTP_HOST=127.0.0.1
HTTP_PORT=8000

DATABASE_URL=%s
`, appTitle, appKey, dbURL)
}

func packageInfo(pkg string) string {
	return fmt.Sprintf("@NullMarked\npackage %s;\n\nimport org.jspecify.annotations.NullMarked;\n", pkg)
}

func mainJava(pkg string) string {
	return fmt.Sprintf(`package %s;

import %s.bootstrap.App;
import %s.database.migrations.Migrations;
import dev.tarva.config.Env;
import dev.tarva.console.Console;
import dev.tarva.database.migrations.DatabaseCommands;
import dev.tarva.foundation.Application;
import java.nio.file.Path;

/// CLI entrypoint (serve, migrate, route:list, make:*, queue:*, schedule:*, ...).
public final class Main {

  private Main() {}

  public static void main(String[] args) {
    Application app = App.create(Env.load(Path.of("").toAbsolutePath()));
    int code = DatabaseCommands.register(Console.of(app), () -> Migrations.ALL).run(args);
    if (args.length == 0 || !args[0].equals("serve")) {
      app.close();
    }
    System.exit(code);
  }
}
`, pkg, pkg, pkg)
}

func appJava(pkg string) string {
	return fmt.Sprintf(`package %s.bootstrap;

import %s.routes.Api;
import %s.routes.Web;
import %s.services.Services;
import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.database.Database;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.ApplicationBuilder;
import dev.tarva.http.vertx.VertxHttpServer;
import dev.tarva.inertia.InertiaMiddleware;
import dev.tarva.session.SessionManager;
import dev.tarva.view.ViewRegistry;
import dev.tarva.views.jte.JteViews;
import java.nio.file.Path;

/// Configures and boots the application.
public final class App {

  private App() {}

  public static Application create(Env env) {
    return configure(env).build();
  }

  public static ApplicationBuilder configure(Env env) {
    return Application.configure(env)
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withServices(Database.KEY, Database::boot)
        .withServices(ViewRegistry.KEY, JteViews.directory(Path.of("resources/views")))
        .withServices(Services.KEY, Services::boot)
        // The web group: cookies, session and CSRF protection, then Inertia, which renders
        // pages from resources/js/pages and errors as the Error page.
        .withMiddleware(m -> m.webDefaults()
            .alias("inertia", InertiaMiddleware.builder().errorPage("Error").build())
            .appendToGroup("web", "inertia"))
        .withRouting(Web::routes)
        .withRouting(Api::routes)
        .withServer(VertxHttpServer.factory());
  }
}
`, pkg, pkg, pkg, pkg)
}

func webRoutesJava(pkg, appTitle string) string {
	return fmt.Sprintf(`package %s.routes;

import %s.handlers.Home;
import dev.tarva.http.HttpException;
import dev.tarva.routing.Router;

/// Browser routes for %s.
public final class Web {

  private Web() {}

  public static void routes(Router router) {
    router.middleware("web").group(web -> {
      web.get("/", Home::index).name("home");

      // Any other page: a 404 that passes through the web group, so it renders as the
      // Error page. Files in public/ are served before this runs.
      web.fallback(request -> {
        throw HttpException.notFound();
      });
    });
  }
}
`, pkg, pkg, appTitle)
}

func apiRoutesJava(pkg string) string {
	return fmt.Sprintf(`package %s.routes;

import dev.tarva.http.Response;
import dev.tarva.routing.Router;
import java.util.Map;

/// API routes under /api.
public final class Api {

  private Api() {}

  public static void routes(Router router) {
    router.prefix("/api").name("api.").group(api -> {
      api.get("/health", request -> Response.json(Map.of("status", "ok"))).name("health");
    });
  }
}
`, pkg)
}

func homeHandlerJava(pkg, appTitle string) string {
	return fmt.Sprintf(`package %s.handlers;

import dev.tarva.foundation.Current;
import dev.tarva.head.Head;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.inertia.Inertia;

/// The landing page of %s.
public final class Home {

  private Home() {}

  /// Renders resources/js/pages/Welcome.tsx with its props.
  public static Response index(Request request) {
    Head.setTitle("Welcome");
    return Inertia.render("Welcome",
        "appName", Current.app().name(),
        "javaVersion", Runtime.version().feature());
  }
}
`, pkg, appTitle)
}

func userModelJava(pkg string) string {
	return fmt.Sprintf(`package %s.models;

import dev.tarva.database.model.Model;
import java.time.Instant;

/// Registered user.
@Model
public record User(
    long id,
    String name,
    String email,
    Instant createdAt,
    Instant updatedAt) {}
`, pkg)
}

func createUsersMigrationJava(pkg string) string {
	return fmt.Sprintf(`package %s.database.migrations;

import dev.tarva.database.schema.Schema;

/// Creates the users table.
public final class CreateUsersTable {

  private CreateUsersTable() {}

  public static void run() {
    Schema.create("users", table -> {
      table.id();
      table.string("name");
      table.string("email").unique();
      table.timestamps();
    });
  }
}
`, pkg)
}

func migrationsJava(pkg string) string {
	return fmt.Sprintf(`package %s.database.migrations;

import dev.tarva.database.migrations.Migration;
import java.util.List;

/// Ordered list of all database migrations.
public final class Migrations {

  public static final List<Migration> ALL = List.of(
      Migration.of("2026_12_01_000000_create_users_table", CreateUsersTable::run));

  private Migrations() {}
}
`, pkg)
}

func servicesJava(pkg string) string {
	return fmt.Sprintf(`package %s.services;

import dev.tarva.ValueBased;
import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import java.time.InstantSource;

/// Shared application services, bound once per request or command.
@ValueBased
public record Services(InstantSource clock) {

  public static final ServiceKey<Services> KEY = ServiceKey.create("services");

  public static Services from() {
    return KEY.get();
  }

  public static Services boot(BootContext ctx) {
    return new Services(ctx.clock());
  }
}
`, pkg)
}

func appTestJava(pkg string) string {
	return fmt.Sprintf(`package %s;

import %s.bootstrap.App;
import dev.tarva.config.Env;
import dev.tarva.crypt.Encrypter;
import dev.tarva.foundation.Application;
import dev.tarva.testing.TestClient;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class AppTest {

  @TempDir
  Path tempDir;

  private Application app() {
    return App.create(Env.of(Map.of(
        "APP_ENV", "testing",
        "APP_NAME", "Test App",
        "APP_KEY", Encrypter.generateKey(),
        "DATABASE_URL", "sqlite://" + tempDir.resolve("test.sqlite").toAbsolutePath())));
  }

  @Test
  void theHomePageIsTheWelcomeComponentWithItsProps() {
    try (Application app = app()) {
      TestClient.of(app).get("/").assertOk()
          .assertInertia("Welcome")
          .assertProp("appName", "Test App")
          .assertProp("javaVersion", Runtime.version().feature());
    }
  }

  @Test
  void anUnknownPageIsTheErrorComponentAndTheApiAnswersJson() {
    try (Application app = app()) {
      TestClient client = TestClient.of(app);
      client.get("/nowhere").assertNotFound().assertInertia("Error").assertProp("error.status", 404);
      client.getJson("/api/health").assertOk().assertJsonPath("status", "ok");
    }
  }
}
`, pkg, pkg)
}
