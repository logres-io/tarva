import { Current, ServiceKey } from "@tarvajs/core";
import { escapeHtml, rawHtml, type SafeHtml } from "./html.js";

export type CanonicalMode = "none" | "current_url" | "explicit";

const HEAD_REQUEST_ATTR = "tarva.head";
const VOID_TAGS = new Set(["meta", "link", "base"]);

function sanitizeTagName(name: string): string {
  const trimmed = name.trim().toLowerCase();
  if (!/^[a-z][a-z0-9-]*$/.test(trimmed)) {
    throw new Error(`Invalid HTML head tag name: '${name}'`);
  }
  return trimmed;
}

function sanitizeAttrName(name: string): string {
  const trimmed = name.trim();
  if (!/^[a-zA-Z_:][a-zA-Z0-9_.:-]*$/.test(trimmed)) {
    throw new Error(`Invalid HTML attribute name: '${name}'`);
  }
  return trimmed;
}

/**
 * Escapes a JSON string so it can be embedded safely inside `<script type="application/ld+json">`
 * without risking `</script>` breakout, HTML comment injection, or JS line-separator issues.
 */
export function escapeJsonForScript(value: unknown): string {
  const json = JSON.stringify(value);
  if (json === undefined) {
    return "null";
  }
  return json
    .replace(/</g, "\\u003c")
    .replace(/>/g, "\\u003e")
    .replace(/&/g, "\\u0026")
    .replace(/\u2028/g, "\\u2028")
    .replace(/\u2029/g, "\\u2029");
}

function hashTagKey(input: string): string {
  let hash = 0;
  for (let i = 0; i < input.length; i++) {
    hash = (Math.imul(31, hash) + input.charCodeAt(i)) | 0;
  }
  return (hash >>> 0).toString(16);
}

/** An extra `<meta>`, `<link>`, or other tag rendered in the document `<head>`. */
export class HeadTag {
  readonly tagName: string;
  readonly attributes: Readonly<Record<string, string>>;

  constructor(tagName: string, attributes: Record<string, string>) {
    this.tagName = sanitizeTagName(tagName);
    const copy: Record<string, string> = {};
    for (const [k, v] of Object.entries(attributes)) {
      copy[sanitizeAttrName(k)] = String(v);
    }
    this.attributes = Object.freeze(copy);
  }

  static meta(name: string, content: string): HeadTag {
    return new HeadTag("meta", { name, content });
  }

  static property(property: string, content: string): HeadTag {
    return new HeadTag("meta", { property, content });
  }

  static link(rel: string, href: string, extraAttrs?: Record<string, string>): HeadTag {
    return new HeadTag("link", { rel, href, ...(extraAttrs ?? {}) });
  }
}

export interface OpenGraphOptions {
  readonly type?: string;
  readonly title?: string;
  readonly description?: string;
  readonly image?: string;
  readonly url?: string;
  readonly siteName?: string;
}

export interface TwitterCardOptions {
  readonly card?: string;
  readonly site?: string;
  readonly title?: string;
  readonly description?: string;
  readonly image?: string;
  readonly creator?: string;
  readonly [key: string]: string | undefined;
}

export interface HeadOptions {
  readonly title?: string;
  readonly titleTemplate?: string;
  readonly description?: string;
  readonly canonical?: string;
  readonly canonicalMode?: CanonicalMode;
  readonly canonicalUrl?: string;
  readonly canonicalKeepQuery?: readonly string[];
  readonly robots?: string;
  readonly ogType?: string;
  readonly ogTitle?: string;
  readonly ogDescription?: string;
  readonly ogImage?: string;
  readonly ogUrl?: string;
  readonly siteName?: string;
  readonly twitterCard?: string;
  readonly twitterSite?: string;
  readonly extraTags?: readonly HeadTag[];
  readonly jsonLd?: readonly unknown[];
}

interface BuiltHeadEntry {
  readonly key: string;
  readonly element: string;
  readonly rest: string;
}

/**
 * Immutable, fluent HTML `<head>` metadata builder (`title`, `titleTemplate`, `description`,
 * `canonical`, `meta`, `property` / Open Graph, `twitter`, `link`, `jsonLd`) with strict XSS
 * escaping and `</script>` neutralization in JSON-LD.
 */
export class Head {
  readonly titleValue: string | undefined;
  readonly titleTemplateValue: string | undefined;
  readonly descriptionValue: string | undefined;
  readonly canonicalModeValue: CanonicalMode | undefined;
  readonly canonicalUrlValue: string | undefined;
  readonly canonicalKeepQueryValue: readonly string[];
  readonly robotsValue: string | undefined;
  readonly ogTypeValue: string | undefined;
  readonly ogTitleValue: string | undefined;
  readonly ogDescriptionValue: string | undefined;
  readonly ogImageValue: string | undefined;
  readonly ogUrlValue: string | undefined;
  readonly siteNameValue: string | undefined;
  readonly twitterCardValue: string | undefined;
  readonly twitterSiteValue: string | undefined;
  readonly extraTagsValue: readonly HeadTag[];
  readonly jsonLdValue: readonly unknown[];

  private static readonly EMPTY = new Head();

  constructor(options: HeadOptions = {}) {
    this.titleValue = options.title;
    this.titleTemplateValue = options.titleTemplate;
    this.descriptionValue = options.description;
    if (options.canonical !== undefined && options.canonicalMode === undefined) {
      this.canonicalModeValue = "explicit";
      this.canonicalUrlValue = options.canonical;
    } else {
      this.canonicalModeValue = options.canonicalMode;
      this.canonicalUrlValue = options.canonicalUrl ?? options.canonical;
    }
    this.canonicalKeepQueryValue = Object.freeze([...(options.canonicalKeepQuery ?? [])]);
    this.robotsValue = options.robots;
    this.ogTypeValue = options.ogType;
    this.ogTitleValue = options.ogTitle;
    this.ogDescriptionValue = options.ogDescription;
    this.ogImageValue = options.ogImage;
    this.ogUrlValue = options.ogUrl;
    this.siteNameValue = options.siteName;
    this.twitterCardValue = options.twitterCard;
    this.twitterSiteValue = options.twitterSite;
    this.extraTagsValue = Object.freeze([...(options.extraTags ?? [])]);
    this.jsonLdValue = Object.freeze([...(options.jsonLd ?? [])]);
  }

  static empty(): Head {
    return Head.EMPTY;
  }

  static create(options?: HeadOptions): Head {
    return options ? new Head(options) : Head.EMPTY;
  }

  static builder(): Head {
    return Head.EMPTY;
  }

  /** Merges `head` onto the current request's head metadata. */
  static merge(head: Head | HeadOptions): void {
    const incoming = head instanceof Head ? head : new Head(head);
    const existing = Current.requestAttribute<Head>(HEAD_REQUEST_ATTR);
    Current.setRequestAttribute(
      HEAD_REQUEST_ATTR,
      existing ? existing.combine(incoming) : incoming,
    );
  }

  /** Shortcut for setting/merging a page title onto the current request's head metadata. */
  static setTitle(title: string): void {
    Head.merge(Head.create().title(title));
  }

  /** Returns the merged head metadata for the current request (`HeadConfig` defaults + request merges). */
  static current(): Head {
    const defaults = HeadConfig.KEY.isBound() ? HeadConfig.KEY.get().defaults : Head.EMPTY;
    const reqHead = Current.requestAttribute<Head>(HEAD_REQUEST_ATTR);
    return reqHead ? defaults.combine(reqHead) : defaults;
  }

  /** Renders the current request's `<head>` tags as `SafeHtml`. */
  static render(titleOverride?: string): SafeHtml {
    return Head.current().tags(titleOverride);
  }

  /** Renders the current request's `<head>` tags as `SafeHtml`. */
  static tags(titleOverride?: string): SafeHtml {
    return Head.current().tags(titleOverride);
  }

  /** Returns individual `data-inertia`-keyed tag strings for Inertia's `head` prop. */
  static keyedTags(titleOverride?: string): string[] {
    return Head.current().keyedTags(titleOverride);
  }

  private clone(patch: Partial<HeadOptions>): Head {
    return new Head({
      title: "title" in patch ? patch.title : this.titleValue,
      titleTemplate: "titleTemplate" in patch ? patch.titleTemplate : this.titleTemplateValue,
      description: "description" in patch ? patch.description : this.descriptionValue,
      canonicalMode: "canonicalMode" in patch ? patch.canonicalMode : this.canonicalModeValue,
      canonicalUrl: "canonicalUrl" in patch ? patch.canonicalUrl : this.canonicalUrlValue,
      canonicalKeepQuery:
        "canonicalKeepQuery" in patch ? patch.canonicalKeepQuery : this.canonicalKeepQueryValue,
      robots: "robots" in patch ? patch.robots : this.robotsValue,
      ogType: "ogType" in patch ? patch.ogType : this.ogTypeValue,
      ogTitle: "ogTitle" in patch ? patch.ogTitle : this.ogTitleValue,
      ogDescription: "ogDescription" in patch ? patch.ogDescription : this.ogDescriptionValue,
      ogImage: "ogImage" in patch ? patch.ogImage : this.ogImageValue,
      ogUrl: "ogUrl" in patch ? patch.ogUrl : this.ogUrlValue,
      siteName: "siteName" in patch ? patch.siteName : this.siteNameValue,
      twitterCard: "twitterCard" in patch ? patch.twitterCard : this.twitterCardValue,
      twitterSite: "twitterSite" in patch ? patch.twitterSite : this.twitterSiteValue,
      extraTags: "extraTags" in patch ? patch.extraTags : this.extraTagsValue,
      jsonLd: "jsonLd" in patch ? patch.jsonLd : this.jsonLdValue,
    });
  }

  title(value: string): Head {
    return this.clone({ title: value });
  }

  titleTemplate(template: string): Head {
    return this.clone({ titleTemplate: template });
  }

  description(value: string): Head {
    return this.clone({ description: value });
  }

  canonical(url: string): Head {
    return this.canonicalUrl(url);
  }

  canonicalUrl(url: string): Head {
    return this.clone({
      canonicalMode: "explicit",
      canonicalUrl: url,
      canonicalKeepQuery: [],
    });
  }

  canonicalCurrentUrl(...keepQueryParams: string[]): Head {
    return this.clone({
      canonicalMode: "current_url",
      canonicalUrl: undefined,
      canonicalKeepQuery: keepQueryParams,
    });
  }

  noCanonical(): Head {
    return this.clone({
      canonicalMode: "none",
      canonicalUrl: undefined,
      canonicalKeepQuery: [],
    });
  }

  robots(value: string): Head {
    return this.clone({ robots: value });
  }

  ogType(value: string): Head {
    return this.clone({ ogType: value });
  }

  ogTitle(value: string): Head {
    return this.clone({ ogTitle: value });
  }

  ogDescription(value: string): Head {
    return this.clone({ ogDescription: value });
  }

  ogImage(value: string): Head {
    return this.clone({ ogImage: value });
  }

  ogUrl(value: string): Head {
    return this.clone({ ogUrl: value });
  }

  siteName(value: string): Head {
    return this.clone({ siteName: value });
  }

  openGraph(og: OpenGraphOptions): Head {
    return this.clone({
      ...(og.type !== undefined ? { ogType: og.type } : {}),
      ...(og.title !== undefined ? { ogTitle: og.title } : {}),
      ...(og.description !== undefined ? { ogDescription: og.description } : {}),
      ...(og.image !== undefined ? { ogImage: og.image } : {}),
      ...(og.url !== undefined ? { ogUrl: og.url } : {}),
      ...(og.siteName !== undefined ? { siteName: og.siteName } : {}),
    });
  }

  twitterCard(value: string): Head {
    return this.clone({ twitterCard: value });
  }

  twitterSite(value: string): Head {
    return this.clone({ twitterSite: value });
  }

  twitter(name: string, content: string): Head;
  twitter(options: TwitterCardOptions): Head;
  twitter(nameOrOptions: string | TwitterCardOptions, content?: string): Head {
    if (typeof nameOrOptions === "string") {
      const normalized = nameOrOptions.startsWith("twitter:")
        ? nameOrOptions.slice("twitter:".length)
        : nameOrOptions;
      const val = content ?? "";
      if (normalized === "card") return this.twitterCard(val);
      if (normalized === "site") return this.twitterSite(val);
      return this.meta(`twitter:${normalized}`, val);
    }

    let next: Head = this;
    for (const [k, v] of Object.entries(nameOrOptions)) {
      if (v === undefined) continue;
      next = next.twitter(k, v);
    }
    return next;
  }

  meta(name: string, content: string): Head {
    return this.tag(HeadTag.meta(name, content));
  }

  property(property: string, content: string): Head {
    return this.tag(HeadTag.property(property, content));
  }

  link(rel: string, href: string, extraAttrs?: Record<string, string>): Head {
    return this.tag(HeadTag.link(rel, href, extraAttrs));
  }

  tag(tag: HeadTag): Head {
    return this.clone({ extraTags: [...this.extraTagsValue, tag] });
  }

  jsonLd(structuredData: unknown): Head {
    return this.clone({ jsonLd: [...this.jsonLdValue, structuredData] });
  }

  /** Combines this head metadata with `override`: defined fields in `override` win, and lists append. */
  combine(override: Head): Head {
    return new Head({
      title: override.titleValue ?? this.titleValue,
      titleTemplate: override.titleTemplateValue ?? this.titleTemplateValue,
      description: override.descriptionValue ?? this.descriptionValue,
      canonicalMode: override.canonicalModeValue ?? this.canonicalModeValue,
      canonicalUrl:
        override.canonicalModeValue !== undefined
          ? override.canonicalUrlValue
          : (override.canonicalUrlValue ?? this.canonicalUrlValue),
      canonicalKeepQuery:
        override.canonicalModeValue !== undefined
          ? override.canonicalKeepQueryValue
          : this.canonicalKeepQueryValue,
      robots: override.robotsValue ?? this.robotsValue,
      ogType: override.ogTypeValue ?? this.ogTypeValue,
      ogTitle: override.ogTitleValue ?? this.ogTitleValue,
      ogDescription: override.ogDescriptionValue ?? this.ogDescriptionValue,
      ogImage: override.ogImageValue ?? this.ogImageValue,
      ogUrl: override.ogUrlValue ?? this.ogUrlValue,
      siteName: override.siteNameValue ?? this.siteNameValue,
      twitterCard: override.twitterCardValue ?? this.twitterCardValue,
      twitterSite: override.twitterSiteValue ?? this.twitterSiteValue,
      extraTags: [...this.extraTagsValue, ...override.extraTagsValue],
      jsonLd: [...this.jsonLdValue, ...override.jsonLdValue],
    });
  }

  build(): Head {
    return this;
  }

  isEmpty(): boolean {
    return (
      this.titleValue === undefined &&
      this.descriptionValue === undefined &&
      (this.canonicalModeValue === undefined || this.canonicalModeValue === "none") &&
      this.robotsValue === undefined &&
      this.ogTypeValue === undefined &&
      this.ogTitleValue === undefined &&
      this.ogDescriptionValue === undefined &&
      this.ogImageValue === undefined &&
      this.ogUrlValue === undefined &&
      this.siteNameValue === undefined &&
      this.twitterCardValue === undefined &&
      this.twitterSiteValue === undefined &&
      this.extraTagsValue.length === 0 &&
      this.jsonLdValue.length === 0
    );
  }

  /** Renders this `Head` instance into properly escaped `<head>` HTML markup (`SafeHtml`). */
  tags(titleOverride?: string): SafeHtml {
    const entries = this.buildEntries(titleOverride);
    if (entries.length === 0) {
      return rawHtml("");
    }
    return rawHtml(entries.map((e) => `<${e.element}${e.rest}`).join("\n"));
  }

  /**
   * Renders each tag individually with a `data-inertia="..."` key so Inertia's client can replace
   * server-managed head tags across SPA navigations.
   */
  keyedTags(titleOverride?: string): string[] {
    const entries = this.buildEntries(titleOverride);
    const seen = new Set<string>();
    const out: string[] = [];
    for (let i = 0; i < entries.length; i++) {
      const entry = entries[i]!;
      const key = seen.has(entry.key) ? `${entry.key}:${i}` : entry.key;
      seen.add(entry.key);
      out.push(`<${entry.element} data-inertia="${escapeHtml(key)}"${entry.rest}`);
    }
    return out;
  }

  private hasSocial(): boolean {
    return (
      this.ogTypeValue !== undefined ||
      this.ogTitleValue !== undefined ||
      this.ogDescriptionValue !== undefined ||
      this.ogImageValue !== undefined ||
      this.ogUrlValue !== undefined ||
      this.siteNameValue !== undefined ||
      this.twitterCardValue !== undefined
    );
  }

  private resolveCanonical(): string | undefined {
    const mode = this.canonicalModeValue;
    if (!mode || mode === "none") {
      return undefined;
    }
    const baseUrl = Current.hasApp()
      ? Current.app().config.string("APP_URL", "").replace(/\/+$/, "")
      : "";
    if (mode === "explicit") {
      const url = this.canonicalUrlValue;
      if (!url) return undefined;
      if (url.startsWith("http://") || url.startsWith("https://")) {
        return url;
      }
      if (baseUrl) {
        return url.startsWith("/") ? `${baseUrl}${url}` : `${baseUrl}/${url}`;
      }
      return url;
    }
    if (!Current.inRequest()) {
      return undefined;
    }
    const req = Current.request();
    const base = baseUrl ? `${baseUrl}${req.path}` : req.path;
    if (this.canonicalKeepQueryValue.length === 0) {
      return base;
    }
    const params: string[] = [];
    for (const keep of this.canonicalKeepQueryValue) {
      for (const v of req.queryAll(keep)) {
        params.push(`${encodeURIComponent(keep)}=${encodeURIComponent(v)}`);
      }
    }
    return params.length > 0 ? `${base}?${params.join("&")}` : base;
  }

  private buildEntries(titleOverride?: string): BuiltHeadEntry[] {
    const entries: BuiltHeadEntry[] = [];
    const pageTitle = titleOverride ?? this.titleValue;

    if (pageTitle !== undefined && pageTitle.length > 0) {
      let renderedTitle = pageTitle;
      if (this.titleTemplateValue !== undefined) {
        renderedTitle = this.titleTemplateValue.includes("%s")
          ? this.titleTemplateValue.replaceAll("%s", pageTitle)
          : pageTitle;
      }
      entries.push({
        key: "title",
        element: "title",
        rest: `>${escapeHtml(renderedTitle)}</title>`,
      });
    }

    if (this.descriptionValue) {
      entries.push(metaNameEntry("description", this.descriptionValue));
    }
    if (this.robotsValue) {
      entries.push(metaNameEntry("robots", this.robotsValue));
    }

    const canonical = this.resolveCanonical();
    if (canonical) {
      entries.push({
        key: "canonical",
        element: "link",
        rest: ` rel="canonical" href="${escapeHtml(canonical)}">`,
      });
    }

    const social = this.hasSocial();
    const ogTitle = this.ogTitleValue ?? pageTitle;
    const ogDesc = this.ogDescriptionValue ?? this.descriptionValue;
    const ogUrl = this.ogUrlValue ?? canonical;

    if (this.ogTypeValue) {
      entries.push(metaPropEntry("og:type", this.ogTypeValue));
    }
    if (this.siteNameValue) {
      entries.push(metaPropEntry("og:site_name", this.siteNameValue));
    }
    if (ogTitle && social) {
      entries.push(metaPropEntry("og:title", ogTitle));
    }
    if (ogDesc && social) {
      entries.push(metaPropEntry("og:description", ogDesc));
    }
    if (ogUrl && social) {
      entries.push(metaPropEntry("og:url", ogUrl));
    }
    if (this.ogImageValue) {
      entries.push(metaPropEntry("og:image", this.ogImageValue));
    }

    if (this.twitterCardValue) {
      entries.push(metaNameEntry("twitter:card", this.twitterCardValue));
    }
    if (this.twitterSiteValue) {
      entries.push(metaNameEntry("twitter:site", this.twitterSiteValue));
    }

    for (const tag of this.extraTagsValue) {
      let attrMarkup = "";
      let key = tag.tagName;
      let idx = 0;
      for (const [attrName, attrVal] of Object.entries(tag.attributes)) {
        attrMarkup += ` ${escapeHtml(attrName)}="${escapeHtml(attrVal)}"`;
        if (idx === 0 || tag.tagName !== "meta") {
          key += `:${attrVal}`;
        }
        idx++;
      }
      const closing = VOID_TAGS.has(tag.tagName) ? ">" : `></${tag.tagName}>`;
      entries.push({
        key,
        element: tag.tagName,
        rest: `${attrMarkup}${closing}`,
      });
    }

    for (const ld of this.jsonLdValue) {
      const json = escapeJsonForScript(ld);
      entries.push({
        key: `schema:${hashTagKey(json)}`,
        element: "script",
        rest: ` type="application/ld+json">${json}</script>`,
      });
    }

    return entries;
  }
}

function metaNameEntry(name: string, content: string): BuiltHeadEntry {
  return {
    key: name,
    element: "meta",
    rest: ` name="${escapeHtml(name)}" content="${escapeHtml(content)}">`,
  };
}

function metaPropEntry(property: string, content: string): BuiltHeadEntry {
  return {
    key: property,
    element: "meta",
    rest: ` property="${escapeHtml(property)}" content="${escapeHtml(content)}">`,
  };
}

/**
 * Application-wide defaults for `Head` metadata, bindable via
 * `Application.configure(...).withServices(HeadConfig.KEY, () => HeadConfig.of(...))`.
 */
export class HeadConfig {
  static readonly KEY = ServiceKey.create<HeadConfig>("head_config");

  constructor(
    readonly defaults: Head,
    private readonly errorHead?: (status: number) => Head | undefined,
  ) {}

  static of(
    defaults: Head | HeadOptions,
    errorHead?: (status: number) => Head | undefined,
  ): HeadConfig {
    return new HeadConfig(defaults instanceof Head ? defaults : new Head(defaults), errorHead);
  }

  forErrorStatus(status: number): Head | undefined {
    return this.errorHead ? this.errorHead(status) : undefined;
  }
}
