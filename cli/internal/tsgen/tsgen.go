// Package tsgen writes models, migrations, handlers and the other make:* files for Tarva TypeScript
// projects.
package tsgen

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"

	"tarva.dev/cli/internal/naming"
)

// Result says what was written, relative to the project, and what is left to do by hand.
type Result struct {
	Files []string
	Next  []string
}

type options struct {
	flags  map[string]bool
	values map[string]string
	words  []string
}

type generator struct {
	usage  string
	flags  []string
	values []string
	run    func(*project, options) error
}

type project struct {
	dir string
	// ext ends the imports of the project's own files: ".ts" where tsconfig.json allows it.
	ext   string
	force bool
	now   time.Time
	res   Result
}

var aliases = map[string]string{
	"-a": "--all", "-m": "--migration", "-r": "--resource", "-p": "--policy", "-f": "--force",
}

var generators = map[string]generator{
	"make:model":        {"<Name> [field:type...] [-m] [-r] [-p] [-a]", []string{"migration", "input", "policy", "all"}, nil, makeModel},
	"make:migration":    {"<name> [--create=<table>] [--table=<table>]", nil, []string{"create", "table"}, makeMigration},
	"make:input":        {"<Name> [--fills=<Model>]", nil, []string{"fills"}, makeInput},
	"make:handler":      {"<Name> [-r] [--model=<Model>]", []string{"resource"}, []string{"model"}, makeHandler},
	"make:middleware":   {"<Name>", nil, nil, makeMiddleware},
	"make:job":          {"<Name>", nil, nil, makeJob},
	"make:mail":         {"<Name>", nil, nil, makeMail},
	"make:notification": {"<Name> [--mail] [--database] [--slack]", []string{"mail", "database", "slack"}, nil, makeNotification},
	"make:event":        {"<Name>", nil, nil, makeEvent},
	"make:policy":       {"<Name> [--model=<Model>]", nil, []string{"model"}, makePolicy},
	"make:command":      {"<Name> [--command=<cli:name>]", nil, []string{"command"}, makeCommand},
	"make:test":         {"<Name> [--unit]", []string{"unit"}, nil, makeTest},
	"make:factory":      {"<Name> [--model=<Model>]", nil, []string{"model"}, makeFactory},
	"make:seeder":       {"<Name>", nil, nil, makeSeeder},
	"make:queries":      {"<Name>", nil, nil, makeQueries},
	"make:provider":     {"<Name>", nil, nil, makeProvider},
}

// Names lists the generators.
func Names() []string {
	var names []string
	for name := range generators {
		names = append(names, name)
	}
	sort.Strings(names)
	return names
}

// ErrUsage marks an error in how the command was typed.
var ErrUsage = errors.New("usage")

// Run runs one generator, such as make:model, in the project at dir. If it fails, it leaves no new
// files behind.
func Run(dir, command string, args []string, now time.Time) (*Result, error) {
	if command == "make:mailable" {
		command = "make:mail"
	}
	gen, ok := generators[command]
	if !ok {
		return nil, fmt.Errorf("%w: there is no %s: use one of %s", ErrUsage, command, strings.Join(Names(), ", "))
	}
	usage := func(reason string) error {
		return fmt.Errorf("%w: %s\nUsage: tarva %s %s [--force]", ErrUsage, reason, command, gen.usage)
	}
	opts := options{flags: map[string]bool{}, values: map[string]string{}}
	for i := 0; i < len(args); i++ {
		arg := args[i]
		if !strings.HasPrefix(arg, "-") {
			opts.words = append(opts.words, arg)
			continue
		}
		if long, ok := aliases[arg]; ok {
			arg = long
		}
		if command == "make:model" && arg == "--resource" { // -r, as in Tarva Java
			arg = "--input"
		}
		name, value, hasValue := strings.Cut(strings.TrimPrefix(arg, "--"), "=")
		switch {
		case !hasValue && (name == "force" || contains(gen.flags, name)):
			opts.flags[name] = true
		case contains(gen.values, name):
			if !hasValue {
				if i+1 == len(args) {
					return nil, usage("--" + name + " needs a value")
				}
				i++
				value = args[i]
			}
			opts.values[name] = value
		default:
			return nil, usage(fmt.Sprintf("%s has no option %s", command, args[i]))
		}
	}
	if len(opts.words) == 0 {
		return nil, usage("a name is missing")
	}
	if len(opts.words) > 1 && command != "make:model" {
		return nil, usage(fmt.Sprintf("%q is one name too many", opts.words[1]))
	}
	p := &project{dir: dir, ext: ".js", force: opts.flags["force"], now: now}
	if raw, err := os.ReadFile(filepath.Join(dir, "tsconfig.json")); err == nil &&
		(strings.Contains(string(raw), "rewriteRelativeImportExtensions") || strings.Contains(string(raw), "allowImportingTsExtensions")) {
		p.ext = ".ts"
	}
	if err := gen.run(p, opts); err != nil {
		if !p.force {
			for _, file := range p.res.Files {
				os.Remove(filepath.Join(dir, filepath.FromSlash(file)))
			}
		}
		return nil, err
	}
	return &p.res, nil
}

func contains(list []string, wanted string) bool {
	for _, item := range list {
		if item == wanted {
			return true
		}
	}
	return false
}

var namePattern = regexp.MustCompile(`^[A-Za-z][A-Za-z0-9_]*$`)

// className checks a name and gives it a suffix, such as Policy, unless it has it.
func className(word, suffix string) (string, error) {
	if !namePattern.MatchString(word) {
		return "", fmt.Errorf("%q is not a name: use letters and digits, such as BlogPost", word)
	}
	name := naming.Studly(word)
	if suffix != "" && (!strings.HasSuffix(name, suffix) || name == suffix) {
		name += suffix
	}
	if reservedNames[name] {
		return "", fmt.Errorf("%s is a built-in name in JavaScript: choose another", name)
	}
	return name, nil
}

// The generated code uses these itself, or they hide something it needs.
var reservedNames = map[string]bool{
	"Array": true, "Boolean": true, "Date": true, "Error": true, "Function": true, "Map": true, "Number": true,
	"Object": true, "Partial": true, "Promise": true, "Record": true, "Set": true, "String": true, "Symbol": true,
	"SqlRow": true,
}

func (p *project) write(file, content string) error {
	full := filepath.Join(p.dir, filepath.FromSlash(file))
	if p.force {
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			return err
		}
		if err := os.WriteFile(full, []byte(content), 0o644); err != nil {
			return err
		}
	} else if err := naming.WriteNew(full, content); err != nil {
		return fmt.Errorf("%s: %w", file, err)
	}
	p.res.Files = append(p.res.Files, file)
	return nil
}

func (p *project) exists(file string) bool {
	_, err := os.Stat(filepath.Join(p.dir, filepath.FromSlash(file)))
	return err == nil
}

// registerIn adds an import and an entry at the markers of a file that lists things, and says so in
// Next if the file or its markers are not there.
func (p *project) registerIn(file, importLine, marker, entry string) error {
	full := filepath.Join(p.dir, filepath.FromSlash(file))
	raw, err := os.ReadFile(full)
	text := string(raw)
	const imports = "// tarva:imports"
	if err != nil || strings.Count(text, imports) != 1 || strings.Count(text, marker) != 1 {
		p.res.Next = append(p.res.Next, fmt.Sprintf("Add this to %s:\n  %s\n  %s", file, importLine, entry))
		return nil
	}
	if strings.Contains(text, importLine) {
		return nil
	}
	for _, add := range [][2]string{{imports, importLine}, {marker, entry}} {
		at := strings.Index(text, add[0])
		indent := text[strings.LastIndex(text[:at], "\n")+1 : at]
		text = text[:at] + add[1] + "\n" + indent + text[at:]
	}
	return os.WriteFile(full, []byte(text), 0o644)
}
