import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { Kit, KitClasses, html } from "@tarvajs/ui";

describe("@tarvajs/ui — Kit Parity & kit.css Alignment", () => {
  it("renders aligned kit.css component classes and auto-escapes untrusted inputs", () => {
    const page = Kit.container({
      maxWidth: "48rem",
      signals: "{x: 1}",
      body: Kit.stack(
        "1rem",
        html`${Kit.pageHeader({
          title: "Tasks <script>alert(1)</script>",
          subtitle: "Unified kit.css design system",
          badges: html`${Kit.badge("TypeScript", "info")}${Kit.badge("SQLite", "success")}${Kit.badge("High", "destructive")}`,
        })}
        ${Kit.breadcrumb([{ label: "Home", href: "/" }, { label: "Tasks" }])}
        ${Kit.tabs([{ label: "All", active: true, datastarOnClick: "@get('/all')" }, { label: "Done", href: "/done" }])}
        ${Kit.field({
          label: "Title",
          hint: "Short summary",
          control: Kit.input({ name: "title", bindSignal: "title", placeholder: "Add task" }),
        })}
        ${Kit.select({ name: "priority", options: [{ value: "high", label: "High", selected: true }] })}
        ${Kit.textarea({ name: "notes", value: "Some notes" })}
        ${Kit.checkbox({ name: "done", label: "Completed", checked: true })}
        ${Kit.progress(75, "Migration")}
        ${Kit.emptyState({ title: "Nothing here", description: "Create one to begin." })}
        ${Kit.dialog({ id: "confirm", title: "Confirm", body: html`<p>Proceed?</p>` })}
        ${Kit.pagination({ currentPage: 2, lastPage: 5, basePath: "/tasks" })}
        ${Kit.codeBlock("const x = 1 < 2;", "ts")}
        ${Kit.spinner("Working")}
        ${Kit.skeleton("1rem", "50%")}`,
      ),
    }).value;

    // Exact kit.css tokens matching Tarva Java
    assert.ok(page.includes("bg-tag-info text-tag-info-foreground"));
    assert.ok(page.includes("bg-tag-success text-tag-success-foreground"));
    assert.ok(page.includes("bg-tag-danger text-tag-danger-foreground"));
    assert.ok(page.includes(KitClasses.INPUT));
    // XSS escaped
    assert.ok(!page.includes("<script>alert(1)</script>"));
    assert.ok(page.includes("&lt;script&gt;alert(1)&lt;/script&gt;"));
    assert.ok(page.includes("const x = 1 &lt; 2;"));
    // Pagination links
    assert.ok(page.includes("/tasks?page=1"));
    assert.ok(page.includes("/tasks?page=3"));
  });

  it("renders Kit.dialog with native form[method=dialog] and zero inline on* event handlers (ViewCsp compliant)", () => {
    const dialogHtml = Kit.dialog({
      id: "delete-modal",
      title: "Delete Record",
      body: html`<p>Are you sure?</p>`,
      footer: Kit.button({ label: "Delete", variant: "destructive" }),
    }).value;

    assert.ok(dialogHtml.includes('<form method="dialog"'));
    assert.ok(dialogHtml.includes('type="submit"'));
    assert.ok(!/\bonclick\s*=/i.test(dialogHtml), "Kit.dialog must not contain inline onclick=");
    assert.ok(!/\bon[a-z]+\s*=/i.test(dialogHtml), "Kit.dialog must not contain any inline on*= handlers");
  });
});
