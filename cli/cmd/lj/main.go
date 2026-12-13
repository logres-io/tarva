package main

import (
	"context"
	"flag"
	"fmt"
	"io"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"runtime"
	"strings"
	"syscall"

	"github.com/belac/larajava/cli/internal/dev"
	"github.com/belac/larajava/cli/internal/jdk"
	"github.com/belac/larajava/cli/internal/project"
	"github.com/belac/larajava/cli/internal/runner"
	"github.com/belac/larajava/cli/internal/scaffold"
)

const version = "0.1.0"

func main() {
	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()
	os.Exit(run(ctx, os.Args[1:], os.Stdin, os.Stdout, os.Stderr))
}

func run(ctx context.Context, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	if len(args) == 0 || args[0] == "-h" || args[0] == "--help" || args[0] == "help" {
		printUsage(stdout)
		return 0
	}

	switch args[0] {
	case "version", "-v", "--version":
		fmt.Fprintf(stdout, "lj %s (%s/%s)\n", version, runtime.GOOS, runtime.GOARCH)
		return 0
	case "new":
		return cmdNew(args[1:], stdout, stderr)
	case "dev":
		return cmdDev(ctx, args[1:], stdout, stderr)
	case "test":
		return cmdTest(ctx, args[1:], stdin, stdout, stderr)
	case "build":
		return cmdBuild(ctx, args[1:], stdin, stdout, stderr)
	case "doctor":
		return cmdDoctor(stdout)
	case "jdk":
		return cmdJDK(ctx, args[1:], stdout, stderr)
	case "cache:clear":
		return cmdCacheClear(stdout, stderr)
	default:
		return cmdArtisan(ctx, args, stdin, stdout, stderr)
	}
}

func cmdNew(args []string, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("new", flag.ContinueOnError)
	fs.SetOutput(stderr)
	pkg := fs.String("package", "app", "Base Java package (e.g. app or com.acme.blog)")
	db := fs.String("database", "sqlite", "Database driver: sqlite or postgres")
	frontend := fs.String("frontend", "react", "Frontend starter: react, vue, or svelte")
	vue := fs.Bool("vue", false, "Use the Vue 3 + Inertia starter")
	svelte := fs.Bool("svelte", false, "Use the Svelte 5 + Inertia starter")
	larajavaDir := fs.String("larajava-dir", "", "Local Larajava repository path for includeBuild")
	force := fs.Bool("force", false, "Allow scaffolding into a non-empty directory")

	// Allow flags either before or after the project name (e.g. `lj new myapp --database=postgres --vue`).
	var positional []string
	var flagArgs []string
	for i := 0; i < len(args); i++ {
		if strings.HasPrefix(args[i], "-") {
			flagArgs = append(flagArgs, args[i])
			isBoolFlag := args[i] == "--force" || args[i] == "-force" ||
				args[i] == "--vue" || args[i] == "-vue" ||
				args[i] == "--svelte" || args[i] == "-svelte"
			if !strings.Contains(args[i], "=") && !isBoolFlag && i+1 < len(args) {
				i++
				flagArgs = append(flagArgs, args[i])
			}
		} else {
			positional = append(positional, args[i])
		}
	}
	if err := fs.Parse(flagArgs); err != nil {
		return 2
	}
	if len(positional) != 1 {
		fmt.Fprintln(stderr, "Usage: lj new <project-name> [--package=app] [--database=sqlite|postgres] [--frontend=react|vue|svelte|--vue|--svelte] [--larajava-dir=<path>] [--force]")
		return 2
	}

	selectedFrontend := *frontend
	if *vue {
		selectedFrontend = "vue"
	} else if *svelte {
		selectedFrontend = "svelte"
	}

	res, err := scaffold.Create(scaffold.Options{
		Name:        positional[0],
		TargetDir:   positional[0],
		BasePackage: *pkg,
		Database:    *db,
		Frontend:    selectedFrontend,
		LarajavaDir: *larajavaDir,
		Force:       *force,
	})
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}

	fmt.Fprintf(stdout, "Created Larajava project %q at %s\n", res.AppName, res.Dir)
	fmt.Fprintf(stdout, "  Package: %s\n", res.BasePackage)
	fmt.Fprintf(stdout, "  Files:   %d\n", len(res.Files))
	fmt.Fprintf(stdout, "\nNext steps:\n")
	fmt.Fprintf(stdout, "  cd %s\n", positional[0])
	fmt.Fprintf(stdout, "  npm install     # the React frontend's packages\n")
	fmt.Fprintf(stdout, "  lj dev          # the server and Vite, restarting on changes\n")
	fmt.Fprintf(stdout, "  lj test         # run JUnit 6 test suite\n")
	return 0
}

func cmdDev(ctx context.Context, args []string, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("dev", flag.ContinueOnError)
	fs.SetOutput(stderr)
	host := fs.String("host", "", "Host to bind")
	port := fs.Int("port", 0, "Port to bind")
	withQueue := fs.Bool("with-queue", false, "Also run `queue:work` alongside the web server")
	withSchedule := fs.Bool("with-schedule", false, "Also run `schedule:work` alongside the web server")
	if err := fs.Parse(args); err != nil {
		return 2
	}

	proj, err := project.Discover(".")
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	j, err := jdk.Ensure(ctx, jdk.Options{AutoInstall: true, Stderr: stderr})
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	err = dev.Run(ctx, proj, j, dev.Options{
		Host:         *host,
		Port:         *port,
		WithQueue:    *withQueue,
		WithSchedule: *withSchedule,
	}, stdout, stderr)
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return 0
}

func cmdTest(ctx context.Context, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	proj, err := project.Discover(".")
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	j, err := jdk.Ensure(ctx, jdk.Options{AutoInstall: true, Stderr: stderr})
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	gradleArgs := []string{proj.Task("test"), "--console=plain"}
	for _, a := range args {
		if !strings.HasPrefix(a, "-") {
			gradleArgs = append(gradleArgs, "--tests", "*"+a+"*")
		} else {
			gradleArgs = append(gradleArgs, a)
		}
	}
	code, err := runner.RunGradle(ctx, proj, j, gradleArgs, stdin, stdout, stderr)
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return code
}

func cmdBuild(ctx context.Context, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	proj, err := project.Discover(".")
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	j, err := jdk.Ensure(ctx, jdk.Options{AutoInstall: true, Stderr: stderr})
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	// The frontend first, so the build that is packaged and tested has its assets.
	if dev.HasScript(proj.Dir, "build") {
		if !dev.HasNodeModules(proj.Dir) {
			fmt.Fprintln(stderr, "Error: package.json has a build script but node_modules is missing: run `npm install` first")
			return 1
		}
		npm := exec.CommandContext(ctx, "npm", "run", "build")
		npm.Dir = proj.Dir
		npm.Stdin, npm.Stdout, npm.Stderr = stdin, stdout, stderr
		if err := npm.Run(); err != nil {
			fmt.Fprintf(stderr, "Error: npm run build failed: %v\n", err)
			return 1
		}
	}
	gradleArgs := append([]string{proj.Task("build"), "--console=plain"}, args...)
	code, err := runner.RunGradle(ctx, proj, j, gradleArgs, stdin, stdout, stderr)
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return code
}

func cmdDoctor(stdout io.Writer) int {
	fmt.Fprintf(stdout, "Larajava CLI (lj %s)\n", version)
	fmt.Fprintf(stdout, "  Platform:   %s/%s\n", runtime.GOOS, runtime.GOARCH)
	if j, err := jdk.Find(jdk.Options{}); err == nil {
		fmt.Fprintf(stdout, "  JDK:        Java %d (%s, source: %s)\n", j.Major, j.Home, j.Source)
	} else {
		fmt.Fprintf(stdout, "  JDK:        not found (will auto-download Eclipse Temurin %d on demand)\n", jdk.MinJavaVersion)
	}
	if proj, err := project.Discover("."); err == nil {
		fmt.Fprintf(stdout, "  Project:    %s\n", proj.Dir)
		if proj.ModulePath != "" {
			fmt.Fprintf(stdout, "  Module:     %s (root: %s)\n", proj.ModulePath, proj.GradleRoot)
		}
		if w, err := proj.WrapperCommand(); err == nil {
			fmt.Fprintf(stdout, "  Gradle:     %s\n", w)
		}
		if rt, err := runner.LoadCache(proj.CacheFile()); err == nil {
			fmt.Fprintf(stdout, "  Cache:      warm (%s, %d classpath entries)\n", rt.MainClass, len(rt.Classpath))
		} else {
			fmt.Fprintf(stdout, "  Cache:      cold (%s)\n", filepath.Base(proj.CacheFile()))
		}
	} else {
		fmt.Fprintf(stdout, "  Project:    none in current directory\n")
	}
	return 0
}

func cmdJDK(ctx context.Context, args []string, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("jdk", flag.ContinueOnError)
	fs.SetOutput(stderr)
	install := fs.Bool("install", false, "Download and cache Eclipse Temurin 27")
	if err := fs.Parse(args); err != nil {
		return 2
	}
	if *install {
		j, err := jdk.Install(ctx, jdk.Options{Stderr: stderr})
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			return 1
		}
		fmt.Fprintf(stdout, "%s\n", j.Home)
		return 0
	}
	j, err := jdk.Find(jdk.Options{})
	if err != nil {
		fmt.Fprintf(stderr, "%v\nRun `lj jdk --install` to download Eclipse Temurin %d.\n", err, jdk.MinJavaVersion)
		return 1
	}
	fmt.Fprintf(stdout, "Java %d (%s) — %s\n", j.Major, j.Source, j.Home)
	return 0
}

func cmdCacheClear(stdout, stderr io.Writer) int {
	proj, err := project.Discover(".")
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	if err := os.Remove(proj.CacheFile()); err != nil && !os.IsNotExist(err) {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	fmt.Fprintf(stdout, "Cleared classpath cache: %s\n", proj.CacheFile())
	return 0
}

func cmdArtisan(ctx context.Context, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	proj, err := project.Discover(".")
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	j, err := jdk.Ensure(ctx, jdk.Options{AutoInstall: true, Stderr: stderr})
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	code, err := runner.RunArtisan(ctx, proj, j, args, stdin, stdout, stderr)
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return code
}

func printUsage(w io.Writer) {
	fmt.Fprint(w, `lj — Larajava CLI

Usage:
  lj new <name> [options]     Create a new Larajava project
  lj dev [options]            Run server with watch, incremental compile & auto-restart
  lj test [filter...]         Run the JUnit 6 test suite
  lj build                    Compile and verify the project
  lj doctor                   Inspect JDK 27, Gradle, and classpath cache
  lj jdk [--install]          Show or install cached Eclipse Temurin 27 JDK
  lj cache:clear              Clear the cached runtime classpath
  lj <artisan-command> [...]  Run any Artisan command directly on Java 27 (cached classpath)

Common Artisan commands:
  lj serve                    Start the HTTP server
  lj about                    Show application environment & thread configuration
  lj route:list               List registered routes
  lj key:generate             Generate and write APP_KEY to .env
  lj migrate                  Run pending database migrations
  lj make:model <Name> -m     Generate a @Model record (and migration/input/policy)
  lj make:migration <Name>    Generate and register a migration
  lj make:input <Name>        Generate a typed @Input or @QueryInput record
  lj queue:work               Process queued jobs
  lj schedule:run             Run due scheduled tasks
`)
}
