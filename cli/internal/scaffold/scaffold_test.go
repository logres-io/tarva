package scaffold

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestCreateScaffoldsCompleteProjectWithAppKeyAndArtisanShim(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "my-blog")
	res, err := Create(Options{
		Name:        "my-blog",
		TargetDir:   dir,
		BasePackage: "com.acme.blog",
		Database:    "postgres",
	})
	if err != nil {
		t.Fatalf("Create() error: %v", err)
	}
	if res.AppName != "My Blog" {
		t.Fatalf("AppName = %q, want My Blog", res.AppName)
	}
	if !strings.HasPrefix(res.AppKey, "base64:") {
		t.Fatalf("AppKey = %q, want base64: prefix", res.AppKey)
	}

	envBytes, err := os.ReadFile(filepath.Join(dir, ".env"))
	if err != nil {
		t.Fatal(err)
	}
	envText := string(envBytes)
	if !strings.Contains(envText, "APP_KEY="+res.AppKey) {
		t.Fatalf(".env missing generated APP_KEY:\n%s", envText)
	}
	if !strings.Contains(envText, "DATABASE_URL=postgres://") {
		t.Fatalf(".env missing postgres URL:\n%s", envText)
	}

	for _, shim := range []string{"artisan", "tarva"} {
		shimInfo, err := os.Stat(filepath.Join(dir, shim))
		if err != nil {
			t.Fatal(err)
		}
		if shimInfo.Mode()&0o111 == 0 {
			t.Fatalf("%s shim is not executable: mode=%o", shim, shimInfo.Mode())
		}
	}

	mainBytes, err := os.ReadFile(filepath.Join(dir, "src/main/java/com/acme/blog/Main.java"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(mainBytes), "package com.acme.blog;") {
		t.Fatalf("Main.java wrong package:\n%s", string(mainBytes))
	}

	// Second call without --force must fail on non-empty directory.
	if _, err := Create(Options{Name: "my-blog", TargetDir: dir}); err == nil {
		t.Fatal("expected error on non-empty dir without Force")
	}
}

func TestCreateScaffoldsTheInertiaReactStarter(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "shop")
	if _, err := Create(Options{Name: "shop", TargetDir: dir}); err != nil {
		t.Fatalf("Create() error: %v", err)
	}

	contains := func(rel string, wants ...string) {
		t.Helper()
		raw, err := os.ReadFile(filepath.Join(dir, filepath.FromSlash(rel)))
		if err != nil {
			t.Fatalf("%s: %v", rel, err)
		}
		for _, want := range wants {
			if !strings.Contains(string(raw), want) {
				t.Fatalf("%s does not contain %q:\n%s", rel, want, raw)
			}
		}
	}

	contains("package.json", `"@inertiajs/react"`, `"laravel-vite-plugin"`, `"dev": "vp dev"`, `"build": "vp build"`)
	contains("vite.config.ts", `input: ['resources/css/app.css', 'resources/js/app.tsx']`, "inertia()", "react()", "tailwindcss()")
	contains("tsconfig.json", `"jsx": "react-jsx"`)
	contains("resources/views/app.jte",
		"@param dev.tarva.inertia.InertiaRoot page",
		`${lv.vite("resources/js/app.tsx", "resources/js/pages/" + page.component() + ".tsx")}`,
		"${lv.raw(page.head())}", "${lv.raw(page.body())}")
	contains("resources/js/app.tsx", "createInertiaApp", "serverHead: true")
	contains("resources/js/pages/Welcome.tsx", "export default function Welcome")
	contains("resources/js/pages/Error.tsx", "error.status", "error.message")
	contains("resources/css/app.css", "@import 'tailwindcss';")
	contains("public/robots.txt", "User-agent: *")
	contains(".gitignore", "node_modules/", "public/build/", "public/hot")
	contains("build.gradle.kts", "io.logres.tarva:tarva-bom:0.1.0-SNAPSHOT", "io.logres.tarva:tarva-views")
	contains("src/main/java/app/bootstrap/App.java",
		`InertiaMiddleware.builder().errorPage("Error").build()`, `.appendToGroup("web", "inertia")`,
		`JteViews.directory(Path.of("resources/views"))`)
	contains("src/main/java/app/routes/Web.java", `router.middleware("web").group(`, "web.fallback(")
	contains("src/main/java/app/handlers/Home.java", `Inertia.render("Welcome",`)
	contains("src/test/java/app/AppTest.java", `.assertInertia("Welcome")`, `.assertInertia("Error")`)
}

func TestCreateScaffoldsVueAndSvelteStarters(t *testing.T) {
	vueDir := filepath.Join(t.TempDir(), "vue-app")
	if _, err := Create(Options{Name: "vue-app", TargetDir: vueDir, Frontend: "vue"}); err != nil {
		t.Fatalf("Create(vue) error: %v", err)
	}
	vuePkg, err := os.ReadFile(filepath.Join(vueDir, "package.json"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(vuePkg), `"@inertiajs/vue3"`) {
		t.Fatalf("vue package.json missing @inertiajs/vue3:\n%s", vuePkg)
	}
	if _, err := os.Stat(filepath.Join(vueDir, "resources/js/pages/Welcome.vue")); err != nil {
		t.Fatalf("missing Welcome.vue: %v", err)
	}

	svelteDir := filepath.Join(t.TempDir(), "svelte-app")
	if _, err := Create(Options{Name: "svelte-app", TargetDir: svelteDir, Frontend: "svelte"}); err != nil {
		t.Fatalf("Create(svelte) error: %v", err)
	}
	sveltePkg, err := os.ReadFile(filepath.Join(svelteDir, "package.json"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(sveltePkg), `"@inertiajs/svelte"`) {
		t.Fatalf("svelte package.json missing @inertiajs/svelte:\n%s", sveltePkg)
	}
	if _, err := os.Stat(filepath.Join(svelteDir, "resources/js/pages/Welcome.svelte")); err != nil {
		t.Fatalf("missing Welcome.svelte: %v", err)
	}

	if _, err := Create(Options{Name: "bad", TargetDir: filepath.Join(t.TempDir(), "bad"), Frontend: "angular"}); err == nil {
		t.Fatal("expected error for unsupported frontend")
	}
}

func TestCreateScaffoldsAuthStarterForAllFrontends(t *testing.T) {
	cases := []struct {
		frontend string
		ext      string
	}{
		{"react", ".tsx"},
		{"vue", ".vue"},
		{"svelte", ".svelte"},
	}
	for _, tc := range cases {
		dir := filepath.Join(t.TempDir(), "auth-"+tc.frontend)
		if _, err := Create(Options{
			Name:      "auth-" + tc.frontend,
			TargetDir: dir,
			Frontend:  tc.frontend,
			Auth:      true,
		}); err != nil {
			t.Fatalf("Create(auth, %s) error: %v", tc.frontend, err)
		}
		for _, page := range []string{"auth/Login", "auth/Register", "auth/ForgotPassword", "auth/ResetPassword", "Dashboard"} {
			p := filepath.Join(dir, "resources/js/pages", page+tc.ext)
			if _, err := os.Stat(p); err != nil {
				t.Fatalf("missing auth page %s: %v", p, err)
			}
		}
		for _, javaFile := range []string{
			"src/main/java/app/handlers/AuthHandlers.java",
			"src/main/java/app/bootstrap/App.java",
			"src/main/java/app/models/User.java",
		} {
			raw, err := os.ReadFile(filepath.Join(dir, javaFile))
			if err != nil {
				t.Fatalf("missing %s: %v", javaFile, err)
			}
			if javaFile == "src/main/java/app/models/User.java" && !strings.Contains(string(raw), "implements Authenticatable") {
				t.Fatalf("expected User to implement Authenticatable")
			}
			if javaFile == "src/main/java/app/bootstrap/App.java" && !strings.Contains(string(raw), "AuthSession.of") {
				t.Fatalf("expected App.java to wire AuthSession")
			}
		}
	}
}

func TestCreateScaffoldsTheDatastarUiStarter(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "hypermedia")
	if _, err := Create(Options{Name: "hypermedia", TargetDir: dir, Frontend: "datastar"}); err != nil {
		t.Fatalf("Create() error: %v", err)
	}
	if _, err := os.Stat(filepath.Join(dir, "package.json")); err == nil {
		t.Fatal("datastar starter should not generate package.json")
	}
	buildBytes, err := os.ReadFile(filepath.Join(dir, "build.gradle.kts"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(buildBytes), "io.logres.tarva:tarva-ui") {
		t.Fatalf("build.gradle.kts missing tarva-ui:\n%s", buildBytes)
	}
	webBytes, err := os.ReadFile(filepath.Join(dir, "src/main/java/app/routes/Web.java"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(webBytes), "UiViews.builder(UiAssets.bundled())") {
		t.Fatalf("Web.java missing UiViews:\n%s", webBytes)
	}
}

func TestCreateScaffoldsTypeScriptStarter(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "ts-demo")
	res, err := CreateTypeScript(Options{
		Name:       "ts-demo",
		TargetDir:  dir,
		TypeScript: true,
		Runtime:    "bun",
		Database:   "sqlite",
		CLIVersion: "1.2.3",
	})
	if err != nil {
		t.Fatalf("CreateTypeScript() error: %v", err)
	}
	if res.BasePackage != "bun" {
		t.Fatalf("runtime = %q, want bun", res.BasePackage)
	}
	pkg, err := os.ReadFile(filepath.Join(dir, "package.json"))
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(pkg), `"@tarvajs/runtime": "^1.2.3"`) || !strings.Contains(string(pkg), `"runtime": "bun"`) {
		t.Fatalf("package.json missing @tarvajs/runtime of the CLI's version or bun runtime:\n%s", pkg)
	}
	for _, rel := range []string{"src/app.ts", "src/main.ts", "test/app.test.ts", "tsconfig.json", ".env", "src/console.ts", "src/database/migrations.ts", "test/support.ts", "storage/.gitignore", skillPath} {
		if _, err := os.Stat(filepath.Join(dir, rel)); err != nil {
			t.Fatalf("missing %s: %v", rel, err)
		}
	}
}

func TestTypeScriptStarterForNode(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "node-demo")
	if _, err := CreateTypeScript(Options{Name: "node-demo", TargetDir: dir, Runtime: "node", Database: "postgres"}); err != nil {
		t.Fatal(err)
	}
	for file, wants := range map[string][]string{
		"package.json":  {`"postgres": "`, `"@tarvajs/console"`, "--env-file-if-exists=.env", `"uWebSockets.js": "github:`},
		".npmrc":        {"allow-git=root"},
		"tsconfig.json": {"rewriteRelativeImportExtensions", "erasableSyntaxOnly"},
		"src/main.ts":   {`from "./app.ts"`}, // Node.js does not look for app.ts under the name app.js
		"src/app.ts":    {"node-demo Dashboard"},
		"README.md":     {"node dist/console.js migrate --force"},
	} {
		raw, err := os.ReadFile(filepath.Join(dir, filepath.FromSlash(file)))
		if err != nil {
			t.Fatal(err)
		}
		for _, want := range wants {
			if !strings.Contains(string(raw), want) {
				t.Errorf("%s has no %q:\n%s", file, want, raw)
			}
		}
		if strings.Contains(string(raw), "__APP_NAME__") {
			t.Errorf("%s has a placeholder left", file)
		}
	}
}
