package scaffold

import (
	"embed"
	"fmt"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

// bloodApp holds a copy of blood/apps/notes, which is where to change the starter; a test checks
// that the two match, since go:embed cannot read outside this module.
//
//go:embed skills/blood.md
var bloodSkill string

//go:embed blood/*.blood blood/migrations/*.blood
var bloodApp embed.FS

const (
	bloodToolchain = "0.0.25"
	tarvaGitURL    = "https://github.com/logres-io/tarva.git"
	// bloodFrameworkRev is the commit whose blood/tarva new projects build against.
	bloodFrameworkRev = "f06edc3dacaa527c170006f640ec0ff401b873c4"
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
		skillPath:       bloodSkill,
	}
	err = fs.WalkDir(bloodApp, "blood", func(path string, entry fs.DirEntry, err error) error {
		if err != nil || entry.IsDir() {
			return err
		}
		raw, err := bloodApp.ReadFile(path)
		if err != nil {
			return err
		}
		files[strings.TrimPrefix(path, "blood/")] = bloodSource(string(raw))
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

const skillPath = ".agents/skills/tarva/SKILL.md"

// InstallBloodSkill writes the guide for coding agents into a Blood project, over an older copy, and
// returns its path in the project.
func InstallBloodSkill(dir string) (string, error) {
	return installSkill(dir, bloodSkill)
}

func installSkill(dir, skill string) (string, error) {
	full := filepath.Join(dir, filepath.FromSlash(skillPath))
	if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
		return "", err
	}
	return skillPath, os.WriteFile(full, []byte(skill), 0o644)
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
        Dep { name: "html", source: .Blood, caps: [] },
        Dep { name: "log", source: .Blood, caps: [.Clock, .Env, .Fs, .Stdio] },
        Dep { name: "sql", source: .Blood, caps: [.Clock] },
        Dep { name: "sql.sqlite", source: .Blood, caps: [.Clock, .Fs, .Stdio] },
    ]
    grants: [
        Grant { via: ["sql.sqlite", "bsqlite"], caps: [.Clock, .Fs, .Stdio] },
        Grant { via: ["tarva", "schedule"], caps: [.Clock] },
        Grant { via: ["tarva", "datastar"], caps: [.Clock, .Fs, .Net, .Process, .Random, .Scheduler] },
        Grant { via: ["tarva", "inertia"], caps: [.Clock, .Fs, .Net, .Process, .Random, .Scheduler] },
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
| models.blood | Models and policies |
| migrations.blood, migrations/ | Changes to the database, applied when the app starts |
| jobs.blood | Background jobs and the schedule |
| seeder.blood | Data for development |
| main.blood | Middleware, start-up and console commands |
| public/ | Files for anyone to read, such as scripts and styles. Make it when you need it, and deploy it beside the app |

    tarva make:model Tag name:string -m
    tarva db:seed
    tarva route:list
    tarva down --secret=let-me-in-42   # a 503 for everyone else, until tarva up
    tarva queue:work       # sends the welcome mail; without MAIL_HOST it is printed
    tarva schedule:work

The built app takes the same commands: dist/%s queue:work.

Settings come from the environment: DATABASE_PATH (storage/app.db), HTTP_HOST (127.0.0.1, or 0.0.0.0
for every interface), HTTP_PORT (8000), APP_PUBLIC_DIR (public), SESSION_LIFETIME (minutes) and SESSION_SECURE_COOKIE (set it
to false to serve plain HTTP from another machine). For mail: MAIL_HOST, MAIL_PORT (587 at most
providers), MAIL_USERNAME, MAIL_PASSWORD and MAIL_FROM_ADDRESS.
`, name, name, name)
}
