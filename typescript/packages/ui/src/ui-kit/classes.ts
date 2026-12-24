import { escapeHtml } from "../html.js";
import { cx } from "./markup.js";

const BUTTON_BASE =
  "inline-flex shrink-0 items-center justify-center border text-sm font-medium whitespace-nowrap transition-colors outline-none select-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50";

const BUTTON_VARIANTS = {
  primary: "border-transparent bg-primary text-primary-foreground shadow-xs hover:bg-primary/90 active:bg-primary/80",
  secondary: "border-transparent bg-foreground/5 text-foreground shadow-xs hover:bg-foreground/10 active:bg-foreground/15",
  outline: "border-border text-foreground hover:bg-foreground/5 active:bg-foreground/10",
  ghost: "border-transparent text-foreground hover:bg-foreground/5 active:bg-foreground/10",
  destructive: "border-transparent bg-destructive text-destructive-foreground shadow-xs hover:bg-destructive/90 active:bg-destructive/80",
  text: "border-transparent text-primary hover:bg-primary/10 active:bg-primary/15",
  "destructive-outline": "border-destructive text-destructive hover:bg-destructive/5 active:bg-destructive/10",
  "success-outline": "border-success text-success hover:bg-success/5 active:bg-success/10",
};

const BUTTON_SIZES = {
  sm: "h-8 gap-1.5 rounded-md px-3",
  md: "h-9 gap-2 rounded-lg px-4",
  lg: "h-10 gap-2 rounded-lg px-5",
  icon: "size-9 rounded-lg",
};

const BADGE_VARIANTS = {
  primary: "border-transparent bg-tag-primary text-tag-primary-foreground",
  secondary: "border-transparent bg-foreground/5 text-foreground",
  outline: "border-border text-foreground",
  destructive: "border-transparent bg-tag-danger text-tag-danger-foreground",
  success: "border-transparent bg-tag-success text-tag-success-foreground",
  info: "border-transparent bg-tag-info text-tag-info-foreground",
  warn: "border-transparent bg-tag-warn text-tag-warn-foreground",
  "primary-solid": "border-transparent bg-primary text-primary-foreground",
  "destructive-solid": "border-transparent bg-destructive text-destructive-foreground",
  "success-solid": "border-transparent bg-success text-success-foreground",
  "info-solid": "border-transparent bg-info text-info-foreground",
  "warn-solid": "border-transparent bg-warning text-warning-foreground",
};

const ALERT_VARIANTS = {
  neutral: "border-border text-foreground",
  destructive: "border-destructive/50 text-destructive",
  warn: "border-warning/50 text-warning",
};

const TOGGLE_SIZES = {
  sm: "h-8 gap-1.5 rounded-md px-2",
  md: "h-9 gap-2 rounded-lg px-3",
  lg: "h-10 gap-2 rounded-lg px-4",
};

const FIELD_ORIENTATIONS = {
  vertical: "flex-col gap-2",
  horizontal: "flex-row items-center gap-3 [&>[data-slot=field-label]]:flex-1",
  responsive:
    "flex-col gap-2 @md/field-group:flex-row @md/field-group:items-start @md/field-group:gap-4 @md/field-group:[&>[data-slot=field-label]]:w-1/3 @md/field-group:[&>[data-slot=field-label]]:shrink-0",
};

export type UiButtonVariant = keyof typeof BUTTON_VARIANTS;
export type UiButtonSize = keyof typeof BUTTON_SIZES;
export type UiBadgeVariant = keyof typeof BADGE_VARIANTS;
export type UiAlertVariant = keyof typeof ALERT_VARIANTS;
export type UiToggleSize = keyof typeof TOGGLE_SIZES;
export type UiFieldOrientation = keyof typeof FIELD_ORIENTATIONS;

function pick(map: Readonly<Record<string, string>>, key: string | null | undefined, def: string, what: string): string {
  const name = key || def;
  if (!Object.hasOwn(map, name)) throw new TypeError(`unknown ${what}: ${escapeHtml(name)}`);
  return map[name]!;
}

export const Classes = {
  INPUT:
    "h-9 w-full min-w-0 rounded-lg border border-input bg-card px-3 text-sm transition-colors outline-none placeholder:text-muted-foreground file:mr-3 file:h-full file:border-0 file:bg-transparent file:text-sm file:font-medium focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 aria-invalid:border-destructive aria-invalid:focus-visible:ring-destructive focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50",
  TEXTAREA:
    "field-sizing-content min-h-16 w-full rounded-lg border border-input bg-card px-3 py-2 text-sm transition-colors outline-none placeholder:text-muted-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 aria-invalid:border-destructive aria-invalid:focus-visible:ring-destructive focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50",
  FIELD_DESC: "text-sm leading-relaxed text-muted-foreground [&_a]:underline [&_a]:underline-offset-4",
  TAB_LIST_TRIGGER:
    "inline-flex shrink-0 cursor-pointer items-center justify-center gap-2 rounded-md px-3 py-1.5 text-sm font-medium whitespace-nowrap transition-colors outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background text-muted-foreground hover:bg-foreground/5 hover:text-foreground aria-selected:bg-foreground/10 aria-selected:text-foreground aria-selected:hover:bg-foreground/10",
  button: (variant?: string | null, size?: string | null): string =>
    cx(BUTTON_BASE, pick(BUTTON_VARIANTS, variant, "primary", "button variant"), pick(BUTTON_SIZES, size, "md", "button size")),
  badgeVariant: (variant?: string | null): string => pick(BADGE_VARIANTS, variant, "primary", "badge variant"),
  alertVariant: (variant?: string | null): string => pick(ALERT_VARIANTS, variant, "neutral", "alert variant"),
  toggleSize: (size?: string | null): string => pick(TOGGLE_SIZES, size, "md", "toggle size"),
  fieldOrientation: (value?: string | null): string => pick(FIELD_ORIENTATIONS, value, "vertical", "field orientation"),
  /** The value, or `def` when there is none. Anything that is not allowed is refused. */
  oneOf(value: string | null | undefined, def: string, what: string, ...allowed: readonly string[]): string {
    if (value == null || value === "") return def;
    if (!allowed.includes(value)) throw new TypeError(`unknown ${what}: ${escapeHtml(value)}`);
    return value;
  },
};
