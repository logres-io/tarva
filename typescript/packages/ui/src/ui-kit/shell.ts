import type { BrandProps, FlashMessageProps, NavGroupProps } from "./props.js";
import { Classes } from "./classes.js";
import { t, url, type Attrs } from "./markup.js";

type Groups = readonly NavGroupProps[] | null | undefined;

const COOKIE_TAIL = ";path=/;max-age=31536000;samesite=lax";
const SCROLL_VAR = "--fc-nav-scroll";
const SCROLL_MAX = 100_000;

/** JSON that is also safe inside a `<script>` element. */
function js(text: string): string {
  return JSON.stringify(text).replace(
    /[<>&\u2028\u2029]/g,
    (c) => `\\u${c.charCodeAt(0).toString(16).padStart(4, "0")}`,
  );
}

/** The sidebar's sections: which is open, and how far it is scrolled, are remembered in cookies. */
export const Nav = {
  /** The cookie to pass as `navOpen`. */
  COOKIE: "fc_nav",
  /** The cookie to pass, through {@link Nav.scrollFromCookie}, as `navScroll`. */
  SCROLL_COOKIE: "fc_nav_scroll",
  SCROLL_INIT: `const o = parseInt(el.style.getPropertyValue('${SCROLL_VAR}')) || 0; el.style.removeProperty('${SCROLL_VAR}'); el.scrollTop = o; const c = el.querySelector('[aria-current="page"]'); const r = c && c.getClientRects().length ? c.getBoundingClientRect() : null; const n = el.getBoundingClientRect(); r && r.top < n.top && (el.scrollTop -= n.top - r.top + 8); r && r.bottom > n.bottom && (el.scrollTop += r.bottom - n.bottom + 8); true`,
  SCROLL_SAVE: `document.cookie = 'fc_nav_scroll=' + Math.round(el.scrollTop) + '${COOKIE_TAIL}'`,
  FLYOUT_BEFORE_TOGGLE:
    "const b = document.querySelector('[popovertarget=\"' + el.id + '\"]'); b && b.toggleAttribute('data-open', evt.newState === 'open'); evt.newState === 'open' && !!b && (el.style.left = (b.getBoundingClientRect().right + 10) + 'px', el.style.top = (b.getBoundingClientRect().top - 7) + 'px'); true",
  FLYOUT_TOGGLE:
    "evt.newState === 'open' && (el.style.top = Math.max(8, Math.min(parseFloat(el.style.top) || 8, document.documentElement.clientHeight - el.offsetHeight - 8)) + 'px'); true",
  isSection: (g: NavGroupProps): boolean => !!g.label,
  sections: (groups: Groups): readonly NavGroupProps[] => (groups ?? []).filter(Nav.isSection),
  key: (g: NavGroupProps): string =>
    (g.key || g.label || "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, ""),
  icon: (g: NavGroupProps): string => g.icon || "folder",
  sectionId: (key: string): string => `fc-nav-sec-${key}`,
  buttonId: (key: string): string => `fc-nav-btn-${key}`,
  flyoutId: (key: string): string => `fc-nav-fly-${key}`,
  hasCurrent: (g: NavGroupProps): boolean => (g.items ?? []).some((it) => it.current),
  /** The section of the current page, or the one the visitor left open, or the first. */
  initialOpen(groups: Groups, stored: string | null | undefined): string {
    const sections = Nav.sections(groups);
    const current = sections.find(Nav.hasCurrent);
    if (current) return Nav.key(current);
    if (stored === "-") return "";
    if (stored && sections.some((g) => Nav.key(g) === stored)) return stored;
    return sections[0] ? Nav.key(sections[0]) : "";
  },
  signalsJson: (groups: Groups, stored: string | null | undefined): string =>
    `{"navOpen":${js(Nav.initialOpen(groups, stored))}}`,
  toggleExpr: (key: string): string =>
    `$navOpen = $navOpen === ${js(key)} ? '' : ${js(key)}; document.cookie = 'fc_nav=' + ($navOpen || '-') + '${COOKIE_TAIL}'`,
  openExpr: (key: string): string => `$navOpen === ${js(key)}`,
  expandedExpr: (key: string): string => `$navOpen === ${js(key)} ? 'true' : 'false'`,
  scrollStyle: (offset: number): string | undefined =>
    offset > 0 ? `${SCROLL_VAR}: ${Math.min(offset, SCROLL_MAX)}px` : undefined,
  scrollFromCookie(value: string | null | undefined): number {
    const n = /^[+-]?[0-9]+$/.test(value ?? "") ? Number(value) : 0;
    return n < 0 || n > SCROLL_MAX ? 0 : n;
  },
};

export const AppShells = {
  COLLAPSE:
    "$sidebarCollapsed = !$sidebarCollapsed; document.cookie = 'fc_sidebar=' + ($sidebarCollapsed ? 'collapsed' : '') + ';path=/;max-age=31536000;samesite=lax'",
  MOBILE_OPEN: "$sidebarMobileOpen = true; setTimeout(() => document.getElementById('fc-sidebar-close').focus())",
  MOBILE_CLOSE: "$sidebarMobileOpen = false; document.getElementById('fc-topbar-menu').focus()",
  MOBILE_ESCAPE:
    "evt.key === 'Escape' && $sidebarMobileOpen && !document.querySelector('dialog[open], [popover]:popover-open') && ($sidebarMobileOpen = false, document.getElementById('fc-topbar-menu').focus())",
};

type MaybeBrand = BrandProps | null | undefined;

export const ShellBrand = {
  height: (b: MaybeBrand): number => (b?.logoHeight && b.logoHeight > 0 ? b.logoHeight : 32),
  hasImage: (b: MaybeBrand): boolean => !!(b?.logoUrl || b?.logoSvg),
  imageSrc: (b: BrandProps): string | undefined =>
    b.logoUrl ? url(b.logoUrl) : `data:image/svg+xml;base64,${Buffer.from(b.logoSvg ?? "", "utf8").toString("base64")}`,
  imageAlt: (b: BrandProps): string => b.name || "Logo",
  boltLabel: (b: MaybeBrand): string => b?.name || "FlowCatalyst",
  sidebarImageStyle: (b: BrandProps): string | undefined =>
    b.logoUrl ? `height: auto; max-height: ${ShellBrand.height(b)}px` : undefined,
};

const FLASH_ICONS: Record<string, string> = {
  success: "circle-check", info: "info", warn: "triangle-alert", error: "circle-x",
};

export const Flash = {
  FALLBACK_EXPR:
    "const t = evt.detail.type, s = evt.detail.argsRaw.status; const k = t === 'retrying' || t === 'retries-failed' ? 'offline' : t === 'error' && s !== '401' ? (s === '403' ? 'refused' : 'failed') : ''; k && !el.querySelector(':scope > [data-flash-fallback=' + k + ']') && el.append(el.querySelector(':scope > template[data-flash-template=' + k + ']').content.cloneNode(true))",
  kind: (kind: string | null | undefined): string =>
    Classes.oneOf(kind, "success", "flash kind", "success", "info", "warn", "error"),
  isAlert: (kind: string | null | undefined): boolean => ["warn", "error"].includes(Flash.kind(kind)),
  icon: (kind: string | null | undefined): string => FLASH_ICONS[Flash.kind(kind)]!,
  lifetime(kind: string | null | undefined, persistent = false): string {
    if (persistent || Flash.isAlert(kind)) return "";
    return Flash.kind(kind) === "info" ? "5s" : "3s";
  },
  /** What the page shows when a request is refused, fails, or cannot reach the server. */
  fallbacks: (): readonly { key: string; message: FlashMessageProps }[] =>
    (["refused", "failed", "offline"] as const).map((key) => ({
      key,
      message: {
        kind: key === "offline" ? "warn" : "error",
        summary: t(`kit.flash_fallback.${key}.summary`),
        detail: t(`kit.flash_fallback.${key}.detail`),
        attrs: { "data-flash-fallback": key },
      },
    })),
};

const SCHEME_TAIL = ";path=/;max-age=31536000;samesite=lax";

/** The visitor's choice of light, dark or system theme, kept in the `fc_theme` cookie. */
export const UiTheme = {
  THEME_COOKIE: "fc_theme",
  SCHEME_COOKIE: "fc_scheme",
  SIDEBAR_COOKIE: "fc_sidebar",
  choices: [
    {
      choice: "system",
      labelKey: "kit.theme.system",
      icon: "monitor",
      click: `$theme = 'system'; $dark = window.matchMedia('(prefers-color-scheme: dark)').matches; document.cookie = 'fc_theme=;path=/;max-age=0;samesite=lax'; document.cookie = 'fc_scheme=' + ($dark ? 'dark' : 'light') + '${SCHEME_TAIL}'`,
    },
    {
      choice: "light",
      labelKey: "kit.theme.light",
      icon: "sun",
      click: `$theme = 'light'; $dark = false; document.cookie = 'fc_theme=light${SCHEME_TAIL}'`,
    },
    {
      choice: "dark",
      labelKey: "kit.theme.dark",
      icon: "moon",
      click: `$theme = 'dark'; $dark = true; document.cookie = 'fc_theme=dark${SCHEME_TAIL}'`,
    },
  ],
  normalize: (choice: string | null | undefined): string =>
    choice === "light" || choice === "dark" ? choice : "system",
  /** For the `htmlAttrs` of a page: `dark` says how to draw it before any script runs. */
  htmlAttrs: (choice: string | null | undefined, dark: boolean): Attrs => ({
    "data-signals:theme": `'${UiTheme.normalize(choice)}'`,
    "data-signals:dark": String(dark),
    "data-class:dark": "$dark",
    "data-init": `const m = window.matchMedia('(prefers-color-scheme: dark)'); const sync = () => { if ($theme !== 'system') return; $dark = m.matches; document.cookie = 'fc_scheme=' + (m.matches ? 'dark' : 'light') + '${SCHEME_TAIL}' }; sync(); m.addEventListener('change', sync)`,
    ...(dark ? { class: "dark" } : {}),
  }),
  /** For the `htmlAttrs` of a page with an `appShell`, together with {@link UiTheme.htmlAttrs}. */
  shellHtmlAttrs: (collapsed: boolean): Attrs => ({
    "data-signals:sidebar-collapsed": String(collapsed),
    "data-class:fc-collapsed": "$sidebarCollapsed",
    "data-signals:sidebar-mobile-open": "false",
    "data-class:fc-mobile-open": "$sidebarMobileOpen",
    ...(collapsed ? { class: "fc-collapsed" } : {}),
  }),
};
