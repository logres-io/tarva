/** Branded safe HTML wrapper so `html` templates never double-escape trusted markup. */
export class SafeHtml {
  constructor(readonly value: string) {}
  toString(): string {
    return this.value;
  }
}

export function rawHtml(markup: string): SafeHtml {
  return new SafeHtml(markup);
}

export function escapeHtml(input: unknown): string {
  return String(input)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

export type HtmlPart =
  | SafeHtml
  | string
  | number
  | boolean
  | null
  | undefined
  | readonly HtmlPart[];

function renderPart(part: HtmlPart): string {
  if (part === null || part === undefined || part === false) return "";
  if (part instanceof SafeHtml) return part.value;
  if (Array.isArray(part)) return part.map(renderPart).join("");
  return escapeHtml(part);
}

/**
 * XSS-safe tagged HTML template literal. Every interpolated string is HTML-escaped
 * automatically unless explicitly wrapped in `SafeHtml` (returned by nested `html` calls).
 */
export function html(strings: TemplateStringsArray, ...values: HtmlPart[]): SafeHtml {
  let out = strings[0] ?? "";
  for (let i = 0; i < values.length; i++) {
    out += renderPart(values[i]);
    out += strings[i + 1] ?? "";
  }
  return new SafeHtml(out);
}

/** Joins truthy CSS class names cleanly. */
export function cx(...classes: ReadonlyArray<string | false | null | undefined>): string {
  return classes.filter((c): c is string => typeof c === "string" && c.trim().length > 0).join(" ");
}
