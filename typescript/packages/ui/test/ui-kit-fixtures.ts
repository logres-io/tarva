import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { parseFragment, defaultTreeAdapter as tree, html as spec, type DefaultTreeAdapterTypes } from "parse5";
import { UiKit, html, rawHtml, type SafeHtml } from "@tarvajs/ui";

// The test cases of Tarva Java's kit. Its README has the format and the rules of the comparison.
const ROOT = fileURLToPath(new URL("../../../../java/tarva-ui/src/test/resources/ui-kit/fixtures/", import.meta.url));

type Node = DefaultTreeAdapterTypes.ChildNode;
type Element = DefaultTreeAdapterTypes.Element;

export interface Fixture {
  props?: Record<string, unknown>;
  slots?: Record<string, string>;
}

export const directories = readdirSync(ROOT, { withFileTypes: true })
  .filter((entry) => entry.isDirectory())
  .map((entry) => entry.name)
  .sort();

export const fixtures = directories.flatMap((component) =>
  readdirSync(ROOT + component)
    .filter((file) => file.endsWith(".json"))
    .sort()
    .map((file) => {
      const path = `${ROOT}${component}/${file}`;
      return {
        component,
        name: `${component}/${file.slice(0, -5)}`,
        fixture: JSON.parse(readFileSync(path, "utf8")) as Fixture,
        golden: readFileSync(path.replace(/\.json$/, ".html"), "utf8"),
      };
    }),
);

const CONTEXTS: Record<string, string> = {
  tr: "tbody", td: "tr", th: "tr", thead: "table", tbody: "table", tfoot: "table", caption: "table",
  colgroup: "table", col: "colgroup", option: "select", optgroup: "select",
};

export function parse(fragment: string): Node[] {
  const first = /^\s*(?:<!--[\s\S]*?-->\s*)*<([a-zA-Z][a-zA-Z0-9]*)/.exec(fragment)?.[1]?.toLowerCase() ?? "div";
  const context = tree.createElement(CONTEXTS[first] ?? "body", spec.NS.HTML, []);
  return parseFragment(context, fragment, {}).childNodes;
}

const collapse = (text: string): string => text.replace(/\s+/g, " ").trim();

function lines(node: Node, depth: number): string[] {
  const indent = "  ".repeat(depth);
  if (node.nodeName === "#comment") return [];
  if ("value" in node) return collapse(node.value) === "" ? [] : [indent + collapse(node.value)];
  if (!("tagName" in node)) return [];
  const attrs = node.attrs
    .map(({ prefix, name, value }) => [prefix ? `${prefix}:${name}` : name, collapse(value)] as const)
    .sort(([a], [b]) => (a < b ? -1 : 1))
    .map(([name, value]) => ` ${name}="${name === "style" ? value.replace(/;$/, "").trim() : value}"`);
  const children = "content" in node ? node.content.childNodes : node.childNodes;
  return [`${indent}<${node.tagName}${attrs.join("")}>`, ...children.flatMap((child) => lines(child, depth + 1))];
}

export function normalize(fragment: string): string {
  return parse(fragment).flatMap((node) => lines(node, 0)).join("\n");
}

export function elements(nodes: Node[] | string): Element[] {
  return (typeof nodes === "string" ? parse(nodes) : nodes).flatMap((node) => {
    if (!("tagName" in node)) return [];
    return [node, ...elements("content" in node ? node.content.childNodes : node.childNodes)];
  });
}

export function attribute(element: Element | undefined, name: string): string | undefined {
  return element?.attrs.find((attr) => attr.name === name)?.value;
}

/** Directories whose name is not that of the function in camel case. */
const NAMES: Record<string, string> = { switch: "switchControl" };
/** Components whose slots are named after their items. */
const PANELS: Record<string, string> = { tabs: "panels", "tab-list": "panels", accordion: "panels", timeline: "bodies" };
const DEFAULT_SLOT: Record<string, string> = { diagram: "source" };

export function functionName(component: string): string {
  return NAMES[component] ?? component.replace(/-(\w)/g, (_, c: string) => c.toUpperCase());
}

export function render(component: string, { props = {}, slots = {} }: Fixture): string {
  const fn = UiKit[functionName(component) as "badge"] as (props: unknown, slots: unknown) => SafeHtml;
  const given: Record<string, unknown> = { ...props };
  // These take a function, which JSON can't hold.
  for (const [name, mark] of [["search-select", "{value}"], ["calendar", "{date}"]] as const) {
    const href = given["href"];
    if (component === name && typeof href === "string") given["href"] = (v: string) => href.replace(mark, () => v);
  }
  const used = new Set<string>();
  const wrap = (values: [string, string][]): Record<string, SafeHtml> =>
    Object.fromEntries(values.map(([name, markup]) => [name, rawHtml(markup)]));
  let content: Record<string, unknown>;
  if (PANELS[component]) {
    content = { [PANELS[component]]: wrap(Object.entries(slots)) };
    const items = (props["tabs"] ?? props["items"] ?? []) as { value?: string }[];
    for (const item of items) if (item.value) used.add(item.value);
  } else {
    const named = Object.entries(slots).map(([name, markup]): [string, string] => [
      name === "default" ? (DEFAULT_SLOT[component] ?? "body") : name,
      markup,
    ]);
    content = new Proxy(wrap(named), { get: (target, name: string) => (used.add(name), target[name]) });
  }
  const out = UiKit.withSpriteUrl("/icons/lucide-sprite.svg", () => html`${fn(given, content)}`.value);
  for (const name of Object.keys(slots)) {
    const key = name === "default" && !PANELS[component] ? (DEFAULT_SLOT[component] ?? "body") : name;
    if (!used.has(key)) throw new Error(`${component} has no slot "${name}"`);
  }
  return out;
}
