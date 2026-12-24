package tsgen

import (
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

var now = time.Date(2027, 1, 2, 3, 4, 5, 0, time.UTC)

func app(t *testing.T) string {
	t.Helper()
	dir := t.TempDir()
	put(t, dir, "tsconfig.json", `{"compilerOptions":{"rewriteRelativeImportExtensions":true}}`)
	put(t, dir, migrationsFile, "import type { Migration } from \"@tarvajs/database\";\n// tarva:imports\n\nexport const migrations: readonly Migration[] = [\n  // tarva:migrations\n];\n")
	put(t, dir, consoleFile, "// tarva:imports\nseeders: [\n  // tarva:seeders\n],\n  // tarva:commands\n")
	return dir
}

func put(t *testing.T, dir, name, text string) {
	t.Helper()
	path := filepath.Join(dir, filepath.FromSlash(name))
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte(text), 0o644); err != nil {
		t.Fatal(err)
	}
}

func read(t *testing.T, dir, name string) string {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(dir, filepath.FromSlash(name)))
	if err != nil {
		t.Fatal(err)
	}
	return string(raw)
}

func has(t *testing.T, text string, wants ...string) {
	t.Helper()
	for _, want := range wants {
		if !strings.Contains(text, want) {
			t.Errorf("no %q in:\n%s", want, text)
		}
	}
}

func generate(t *testing.T, dir, command string, args ...string) *Result {
	t.Helper()
	res, err := Run(dir, command, args, now)
	if err != nil {
		t.Fatalf("%s %v: %v", command, args, err)
	}
	return res
}

func TestModelWithEverything(t *testing.T) {
	dir := app(t)
	res := generate(t, dir, "make:model", "BlogPost", "title", "views:int", "live:bool", "seen_at:timestamp", "-a")
	if len(res.Files) != 4 {
		t.Errorf("wrote %v", res.Files)
	}
	has(t, read(t, dir, "src/models/blog-post.ts"), "export interface BlogPost extends SqlRow {", "export const BlogPosts = defineModel<BlogPost>", `table: "blog_posts"`, `seen_at: "date",`)
	has(t, read(t, dir, "src/requests/store-blog-post.ts"), "authorize: () => false,", "views: Rules.number({ integer: true }),")
	has(t, read(t, dir, "src/policies/blog-post-policy.ts"), `from "../models/blog-post.ts"`, "return false;")
	has(t, read(t, dir, "src/database/migrations/2027_01_02_030405_create_blog_posts_table.ts"), `t.bigInteger("views");`, `t.timestamps();`)
	has(t, read(t, dir, migrationsFile),
		"import { createBlogPostsTable } from \"./migrations/2027_01_02_030405_create_blog_posts_table.ts\";\n// tarva:imports",
		"[\n  createBlogPostsTable,\n  // tarva:migrations\n]")
}

func TestMigrationsKeepTheirOrder(t *testing.T) {
	dir := app(t)
	generate(t, dir, "make:migration", "create_tags_table")
	generate(t, dir, "make:migration", "add_slug_to_tags_table")
	has(t, read(t, dir, "src/database/migrations/2027_01_02_030406_add_slug_to_tags_table.ts"), `schema.table("tags"`)
	list := read(t, dir, migrationsFile)
	if strings.Index(list, "  createTagsTable,") > strings.Index(list, "  addSlugToTagsTable,") {
		t.Errorf("out of order:\n%s", list)
	}
	if _, err := Run(dir, "make:migration", []string{"create_tags_table"}, now.Add(time.Hour)); err == nil {
		t.Error("made the same migration twice")
	}
}

func TestSeedersAndCommandsAreRegistered(t *testing.T) {
	dir := app(t)
	generate(t, dir, "make:seeder", "Post")
	generate(t, dir, "make:command", "SendDigest", "--command", "billing:send-digest")
	has(t, read(t, dir, consoleFile), "  postSeeder,\n  // tarva:seeders", "cli.register(sendDigestCommand);", `from "./commands/send-digest.ts"`)
	has(t, read(t, dir, "src/commands/send-digest.ts"), `name: "billing:send-digest"`)
}

func TestWithoutMarkersItSaysWhatToAdd(t *testing.T) {
	dir := t.TempDir()
	res := generate(t, dir, "make:migration", "create_tags_table")
	if len(res.Next) != 1 || !strings.Contains(res.Next[0], "createTagsTable,") || !strings.Contains(res.Next[0], "_table.js") {
		t.Errorf("said %q", res.Next)
	}
}

func TestFailureLeavesNothingBehind(t *testing.T) {
	dir := app(t)
	put(t, dir, "src/policies/tag-policy.ts", "mine")
	before := read(t, dir, migrationsFile)
	if _, err := Run(dir, "make:model", []string{"Tag", "name", "-a"}, now); err == nil {
		t.Fatal("wrote over a policy")
	}
	for _, file := range []string{"src/models/tag.ts", "src/requests/store-tag.ts"} {
		if _, err := os.Stat(filepath.Join(dir, file)); err == nil {
			t.Errorf("left %s behind", file)
		}
	}
	if read(t, dir, "src/policies/tag-policy.ts") != "mine" || read(t, dir, migrationsFile) != before {
		t.Error("changed a file")
	}
	generate(t, dir, "make:model", "Tag", "name", "-a", "--force")
}

func TestRefuses(t *testing.T) {
	dir := app(t)
	for _, line := range []string{
		"make:model", "make:model Post --nope", "make:model Post --all=no", "make:job One Two", "make:nothing Post", "make:migration x --create",
	} {
		words := strings.Fields(line)
		if _, err := Run(dir, words[0], words[1:], now); !errors.Is(err, ErrUsage) {
			t.Errorf("%s: %v", line, err)
		}
	}
	for _, line := range []string{
		"make:model ../Post", "make:model Error", "make:model Post title:blob", "make:model Post id", "make:model Post title title",
		"make:policy Post", "make:factory Post", "make:handler Posts --model=Post", "make:migration ../x",
		"make:migration x --create=a;b", "make:command X --command=a\"b", "make:test Test",
	} {
		words := strings.Fields(line)
		if _, err := Run(dir, words[0], words[1:], now); err == nil || errors.Is(err, ErrUsage) {
			t.Errorf("%s: %v", line, err)
		}
	}
}
