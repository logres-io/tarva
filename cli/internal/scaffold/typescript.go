package scaffold

import (
	"embed"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
)

//go:embed typescript
var typeScriptApp embed.FS

//go:embed skills/typescript.md
var typeScriptSkill string

// InstallTypeScriptSkill writes the guide for coding agents into a project, over an older one.
func InstallTypeScriptSkill(dir string) (string, error) {
	return installSkill(dir, typeScriptSkill)
}

// CreateTypeScript scaffolds a complete, runnable, testable Tarva TypeScript application
// targeting either Bun (Bun.serve / Bun AOT) or Node.js (uWebSockets.js with node:http fallback).
func CreateTypeScript(opts Options) (*Result, error) {
	name := strings.TrimSpace(opts.Name)
	if name == "" || !validAppNameRe.MatchString(name) {
		return nil, fmt.Errorf("invalid project name %q (use letters, digits, hyphens, or underscores)", name)
	}
	runtimeChoice := strings.ToLower(strings.TrimSpace(opts.Runtime))
	if runtimeChoice == "" {
		runtimeChoice = "bun"
	}
	if runtimeChoice != "bun" && runtimeChoice != "node" {
		return nil, fmt.Errorf("unsupported TypeScript runtime %q (expected bun or node)", runtimeChoice)
	}
	db := strings.ToLower(strings.TrimSpace(opts.Database))
	if db == "" {
		db = "sqlite"
	}
	if db != "sqlite" && db != "postgres" {
		return nil, fmt.Errorf("unsupported database %q (expected sqlite or postgres)", db)
	}

	targetDir := opts.TargetDir
	if targetDir == "" {
		targetDir = name
	}
	absTarget, err := filepath.Abs(targetDir)
	if err != nil {
		return nil, err
	}
	if entries, err := os.ReadDir(absTarget); err == nil && len(entries) > 0 && !opts.Force {
		return nil, fmt.Errorf("directory %s is not empty (pass --force to write anyway)", absTarget)
	}
	if err := os.MkdirAll(absTarget, 0o755); err != nil {
		return nil, err
	}

	appKey, err := GenerateAppKey()
	if err != nil {
		return nil, err
	}

	// Resolve package version specs (either local file: links when --tarva-dir is provided, or the npm release of the
	// same tag as this CLI).
	depSpec := func(pkg string) string {
		if opts.TarvaDir != "" {
			tsPkgDir := filepath.Join(opts.TarvaDir, "typescript", "packages", pkg)
			if st, err := os.Stat(tsPkgDir); err == nil && st.IsDir() {
				return "file:" + filepath.ToSlash(tsPkgDir)
			}
		}
		return "^" + typeScriptTarvaVersion(opts.CLIVersion)
	}

	dbUrl := "sqlite:./storage/app.db"
	if db == "postgres" {
		dbUrl = fmt.Sprintf("postgres://postgres:postgres@127.0.0.1:5432/%s", strings.ReplaceAll(strings.ToLower(name), "-", "_"))
	}

	devCmd := "bun --watch src/main.ts"
	testCmd := "bun test"
	buildCmd := "bun build src/main.ts src/console.ts --target=bun --outdir dist"
	if runtimeChoice == "node" {
		devCmd = "node --env-file-if-exists=.env --watch src/main.ts"
		testCmd = "node --test test/*.test.ts"
		buildCmd = "tsc"
	}

	driver := ""
	if runtimeChoice == "node" && db == "postgres" { // Bun has its own
		driver = ",\n    \"postgres\": \"^3.4.7\""
	}

	// uWebSockets.js is only on GitHub, and pnpm refuses such a package unless the app itself lists
	// it. Without it the app runs on node:http.
	server := ""
	if runtimeChoice == "node" {
		server = `,
  "optionalDependencies": {
    "uWebSockets.js": "github:uNetworking/uWebSockets.js#v20.72.0"
  }`
	}

	overridesBlock := ""
	if opts.TarvaDir != "" {
		overridesBlock = fmt.Sprintf(`,
  "overrides": {
    "@tarvajs/async": %q,
    "@tarvajs/console": %q,
    "@tarvajs/core": %q,
    "@tarvajs/database": %q,
    "@tarvajs/runtime": %q,
    "@tarvajs/runtime-bun": %q,
    "@tarvajs/runtime-node": %q,
    "@tarvajs/security": %q,
    "@tarvajs/testing": %q,
    "@tarvajs/ui": %q
  }`,
			depSpec("async"), depSpec("console"), depSpec("core"), depSpec("database"), depSpec("runtime"),
			depSpec("runtime-bun"), depSpec("runtime-node"), depSpec("security"), depSpec("testing"), depSpec("ui"))
	}

	pkgJSON := fmt.Sprintf(`{
  "name": %q,
  "version": "0.1.0",
  "private": true,
  "type": "module",
  "tarva": {
    "runtime": %q
  },
  "scripts": {
    "dev": %q,
    "test": %q,
    "typecheck": "tsc --noEmit",
    "build": %q
  },
  "dependencies": {
    "@tarvajs/async": %q,
    "@tarvajs/console": %q,
    "@tarvajs/core": %q,
    "@tarvajs/database": %q,
    "@tarvajs/runtime": %q,
    "@tarvajs/security": %q,
    "@tarvajs/ui": %q%s
  },
  "devDependencies": {
    "@tarvajs/testing": %q,
    "@types/node": "^24.0.0",
    "typescript": "^5.8.3"
  }%s%s
}
`, name, runtimeChoice, devCmd, testCmd, buildCmd,
		depSpec("async"), depSpec("console"), depSpec("core"), depSpec("database"), depSpec("runtime"), depSpec("security"), depSpec("ui"), driver, depSpec("testing"), server, overridesBlock)

	tsConfig := `{
  "compilerOptions": {
    "target": "ES2024",
    "module": "NodeNext",
    "moduleResolution": "NodeNext",
    "strict": true,
    "noUncheckedIndexedAccess": true,
    "skipLibCheck": true,
    "allowImportingTsExtensions": true,
    "rewriteRelativeImportExtensions": true,
    "erasableSyntaxOnly": true,
    "verbatimModuleSyntax": true,
    "outDir": "dist",
    "rootDir": "src"
  },
  "include": ["src/**/*.ts"]
}
`

	envContent := fmt.Sprintf(`APP_NAME=%s
APP_ENV=local
APP_DEBUG=true
APP_KEY=%s
HTTP_HOST=127.0.0.1
HTTP_PORT=8000
DATABASE_URL=%s
`, name, appKey, dbUrl)

	gitignore := `node_modules/
dist/
.env
`

	files := map[string]string{
		"package.json":       pkgJSON,
		"tsconfig.json":      tsConfig,
		".env":               envContent,
		".env.example":       envContent,
		".gitignore":         gitignore,
		"README.md":          typeScriptReadme(name, db, runtimeChoice),
		"storage/.gitignore": "*\n!.gitignore\n",
		skillPath:            typeScriptSkill,
	}
	if runtimeChoice == "node" {
		files[".npmrc"] = "# npm 12 skips packages from GitHub, such as uWebSockets.js, unless this allows the ones listed here.\nallow-git=root\n"
	}
	err = fs.WalkDir(typeScriptApp, "typescript", func(path string, entry fs.DirEntry, err error) error {
		if err != nil || entry.IsDir() {
			return err
		}
		raw, err := typeScriptApp.ReadFile(path)
		if err != nil {
			return err
		}
		files[strings.TrimPrefix(path, "typescript/")] = strings.ReplaceAll(string(raw), "__APP_NAME__", name)
		return nil
	})
	if err != nil {
		return nil, err
	}

	var written []string
	for rel, content := range files {
		full := filepath.Join(absTarget, filepath.FromSlash(rel))
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			return nil, err
		}
		if err := os.WriteFile(full, []byte(content), 0o644); err != nil {
			return nil, err
		}
		written = append(written, rel)
	}

	return &Result{
		Dir:         absTarget,
		AppName:     name,
		BasePackage: runtimeChoice,
		AppKey:      appKey,
		Files:       written,
	}, nil
}

// typeScriptTarvaVersion is the @tarvajs version a new project depends on: the CLI's own version for
// a release build, since one tag publishes both, otherwise the version in this repository.
func typeScriptTarvaVersion(cliVersion string) string {
	if releaseVersionRe.MatchString(cliVersion) {
		return cliVersion
	}
	return "0.1.0"
}

func typeScriptReadme(name, db, run string) string {
	first := ""
	if db == "postgres" {
		first = "Set `DATABASE_URL` in `.env` to a PostgreSQL database that exists. "
	}
	return fmt.Sprintf(`# %s

A Tarva TypeScript app. %sThen:

~~~sh
tarva migrate                # make the tables
tarva dev                    # http://127.0.0.1:8000, restarts when a file changes
tarva queue:work             # run queued jobs, in a second terminal
tarva test
~~~

- Routes: `+"`src/app.ts`"+`. Migrations, seeders and console commands: `+"`src/database/migrations.ts`"+` and `+"`src/console.ts`"+`.
- `+"`tarva make:model Post title body:text -a`"+` writes a model with its migration, request and policy.
- `+"`tarva list`"+` shows every command.

On a server, build with `+"`tarva build`"+`, set the variables from `+"`.env.example`"+`, and run `+"`%s`"+` before you start
`+"`%s`"+`.
`, name, first, run+" dist/console.js migrate --force", run+" dist/main.js")
}
