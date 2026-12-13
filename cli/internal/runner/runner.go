package runner

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"

	"github.com/belac/larajava/cli/internal/jdk"
	"github.com/belac/larajava/cli/internal/project"
)

// CachedRuntime is persisted at `.larajava/classpath.json` to skip Gradle startup when running
// Artisan commands.
type CachedRuntime struct {
	BuildHash       string   `json:"build_hash"`
	MainClass       string   `json:"main_class"`
	Classpath       []string `json:"classpath"`
	BuiltAtUnixNano int64    `json:"built_at_unix_nano"`
}

const exportInitScript = `allprojects {
    afterEvaluate {
        val proj = this
        if (proj.plugins.hasPlugin("java")) {
            proj.tasks.register("_larajavaExportRuntime") {
                dependsOn(proj.tasks.named("classes"))
                doLast {
                    val mainCls = proj.extensions.findByName("application")?.let { ext ->
                        val method = ext.javaClass.getMethod("getMainClass")
                        val prop = method.invoke(ext)
                        val getOrElse = prop.javaClass.getMethod("getOrElse", Any::class.java)
                        getOrElse.invoke(prop, "") as String
                    } ?: ""
                    val sourceSets = proj.extensions.getByType(org.gradle.api.tasks.SourceSetContainer::class.java)
                    val cp = sourceSets.getByName("main").runtimeClasspath.files
                        .joinToString(java.io.File.pathSeparator) { it.absolutePath }
                    println("LARAJAVA_MAIN_CLASS=$mainCls")
                    println("LARAJAVA_CLASSPATH=$cp")
                }
            }
        }
    }
}
`

// DefaultJVMArgs matches Larajava's low-memory defaults in docs/threads-and-memory.md.
//
// The JVM sizes itself from the machine: on a 14-core laptop it starts four JIT compiler
// threads, and the memory their arenas use while the app warms up is what the process's
// footprint peaks at (docs/performance.md). Two is what it picks on a small server, and costs
// no throughput once warm. Compact object headers are the default on Java 27; the flag keeps
// them on if a later JDK changes its mind. Native access is not only for sqlite-jdbc: without
// it Netty frees every direct buffer by closing a shared memory arena, which stops all threads
// at a handshake each time and cost two thirds of the throughput on a route that returns a
// page of rows (docs/performance.md, "Native access"). JAVA_OPTS replaces the whole list.
var DefaultJVMArgs = []string{
	"-XX:+UseSerialGC",
	"-XX:MaxRAMPercentage=75",
	// Serial GC starts with a young generation of 3 MB and does not grow it while little
	// survives; a server then collects hundreds of times a second (docs/performance.md).
	"-XX:NewSize=32m",
	"-XX:+UseCompactObjectHeaders",
	"-XX:CICompilerCount=2",
	"-XX:+UseStringDeduplication",
	"--enable-native-access=ALL-UNNAMED",
}

// ResolveRuntime returns a fresh classpath and mainClass, using `.larajava/classpath.json` when
// valid and invoking Gradle only when build files or sources have changed.
func ResolveRuntime(ctx context.Context, proj *project.Project, j *jdk.JDK, stderr io.Writer) (*CachedRuntime, error) {
	hash, err := proj.BuildHash()
	if err != nil {
		return nil, err
	}
	cached, err := LoadCache(proj.CacheFile())
	if err == nil && cached.BuildHash == hash && cached.MainClass != "" && classpathExists(cached.Classpath) {
		newest, err := proj.LatestSourceMtime()
		if err != nil {
			return nil, err
		}
		if newest.IsZero() || newest.UnixNano() <= cached.BuiltAtUnixNano {
			return cached, nil
		}
		if err := compileClasses(ctx, proj, j, stderr); err != nil {
			return nil, err
		}
		cached.BuiltAtUnixNano = time.Now().UnixNano()
		_ = SaveCache(proj.CacheFile(), cached)
		return cached, nil
	}

	rt, err := exportFromGradle(ctx, proj, j, hash, stderr)
	if err != nil {
		return nil, err
	}
	if err := SaveCache(proj.CacheFile(), rt); err != nil {
		return nil, err
	}
	return rt, nil
}

// BuildJavaCommand prepares an *exec.Cmd running the application's Artisan mainClass directly on
// the JDK without Gradle overhead.
func BuildJavaCommand(ctx context.Context, proj *project.Project, j *jdk.JDK, rt *CachedRuntime, artisanArgs []string) *exec.Cmd {
	jvmArgs := resolveJVMArgs()
	args := make([]string, 0, len(jvmArgs)+3+len(artisanArgs))
	args = append(args, jvmArgs...)
	args = append(args, "-cp", strings.Join(rt.Classpath, string(os.PathListSeparator)), rt.MainClass)
	args = append(args, artisanArgs...)

	cmd := exec.CommandContext(ctx, j.JavaBin, args...)
	cmd.Dir = proj.Dir
	cmd.Env = withLeanMalloc(withJavaHome(os.Environ(), j.Home))
	return cmd
}

// withLeanMalloc asks the system allocator to keep less freed memory, unless the environment
// already says how it should behave. The JIT compiler frees tens of megabytes as the app warms
// up. macOS's allocator keeps them by default; glibc's keeps a separate pool (an arena) for
// each of up to eight times as many threads as there are cores, and two is enough for a JVM,
// whose Java heap does not come from malloc at all (docs/performance.md).
func withLeanMalloc(env []string) []string {
	return leanMalloc(env, runtime.GOOS)
}

func leanMalloc(env []string, goos string) []string {
	var name, value string
	switch goos {
	case "darwin":
		name, value = "MallocSpaceEfficient", "1"
	case "linux":
		name, value = "MALLOC_ARENA_MAX", "2"
	default:
		return env
	}
	for _, kv := range env {
		if strings.HasPrefix(kv, name+"=") {
			return env
		}
	}
	return append(env, name+"="+value)
}

// RunArtisan resolves the cached classpath and executes an Artisan command directly on Java 27.
func RunArtisan(ctx context.Context, proj *project.Project, j *jdk.JDK, artisanArgs []string, stdin io.Reader, stdout, stderr io.Writer) (int, error) {
	rt, err := ResolveRuntime(ctx, proj, j, stderr)
	if err != nil {
		return 1, err
	}
	cmd := BuildJavaCommand(ctx, proj, j, rt, artisanArgs)
	cmd.Stdin = stdin
	cmd.Stdout = stdout
	cmd.Stderr = stderr
	if err := cmd.Run(); err != nil {
		var exitErr *exec.ExitError
		if errors.As(err, &exitErr) {
			return exitErr.ExitCode(), nil
		}
		return 1, err
	}
	return 0, nil
}

// RunGradle runs a Gradle command in the project's Gradle root with JAVA_HOME pointed at j.
func RunGradle(ctx context.Context, proj *project.Project, j *jdk.JDK, gradleArgs []string, stdin io.Reader, stdout, stderr io.Writer) (int, error) {
	wrapper, err := proj.WrapperCommand()
	if err != nil {
		return 1, err
	}
	cmd := exec.CommandContext(ctx, wrapper, gradleArgs...)
	cmd.Dir = proj.GradleRoot
	cmd.Env = withJavaHome(os.Environ(), j.Home)
	cmd.Stdin = stdin
	cmd.Stdout = stdout
	cmd.Stderr = stderr
	if err := cmd.Run(); err != nil {
		var exitErr *exec.ExitError
		if errors.As(err, &exitErr) {
			return exitErr.ExitCode(), nil
		}
		return 1, err
	}
	return 0, nil
}

// CompileClasses compiles `src/main` incrementally via Gradle and refreshes the cache timestamp.
func CompileClasses(ctx context.Context, proj *project.Project, j *jdk.JDK, stderr io.Writer) error {
	if err := compileClasses(ctx, proj, j, stderr); err != nil {
		return err
	}
	if cached, err := LoadCache(proj.CacheFile()); err == nil {
		cached.BuiltAtUnixNano = time.Now().UnixNano()
		_ = SaveCache(proj.CacheFile(), cached)
	}
	return nil
}

func compileClasses(ctx context.Context, proj *project.Project, j *jdk.JDK, stderr io.Writer) error {
	wrapper, err := proj.WrapperCommand()
	if err != nil {
		return err
	}
	cmd := exec.CommandContext(ctx, wrapper, proj.Task("classes"), "--console=plain", "-q")
	cmd.Dir = proj.GradleRoot
	cmd.Env = withJavaHome(os.Environ(), j.Home)
	cmd.Stdout = stderr
	cmd.Stderr = stderr
	if err := cmd.Run(); err != nil {
		return fmt.Errorf("compile failed: %w", err)
	}
	return nil
}

func exportFromGradle(ctx context.Context, proj *project.Project, j *jdk.JDK, buildHash string, stderr io.Writer) (*CachedRuntime, error) {
	wrapper, err := proj.WrapperCommand()
	if err != nil {
		return nil, err
	}
	initFile, err := os.CreateTemp("", "larajava-init-*.gradle.kts")
	if err != nil {
		return nil, err
	}
	defer os.Remove(initFile.Name())
	if _, err := initFile.WriteString(exportInitScript); err != nil {
		initFile.Close()
		return nil, err
	}
	initFile.Close()

	var stdout bytes.Buffer
	cmd := exec.CommandContext(
		ctx,
		wrapper,
		"--init-script", initFile.Name(),
		"--no-configuration-cache",
		"--console=plain",
		"-q",
		proj.Task("_larajavaExportRuntime"),
	)
	cmd.Dir = proj.GradleRoot
	cmd.Env = withJavaHome(os.Environ(), j.Home)
	cmd.Stdout = &stdout
	cmd.Stderr = stderr
	if err := cmd.Run(); err != nil {
		return nil, fmt.Errorf("resolve runtime classpath via Gradle: %w", err)
	}

	mainClass, cpRaw := parseExportOutput(stdout.String())
	if mainClass == "" {
		return nil, errors.New("could not determine application.mainClass from Gradle build (is the `application` plugin applied?)")
	}
	var cp []string
	for _, entry := range strings.Split(cpRaw, string(os.PathListSeparator)) {
		entry = strings.TrimSpace(entry)
		if entry != "" {
			cp = append(cp, entry)
		}
	}
	if len(cp) == 0 {
		return nil, errors.New("Gradle returned an empty runtimeClasspath")
	}
	return &CachedRuntime{
		BuildHash:       buildHash,
		MainClass:       mainClass,
		Classpath:       cp,
		BuiltAtUnixNano: time.Now().UnixNano(),
	}, nil
}

func parseExportOutput(out string) (mainClass, classpath string) {
	for _, line := range strings.Split(out, "\n") {
		line = strings.TrimSpace(line)
		if v, ok := strings.CutPrefix(line, "LARAJAVA_MAIN_CLASS="); ok {
			mainClass = v
		} else if v, ok := strings.CutPrefix(line, "LARAJAVA_CLASSPATH="); ok {
			classpath = v
		}
	}
	return mainClass, classpath
}

// LoadCache reads `.larajava/classpath.json`.
func LoadCache(path string) (*CachedRuntime, error) {
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var rt CachedRuntime
	if err := json.Unmarshal(data, &rt); err != nil {
		return nil, err
	}
	return &rt, nil
}

// SaveCache writes `.larajava/classpath.json` atomically.
func SaveCache(path string, rt *CachedRuntime) error {
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	data, err := json.MarshalIndent(rt, "", "  ")
	if err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, data, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func classpathExists(entries []string) bool {
	if len(entries) == 0 {
		return false
	}
	for _, e := range entries {
		if _, err := os.Stat(e); err != nil {
			return false
		}
	}
	return true
}

func resolveJVMArgs() []string {
	if raw := strings.TrimSpace(os.Getenv("JAVA_OPTS")); raw != "" {
		return strings.Fields(raw)
	}
	return defaultJVMArgs(runtime.GOOS)
}

// defaultJVMArgs adds what only one system has. On Linux the JVM can hand freed malloc memory
// back to the system once a second; other systems have no such call.
func defaultJVMArgs(goos string) []string {
	out := make([]string, len(DefaultJVMArgs), len(DefaultJVMArgs)+1)
	copy(out, DefaultJVMArgs)
	if goos == "linux" {
		out = append(out, "-XX:TrimNativeHeapInterval=1000")
	}
	return out
}

func withJavaHome(env []string, javaHome string) []string {
	out := make([]string, 0, len(env)+1)
	found := false
	for _, kv := range env {
		if strings.HasPrefix(kv, "JAVA_HOME=") {
			out = append(out, "JAVA_HOME="+javaHome)
			found = true
		} else {
			out = append(out, kv)
		}
	}
	if !found {
		out = append(out, "JAVA_HOME="+javaHome)
	}
	return out
}
