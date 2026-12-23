package scaffold

import (
	"embed"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

// bloodApp holds a copy of blood/apps/notes, which is where to change the starter; a test checks
// that the two match, since go:embed cannot read outside this module.
//
//go:embed blood/*.blood
var bloodApp embed.FS

const (
	bloodToolchain = "0.0.19"
	tarvaGitURL    = "https://github.com/logres-io/tarva.git"
	// bloodFrameworkRev is the commit whose blood/tarva new projects build against.
	bloodFrameworkRev = "c9b0f117da77ea78dbc893eedf3894e121887a27"
)

// CreateBlood scaffolds an experimental Tarva Blood application: pages, forms, a login and a
// SQLite database. With TarvaDir set, it builds against the last commit of that checkout.
func CreateBlood(opts Options) (*Result, error) {
	name := strings.TrimSpace(opts.Name)
	if name == "" || !validAppNameRe.MatchString(name) {
		return nil, fmt.Errorf("invalid project name %q (use letters, digits, hyphens, or underscores)", name)
	}
	if db := strings.ToLower(strings.TrimSpace(opts.Database)); db != "" && db != "sqlite" {
		return nil, fmt.Errorf("the Blood starter supports --database=sqlite only, not %q", db)
	}

	url, rev := tarvaGitURL, bloodFrameworkRev
	if opts.TarvaDir != "" {
		dir, err := filepath.Abs(opts.TarvaDir)
		if err != nil {
			return nil, err
		}
		head, err := exec.Command("git", "-C", dir, "rev-parse", "HEAD").Output()
		if err != nil {
			return nil, fmt.Errorf("--tarva-dir=%s is not a git checkout: %w", opts.TarvaDir, err)
		}
		url, rev = filepath.ToSlash(dir), strings.TrimSpace(string(head))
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

	files := map[string]string{
		"package.blood": bloodPackage(url, rev),
		".gitignore":    ".blood/\n/dist/\n/storage/\n",
		"README.md":     bloodReadme(name),
	}
	sources, err := bloodApp.ReadDir("blood")
	if err != nil {
		return nil, err
	}
	for _, source := range sources {
		raw, err := bloodApp.ReadFile("blood/" + source.Name())
		if err != nil {
			return nil, err
		}
		files[source.Name()] = bloodSource(string(raw))
	}

	var written []string
	for rel, content := range files {
		full := filepath.Join(absTarget, rel)
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			return nil, err
		}
		if err := os.WriteFile(full, []byte(content), 0o644); err != nil {
			return nil, err
		}
		written = append(written, rel)
	}
	return &Result{Dir: absTarget, AppName: name, BasePackage: "app", Files: written}, nil
}

// bloodSource renames the example's namespace to app, and leaves its notes model alone.
func bloodSource(source string) string {
	return strings.NewReplacer(
		"\nnamespace notes\n", "\nnamespace app\n",
		`"notes: `, `"app: `,
		"storage/notes.db", "storage/app.db",
	).Replace("\n" + source)[1:]
}

func bloodPackage(url, rev string) string {
	return fmt.Sprintf(`/// Pages, forms, a login and a database file, on Tarva Blood.
Package {
    name: "app"
    version: "0.1.0"
    toolchain: %q
    entry: "app.main"
    deps: [
        Dep {
            name: "tarva"
            source: .Git { url: %q, rev: %q, path: "blood/tarva" }
            caps: [.Clock, .Env, .Fs, .Net, .Process, .Random, .Scheduler, .Stdio]
        },
        Dep { name: "http", source: .Blood, caps: [.Clock, .Fs, .Net, .Process, .Random, .Scheduler] },
        Dep { name: "log", source: .Blood, caps: [.Clock, .Env, .Fs, .Stdio] },
        Dep { name: "sql", source: .Blood, caps: [.Clock] },
        Dep { name: "sql.sqlite", source: .Blood, caps: [.Clock, .Fs, .Stdio] },
    ]
    grants: [
        Grant { via: ["sql.sqlite", "bsqlite"], caps: [.Clock, .Fs, .Stdio] },
        Grant { via: ["tarva", "schedule"], caps: [.Clock] },
        Grant { via: ["http", "tls"], caps: [.Fs] },
        Grant { via: ["http", "tls.io"], caps: [.Fs, .Net] },
    ]
}
`, bloodToolchain, url, rev)
}

func bloodReadme(name string) string {
	return fmt.Sprintf(`# %s

A Tarva app on [Blood](https://blood-lang.org). Both are experimental: Blood is a pre-alpha whose
cryptography is unaudited, so do not use this in production.

    blood pkg lock     # once, and after changing package.blood; commit package.lock
    tarva dev          # http://localhost:8000, rebuilt on every change
    tarva test
    tarva build        # dist/%s

| File | What it holds |
|---|---|
| web.blood | Routes and handlers |
| views.blood | Pages |
| models.blood | Models, policies and migrations |
| main.blood | Middleware and start-up |

Settings come from the environment: DATABASE_PATH (storage/app.db), HTTP_HOST (127.0.0.1, or 0.0.0.0
for every interface), HTTP_PORT (8000), SESSION_LIFETIME (minutes) and SESSION_SECURE_COOKIE (set it
to false to serve plain HTTP from another machine).
`, name, name)
}
