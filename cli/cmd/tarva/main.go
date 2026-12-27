package main

import (
	"bytes"
	"context"
	"errors"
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
	"time"

	"tarva.dev/cli/internal/bloodgen"
	"tarva.dev/cli/internal/buildpkg"
	"tarva.dev/cli/internal/dev"
	"tarva.dev/cli/internal/jdk"
	"tarva.dev/cli/internal/project"
	"tarva.dev/cli/internal/runner"
	"tarva.dev/cli/internal/scaffold"
	"tarva.dev/cli/internal/tsgen"
)

var version = "dev"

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
		fmt.Fprintf(stdout, "tarva %s (%s/%s)\n", version, runtime.GOOS, runtime.GOARCH)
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
	frontend := fs.String("frontend", "react", "Frontend starter: react, vue, svelte, or datastar")
	vue := fs.Bool("vue", false, "Use the Vue 3 + Inertia starter")
	svelte := fs.Bool("svelte", false, "Use the Svelte 5 + Inertia starter")
	datastar := fs.Bool("datastar", false, "Use the zero-Node Datastar 1.0.5 + Tarva UI Kit starter")
	auth := fs.Bool("auth", false, "Include login, register, password reset, and dashboard starter pages")
	tsFlag := fs.Bool("ts", false, "Create a Tarva TypeScript project (Bun / Node.js)")
	bloodFlag := fs.Bool("blood", false, "Create an experimental Tarva Blood project")
	tsRuntime := fs.String("runtime", "bun", "TypeScript runtime when --ts is set: bun or node")
	tarvaDir := fs.String("tarva-dir", "", "Local Tarva repository path for includeBuild / TS packages")
	force := fs.Bool("force", false, "Allow scaffolding into a non-empty directory")

	// Allow flags either before or after the project name (e.g. `tarva new myapp --database=postgres --vue --auth`).
	var positional []string
	var flagArgs []string
	for i := 0; i < len(args); i++ {
		if strings.HasPrefix(args[i], "-") {
			flagArgs = append(flagArgs, args[i])
			isBoolFlag := args[i] == "--force" || args[i] == "-force" ||
				args[i] == "--vue" || args[i] == "-vue" ||
				args[i] == "--svelte" || args[i] == "-svelte" ||
				args[i] == "--datastar" || args[i] == "-datastar" ||
				args[i] == "--auth" || args[i] == "-auth" ||
				args[i] == "--ts" || args[i] == "-ts" ||
				args[i] == "--blood" || args[i] == "-blood"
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
		fmt.Fprintln(stderr, "Usage: tarva new <project-name> [--ts --runtime=bun|node | --blood] [--package=app] [--database=sqlite|postgres] [--frontend=react|vue|svelte|datastar|--vue|--svelte|--datastar] [--auth] [--tarva-dir=<path>] [--force]")
		return 2
	}

	if *tsFlag && *bloodFlag {
		fmt.Fprintln(stderr, "Error: choose one of --ts and --blood")
		return 2
	}
	if *bloodFlag {
		res, err := scaffold.CreateBlood(scaffold.Options{
			Name:      positional[0],
			TargetDir: positional[0],
			Database:  *db,
			TarvaDir:  *tarvaDir,
			Force:     *force,
		})
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			return 1
		}
		fmt.Fprintf(stdout, "Created experimental Tarva Blood project %q at %s\n", res.AppName, res.Dir)
		fmt.Fprintf(stdout, "\nNext steps:\n  cd %s\n", positional[0])
		if _, err := findBlood(); err != nil {
			fmt.Fprintf(stdout, "  # %v\n", err)
		}
		fmt.Fprintf(stdout, "  blood pkg lock     # fetch and pin the packages\n")
		fmt.Fprintf(stdout, "  tarva dev          # start the server, rebuilding on changes\n")
		fmt.Fprintf(stdout, "  tarva test         # run tests\n")
		fmt.Fprintf(stdout, "  tarva build        # compile a standalone binary\n")
		return 0
	}

	if *tsFlag {
		res, err := scaffold.CreateTypeScript(scaffold.Options{
			Name:       positional[0],
			TargetDir:  positional[0],
			Database:   *db,
			TypeScript: true,
			Runtime:    *tsRuntime,
			TarvaDir:   *tarvaDir,
			CLIVersion: version,
			Force:      *force,
		})
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			return 1
		}
		fmt.Fprintf(stdout, "Created Tarva TypeScript project %q at %s\n", res.AppName, res.Dir)
		fmt.Fprintf(stdout, "  Runtime: %s\n", res.BasePackage)
		fmt.Fprintf(stdout, "  Files:   %d\n", len(res.Files))
		fmt.Fprintf(stdout, "\nNext steps:\n")
		fmt.Fprintf(stdout, "  cd %s\n", positional[0])
		if res.BasePackage == "bun" {
			fmt.Fprintf(stdout, "  bun install\n")
		} else {
			fmt.Fprintf(stdout, "  pnpm install\n")
		}
		fmt.Fprintf(stdout, "  tarva migrate      # create the tables\n")
		fmt.Fprintf(stdout, "  tarva dev          # start watch dev server\n")
		fmt.Fprintf(stdout, "  tarva test         # run tests\n")
		fmt.Fprintf(stdout, "  tarva build --target=bun-aot  # compile standalone binary\n")
		return 0
	}

	selectedFrontend := *frontend
	if *vue {
		selectedFrontend = "vue"
	} else if *svelte {
		selectedFrontend = "svelte"
	} else if *datastar {
		selectedFrontend = "datastar"
	}

	res, err := scaffold.Create(scaffold.Options{
		Name:        positional[0],
		TargetDir:   positional[0],
		BasePackage: *pkg,
		Database:    *db,
		Frontend:    selectedFrontend,
		Auth:        *auth,
		TarvaDir:    *tarvaDir,
		CLIVersion:  version,
		Force:       *force,
	})
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}

	fmt.Fprintf(stdout, "Created Tarva project %q at %s\n", res.AppName, res.Dir)
	fmt.Fprintf(stdout, "  Package: %s\n", res.BasePackage)
	fmt.Fprintf(stdout, "  Files:   %d\n", len(res.Files))
	fmt.Fprintf(stdout, "\nNext steps:\n")
	fmt.Fprintf(stdout, "  cd %s\n", positional[0])
	if selectedFrontend != "datastar" {
		fmt.Fprintf(stdout, "  npm install     # the %s frontend's packages\n", selectedFrontend)
	}
	fmt.Fprintf(stdout, "  tarva dev          # start the dev server, restarting on changes\n")
	fmt.Fprintf(stdout, "  tarva test         # run JUnit 6 test suite\n")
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
	if proj.IsTypeScript() {
		return runTypeScriptDev(ctx, proj, *host, *port, stdout, stderr)
	}
	if proj.IsBlood() {
		blood, err := findBlood()
		if err == nil {
			err = dev.RunBlood(ctx, proj, blood, dev.Options{Host: *host, Port: *port}, stdout, stderr)
		}
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			return 1
		}
		return 0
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
	if proj.IsTypeScript() {
		return runTypeScriptTest(ctx, proj, args, stdin, stdout, stderr)
	}
	if proj.IsBlood() {
		return runBlood(ctx, proj, append([]string{"test"}, args...), stdin, stdout, stderr)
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
	if proj.IsTypeScript() {
		return runTypeScriptBuild(ctx, proj, args, stdin, stdout, stderr)
	}
	if proj.IsBlood() {
		return runBloodBuild(ctx, proj, args, stdin, stdout, stderr)
	}
	j, err := jdk.Ensure(ctx, jdk.Options{AutoInstall: true, Stderr: stderr})
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}

	// Check if production packaging flags were passed.
	hasPackFlag := false
	for _, a := range args {
		if a == "--bundle" || a == "--jlink" || a == "--no-jlink" || a == "--aot" ||
			a == "--fixed-aot-address" || a == "--native" || a == "--pgo" || strings.HasPrefix(a, "--out=") ||
			strings.HasPrefix(a, "--exercise=") || strings.HasPrefix(a, "--graalvm-home=") {
			hasPackFlag = true
			break
		}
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

	if !hasPackFlag {
		gradleArgs := append([]string{proj.Task("build"), "--console=plain"}, args...)
		code, err := runner.RunGradle(ctx, proj, j, gradleArgs, stdin, stdout, stderr)
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			return 1
		}
		return code
	}

	fs := flag.NewFlagSet("build", flag.ContinueOnError)
	fs.SetOutput(stderr)
	bundle := fs.Bool("bundle", false, "Build a self-contained deployment bundle with jlink runtime and launcher")
	jlinkFlag := fs.Bool("jlink", true, "Include a stripped jlink runtime in --bundle")
	noJlink := fs.Bool("no-jlink", false, "Skip jlink runtime in --bundle")
	aot := fs.Bool("aot", false, "Record a JDK 27 AOT cache (app.aot) via training run")
	fixedAOT := fs.Bool("fixed-aot-address", false, "Opt-in -XX:ArchiveRelocationMode=0 (~20 MB lower Linux idle RAM, disables AOT ASLR)")
	nativeFlag := fs.Bool("native", false, "Compile a GraalVM native binary (requires GRAALVM_HOME)")
	pgo := fs.Bool("pgo", false, "Enable 2-pass profile-guided optimisation (-march=native) with --native")
	outDir := fs.String("out", "", "Output directory (default: dist/<app>)")
	exercise := fs.String("exercise", "", "Training script for --aot or --pgo (default: ./exercise.sh or built-in probe)")
	port := fs.Int("port", 18101, "Port for the AOT/PGO training server")
	graalHome := fs.String("graalvm-home", "", "Path to GraalVM 25+ home for --native")
	if err := fs.Parse(args); err != nil {
		return 2
	}

	mode := "bundle"
	if *nativeFlag || *pgo {
		mode = "native"
	} else if !*bundle && !*aot {
		mode = "bundle"
	}
	useJlink := *jlinkFlag && !*noJlink

	res, err := buildpkg.Run(ctx, proj, j, buildpkg.Options{
		Mode:            mode,
		OutDir:          *outDir,
		Jlink:           useJlink,
		AOT:             *aot,
		FixedAOTAddress: *fixedAOT,
		PGO:             *pgo,
		ExerciseScript:  *exercise,
		Port:            *port,
		GraalVMHome:     *graalHome,
	}, stdin, stdout, stderr)
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}

	fmt.Fprintf(stdout, "\nBuilt deployment artifact at %s\n", res.OutDir)
	if res.BinaryPath != "" {
		fmt.Fprintf(stdout, "  Binary:   %s\n", res.BinaryPath)
	}
	if res.LauncherPath != "" {
		fmt.Fprintf(stdout, "  Launcher: %s\n", res.LauncherPath)
	}
	if res.RuntimeDir != "" {
		fmt.Fprintf(stdout, "  Runtime:  %s (%d modules)\n", res.RuntimeDir, len(res.Modules))
	}
	if res.AOTCachePath != "" {
		fmt.Fprintf(stdout, "  AOT:      %s\n", res.AOTCachePath)
	}
	return 0
}

func cmdDoctor(stdout io.Writer) int {
	fmt.Fprintf(stdout, "Tarva CLI (tarva %s)\n", version)
	fmt.Fprintf(stdout, "  Platform:   %s/%s\n", runtime.GOOS, runtime.GOARCH)
	if j, err := jdk.Find(jdk.Options{}); err == nil {
		fmt.Fprintf(stdout, "  JDK:        Java %d (%s, source: %s)\n", j.Major, j.Home, j.Source)
	} else {
		fmt.Fprintf(stdout, "  JDK:        not found (will auto-download Amazon Corretto %d on demand)\n", jdk.MinJavaVersion)
	}
	if bunPath, err := exec.LookPath("bun"); err == nil {
		fmt.Fprintf(stdout, "  Bun:        %s\n", bunPath)
	}
	if nodePath, err := exec.LookPath("node"); err == nil {
		fmt.Fprintf(stdout, "  Node:       %s\n", nodePath)
	}
	if proj, err := project.Discover("."); err == nil {
		if proj.IsTypeScript() {
			fmt.Fprintf(stdout, "  Project:    %s (TypeScript, runtime: %s)\n", proj.Dir, proj.TSRuntime)
		} else {
			fmt.Fprintf(stdout, "  Project:    %s (Java 27)\n", proj.Dir)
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
		}
	} else {
		fmt.Fprintf(stdout, "  Project:    none in current directory\n")
	}
	return 0
}

func cmdJDK(ctx context.Context, args []string, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("jdk", flag.ContinueOnError)
	fs.SetOutput(stderr)
	install := fs.Bool("install", false, "Download and cache Amazon Corretto 27")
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
		fmt.Fprintf(stderr, "%v\nRun `tarva jdk --install` to download Amazon Corretto %d.\n", err, jdk.MinJavaVersion)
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
	if proj.IsBlood() {
		return cmdBloodArtisan(ctx, proj, args, stdin, stdout, stderr)
	}
	if proj.IsTypeScript() {
		return cmdTypeScriptArtisan(ctx, proj, args, stdin, stdout, stderr)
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

// nodeEnvFile makes Node.js read .env, as Bun does by itself. Variables that are set already win.
const nodeEnvFile = "--env-file-if-exists=.env"

// consoleEntry runs the commands of a TypeScript app.
const consoleEntry = "src/console.ts"

// cmdTypeScriptArtisan runs the generators here, and every other command in the app's src/console.ts.
func cmdTypeScriptArtisan(ctx context.Context, proj *project.Project, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	switch {
	case args[0] == "skills:install":
		path, err := scaffold.InstallTypeScriptSkill(proj.Dir)
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			return 1
		}
		fmt.Fprintf(stdout, "Installed %s\n", path)
		return 0
	case strings.HasPrefix(args[0], "make:"):
		res, err := tsgen.Run(proj.Dir, args[0], args[1:], time.Now())
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			if errors.Is(err, tsgen.ErrUsage) {
				return 2
			}
			return 1
		}
		for _, file := range res.Files {
			fmt.Fprintf(stdout, "Created %s\n", file)
		}
		for _, next := range res.Next {
			fmt.Fprintln(stdout, next)
		}
		return 0
	}
	if _, err := os.Stat(filepath.Join(proj.Dir, consoleEntry)); err != nil {
		fmt.Fprintf(stderr, "Error: %s is missing. It runs the app's commands: make one with ConsoleApplication from @tarvajs/console, as in a project from `tarva new --ts`\n", consoleEntry)
		return 1
	}
	cmd := exec.CommandContext(ctx, "bun", append([]string{consoleEntry}, args...)...)
	if proj.TSRuntime == "node" {
		cmd = exec.CommandContext(ctx, "node", append([]string{nodeEnvFile, consoleEntry}, args...)...)
	}
	return runApp(cmd, proj.Dir, stdin, stdout, stderr)
}

// runApp runs the app's own process. When told to stop, it asks the app to stop, so that a worker
// can finish the job in hand.
func runApp(cmd *exec.Cmd, dir string, stdin io.Reader, stdout, stderr io.Writer) int {
	cmd.Dir = dir
	cmd.Stdin, cmd.Stdout, cmd.Stderr = stdin, stdout, stderr
	cmd.Cancel = func() error {
		if err := cmd.Process.Signal(syscall.SIGTERM); err != nil {
			return cmd.Process.Kill()
		}
		return nil
	}
	cmd.WaitDelay = time.Minute
	err := cmd.Run()
	if cmd.ProcessState != nil && cmd.ProcessState.ExitCode() >= 0 {
		return cmd.ProcessState.ExitCode()
	}
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return 0
}

func runTypeScriptDev(ctx context.Context, proj *project.Project, host string, port int, stdout, stderr io.Writer) int {
	var cmd *exec.Cmd
	if proj.TSRuntime == "node" {
		cmd = exec.CommandContext(ctx, "node", nodeEnvFile, "--watch", "src/main.ts")
	} else {
		cmd = exec.CommandContext(ctx, "bun", "--watch", "src/main.ts")
	}
	cmd.Env = os.Environ()
	if host != "" {
		cmd.Env = append(cmd.Env, "HTTP_HOST="+host)
	}
	if port > 0 {
		cmd.Env = append(cmd.Env, fmt.Sprintf("HTTP_PORT=%d", port))
	}
	return runApp(cmd, proj.Dir, nil, stdout, stderr)
}

func runTypeScriptTest(ctx context.Context, proj *project.Project, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	var cmd *exec.Cmd
	if proj.TSRuntime == "node" {
		nodeArgs := append([]string{"--test", "test/*.test.ts"}, args...)
		cmd = exec.CommandContext(ctx, "node", nodeArgs...)
	} else {
		bunArgs := append([]string{"test"}, args...)
		cmd = exec.CommandContext(ctx, "bun", bunArgs...)
	}
	cmd.Dir = proj.Dir
	cmd.Stdin, cmd.Stdout, cmd.Stderr = stdin, stdout, stderr
	if err := cmd.Run(); err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode()
		}
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return 0
}

func runTypeScriptBuild(ctx context.Context, proj *project.Project, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("build", flag.ContinueOnError)
	fs.SetOutput(stderr)
	defaultTarget := proj.TSRuntime
	if defaultTarget == "" {
		defaultTarget = "bun"
	}
	target := fs.String("target", defaultTarget, "TypeScript build target: node, bun, or bun-aot")
	outFile := fs.String("out", "", "Output path (file for bun-aot, directory for bun/node)")
	if err := fs.Parse(args); err != nil {
		return 2
	}

	var cmd *exec.Cmd
	switch strings.ToLower(*target) {
	case "bun-aot":
		out := *outFile
		if out == "" {
			out = filepath.Join("dist", filepath.Base(proj.Dir))
		}
		cmd = exec.CommandContext(ctx, "bun", "build", "src/main.ts", "--compile", "--bytecode", "--outfile", out)
	case "bun":
		out := *outFile
		if out == "" {
			out = "dist"
		}
		buildArgs := []string{"build", "src/main.ts"}
		if _, err := os.Stat(filepath.Join(proj.Dir, consoleEntry)); err == nil {
			buildArgs = append(buildArgs, consoleEntry) // to migrate and run workers on the server
		}
		cmd = exec.CommandContext(ctx, "bun", append(buildArgs, "--target=bun", "--outdir", out)...)
	case "node":
		cmd = exec.CommandContext(ctx, "npx", "tsc")
	default:
		fmt.Fprintf(stderr, "Error: unsupported --target=%q (expected node, bun, or bun-aot)\n", *target)
		return 2
	}
	cmd.Dir = proj.Dir
	cmd.Stdin, cmd.Stdout, cmd.Stderr = stdin, stdout, stderr
	if err := cmd.Run(); err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode()
		}
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return 0
}

// findBlood returns the Blood compiler: the one on PATH, or where its installer puts it.
func findBlood() (string, error) {
	if path, err := exec.LookPath("blood"); err == nil {
		return path, nil
	}
	if home, err := os.UserHomeDir(); err == nil {
		path := filepath.Join(home, ".blood", "bin", "blood")
		if st, err := os.Stat(path); err == nil && !st.IsDir() {
			return path, nil
		}
	}
	return "", fmt.Errorf("Blood is not installed: see https://blood-lang.org")
}

func runBlood(ctx context.Context, proj *project.Project, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	blood, err := findBlood()
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	cmd := exec.CommandContext(ctx, blood, args...)
	cmd.Dir = proj.Dir
	cmd.Stdin, cmd.Stdout, cmd.Stderr = stdin, stdout, stderr
	if err := cmd.Run(); err != nil {
		if ee, ok := err.(*exec.ExitError); ok {
			return ee.ExitCode()
		}
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return 0
}

// cmdBloodArtisan generates code for make:model and make:migration. Every other command is the app's
// own: it is built, and run with the command.
func cmdBloodArtisan(ctx context.Context, proj *project.Project, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	namespace, _, _ := strings.Cut(proj.BloodEntry, ".")
	var res *bloodgen.Result
	var err error
	switch {
	case args[0] == "make:model":
		migration := false
		var words []string
		for _, arg := range args[1:] {
			switch {
			case arg == "-m" || arg == "--migration":
				migration = true
			case strings.HasPrefix(arg, "-"):
				fmt.Fprintf(stderr, "Error: make:model has no option %s\n", arg)
				return 2
			default:
				words = append(words, arg)
			}
		}
		if len(words) == 0 {
			fmt.Fprintln(stderr, "Usage: tarva make:model <Name> [field:type...] [-m]")
			return 2
		}
		res, err = bloodgen.Model(proj.Dir, namespace, words[0], words[1:], migration)
	case args[0] == "make:migration":
		if len(args) != 2 {
			fmt.Fprintln(stderr, "Usage: tarva make:migration <name>")
			return 2
		}
		res, err = bloodgen.Migration(proj.Dir, namespace, args[1])
	case args[0] == "skills:install":
		path, err := scaffold.InstallBloodSkill(proj.Dir)
		if err != nil {
			fmt.Fprintf(stderr, "Error: %v\n", err)
			return 1
		}
		fmt.Fprintf(stdout, "Installed %s\n", path)
		return 0
	case strings.HasPrefix(args[0], "make:"):
		fmt.Fprintf(stderr, "Error: Blood projects have make:model and make:migration, and not %s\n", args[0])
		return 1
	default:
		return runBloodCommand(ctx, proj, args, stdin, stdout, stderr)
	}
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	for _, file := range res.Files {
		fmt.Fprintf(stdout, "Created %s\n", file)
	}
	if res.Pending != "" {
		fmt.Fprintf(stdout, "Write the migration, then uncomment %s in migrations.blood\n", res.Pending)
	}
	return 0
}

// runBloodCommand runs the built app itself, and not `blood run`, so that a signal reaches it and it
// can finish the job in hand.
func runBloodCommand(ctx context.Context, proj *project.Project, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	dir, err := os.MkdirTemp("", "tarva-blood-run-")
	if err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	defer os.RemoveAll(dir)
	binary := filepath.Join(dir, "app")
	if runtime.GOOS == "windows" {
		binary += ".exe"
	}
	var log bytes.Buffer
	if code := runBlood(ctx, proj, []string{"build", "--dev", proj.BloodEntry, "-o", binary}, nil, &log, &log); code != 0 {
		_, _ = stderr.Write(log.Bytes())
		return code
	}
	return runApp(exec.CommandContext(ctx, binary, args...), proj.Dir, stdin, stdout, stderr)
}

func runBloodBuild(ctx context.Context, proj *project.Project, args []string, stdin io.Reader, stdout, stderr io.Writer) int {
	fs := flag.NewFlagSet("build", flag.ContinueOnError)
	fs.SetOutput(stderr)
	out := fs.String("out", filepath.Join("dist", filepath.Base(proj.Dir)), "Output path of the binary")
	if err := fs.Parse(args); err != nil {
		return 2
	}
	target := *out
	if !filepath.IsAbs(target) {
		target = filepath.Join(proj.Dir, target)
	}
	if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
		fmt.Fprintf(stderr, "Error: %v\n", err)
		return 1
	}
	return runBlood(ctx, proj, []string{"build", "--release", proj.BloodEntry, "-o", target}, stdin, stdout, stderr)
}

func printUsage(w io.Writer) {
	fmt.Fprint(w, `tarva — Tarva CLI (Java 27, TypeScript & experimental Blood)

Usage:
  tarva new <name> [options]     Create a new Tarva project (--ts --runtime=bun|node, --blood, --datastar, --vue, --svelte, --auth)
  tarva dev [options]            Run server with watch, incremental compile & auto-restart
  tarva test [filter...]         Run the test suite (JUnit 6 for Java, bun test / node --test for TS)
  tarva build [options]          Compile, or package (Java: --bundle [--aot], --native [--pgo]; TS: --target=node|bun|bun-aot; Blood: --out)
  tarva doctor                   Inspect JDK 27, Bun, Node, Gradle, and detected project
  tarva jdk [--install]          Show or install cached Amazon Corretto 27 JDK
  tarva cache:clear              Clear the cached runtime classpath
  tarva <command> [...]          Run any console command or make:* generator of the app

Common Artisan commands:
  tarva serve                    Start the HTTP server
  tarva about                    Show application environment & thread configuration
  tarva route:list               List registered routes
  tarva key:generate             Generate and write APP_KEY to .env
  tarva migrate                  Run pending database migrations
  tarva make:model <Name> -m     Generate a @Model record (and migration/input/policy)
  tarva make:migration <Name>    Generate and register a migration
  tarva make:input <Name>        Generate a typed @Input or @QueryInput record
  tarva queue:work               Process queued jobs
  tarva schedule:run             Run due scheduled tasks

Blood projects run down, up, migrate, db:seed, route:list, queue:* and schedule:* inside the app, and have
  tarva make:model <Name> [title:string views:int ...] [-m]
  tarva skills:install           Install the guide for coding agents
`)
}
