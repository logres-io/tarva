import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { MessageBundle, Messages, UiKit, UiTheme, rawHtml, type SafeHtml } from "@tarvajs/ui";
import {
  attribute,
  directories,
  elements,
  fixtures,
  functionName,
  normalize,
  render,
  type Fixture,
} from "./ui-kit-fixtures.ts";

describe("UiKit renders what Tarva Java renders", () => {
  it("has a function for every component with test cases", () => {
    assert.ok(directories.length >= 90);
    assert.deepEqual(directories.filter((name) => !(functionName(name) in UiKit)), []);
  });

  // Java parses the Markdown itself. Here the HTML is the caller's: see the test below.
  for (const component of directories.filter((name) => name !== "markdown")) {
    it(component, () => {
      for (const { name, fixture, golden } of fixtures.filter((f) => f.component === component)) {
        assert.equal(normalize(render(component, fixture)), normalize(golden), name);
      }
    });
  }
});

const XSS = `<script>alert(1)</script>"'&<img src=x onerror=alert(2)>`;
const BLOCKED = "about:invalid#blocked";

/** Elements and attributes that only a payload could have added. */
function danger(markup: string): number {
  return elements(markup).filter(
    (el) =>
      el.tagName === "script" || el.tagName === "img" || el.attrs.some(({ name }) => /^on/.test(name) || name === "x"),
  ).length;
}

function strings(value: unknown, path: (string | number)[] = []): (string | number)[][] {
  if (typeof value === "string") return [path];
  if (value === null || typeof value !== "object") return [];
  return Object.entries(value).flatMap(([key, child]) => strings(child, [...path, key]));
}

describe("UiKit with hostile values", () => {
  it("refuses or escapes a payload in any prop of any component", () => {
    const payload = `"'></textarea></title></style></select><script>alert(1)</script><img src=x onerror=alert(2)><b x='`;
    let rendered = 0;
    let refused = 0;
    for (const { component, name, fixture } of fixtures) {
      const before = danger(render(component, fixture));
      for (const path of strings(fixture.props ?? {})) {
        const copy = structuredClone(fixture) as Fixture & { props: Record<string, unknown> };
        const last = path.at(-1)!;
        const parent = path.slice(0, -1).reduce<Record<string, unknown>>((at, key) => at[key] as never, copy.props);
        // The content of an item belongs to its value, which is about to change.
        if (last === "value" && copy.slots) delete copy.slots[String(parent[last])];
        parent[last] = payload;
        const where = `${name} ${path.join(".")}`;
        let out: string;
        try {
          out = render(component, copy);
        } catch (error) {
          assert.ok(error instanceof TypeError || error instanceof RangeError, `${where}: ${String(error)}`);
          refused++;
          continue;
        }
        assert.equal(danger(out), before, where);
        rendered++;
      }
    }
    assert.ok(rendered > 500, `${rendered} rendered`);
    assert.ok(refused > 50, `${refused} refused`);
  });

  it("escapes plain text in the content, and keeps markup that is marked as safe", () => {
    assert.equal(danger(UiKit.alert({ title: XSS, description: XSS }, { body: XSS }).value), 0);
    assert.match(UiKit.badge({}, { body: rawHtml("<b>ok</b>") }).value, /<b>ok<\/b>/);
    assert.match(UiKit.badge({}, { body: "<b>no</b>" }).value, /&lt;b&gt;no/);
  });

  it("blocks links with a scheme that can run code", () => {
    for (const href of ["javascript:alert(1)", "  JaVaScript:alert(1)", "jav\tascript:alert(1)", "vbscript:x", "data:text/html,x"]) {
      const link = elements(UiKit.button({ href }, { body: "x" }).value)[0];
      assert.equal(attribute(link, "href"), BLOCKED, href);
      assert.equal(attribute(elements(UiKit.button({ attrs: { href } }).value)[0], "href"), BLOCKED, href);
    }
    for (const href of ["/orders?x=1#a", "https://example.com/a:b", "mailto:a@b.c", "orders/a:b"]) {
      assert.equal(attribute(elements(UiKit.button({ href }).value)[0], "href"), href);
    }
  });

  it("shows a brand's SVG as an image, so its scripts can't run", () => {
    const logoSvg = `<svg xmlns="http://www.w3.org/2000/svg" onload="alert(1)"><script>alert(2)</script></svg>`;
    const shell = UiKit.appShell({ current: "/", user: { name: "A", email: "a@b.c", initials: "A" }, brand: { name: XSS, logoSvg } } as never).value;
    const images = elements(shell).filter((el) => el.tagName === "img");
    assert.equal(images.length, 2);
    for (const image of images) {
      const src = attribute(image, "src") ?? "";
      assert.equal(Buffer.from(src.replace("data:image/svg+xml;base64,", ""), "base64").toString(), logoSvg);
      assert.equal(attribute(image, "alt"), XSS);
    }
    assert.doesNotMatch(shell, /onload|<script/);
  });

  it("ignores content for a name that every object has", () => {
    const tabs = [{ value: "constructor", label: "C" }];
    assert.doesNotMatch(UiKit.tabs({ signal: "t", tabs }, { panels: {} }).value, /function|native code/);
  });
});

describe("UiKit refuses what it can't render safely", () => {
  const refused = (render: () => unknown, message: RegExp): void => assert.throws(render, { message });
  const evil = "x');alert(1)//";

  it("unknown variants", () => {
    refused(() => UiKit.badge({ variant: "<b>" as never }), /unknown badge variant: &lt;b&gt;/);
    refused(() => UiKit.button({ variant: "constructor" as never }), /unknown button variant/);
    refused(() => UiKit.avatar({ size: "xl" as never, fallback: "A" } as never), /unknown avatar size/);
    refused(() => UiKit.separator({ orientation: "diagonal" as never }), /unknown/);
    refused(() => UiKit.stepper({ orientation: "diagonal", steps: [] } as never), /unknown orientation/);
    refused(() => UiKit.timeline({ items: [{ title: "Created", tone: "purple" }] } as never), /unknown tone/);
  });

  it("ids, signals, paths and attribute names that could leave an expression", () => {
    refused(() => UiKit.dialog({ id: evil, title: "t" }), /invalid element id/);
    refused(() => UiKit.contextMenu({ id: evil }), /invalid element id/);
    refused(() => UiKit.commandPalette({ id: "cmd", signal: "cmd-query" }), /invalid signal name/);
    refused(() => UiKit.autocomplete({ id: "a", source: evil }), /invalid path/);
    refused(() => UiKit.openModal(evil), /invalid element id/);
    refused(() => UiKit.openContextMenu(evil), /invalid element id/);
    for (const name of ["onclick", "ONmouseover", "a b", 'a"=x']) {
      refused(() => UiKit.button({ attrs: { [name]: "x" } }), /attribute name refused/);
    }
  });

  it("a long run in an unknown state, with a negative count or a path to another site", () => {
    const run = { id: "run-1", title: "Export", state: "RUNNING", done: 0, total: 10 } as const;
    refused(() => UiKit.longRun({ ...run, state: "PAUSED" as never }), /unknown long-run state/);
    refused(() => UiKit.longRun({ ...run, done: -1 }), /must not be negative/);
    refused(() => UiKit.longRun({ ...run, cancelAction: "//evil.example/cancel" }), /invalid path/);
    const over = UiKit.longRun({ ...run, state: "SUCCEEDED", cancelAction: "/c", live: "/l" }).value;
    assert.doesNotMatch(over, /data-live-url|data-action/);
  });

  it("a tag input without a name, and a dialog without the page it links to", () => {
    refused(() => UiKit.tagInput({ id: "labels", name: "" }), /name is required/);
    refused(() => UiKit.permissionDeniedDialog({ id: "d", kind: "denied", message: "m" }), /homeUrl is required/);
    refused(() => UiKit.permissionDeniedDialog({ id: "d", kind: "session", message: "m" }), /loginUrl is required/);
    assert.equal(UiKit.permissionKindOf("Your session has expired"), "session");
    assert.equal(UiKit.permissionKindOf("Forbidden"), "denied");
  });

  it("numbers that are not plain decimals", () => {
    refused(() => UiKit.localNumber({ value: "1e5" }), /not a plain decimal/);
    refused(() => UiKit.localNumber({ value: "1.5\n" }), /not a plain decimal/);
    refused(() => UiKit.localMoney({ amount: "1", currency: "eur" }), /not a currency code/);
  });
});

describe("UiKit's calendar", () => {
  const calendar = (month: string | null, more: object = { name: "day" }): string =>
    UiKit.calendar({ id: "cal", month, ...more } as never).value;

  it("accepts only months, which a handler can check first", () => {
    for (const month of ["2026-12", "0001-01", "9999-12"]) {
      assert.ok(UiKit.validMonth(month));
      assert.match(calendar(month), /fc-calendar-day/);
    }
    for (const month of [null, "", "2026", "2026-00", "2026-13", "2026-1", "0000-01", "2026-12-01", "2026-12\n", '"><script>']) {
      assert.ok(!UiKit.validMonth(month), String(month));
      assert.throws(() => calendar(month), /invalid month/);
    }
  });

  it("moves between months, also across years", () => {
    assert.equal(UiKit.shiftMonth("2026-12", 1), "2027-01");
    assert.equal(UiKit.shiftMonth("2026-01", -1), "2025-12");
    assert.equal(UiKit.shiftMonth("2026-06", -30), "2023-12");
    assert.equal(UiKit.shiftMonth("0001-01", -1), undefined);
    assert.equal(UiKit.shiftMonth("9999-12", 1), undefined);
    assert.equal(UiKit.shiftMonth("2026-13", 1), undefined);
  });

  it("has the days of the month in as many weeks as they need", () => {
    const weeks = (markup: string): number => elements(markup).filter((el) => el.tagName === "tr").length - 1;
    const days = (markup: string): number => elements(markup).filter((el) => el.tagName === "input").length;
    assert.deepEqual([weeks(calendar("2027-02")), days(calendar("2027-02"))], [4, 28]);
    assert.deepEqual([weeks(calendar("2026-08")), days(calendar("2026-08"))], [6, 31]);
    assert.equal(weeks(calendar("2026-08", { name: "day", weekStart: "saturday" })), 5);
    assert.equal(days(calendar("2028-02")), 29);
    assert.equal(days(calendar("1900-02")), 28);
    assert.equal(days(calendar("0004-02")), 29);
  });

  it("links to its days when it is not a form field", () => {
    assert.throws(() => calendar("2026-12", {}), /href is required in link mode/);
    const links = calendar("2026-12", { href: (date: string) => `/day/${date}` });
    assert.match(links, /href="\/day\/2026-12-31"/);
    assert.doesNotMatch(links, /type="radio"/);
  });
});

describe("UiKit's charts", () => {
  const bar = (values: (number | null)[], more: object = {}): string =>
    UiKit.barChart({ title: "Orders", categories: values.map((_, i) => `c${i}`), series: [{ label: "s", values }], ...more } as never).value;

  it("refuse what they can't draw", () => {
    const series = Array.from({ length: 9 }, (_, i) => ({ label: `s${i}`, values: [1] }));
    assert.throws(() => bar([1], { series }), /at most 8 series/);
    assert.match(bar([1], { series: series.slice(0, 8) }), /fc-chart-s8/);
    assert.throws(() => bar([1], { categories: ["a", "b"] }), /has 1 values for 2 categories/);
    assert.throws(() => bar([1], { title: "" }), /title is required/);
    for (const value of [NaN, Infinity, 1.0000001e10, null]) {
      assert.throws(() => bar([value]), /must be finite/);
      assert.throws(() => UiKit.sparkline({ values: [1, value as number] }), /must be finite/);
    }
    for (const [width, height] of [[159, 200], [2001, 200], [480, 99], [-1, 200], [NaN, 1]]) {
      assert.throws(() => bar([1], { width, height }), /width must be 160 to 2000/);
    }
    assert.throws(() => bar([2, -0.5], { stacked: true }), /no negative value, got -0\.5/);
    assert.match(bar([2, -0.0004], { stacked: true }), /<td>0<\/td>/);
  });

  it("stay exact with the largest values", () => {
    const out = bar([1e10, -1e10], { width: 2000, height: 2000 });
    for (const label of ["-10B", "-5B", "0", "5B", "10B"]) assert.ok(out.includes(`>${label}<`), label);
    assert.match(out, /-10000000000/);
  });

  it("draw nothing for a sparkline without values", () => {
    assert.equal(UiKit.sparkline({ values: [] }).value.trim(), "");
  });
});

describe("UiKit's helpers", () => {
  it("read the tags that a form posted", () => {
    assert.deepEqual(UiKit.tagValues(["urgent", "cold, urgent ,  heavy load", "", " , "]), ["urgent", "cold", "heavy load"]);
    assert.deepEqual(UiKit.tagValues(["\u00a0cold\u202f,\u3000heavy\u2007", "\u001cx\u001c"]), ["cold", "heavy", "\u001cx\u001c"]);
    assert.deepEqual(UiKit.tagValues(undefined), []);
  });

  it("render the parts that a page replaces on their own", () => {
    const options = [{ value: "a", label: "Anna" }, { value: "b", label: "Ben" }];
    const select = { id: "who", name: "who", label: "Who", options, selected: ["b"] };
    assert.match(UiKit.multiSelectSummary(select).value, /Ben/);
    assert.match(UiKit.multiSelectOptions(select).value, /Anna/);
    assert.match(UiKit.treeItems({ nodes: [{ label: "Snacks", href: "/c/9" }] }).value.trim(), /^<li>[^]*<\/li>$/);
    const palette = { id: "cmd", signal: "cmdQuery", groups: [{ items: [{ label: "Orders", href: "/orders", keywords: "Sales" }] }] };
    const list = UiKit.commandPaletteList(palette).value;
    assert.match(list.trim(), /^<div id="cmd-list"/);
    assert.match(list, /data-filter-text="orders sales"/);
    assert.match(UiKit.formDialogError({ dialogId: "edit", message: XSS }).value, /&lt;script&gt;/);
    assert.match(UiKit.themeChoices({ current: "dark" }).value, /aria-pressed="true"[^>]*\$theme === &#39;dark&#39;/);
  });

  it("show how far a workflow is, and stop asking when it has ended", () => {
    const stages = [
      { key: "pay", label: "Pay", status: "done" },
      { key: "ship", label: XSS, status: "current" },
    ];
    const running = UiKit.workflowProgress({ id: "wf-1", state: "RUNNING", stages, live: "/wf/1" }).value;
    assert.match(running, /data-live-url="\/wf\/1"/);
    assert.equal(danger(running), 0);
    assert.doesNotMatch(UiKit.workflowProgress({ id: "wf-1", state: "COMPLETED", stages, live: "/wf/1" }).value, /data-live-url/);
    assert.throws(() => UiKit.workflowProgress({ id: "wf-1", state: "LOST" as never }), /unknown workflow state/);
  });

  it("use the messages and the icons of the code that is running", async () => {
    const german = new Messages("de", { "kit.dialog.close": "Schließen" }, {});
    const dialog = (): SafeHtml => UiKit.dialog({ id: "d", title: "t", closable: true });
    const [one, two] = await Promise.all([
      Messages.using(german, async () => (await Promise.resolve(), dialog().value)),
      Promise.resolve().then(() => dialog().value),
    ]);
    assert.match(one, /aria-label="Schließen"/);
    assert.match(two, /aria-label="Close"/);
    assert.match(UiKit.withSpriteUrl("/my.svg", () => UiKit.icon("x")).value, /href="\/my\.svg#i-x"/);
    assert.equal(Messages.current().locale, new MessageBundle().forLocale("en").locale);
  });

  it("put a value into a message as it is", () => {
    assert.equal(new Messages("en", { hi: "Hi {name}!" }, {}).t("hi", { name: "$& $1" }), "Hi $& $1!");
  });

  it("show Markdown as text unless the caller rendered it", () => {
    const source = "# Hi <script>";
    assert.match(UiKit.markdown({ source }).value, /<pre># Hi &lt;script&gt;<\/pre>/);
    assert.match(UiKit.markdown({ source }, { html: rawHtml("<h1>Hi</h1>") }).value, /<div class="fc-markdown"><h1>Hi<\/h1><\/div>/);
    assert.equal(UiKit.markdown({}).value.trim(), '<div class="fc-markdown"></div>');
  });

  it("draw the page in the visitor's theme before any script runs", () => {
    assert.equal(UiTheme.htmlAttrs("dark", true)["class"], "dark");
    assert.equal(UiTheme.htmlAttrs(XSS, false)["data-signals:theme"], "'system'");
    const page = UiKit.documentPage({ title: XSS, htmlAttrs: UiTheme.htmlAttrs("dark", true) }, { body: "hi" }).value;
    assert.match(page.trimStart(), /^<!doctype html>/i);
    assert.doesNotMatch(page, /<script>alert/);
    assert.match(page, /href="[^"]*kit\.css/);
  });
});
