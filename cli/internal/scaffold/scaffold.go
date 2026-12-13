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

// Options configures `lj new <name>`.
type Options struct {
	Name        string
	TargetDir   string
	BasePackage string
	Database    string // "sqlite" (default) or "postgres"
	Frontend    string // "react" (default), "vue", or "svelte"
	LarajavaDir string // optional local Larajava checkout for includeBuild + gradle wrapper copy
	Force       bool
}

// Result summarizes what `lj new` created.
type Result struct {
	Dir         string
	AppName     string
	BasePackage string
	AppKey      string
	Files       []string
}

var validAppNameRe = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_-]*$`)
var validPkgRe = regexp.MustCompile(`^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)*$`)

// ArtisanShim is the POSIX shell wrapper written to `./artisan` in every Larajava project.
const ArtisanShim = `#!/usr/bin/env sh
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)

if [ -n "${LARAJAVA_CLI:-}" ] && [ -x "$LARAJAVA_CLI" ]; then
  exec "$LARAJAVA_CLI" "$@"
fi

if command -v lj >/dev/null 2>&1; then
  exec lj "$@"
fi

if [ -x "$SCRIPT_DIR/../../cli/lj" ]; then
  exec "$SCRIPT_DIR/../../cli/lj" "$@"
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
  echo "Error: neither 'lj' nor './gradlew' was found." >&2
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

// Create scaffolds a complete, runnable, testable Larajava Java 27 application.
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
	if frontend != "react" && frontend != "vue" && frontend != "svelte" {
		return nil, fmt.Errorf("unsupported frontend %q (expected react, vue, or svelte)", frontend)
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

	var larajavaAbs string
	if strings.TrimSpace(opts.LarajavaDir) != "" {
		larajavaAbs, err = filepath.Abs(opts.LarajavaDir)
		if err != nil {
			return nil, err
		}
	}

	files := map[string]string{
		"settings.gradle.kts":       settingsGradle(name, larajavaAbs),
		"build.gradle.kts":          buildGradle(pkg, db),
		"gradle.properties":         gradleProperties(),
		"gradle/libs.versions.toml": libsVersionsToml(),
		"mise.toml":                 "[tools]\njava = \"temurin-27\"\n",
		".gitignore":                gitignore(),
		".env":                      envFile(appTitle, appKey, db, name),
		".env.example":              envFile(appTitle, "", db, name),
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

	for rel, content := range frontendFiles(frontend) {
		files[filepath.FromSlash(rel)] = content
	}

	var written []string
	for rel, content := range files {
		full := filepath.Join(absDir, rel)
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			return nil, err
		}
		mode := os.FileMode(0o644)
		if rel == "artisan" {
			mode = 0o755
		}
		if err := os.WriteFile(full, []byte(content), mode); err != nil {
			return nil, err
		}
		written = append(written, rel)
	}

	if larajavaAbs != "" {
		if err := copyGradleWrapper(larajavaAbs, absDir); err != nil {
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

func settingsGradle(name, larajavaAbs string) string {
	var b strings.Builder
	fmt.Fprintf(&b, "rootProject.name = %q\n", name)
	if larajavaAbs != "" {
		fmt.Fprintf(&b, "\nincludeBuild(%q)\n", filepath.ToSlash(larajavaAbs))
	}
	return b.String()
}

func buildGradle(pkg, db string) string {
	driver := "libs.sqlite.jdbc"
	if db == "postgres" {
		driver = "libs.postgresql"
	}
	return fmt.Sprintf(`plugins {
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
    implementation("io.belac.larajava:larajava-core:0.1.0-SNAPSHOT")
    implementation("io.belac.larajava:larajava-http-vertx:0.1.0-SNAPSHOT")
    implementation("io.belac.larajava:larajava-console:0.1.0-SNAPSHOT")
    implementation("io.belac.larajava:larajava-database:0.1.0-SNAPSHOT")
    implementation("io.belac.larajava:larajava-views:0.1.0-SNAPSHOT")
    annotationProcessor("io.belac.larajava:larajava-processor:0.1.0-SNAPSHOT")
    runtimeOnly(%s)
    runtimeOnly("io.belac.larajava:larajava-logging:0.1.0-SNAPSHOT")

    testImplementation("io.belac.larajava:larajava-testing:0.1.0-SNAPSHOT")
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj.core)
    testRuntimeOnly(libs.junit.platform.launcher)
    testAnnotationProcessor("io.belac.larajava:larajava-processor:0.1.0-SNAPSHOT")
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
`, driver, pkg)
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
.larajava/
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
import io.belac.larajava.config.Env;
import io.belac.larajava.console.Console;
import io.belac.larajava.database.migrations.DatabaseCommands;
import io.belac.larajava.foundation.Application;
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
import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.database.Database;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.foundation.ApplicationBuilder;
import io.belac.larajava.http.vertx.VertxHttpServer;
import io.belac.larajava.inertia.InertiaMiddleware;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.view.ViewRegistry;
import io.belac.larajava.views.jte.JteViews;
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
import io.belac.larajava.http.HttpException;
import io.belac.larajava.routing.Router;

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

import io.belac.larajava.http.Response;
import io.belac.larajava.routing.Router;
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

import io.belac.larajava.foundation.Current;
import io.belac.larajava.head.Head;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import io.belac.larajava.inertia.Inertia;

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

import io.belac.larajava.database.model.Model;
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

import io.belac.larajava.database.schema.Schema;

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

import io.belac.larajava.database.migrations.Migration;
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

import io.belac.larajava.ValueBased;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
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
import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.TestClient;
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
