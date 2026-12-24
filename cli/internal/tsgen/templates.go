package tsgen

import (
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	"tarva.dev/cli/internal/naming"
)

const (
	migrationsFile = "src/database/migrations.ts"
	consoleFile    = "src/console.ts"
)

type field struct{ name, kind string }

type fieldType struct{ ts, schema, cast, rule string }

var fieldTypes = map[string]fieldType{
	"string":    {"string", "string", "", "Rules.string({ min: 1, max: 255 })"},
	"text":      {"string", "text", "", "Rules.string({ min: 1 })"},
	"int":       {"number", "bigInteger", "number", "Rules.number({ integer: true })"},
	"decimal":   {"number", "decimal", "number", "Rules.number()"},
	"bool":      {"boolean", "boolean", "boolean", "Rules.boolean()"},
	"timestamp": {"Date", "timestamp", "date", "Rules.date()"},
}

var columnPattern = regexp.MustCompile(`^[a-z][a-z0-9_]*$`)

func parseFields(words []string) ([]field, error) {
	seen := map[string]bool{"id": true, "created_at": true, "updated_at": true}
	var fields []field
	for _, word := range words {
		name, kind, found := strings.Cut(word, ":")
		if !found {
			kind = "string"
		}
		switch {
		case !columnPattern.MatchString(name):
			return nil, fmt.Errorf("%q is not a field name: use one like published_at", name)
		case seen[name]:
			return nil, fmt.Errorf("the field %q is there already", name)
		case fieldTypes[kind].ts == "":
			return nil, fmt.Errorf("%q is not a field type: use string, text, int, decimal, bool or timestamp", kind)
		}
		seen[name] = true
		fields = append(fields, field{name, kind})
	}
	return fields, nil
}

func modelFile(name string) string { return "src/models/" + naming.Kebab(name) + ".ts" }

// repository is the constant that a model file exports: Posts for Post.
func repository(name string) string {
	many := naming.Studly(naming.Plural(naming.Snake(name)))
	if many == name {
		many += "Repository"
	}
	return many
}

func makeModel(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	fields, err := parseFields(o.words[1:])
	if err != nil {
		return err
	}
	table := naming.Plural(naming.Snake(name))
	var members, casts strings.Builder
	for _, f := range fields {
		kind := fieldTypes[f.kind]
		fmt.Fprintf(&members, "  %s: %s;\n", f.name, kind.ts)
		if kind.cast != "" {
			fmt.Fprintf(&casts, "    %s: %q,\n", f.name, kind.cast)
		}
	}
	if err := p.write(modelFile(name), fmt.Sprintf(`import { defineModel, type SqlRow } from "@tarvajs/database";

export interface %[1]s extends SqlRow {
  readonly id: number;
%[2]s  readonly created_at: Date;
  readonly updated_at: Date;
}

export const %[3]s = defineModel<%[1]s>({
  table: %[4]q,
  timestamps: true,
  casts: {
    id: "number",
%[5]s    created_at: "date",
    updated_at: "date",
  },
});
`, name, members.String(), repository(name), table, casts.String())); err != nil {
		return err
	}
	all := o.flags["all"]
	if all || o.flags["input"] {
		if err := writeInput(p, "Store"+name, fields); err != nil {
			return err
		}
	}
	if all || o.flags["policy"] {
		if err := writePolicy(p, name+"Policy", name); err != nil {
			return err
		}
	}
	// Last, because it also changes the list of migrations.
	if all || o.flags["migration"] {
		return writeMigration(p, "create_"+table+"_table", createTable(table, fields))
	}
	return nil
}

func createTable(table string, fields []field) string {
	var b strings.Builder
	fmt.Fprintf(&b, "    await schema.create(%q, (t) => {\n      t.id();\n", table)
	for _, f := range fields {
		fmt.Fprintf(&b, "      t.%s(%q);\n", fieldTypes[f.kind].schema, f.name)
	}
	b.WriteString("      t.timestamps();\n    });\n")
	return b.String()
}

var (
	createPattern = regexp.MustCompile(`^create_(\w+)_table$`)
	alterPattern  = regexp.MustCompile(`_(?:to|from|in)_(\w+)_table$`)
)

func makeMigration(p *project, o options) error {
	if !namePattern.MatchString(o.words[0]) {
		return fmt.Errorf("%q is not a migration name: use one like add_slug_to_posts_table", o.words[0])
	}
	name := naming.Snake(o.words[0])
	create, table := o.values["create"], o.values["table"]
	for _, t := range []string{create, table} {
		if t != "" && !columnPattern.MatchString(t) {
			return fmt.Errorf("%q is not a table name", t)
		}
	}
	if create == "" && table == "" {
		if m := createPattern.FindStringSubmatch(name); m != nil {
			create = m[1]
		} else if m := alterPattern.FindStringSubmatch(name); m != nil {
			table = m[1]
		}
	}
	body := "    // Write the change here, before you run `tarva migrate`.\n"
	switch {
	case create != "":
		body = createTable(create, nil)
	case table != "":
		body = fmt.Sprintf("    await schema.table(%q, (t) => {\n      // Write the change here, before you run `tarva migrate`.\n    });\n", table)
	}
	return writeMigration(p, name, body)
}

func writeMigration(p *project, name, body string) error {
	old, _ := filepath.Glob(filepath.Join(p.dir, "src", "database", "migrations", "*_"+name+".ts"))
	for _, file := range old {
		if regexp.MustCompile(`^\d{4}_\d\d_\d\d_\d{6}_` + name + `\.ts$`).MatchString(filepath.Base(file)) {
			return fmt.Errorf("there is a migration %s already", filepath.Base(file))
		}
	}
	// Migrations run in the order of the list, and two can be made in one second.
	now := p.now.UTC()
	id := now.Format("2006_01_02_150405") + "_" + name
	for taken(p, now.Format("2006_01_02_150405")) {
		now = now.Add(1e9)
		id = now.Format("2006_01_02_150405") + "_" + name
	}
	constant := naming.Camel(name)
	if err := p.write("src/database/migrations/"+id+".ts", fmt.Sprintf(`import type { Migration } from "@tarvajs/database";

export const %s: Migration = {
  id: %q,
  async up(schema) {
%s  },
};
`, constant, id, body)); err != nil {
		return err
	}
	return p.registerIn(migrationsFile, fmt.Sprintf(`import { %s } from "./migrations/%s%s";`, constant, id, p.ext),
		"// tarva:migrations", constant+",")
}

func taken(p *project, stamp string) bool {
	found, _ := filepath.Glob(filepath.Join(p.dir, "src", "database", "migrations", stamp+"_*"))
	return len(found) > 0
}

func makeInput(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	var fields []field
	if model := o.values["fills"]; model != "" {
		if fields, err = modelFields(p, model); err != nil {
			return err
		}
	}
	return writeInput(p, name, fields)
}

var memberPattern = regexp.MustCompile(`(?m)^  ([a-z][a-z0-9_]*): (string|number|boolean|Date);$`)

// modelFields reads the fields that a model file lets others set.
func modelFields(p *project, model string) ([]field, error) {
	name, err := className(model, "")
	if err != nil {
		return nil, err
	}
	raw, err := os.ReadFile(filepath.Join(p.dir, filepath.FromSlash(modelFile(name))))
	if err != nil {
		return nil, fmt.Errorf("there is no model %s: %s is missing", name, modelFile(name))
	}
	kinds := map[string]string{"string": "string", "number": "decimal", "boolean": "bool", "Date": "timestamp"}
	var fields []field
	for _, m := range memberPattern.FindAllStringSubmatch(string(raw), -1) {
		fields = append(fields, field{m[1], kinds[m[2]]})
	}
	return fields, nil
}

func inputFile(name string) string { return "src/requests/" + naming.Kebab(name) + ".ts" }

func writeInput(p *project, name string, fields []field) error {
	if len(fields) == 0 {
		fields = []field{{"title", "string"}}
	}
	var rules strings.Builder
	for _, f := range fields {
		fmt.Fprintf(&rules, "    %s: %s,\n", f.name, fieldTypes[f.kind].rule)
	}
	return p.write(inputFile(name), fmt.Sprintf(`import { Rules, defineFormRequest } from "@tarvajs/security";

export const %s = defineFormRequest({
  // Say who may send this. Until then everyone gets a 403.
  authorize: () => false,
  rules: {
%s  },
});
`, name, rules.String()))
}

func makeHandler(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	file := "src/handlers/" + naming.Kebab(name) + ".ts"
	constant := naming.Camel(name)
	path := naming.Kebab(name)
	if !o.flags["resource"] && o.values["model"] == "" {
		p.res.Next = append(p.res.Next, fmt.Sprintf("Add the route in src/app.ts: r.get(\"/%s\", %s)", path, constant))
		return p.write(file, fmt.Sprintf(`import { TarvaResponse, type Handler } from "@tarvajs/core";

export const %s: Handler = async (req) => {
  return TarvaResponse.json({ path: req.path });
};
`, constant))
	}
	p.res.Next = append(p.res.Next, fmt.Sprintf("Add the routes in src/app.ts: r.apiResource(%q, %s)", path, constant))
	model := o.values["model"]
	if model == "" {
		return p.write(file, fmt.Sprintf(`import { HttpException, TarvaResponse, type ResourceController } from "@tarvajs/core";

export const %s: ResourceController = {
  async index() {
    return TarvaResponse.json([]);
  },
  async show(req) {
    throw HttpException.notFound();
  },
  async store(req) {
    return TarvaResponse.json({}, 201);
  },
  async update(req) {
    return TarvaResponse.json({});
  },
  async destroy(req) {
    return TarvaResponse.noContent();
  },
};
`, constant))
	}
	model, err = className(model, "")
	if err != nil {
		return err
	}
	fields, err := modelFields(p, model)
	if err != nil {
		return err
	}
	request := "Store" + model
	if !p.exists(inputFile(request)) {
		if err := writeInput(p, request, fields); err != nil {
			return err
		}
	}
	return p.write(file, fmt.Sprintf(`import { TarvaResponse, type ResourceController, type TarvaRequest } from "@tarvajs/core";
import { %[2]s } from "../models/%[3]s%[4]s";
import { %[5]s } from "../requests/%[6]s%[4]s";

const id = (req: TarvaRequest): string => Object.values(req.params)[0] ?? "";

export const %[1]s: ResourceController = {
  async index() {
    return TarvaResponse.json(await %[2]s.query().orderBy("id", "desc").limit(50).get());
  },
  // Check in each of these that the user may see or change this one record.
  async show(req) {
    return TarvaResponse.json(await %[2]s.findOrFail(id(req)));
  },
  async store(req) {
    return TarvaResponse.json(await %[2]s.create(await %[5]s.validate(req)), 201);
  },
  async update(req) {
    const input = await %[5]s.validate(req);
    return TarvaResponse.json(await %[2]s.update(await %[2]s.findOrFail(id(req)), input));
  },
  async destroy(req) {
    await %[2]s.delete(await %[2]s.findOrFail(id(req)));
    return TarvaResponse.noContent();
  },
};
`, constant, repository(model), naming.Kebab(model), p.ext, request, naming.Kebab(request)))
}

func makeMiddleware(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	constant := naming.Camel(name)
	p.res.Next = append(p.res.Next, fmt.Sprintf("Add it in src/app.ts: m.append(%s), or .middleware(%s) on a route", constant, constant))
	return p.write("src/middleware/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import type { MiddlewareFn } from "@tarvajs/core";

export const %s: MiddlewareFn = async (request, next) => {
  return next(request);
};
`, constant))
}

func makeJob(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	p.res.Next = append(p.res.Next, fmt.Sprintf("Register it where you make the QueueManager: queue.register(%s)", naming.Camel(name)))
	return p.write("src/jobs/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import type { JobHandler } from "@tarvajs/async";

export interface %[1]sPayload {
  readonly id: number;
}

/** A job can run twice, for example after a crash. Make sure that a repeat does no harm. */
export const %[2]s: JobHandler<%[1]sPayload> = {
  name: %[3]q,
  maxAttempts: 3,
  async handle(payload) {
    // Do the work for payload.id here.
  },
};
`, name, naming.Camel(name), naming.Kebab(name)))
}

func makeMail(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	return p.write("src/mail/"+naming.Kebab(name)+".ts", fmt.Sprintf("import type { MailMessage } from \"@tarvajs/async\";\nimport { html } from \"@tarvajs/ui\";\n\n"+`/** Send it with a Mailer: mailer.send(%[1]s("ada@example.com", "Ada")). */
export function %[1]s(to: string, name: string): MailMessage {
  return {
    to: [to],
    subject: %[2]q,
    text: `+"`Hello ${name},`"+`,
    html: String(html`+"`<p>Hello ${name},</p>`"+`),
  };
}
`, naming.Camel(name), words(name)))
}

// words turns OrderShipped into "Order shipped".
func words(name string) string {
	text := strings.ReplaceAll(naming.Snake(name), "_", " ")
	return strings.ToUpper(text[:1]) + text[1:]
}

func makeNotification(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	mail, database, slack := o.flags["mail"], o.flags["database"], o.flags["slack"]
	if !mail && !database && !slack {
		database = true
	}
	var channels []string
	var methods strings.Builder
	if mail {
		channels = append(channels, `"mail"`)
		fmt.Fprintf(&methods, "    toMail: (notifiable) => ({\n      to: notifiable.email ? [notifiable.email] : [],\n      subject: %q,\n      text: %q,\n    }),\n", words(name), words(name)+".")
	}
	if database {
		channels = append(channels, `"database"`)
		methods.WriteString("    toDatabase: () => ({ id }),\n")
	}
	if slack {
		channels = append(channels, `"slack"`)
		fmt.Fprintf(&methods, "    toSlack: () => ({ text: %q }),\n", words(name)+".")
	}
	return p.write("src/notifications/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import type { Notification } from "@tarvajs/async";

export function %s(id: number): Notification {
  return {
    type: %q,
    via: () => [%s],
%s  };
}
`, naming.Camel(name), naming.Kebab(name), strings.Join(channels, ", "), methods.String()))
}

func makeEvent(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	return p.write("src/events/"+naming.Kebab(name)+".ts", fmt.Sprintf(`/** events.dispatch<%[1]s>(%[2]s, { id }), and events.listen<%[1]s>(%[2]s, async ({ id }) => {}). */
export const %[2]s = %[3]q;

export interface %[1]s {
  readonly id: number;
}
`, name, naming.Camel(name), strings.ReplaceAll(naming.Snake(name), "_", ".")))
}

func makePolicy(p *project, o options) error {
	name, err := className(o.words[0], "Policy")
	if err != nil {
		return err
	}
	model := o.values["model"]
	if model == "" {
		model = strings.TrimSuffix(name, "Policy")
	}
	if model, err = className(model, ""); err != nil {
		return err
	}
	return writePolicy(p, name, model)
}

func writePolicy(p *project, name, model string) error {
	if !p.exists(modelFile(model)) {
		return fmt.Errorf("there is no model %s: make it first with tarva make:model %s", model, model)
	}
	function := "register" + name
	p.res.Next = append(p.res.Next, fmt.Sprintf("Call %s(gate) where you make the Gate", function))
	return p.write("src/policies/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import type { Gate, Principal } from "@tarvajs/security";
import type { %[1]s } from "../models/%[2]s%[3]s";

/** Check it with gate.authorize("%[4]s.update", record), which answers 403 to everyone else. */
export function %[5]s(gate: Gate): void {
  gate.define("%[4]s.update", (principal, record) => mayChange(principal, record as %[1]s));
  gate.define("%[4]s.delete", (principal, record) => mayChange(principal, record as %[1]s));
}

function mayChange(principal: Principal, record: %[1]s): boolean {
  // Compare the record's owner with the principal here. Until then nobody may.
  return false;
}
`, model, naming.Kebab(model), p.ext, naming.Kebab(model), function))
}

func makeCommand(p *project, o options) error {
	name, err := className(o.words[0], "Command")
	if err != nil {
		return err
	}
	command := o.values["command"]
	if command == "" {
		command = "app:" + naming.Kebab(strings.TrimSuffix(name, "Command"))
	}
	if !regexp.MustCompile(`^[a-z][a-z0-9:-]*$`).MatchString(command) {
		return fmt.Errorf("%q is not a command name: use one like app:send-digest", command)
	}
	file := naming.Kebab(strings.TrimSuffix(name, "Command"))
	constant := naming.Camel(name)
	if err := p.write("src/commands/"+file+".ts", fmt.Sprintf(`import type { ConsoleCommand } from "@tarvajs/console";

export const %s: ConsoleCommand = {
  name: %q,
  description: %q,
  options: [{ name: "dry-run", type: "boolean", description: "Only say what would happen" }],
  async run({ out, flag }) {
    out.success(flag("dry-run") ? "Nothing changed." : "Done.");
  },
};
`, constant, command, words(strings.TrimSuffix(name, "Command")))); err != nil {
		return err
	}
	return p.registerIn(consoleFile, fmt.Sprintf(`import { %s } from "./commands/%s%s";`, constant, file, p.ext),
		"// tarva:commands", "cli.register("+constant+");")
}

func makeTest(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	name = strings.TrimSuffix(name, "Test")
	if name == "" {
		return fmt.Errorf("Test is not a name for a test: say what it checks")
	}
	file := "test/" + naming.Kebab(name) + ".test.ts"
	if o.flags["unit"] {
		return p.write(file, fmt.Sprintf(`import assert from "node:assert/strict";
import { describe, it } from "node:test";

describe(%q, () => {
  it("adds up", () => {
    assert.equal(1 + 1, 2);
  });
});
`, words(name)))
	}
	setup, app := `import { testApp } from "./support`+p.ext+`";`, "testApp()"
	if !p.exists("test/support.ts") {
		setup, app = `import { Env } from "@tarvajs/core";`+"\n"+`import { createApp } from "../src/app`+p.ext+`";`, `createApp(Env.of({ APP_ENV: "testing" }))`
	}
	return p.write(file, fmt.Sprintf(`import { describe, it } from "node:test";
import { TestClient } from "@tarvajs/testing";
%s

describe(%q, () => {
  it("answers", async () => {
    const app = await %s;
    try {
      (await TestClient.of(app).get("/")).assertOk();
    } finally {
      await app.close();
    }
  });
});
`, setup, words(name), app))
}

func makeFactory(p *project, o options) error {
	name, err := className(o.words[0], "Factory")
	if err != nil {
		return err
	}
	model := o.values["model"]
	if model == "" {
		model = strings.TrimSuffix(name, "Factory")
	}
	if model, err = className(model, ""); err != nil {
		return err
	}
	fields, err := modelFields(p, model)
	if err != nil {
		return err
	}
	var values strings.Builder
	for _, f := range fields {
		value := fmt.Sprintf("`%s ${n}`", words(f.name))
		switch f.kind {
		case "decimal":
			value = "n"
		case "bool":
			value = "true"
		case "timestamp":
			value = "new Date()"
		}
		fmt.Fprintf(&values, "  %s: %s,\n", f.name, value)
	}
	argument := "n"
	if !strings.Contains(values.String(), "n}") && !strings.Contains(values.String(), ": n,") {
		argument = ""
	}
	return p.write("src/database/factories/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import { defineFactory } from "@tarvajs/database";
import { %[1]s } from "../../models/%[2]s%[3]s";

export const %[4]s = defineFactory(%[1]s, (%[5]s) => ({
%[6]s}));
`, repository(model), naming.Kebab(model), p.ext, naming.Camel(name), argument, values.String()))
}

func makeSeeder(p *project, o options) error {
	name, err := className(o.words[0], "Seeder")
	if err != nil {
		return err
	}
	constant := naming.Camel(name)
	if err := p.write("src/database/seeders/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import { defineSeeder } from "@tarvajs/database";

export const %s = defineSeeder(%q, async () => {
  // Create rows here, for example with a factory: await postFactory.count(10).createMany();
});
`, constant, name)); err != nil {
		return err
	}
	return p.registerIn(consoleFile, fmt.Sprintf(`import { %s } from "./database/seeders/%s%s";`, constant, naming.Kebab(name), p.ext),
		"// tarva:seeders", constant+",")
}

func makeQueries(p *project, o options) error {
	name, err := className(o.words[0], "")
	if err != nil {
		return err
	}
	return p.write("src/queries/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import { defineQueries, sqlQuery } from "@tarvajs/database";

/** Each query binds its :names as parameters: await %[1]s.one({ value: 1 }). */
export const %[1]s = defineQueries({
  one: sqlQuery.first<{ value: number }, { value: number }>("SELECT :value AS value", (row) => ({
    value: Number(row["value"]),
  })),
});
`, naming.Camel(name)))
}

func makeProvider(p *project, o options) error {
	name, err := className(o.words[0], "Provider")
	if err != nil {
		return err
	}
	constant := naming.Camel(name)
	p.res.Next = append(p.res.Next, fmt.Sprintf("Add it in src/app.ts: .withProvider(%s)", constant))
	return p.write("src/providers/"+naming.Kebab(name)+".ts", fmt.Sprintf(`import type { ServiceProvider } from "@tarvajs/core";

export const %s: ServiceProvider = {
  register(builder) {
    // builder.withServices(KEY, (ctx) => new Service(ctx.config));
  },
};
`, constant))
}
