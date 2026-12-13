package buildpkg

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"syscall"
	"time"

	"seroni.dev/cli/internal/jdk"
	"seroni.dev/cli/internal/project"
	"seroni.dev/cli/internal/runner"
)

// Options controls production packaging via `seroni build --bundle` or `seroni build --native`.
type Options struct {
	Mode           string // "bundle" or "native"
	OutDir         string // defaults to dist/<app>
	Jlink          bool   // build a stripped jlink runtime inside the bundle
	AOT             bool   // record a JDK 27 AOT cache via training run
	FixedAOTAddress bool   // opt-in -XX:ArchiveRelocationMode=0 (~20 MB less Linux idle RAM, disables AOT ASLR)
	PGO             bool   // for --native: run instrumented profile-guided optimisation + -march=native
	ExerciseScript string // optional script path; defaults to ./exercise.sh or built-in HTTP probe
	Port           int    // port used for the AOT/PGO training server (default 18101)
	GraalVMHome    string // optional GRAALVM_HOME override for --native
}

// Result describes the built deployment artifacts.
type Result struct {
	OutDir       string
	LauncherPath string
	BinaryPath   string
	RuntimeDir   string
	AOTCachePath string
	Modules      []string
	JarCount     int
}

// LauncherConfig configures the POSIX production launcher script.
type LauncherConfig struct {
	AppName         string
	MainClass       string
	HasRuntime      bool
	HasAOT          bool
	FixedAOTAddress bool
}

// NativeConfig configures GraalVM native-image arguments.
type NativeConfig struct {
	ClasspathGlob string
	MainClass     string
	OutputPath    string
	ConfigDir     string // optional native/ metadata directory
	PGOInstrument bool
	PGOProfile    string
	MarchNative   bool
}

// BaselineModules are always included in a jlink runtime so TLS, Netty, JDBC/SQLite, and JDK
// HttpClient work reliably even when dynamically referenced.
var BaselineModules = []string{
	"java.base",
	"java.logging",
	"java.management",
	"java.naming",
	"java.net.http",
	"java.sql",
	"java.xml",
	"jdk.crypto.ec",
	"jdk.unsupported",
}

// Run executes `seroni build --bundle` or `seroni build --native`.
func Run(ctx context.Context, proj *project.Project, j *jdk.JDK, opts Options, stdin io.Reader, stdout, stderr io.Writer) (*Result, error) {
	if opts.Port <= 0 {
		opts.Port = 18101
	}
	appName := filepath.Base(proj.Dir)
	outDir := opts.OutDir
	if outDir == "" {
		outDir = filepath.Join(proj.Dir, "dist", appName)
	}
	absOut, err := filepath.Abs(outDir)
	if err != nil {
		return nil, err
	}

	switch opts.Mode {
	case "bundle":
		return buildBundle(ctx, proj, j, appName, absOut, opts, stdin, stdout, stderr)
	case "native":
		return buildNative(ctx, proj, j, appName, absOut, opts, stdin, stdout, stderr)
	default:
		return nil, fmt.Errorf("unsupported build mode %q (expected bundle or native)", opts.Mode)
	}
}

func buildBundle(ctx context.Context, proj *project.Project, j *jdk.JDK, appName, outDir string, opts Options, stdin io.Reader, stdout, stderr io.Writer) (*Result, error) {
	rt, err := runner.ResolveRuntime(ctx, proj, j, stderr)
	if err != nil {
		return nil, fmt.Errorf("resolve main class: %w", err)
	}
	if rt.MainClass == "" {
		return nil, errors.New("could not determine application mainClass from Gradle build")
	}

	fmt.Fprintf(stdout, "==> Packaging distribution jars (installDist)...\n")
	code, err := runner.RunGradle(ctx, proj, j, []string{proj.Task("installDist"), "--console=plain"}, stdin, stdout, stderr)
	if err != nil || code != 0 {
		return nil, fmt.Errorf("gradle installDist failed (exit %d): %w", code, err)
	}

	installLib, err := findInstallDistLib(filepath.Join(proj.Dir, "build", "install"))
	if err != nil {
		return nil, err
	}

	if err := os.RemoveAll(outDir); err != nil {
		return nil, err
	}
	outLib := filepath.Join(outDir, "lib")
	if err := copyDir(installLib, outLib); err != nil {
		return nil, fmt.Errorf("copy distribution jars: %w", err)
	}

	jars, err := WriteClasspathArgs(outLib, filepath.Join(outDir, "classpath.args"))
	if err != nil {
		return nil, err
	}

	// Copy static/public/resources assets if present so the bundle is self-contained.
	for _, assetDir := range []string{"public", "resources"} {
		src := filepath.Join(proj.Dir, assetDir)
		if info, statErr := os.Stat(src); statErr == nil && info.IsDir() {
			_ = copyDir(src, filepath.Join(outDir, assetDir))
		}
	}

	res := &Result{
		OutDir:   outDir,
		JarCount: len(jars),
	}

	javaForTraining := j.JavaBin
	if opts.Jlink {
		fmt.Fprintf(stdout, "==> Detecting required JDK modules with jdeps...\n")
		jdepsBin := filepath.Join(j.Home, "bin", "jdeps")
		mods, modErr := DetectModules(ctx, jdepsBin, jars)
		if modErr != nil {
			fmt.Fprintf(stderr, "warning: jdeps detection fell back to baseline modules: %v\n", modErr)
			mods = append([]string(nil), BaselineModules...)
		}
		res.Modules = mods

		runtimeDir := filepath.Join(outDir, "runtime")
		fmt.Fprintf(stdout, "==> Building minimal jlink runtime (%d modules)...\n", len(mods))
		jlinkBin := filepath.Join(j.Home, "bin", "jlink")
		if err := runJlink(ctx, jlinkBin, mods, runtimeDir, stdout, stderr); err != nil {
			return nil, err
		}
		res.RuntimeDir = runtimeDir
		javaForTraining = filepath.Join(runtimeDir, "bin", "java")
	}

	if opts.AOT {
		fmt.Fprintf(stdout, "==> Recording JDK AOT cache (app.aot)...\n")
		aotPath := filepath.Join(outDir, "app.aot")
		if err := recordAOTCache(ctx, javaForTraining, outDir, rt.MainClass, aotPath, opts, stdout, stderr); err != nil {
			return nil, err
		}
		res.AOTCachePath = aotPath
	}

	binDir := filepath.Join(outDir, "bin")
	if err := os.MkdirAll(binDir, 0o755); err != nil {
		return nil, err
	}
	launcherPath := filepath.Join(binDir, appName)
	script := RenderLauncherScript(LauncherConfig{
		AppName:         appName,
		MainClass:       rt.MainClass,
		HasRuntime:      opts.Jlink,
		HasAOT:          opts.AOT,
		FixedAOTAddress: opts.FixedAOTAddress,
	})
	if err := os.WriteFile(launcherPath, []byte(script), 0o755); err != nil {
		return nil, err
	}
	res.LauncherPath = launcherPath
	return res, nil
}

func buildNative(ctx context.Context, proj *project.Project, j *jdk.JDK, appName, outDir string, opts Options, stdin io.Reader, stdout, stderr io.Writer) (*Result, error) {
	nativeImageBin, err := findNativeImage(opts.GraalVMHome)
	if err != nil {
		return nil, err
	}

	rt, err := runner.ResolveRuntime(ctx, proj, j, stderr)
	if err != nil {
		return nil, fmt.Errorf("resolve main class: %w", err)
	}
	if rt.MainClass == "" {
		return nil, errors.New("could not determine application mainClass from Gradle build")
	}

	fmt.Fprintf(stdout, "==> Compiling release 25 jars for GraalVM native-image...\n")
	code, err := runner.RunGradle(ctx, proj, j, []string{"--no-build-cache", "-Pseroni.release=25", proj.Task("installDist"), "--console=plain"}, stdin, stdout, stderr)
	if err != nil || code != 0 {
		return nil, fmt.Errorf("gradle -Pseroni.release=25 installDist failed (exit %d): %w", code, err)
	}

	installLib, err := findInstallDistLib(filepath.Join(proj.Dir, "build", "release25", "install"))
	if err != nil {
		// Fall back to default build/install if the project does not remap buildDirectory.
		installLib, err = findInstallDistLib(filepath.Join(proj.Dir, "build", "install"))
		if err != nil {
			return nil, err
		}
	}

	if err := os.MkdirAll(outDir, 0o755); err != nil {
		return nil, err
	}
	configDir := ""
	if info, statErr := os.Stat(filepath.Join(proj.Dir, "native")); statErr == nil && info.IsDir() {
		configDir = filepath.Join(proj.Dir, "native")
	}

	binPath := filepath.Join(outDir, appName)
	cpGlob := filepath.Join(installLib, "*")

	if opts.PGO {
		instrumentedBin := filepath.Join(outDir, appName+"-instrumented")
		fmt.Fprintf(stdout, "==> Building PGO-instrumented native binary...\n")
		instArgs := NativeImageArgs(NativeConfig{
			ClasspathGlob: cpGlob,
			MainClass:     rt.MainClass,
			OutputPath:    instrumentedBin,
			ConfigDir:     configDir,
			PGOInstrument: true,
		})
		if err := runCmd(ctx, proj.Dir, nativeImageBin, instArgs, stdout, stderr); err != nil {
			return nil, fmt.Errorf("native-image (pgo-instrument) failed: %w", err)
		}

		fmt.Fprintf(stdout, "==> Exercising instrumented binary to record default.iprof...\n")
		profilePath := filepath.Join(outDir, "default.iprof")
		if err := exerciseBinary(ctx, outDir, instrumentedBin, []string{"-Xmx64m", "serve"}, opts, stdout, stderr); err != nil {
			return nil, err
		}
		if info, statErr := os.Stat(profilePath); statErr != nil || info.Size() == 0 {
			return nil, fmt.Errorf("expected PGO profile at %s after training run", profilePath)
		}
		_ = os.Remove(instrumentedBin)

		fmt.Fprintf(stdout, "==> Building PGO-optimised native binary (-march=native)...\n")
		finalArgs := NativeImageArgs(NativeConfig{
			ClasspathGlob: cpGlob,
			MainClass:     rt.MainClass,
			OutputPath:    binPath,
			ConfigDir:     configDir,
			PGOProfile:    profilePath,
			MarchNative:   true,
		})
		if err := runCmd(ctx, proj.Dir, nativeImageBin, finalArgs, stdout, stderr); err != nil {
			return nil, fmt.Errorf("native-image (pgo) failed: %w", err)
		}
	} else {
		fmt.Fprintf(stdout, "==> Building GraalVM native binary...\n")
		args := NativeImageArgs(NativeConfig{
			ClasspathGlob: cpGlob,
			MainClass:     rt.MainClass,
			OutputPath:    binPath,
			ConfigDir:     configDir,
		})
		if err := runCmd(ctx, proj.Dir, nativeImageBin, args, stdout, stderr); err != nil {
			return nil, fmt.Errorf("native-image failed: %w", err)
		}
	}

	return &Result{
		OutDir:     outDir,
		BinaryPath: binPath,
	}, nil
}

// WriteClasspathArgs writes a deterministic, sorted `-cp` @argfile pointing to `lib/*.jar`
// relative to the bundle root so AOT caches remain valid across filesystems.
func WriteClasspathArgs(libDir, outFile string) ([]string, error) {
	entries, err := os.ReadDir(libDir)
	if err != nil {
		return nil, err
	}
	var names []string
	var absPaths []string
	for _, e := range entries {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".jar") {
			names = append(names, "lib/"+e.Name())
		}
	}
	sort.Strings(names)
	if len(names) == 0 {
		return nil, fmt.Errorf("no jar files found in %s", libDir)
	}
	for _, rel := range names {
		absPaths = append(absPaths, filepath.Join(filepath.Dir(libDir), rel))
	}
	content := "-cp\n" + strings.Join(names, string(os.PathListSeparator)) + "\n"
	if err := os.WriteFile(outFile, []byte(content), 0o644); err != nil {
		return nil, err
	}
	return absPaths, nil
}

// DetectModules runs `jdeps --print-module-deps` on jars and merges BaselineModules.
func DetectModules(ctx context.Context, jdepsBin string, jars []string) ([]string, error) {
	if _, err := os.Stat(jdepsBin); err != nil {
		return nil, fmt.Errorf("jdeps not found at %s: %w", jdepsBin, err)
	}
	args := []string{
		"--ignore-missing-deps",
		"--print-module-deps",
		"--multi-release", "27",
	}
	args = append(args, jars...)
	cmd := exec.CommandContext(ctx, jdepsBin, args...)
	var out, errBuf bytes.Buffer
	cmd.Stdout = &out
	cmd.Stderr = &errBuf
	if err := cmd.Run(); err != nil {
		return nil, fmt.Errorf("jdeps failed: %w (%s)", err, strings.TrimSpace(errBuf.String()))
	}
	return MergeModules(out.String(), BaselineModules), nil
}

// MergeModules parses a comma-separated module list from jdeps and merges required baseline
// modules in sorted, deduplicated order.
func MergeModules(jdepsOutput string, baseline []string) []string {
	seen := make(map[string]struct{})
	for _, m := range baseline {
		if trimmed := strings.TrimSpace(m); trimmed != "" {
			seen[trimmed] = struct{}{}
		}
	}
	for _, line := range strings.Split(jdepsOutput, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "Warning:") {
			continue
		}
		for _, part := range strings.Split(line, ",") {
			part = strings.TrimSpace(part)
			if part != "" && !strings.ContainsAny(part, " \t") {
				seen[part] = struct{}{}
			}
		}
	}
	out := make([]string, 0, len(seen))
	for m := range seen {
		out = append(out, m)
	}
	sort.Strings(out)
	return out
}

// RenderLauncherScript returns a POSIX shell launcher configured with Seroni's lean JVM
// defaults, platform allocator settings, optional jlink runtime, and optional AOT cache.
func RenderLauncherScript(cfg LauncherConfig) string {
	var b strings.Builder
	b.WriteString("#!/usr/bin/env sh\n")
	b.WriteString("set -eu\n\n")
	b.WriteString("APP_HOME=$(CDPATH= cd -- \"$(dirname -- \"$0\")/..\" && pwd)\n")
	b.WriteString("cd \"$APP_HOME\"\n\n")

	if cfg.HasRuntime {
		b.WriteString("JAVA_BIN=\"$APP_HOME/runtime/bin/java\"\n")
	} else {
		b.WriteString("if [ -n \"${JAVA_HOME:-}\" ] && [ -x \"$JAVA_HOME/bin/java\" ]; then\n")
		b.WriteString("  JAVA_BIN=\"$JAVA_HOME/bin/java\"\n")
		b.WriteString("else\n")
		b.WriteString("  JAVA_BIN=\"java\"\n")
		b.WriteString("fi\n")
	}

	b.WriteString("\nOS_NAME=$(uname -s 2>/dev/null || echo unknown)\n")
	b.WriteString("EXTRA_JVM_OPTS=\"\"\n")
	b.WriteString("case \"$OS_NAME\" in\n")
	b.WriteString("  Darwin)\n")
	b.WriteString("    export MallocSpaceEfficient=\"${MallocSpaceEfficient:-1}\"\n")
	b.WriteString("    ;;\n")
	b.WriteString("  Linux)\n")
	b.WriteString("    export MALLOC_ARENA_MAX=\"${MALLOC_ARENA_MAX:-2}\"\n")
	b.WriteString("    EXTRA_JVM_OPTS=\"-XX:TrimNativeHeapInterval=1000\"\n")
	b.WriteString("    ;;\n")
	b.WriteString("esac\n\n")

	b.WriteString("AOT_OPT=\"\"\n")
	b.WriteString("HEAP_OPT=\"-XX:MaxRAMPercentage=75\"\n")
	b.WriteString("if [ -f \"$APP_HOME/app.aot\" ]; then\n")
	if cfg.FixedAOTAddress {
		b.WriteString("  AOT_OPT=\"-XX:AOTCache=$APP_HOME/app.aot -XX:+UnlockDiagnosticVMOptions -XX:ArchiveRelocationMode=0\"\n")
	} else {
		b.WriteString("  AOT_OPT=\"-XX:AOTCache=$APP_HOME/app.aot\"\n")
	}
	b.WriteString("  HEAP_OPT=\"-Xmx${JAVA_MAX_HEAP:-256m}\"\n")
	b.WriteString("fi\n\n")

	b.WriteString("if [ -n \"${JAVA_OPTS:-}\" ]; then\n")
	b.WriteString("  # shellcheck disable=SC2086\n")
	b.WriteString("  exec \"$JAVA_BIN\" $JAVA_OPTS $AOT_OPT @\"$APP_HOME/classpath.args\" " + cfg.MainClass + " \"$@\"\n")
	b.WriteString("fi\n\n")

	b.WriteString("# shellcheck disable=SC2086\n")
	b.WriteString("exec \"$JAVA_BIN\" \\\n")
	b.WriteString("  -XX:+UseSerialGC \\\n")
	b.WriteString("  $HEAP_OPT \\\n")
	b.WriteString("  -XX:NewSize=32m \\\n")
	b.WriteString("  -XX:+UseCompactObjectHeaders \\\n")
	b.WriteString("  -XX:CICompilerCount=2 \\\n")
	b.WriteString("  -XX:+UseStringDeduplication \\\n")
	b.WriteString("  --enable-native-access=ALL-UNNAMED \\\n")
	b.WriteString("  $EXTRA_JVM_OPTS $AOT_OPT \\\n")
	b.WriteString("  @\"$APP_HOME/classpath.args\" " + cfg.MainClass + " \"$@\"\n")
	return b.String()
}

// NativeImageArgs returns the GraalVM native-image flags for plain, PGO-instrumented, or
// PGO-optimised builds.
func NativeImageArgs(cfg NativeConfig) []string {
	args := []string{
		"--no-fallback",
		"--initialize-at-run-time=io.netty.internal.tcnative,io.netty.handler.ssl,io.netty.handler.codec.quic,io.netty.handler.codec.http3",
		"-H:+UnlockExperimentalVMOptions",
		"-H:+SharedArenaSupport",
	}
	if cfg.ConfigDir != "" {
		args = append(args, "-H:ConfigurationFileDirectories="+cfg.ConfigDir)
	}
	args = append(args, "-H:-UnlockExperimentalVMOptions")
	if cfg.PGOInstrument {
		args = append(args, "--pgo-instrument")
	} else if cfg.PGOProfile != "" {
		args = append(args, "--pgo="+cfg.PGOProfile)
	}
	if cfg.MarchNative {
		args = append(args, "-march=native")
	}
	args = append(args, "-cp", cfg.ClasspathGlob, "-o", cfg.OutputPath, cfg.MainClass)
	return args
}

func runJlink(ctx context.Context, jlinkBin string, modules []string, outputDir string, stdout, stderr io.Writer) error {
	args := []string{
		"--add-modules", strings.Join(modules, ","),
		"--strip-debug",
		"--no-header-files",
		"--no-man-pages",
		"--compress=zip-6",
		"--output", outputDir,
	}
	return runCmd(ctx, "", jlinkBin, args, stdout, stderr)
}

func recordAOTCache(ctx context.Context, javaBin, outDir, mainClass, aotPath string, opts Options, stdout, stderr io.Writer) error {
	args := []string{
		"--enable-native-access=ALL-UNNAMED",
		"-XX:+UseSerialGC",
		"-Xmx64m",
		"-XX:+UseCompactObjectHeaders",
		"-XX:AOTCacheOutput=" + aotPath,
		"@classpath.args",
		mainClass,
		"serve",
	}
	if err := exerciseBinary(ctx, outDir, javaBin, args, opts, stdout, stderr); err != nil {
		return err
	}
	info, err := os.Stat(aotPath)
	if err != nil || info.Size() == 0 {
		return fmt.Errorf("AOT cache was not written to %s", aotPath)
	}
	return nil
}

func exerciseBinary(ctx context.Context, workDir, bin string, args []string, opts Options, stdout, stderr io.Writer) error {
	trainLog := filepath.Join(workDir, "train.log")
	logFile, err := os.Create(trainLog)
	if err != nil {
		return err
	}
	defer func() { _ = logFile.Close() }()

	cmd := exec.CommandContext(ctx, bin, args...)
	cmd.Dir = workDir
	cmd.Stdout = logFile
	cmd.Stderr = logFile
	trainEnv := append(os.Environ(),
		"APP_ENV=production",
		"APP_DEBUG=false",
		"HTTP_HOST=127.0.0.1",
		fmt.Sprintf("HTTP_PORT=%d", opts.Port),
	)
	var trainDb string
	if os.Getenv("DATABASE_URL") == "" {
		trainDb = filepath.Join(workDir, ".train.sqlite")
		trainEnv = append(trainEnv, "DATABASE_URL=sqlite://"+trainDb)
		defer func() {
			_ = os.Remove(trainDb)
			_ = os.Remove(trainDb + "-wal")
			_ = os.Remove(trainDb + "-shm")
		}()
	}
	if os.Getenv("APP_KEY") == "" {
		trainEnv = append(trainEnv, "APP_KEY=base64:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
	}
	cmd.Env = trainEnv
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("start training server: %w", err)
	}

	baseURL := fmt.Sprintf("http://127.0.0.1:%d", opts.Port)
	var exErr error
	script := opts.ExerciseScript
	if script == "" {
		candidate := filepath.Join(workDir, "exercise.sh")
		if _, err := os.Stat(candidate); err == nil {
			script = candidate
		}
	}
	if script != "" {
		exCmd := exec.CommandContext(ctx, "sh", script, baseURL)
		exCmd.Dir = workDir
		exCmd.Stdout = stdout
		exCmd.Stderr = stderr
		exErr = exCmd.Run()
	} else {
		exErr = BuiltInExercise(ctx, baseURL)
	}

	// Send SIGTERM so the JVM writes app.aot (or instrumented binary writes default.iprof) cleanly.
	_ = cmd.Process.Signal(syscall.SIGTERM)
	done := make(chan error, 1)
	go func() { done <- cmd.Wait() }()
	select {
	case <-done:
	case <-time.After(30 * time.Second):
		_ = cmd.Process.Kill()
		<-done
	}

	if exErr != nil {
		if raw, readErr := os.ReadFile(trainLog); readErr == nil && len(raw) > 0 {
			fmt.Fprintf(stderr, "--- train.log ---\n%s\n", string(raw))
		}
		return fmt.Errorf("training run failed (see %s): %w", trainLog, exErr)
	}
	_ = os.Remove(trainLog)
	return nil
}

// BuiltInExercise waits for the training server to listen and exercises core routes + 404 path.
func BuiltInExercise(ctx context.Context, baseURL string) error {
	client := &http.Client{Timeout: 2 * time.Second}
	deadline := time.Now().Add(15 * time.Second)
	ready := false
	for time.Now().Before(deadline) {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		resp, err := client.Get(baseURL + "/")
		if err == nil {
			_, _ = io.Copy(io.Discard, resp.Body)
			_ = resp.Body.Close()
			ready = true
			break
		}
		time.Sleep(150 * time.Millisecond)
	}
	if !ready {
		return fmt.Errorf("server at %s did not become ready within 15s", baseURL)
	}
	paths := []string{"/", "/up", "/__warmup_404__"}
	for i := 0; i < 20; i++ {
		for _, p := range paths {
			resp, err := client.Get(baseURL + p)
			if err == nil {
				_, _ = io.Copy(io.Discard, resp.Body)
				_ = resp.Body.Close()
			}
		}
	}
	return nil
}

func findNativeImage(graalHome string) (string, error) {
	if graalHome == "" {
		graalHome = os.Getenv("GRAALVM_HOME")
	}
	if graalHome != "" {
		candidate := filepath.Join(graalHome, "bin", "native-image")
		if info, err := os.Stat(candidate); err == nil && !info.IsDir() {
			return candidate, nil
		}
		return "", fmt.Errorf("native-image not found under GRAALVM_HOME=%s", graalHome)
	}
	if path, err := exec.LookPath("native-image"); err == nil {
		return path, nil
	}
	return "", errors.New("native-image not found: set GRAALVM_HOME or pass --graalvm-home=<path>")
}

func findInstallDistLib(installRoot string) (string, error) {
	entries, err := os.ReadDir(installRoot)
	if err != nil {
		return "", fmt.Errorf("read %s: %w", installRoot, err)
	}
	for _, e := range entries {
		if e.IsDir() {
			lib := filepath.Join(installRoot, e.Name(), "lib")
			if info, statErr := os.Stat(lib); statErr == nil && info.IsDir() {
				return lib, nil
			}
		}
	}
	return "", fmt.Errorf("no installDist lib directory found under %s", installRoot)
}

func runCmd(ctx context.Context, dir, bin string, args []string, stdout, stderr io.Writer) error {
	cmd := exec.CommandContext(ctx, bin, args...)
	if dir != "" {
		cmd.Dir = dir
	}
	cmd.Stdout = stdout
	cmd.Stderr = stderr
	return cmd.Run()
}

func copyDir(src, dst string) error {
	return filepath.WalkDir(src, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return err
		}
		rel, err := filepath.Rel(src, path)
		if err != nil {
			return err
		}
		target := filepath.Join(dst, rel)
		if d.IsDir() {
			return os.MkdirAll(target, 0o755)
		}
		data, err := os.ReadFile(path)
		if err != nil {
			return err
		}
		info, err := d.Info()
		if err != nil {
			return err
		}
		return os.WriteFile(target, data, info.Mode())
	})
}
