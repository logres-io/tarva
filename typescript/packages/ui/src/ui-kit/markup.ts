import { AsyncLocalStorage } from "node:async_hooks";
import { UiAssets } from "../assets.js";
import { SafeHtml, escapeHtml, rawHtml, type HtmlPart } from "../html.js";
import { Messages } from "../i18n.js";

/** Extra attributes: a name with its value, `true` for a bare attribute, `false` or `null` for none. */
export type Attrs = Readonly<Record<string, unknown>>;

const ID = /^[A-Za-z][A-Za-z0-9_-]*$/;
const SIGNAL = /^[A-Za-z][A-Za-z0-9]*$/;
const PATH = /^\/[A-Za-z0-9/_-]*$/;
const ATTR_NAME = /^[A-Za-z_][A-Za-z0-9_.:-]*$/;
const URL_ATTRS = new Set(["href", "action", "formaction", "src", "xlink:href"]);

/** Where a link with a scheme that is not allowed, such as `javascript:`, goes instead. */
export const BLOCKED_URL = "about:invalid#blocked";
export const CLOSE_DIALOG = "el.closest('dialog').close()";
export const LIGHT_DISMISS = "evt.target === el && el.close()";
export const SUBMIT_FORM = "@post(el.action, {contentType: 'form', retryMaxCount: 0})";
export const SUBMIT_CONFIRM = `${SUBMIT_FORM}; el.closest('dialog').close()`;
export const POPOVER_ANCHOR =
  "evt.newState === 'open' && (el.style.top = (el.previousElementSibling.getBoundingClientRect().bottom + 6) + 'px'); evt.newState === 'open' && (el.style.left = Math.max(16, el.previousElementSibling.getBoundingClientRect().right - el.offsetWidth) + 'px')";
export const CLEAR_FILTERS =
  "const f = el.closest('form'); f.querySelectorAll('.fc-toolbar-search [name], .fc-filter-popover [name]').forEach(c => c.type === 'checkbox' || c.type === 'radio' ? c.checked = false : c.value = ''); f.querySelectorAll('.fc-filter-popover details[data-placeholder]').forEach(d => d.querySelector('.fc-multiselect-summary').textContent = d.dataset.placeholder); f.querySelector('.fc-toolbar-search input')?.focus(); f.requestSubmit()";
export const CLOSE_MENU = "el.closest('[popover]').hidePopover()";
export const SUBMIT_ON_CHANGE = "el.form.requestSubmit()";
export const LOCALE_EXPR = "document.documentElement.lang || undefined";

export function nz(value: string | null | undefined): string | undefined {
  return value == null || value === "" ? undefined : value;
}

export function or(value: string | null | undefined, fallback: string): string {
  return nz(value) ?? fallback;
}

export function pos(n: number | null | undefined): number | undefined {
  return n && n > 0 ? n : undefined;
}

export function cx(...parts: readonly (string | null | undefined)[]): string {
  return parts.map((part) => part?.trim()).filter(Boolean).join(" ");
}

/** An element id. It goes into expressions as well as attributes, so anything else is refused. */
export function id(value: string | null | undefined): string {
  if (value == null || !ID.test(value)) {
    throw new TypeError("invalid element id (want [A-Za-z][A-Za-z0-9_-]*)");
  }
  return value;
}

export function signal(name: string | null | undefined): string {
  if (name == null || !SIGNAL.test(name)) {
    throw new TypeError("invalid signal name (want camelCase [A-Za-z][A-Za-z0-9]*)");
  }
  return name;
}

/** The signal's name in an attribute: `userName` is `user-name` there. */
export function signalAttr(name: string): string {
  return signal(name).replace(/([a-z0-9])([A-Z])/g, "$1-$2").toLowerCase();
}

export function path(value: string | null | undefined): string {
  if (value == null || !PATH.test(value) || value.startsWith("//")) {
    throw new TypeError("invalid path (want /[A-Za-z0-9/_-]*, not starting with //)");
  }
  return value;
}

/** The link itself, `about:invalid#blocked` for a scheme that could run code, or nothing if empty. */
export function url(value: string | null | undefined): string | undefined {
  if (value == null || value === "") return undefined;
  // Browsers ignore these characters, so `java\nscript:` is a scheme too.
  const compact = value.replace(/[\u0000-\u0020\u007f]/g, "");
  const colon = (compact.split(/[/?#]/, 1)[0] ?? "").indexOf(":");
  if (colon < 0) return value;
  return ["http", "https", "mailto", "tel"].includes(compact.slice(0, colon).toLowerCase()) ? value : BLOCKED_URL;
}

/** One attribute with the space before it; nothing for `null`, `undefined` and `false`. */
export function attr(name: string, value: unknown): SafeHtml {
  if (value == null || value === false) return rawHtml("");
  return rawHtml(value === true ? ` ${name}` : ` ${name}="${escapeHtml(value)}"`);
}

/** The caller's attributes. Inline event handlers are refused, and links are checked by {@link url}. */
export function attrs(values: Attrs | null | undefined): SafeHtml {
  let out = "";
  for (const [name, value] of Object.entries(values ?? {})) {
    if (!ATTR_NAME.test(name) || /^on/i.test(name)) {
      throw new TypeError(`attribute name refused: ${escapeHtml(name)}`);
    }
    out += attr(name, URL_ATTRS.has(name.toLowerCase()) && typeof value === "string" ? (url(value) ?? "") : value).value;
  }
  return rawHtml(out);
}

export function showModal(dialog: string): string {
  return `document.getElementById('${id(dialog)}').showModal()`;
}

/** For the button that opens a dialog: `UiKit.button({ attrs: openModal("rename") }, { body: "Rename" })`. */
export function openModal(dialog: string): Attrs {
  return { "data-on:click": showModal(dialog), "aria-haspopup": "dialog" };
}

/** Opens a `confirmDialog` for one row: it posts to the button's own `data-action`. */
export function openConfirm(dialog: string): string {
  return `const d = document.getElementById('${id(dialog)}'); d.querySelector('form').action = el.dataset.action; d.showModal()`;
}

export function openContextMenu(menu: string): Attrs {
  return {
    "data-on:contextmenu__prevent": `const m = document.getElementById('${id(menu)}'); const r = evt.target.getBoundingClientRect(); const x = evt.clientX || r.left; const y = evt.clientY || r.bottom; m.matches(':popover-open') || m.showPopover(); m.style.left = Math.max(8, Math.min(x, window.innerWidth - m.offsetWidth - 8)) + 'px'; m.style.top = Math.max(8, Math.min(y, window.innerHeight - m.offsetHeight - 8)) + 'px'; const f = m.querySelector('a, button'); f && f.focus()`,
  };
}

/** The slot, or nothing when it would render as nothing. */
export function filled(slot: HtmlPart): HtmlPart {
  const markup = slot instanceof SafeHtml ? slot.value : slot;
  return markup == null || markup === false || (typeof markup === "string" && markup.trim() === "") ? undefined : slot;
}

const SPRITE = new AsyncLocalStorage<string>();

export function iconHref(name: string): string {
  return `${SPRITE.getStore() ?? UiAssets.url("lucide-sprite.svg")}#i-${name}`;
}

/** Renders icons from another sprite file while `fn` runs. */
export function withSpriteUrl<T>(sprite: string, fn: () => T): T {
  return SPRITE.run(sprite, fn);
}

export function t(key: string, name?: string, value?: unknown): string {
  return Messages.current().t(key, name === undefined ? {} : { [name]: String(value ?? "") });
}

/** A message whose arguments are markup that is already safe. */
export function htmlMessage(key: string, args: Readonly<Record<string, string>>): SafeHtml {
  const marks = Object.fromEntries(Object.keys(args).map((name) => [name, `\0${name}\0`]));
  const parts = escapeHtml(Messages.current().t(key, marks)).split("\0");
  return rawHtml(parts.map((part, i) => (i % 2 === 1 ? args[part]! : part)).join(""));
}

export function locale(): string {
  return Messages.current().locale;
}

/** A JavaScript string literal. */
export function jsq(text: string): string {
  const escapes: Record<string, string> = {
    "\\": "\\\\", "'": "\\'", "\n": "\\n", "\r": "\\r", "\u2028": "\\u2028", "\u2029": "\\u2029",
  };
  return `'${text.replace(/[\\'\n\r\u2028\u2029]/g, (c) => escapes[c]!)}'`;
}

/** A message as a JavaScript expression, with `expr` in the place of its argument. */
export function jsMessage(key: string, arg: string, expr: string): string {
  const terms = Messages.current()
    .t(key, { [arg]: "\0" })
    .split("\0")
    .flatMap((part, i) => [...(i > 0 ? [expr] : []), ...(part === "" ? [] : [jsq(part)])]);
  return terms.length === 0 ? "''" : terms.join(" + ");
}
