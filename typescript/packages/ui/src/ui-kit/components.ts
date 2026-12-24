import { UiAssets } from "../assets.js";
import { escapeHtml, html, rawHtml, type HtmlPart, type SafeHtml } from "../html.js";
import { Classes, type UiBadgeVariant } from "./classes.js";
import {
  CLOSE_DIALOG,
  LIGHT_DISMISS,
  SUBMIT_FORM,
  POPOVER_ANCHOR,
  CLOSE_MENU,
  SUBMIT_ON_CHANGE,
  LOCALE_EXPR,
  nz,
  or,
  pos,
  cx,
  id,
  signal,
  signalAttr,
  path,
  url,
  attr,
  openContextMenu,
  t,
  locale,
  jsq,
  attrs,
  filled,
  htmlMessage,
  iconHref,
  type Attrs,
} from "./markup.js";
import {
  AccordionModel,
  AppShellModel,
  AutocompleteModel,
  BarChartModel,
  type CalendarDay,
  CalendarModel,
  CardModel,
  CommandItemModel,
  CommandPaletteModel,
  ContextMenuModel,
  DirtyFormModel,
  DocumentModel,
  DrawerModel,
  FileUploadModel,
  FormDialogModel,
  LineChartModel,
  LocalMoneyModel,
  LocalNumberModel,
  LocalQuantityModel,
  LongRunModel,
  MultiSelectModel,
  NavGroupModel,
  NumberInputModel,
  PaginatorModel,
  PasswordInputModel,
  PermissionDeniedDialogModel,
  PickItemModel,
  PickListModel,
  RadioGroupModel,
  RowActionsModel,
  SearchSelectModel,
  SecretRefInputModel,
  SparklineModel,
  StepperModel,
  TabListModel,
  TableToolbarModel,
  TabsModel,
  TagInputModel,
  TimelineModel,
  TreeModel,
  TreeNodeModel,
  WorkflowProgressModel,
} from "./models.js";
import type {
  AccordionProps,
  AlertDialogProps,
  AlertProps,
  AppShellProps,
  AutocompleteOptionsProps,
  AutocompleteProps,
  AvatarProps,
  BadgeProps,
  BreadcrumbProps,
  ButtonProps,
  CalendarProps,
  CardProps,
  CheckboxProps,
  CodeBlockProps,
  CodeChipsProps,
  CodeEditorProps,
  CommandPaletteProps,
  ConfirmDialogProps,
  ContextMenuProps,
  ContextRegionProps,
  CursorPagerProps,
  DataTableProps,
  DateInputProps,
  DateRangeProps,
  DetailFieldProps,
  DiagramProps,
  DialogProps,
  DirtyFormProps,
  DocumentProps,
  DrawerProps,
  DropdownMenuProps,
  EmptyRowProps,
  EmptyStateProps,
  FieldGroupProps,
  FieldProps,
  FileUploadProps,
  FilterSelectProps,
  FlashBannerProps,
  FlashMessageProps,
  FlashStackProps,
  FormDialogProps,
  FormFieldProps,
  FormSectionProps,
  HoverCardProps,
  IconButtonProps,
  InputProps,
  JsonBlockProps,
  KbdProps,
  LabelProps,
  LegacyButtonProps,
  LocalMoneyProps,
  LocalNumberProps,
  LocalQuantityProps,
  LocalTimeProps,
  LongRunProps,
  MarkdownProps,
  MultiSelectProps,
  NavItemProps,
  NumberInputProps,
  PageHeaderProps,
  PaginationProps,
  PaginatorProps,
  PasswordInputProps,
  PermissionDeniedDialogProps,
  PickListProps,
  ProgressProps,
  RadioGroupProps,
  RowActionsProps,
  SearchInputProps,
  SearchSelectProps,
  SecretRefInputProps,
  SelectProps,
  SeparatorProps,
  SheetProps,
  SkeletonProps,
  SortableHeaderProps,
  SparklineProps,
  SpinnerProps,
  StepProps,
  StepperProps,
  SwitchProps,
  TDProps,
  THProps,
  TRProps,
  TabListProps,
  TableProps,
  TableToolbarProps,
  TableToolbarStateProps,
  TabsProps,
  TagInputProps,
  TagProps,
  TextareaProps,
  TimeInputProps,
  TimelineProps,
  ToggleGroupProps,
  TooltipProps,
  TreeNodeProps,
  TreeProps,
  WorkflowProgressProps,
} from "./props.js";
import { AppShells, Flash, Nav, ShellBrand, UiTheme } from "./shell.js";

// One function for each component. The markup is that of Tarva Java's templates, and the same test
// cases check both (`java/tarva-ui/src/test/resources/ui-kit/fixtures`), so change them together.

/** Content for the panels of a component, by the value of its item. */
export type Slots = Readonly<Record<string, HtmlPart>>;

function slot(slots: Slots | undefined, name: string | null | undefined): HtmlPart {
  return slots && name && Object.hasOwn(slots, name) ? slots[name] : undefined;
}

export function icon(name: string | null | undefined, className?: string | null, label?: string | null): SafeHtml {
  return html`<svg width="1em" height="1em"${attr("class", nz(className))}${attr("role", label != null ? "img" : undefined)}${attr("aria-label", label)}${attr("aria-hidden", label == null ? "true" : undefined)}><use${attr("href", url(iconHref(name ?? "")))}></use></svg>`;
}

export function accordion(props: AccordionProps | AccordionModel, { panels }: { panels?: Slots } = {}): SafeHtml {
  const p = props instanceof AccordionModel ? props : new AccordionModel(props);
  return html`<div${attr("class", cx("w-full", p.class))}>
${p.itemList.map((it) => html`<details class="group border-b border-border last:border-b-0 [interpolate-size:allow-keywords] [&::details-content]:h-0 [&::details-content]:overflow-hidden [&::details-content]:[transition:height_200ms_ease-out,content-visibility_200ms_allow-discrete] [&[open]::details-content]:h-auto"${attr("name", nz(p.name))}${attr("open", id(it.value) === p.open)}><summary class="flex w-full cursor-pointer list-none items-center justify-between gap-4 py-4 text-left text-sm font-medium outline-none transition-colors hover:text-muted-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background [&::-webkit-details-marker]:hidden">${it.title}${icon("chevron-down", "size-4 shrink-0 text-muted-foreground transition-transform duration-200 ease-out group-open:rotate-180")}</summary><div class="pb-4 text-sm text-muted-foreground">${slot(panels, it.value) != null ? slot(panels, it.value) : ""}</div></details>
`)}
</div>`;
}

export function alert(p: AlertProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<div${attr("id", nz(p.id))}${attr("class", cx("grid w-full grid-cols-[0_1fr] items-start gap-y-1 rounded-lg border bg-background px-4 py-3 text-sm has-[>svg]:grid-cols-[1rem_1fr] has-[>svg]:gap-x-3 [&>svg]:size-4 [&>svg]:translate-y-0.5", Classes.alertVariant(p.variant), p.class))}${attr("role", nz(p.role))}>
${nz(p.icon) != null ? icon(p.icon) : ""}
${nz(p.title) != null ? html`<p class="col-start-2 font-medium tracking-tight">${p.title}</p>` : ""}
${nz(p.description) != null ? html`<div class="col-start-2 text-sm text-muted-foreground">${p.description}</div>` : ""}
${body}
</div>`;
}

export function alertDialog(p: AlertDialogProps): SafeHtml {
  const confirm = Classes.oneOf(p.confirmVariant, "destructive", "alert dialog confirm variant", "destructive", "primary");
  const action = url(p.action);
  return html`<dialog role="alertdialog"${attr("id", id(p.id))}${attr("aria-labelledby", p.id + "-title")}${attr("aria-describedby", p.id + "-desc")}${attr("class", cx("fixed inset-0 z-50 size-full max-h-none max-w-none items-start justify-center overflow-y-auto bg-background/80 p-4 text-foreground backdrop-blur-sm open:flex opacity-0 open:opacity-100 starting:open:opacity-0 [transition:opacity_200ms_ease-out,display_200ms_allow-discrete]", p.class))}>
<div class="relative my-auto flex w-full max-w-lg flex-col gap-4 rounded-xl border border-border bg-card p-6 text-card-foreground shadow-sm scale-95 opacity-0 in-[[open]]:scale-100 in-[[open]]:opacity-100 starting:in-[[open]]:scale-95 starting:in-[[open]]:opacity-0 [transition:scale_200ms_ease-out,opacity_200ms_ease-out]">
<div class="flex flex-col gap-1.5">
<h2${attr("id", p.id + "-title")} class="text-lg leading-none font-semibold">${p.title}</h2>
<p${attr("id", p.id + "-desc")} class="text-sm text-muted-foreground">${p.message}</p>
</div>
${action != null ? html`<form method="post"${attr("action", action)}>${p.hiddenFields != null ? p.hiddenFields.map((h) => html`<input type="hidden"${attr("name", h.name)}${attr("value", h.value)}>`) : ""}<div class="flex flex-wrap items-center justify-end gap-2"><button${attr("class", Classes.button("ghost", "md"))} type="button" autofocus${attr("data-on:click", CLOSE_DIALOG)}>${or(p.cancelLabel, t("kit.dialog.cancel"))}</button><button${attr("class", Classes.button(confirm, "md"))} type="submit">${or(p.confirmLabel, t("kit.dialog.confirm"))}</button></div></form>` : html`<div class="flex flex-wrap items-center justify-end gap-2"><button${attr("class", Classes.button("ghost", "md"))} type="button" autofocus${attr("data-on:click", CLOSE_DIALOG)}>${or(p.cancelLabel, t("kit.dialog.cancel"))}</button><button${attr("class", Classes.button(confirm, "md"))} type="submit">${or(p.confirmLabel, t("kit.dialog.confirm"))}</button></div>`}
</div>
</dialog>`;
}

export function appShell(props: AppShellProps | AppShellModel, { body }: { body?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof AppShellModel ? props : new AppShellModel(props);
  const b = p.brand;
  return html`${appSidebar(p)}
${navFlyouts(p)}
${userMenu(p)}
<div class="fc-sidebar-backdrop" aria-hidden="true"${attr("data-on:click", AppShells.MOBILE_CLOSE)}${attr("data-on:keydown__window", AppShells.MOBILE_ESCAPE)}></div>
<div class="fc-main">
<header class="fc-topbar">
<button type="button" id="fc-topbar-menu" class="fc-topbar-menu"${attr("aria-label", t("kit.appshell.open_nav"))} aria-controls="fc-sidebar" aria-expanded="false" data-attr:aria-expanded="$sidebarMobileOpen ? 'true' : 'false'"${attr("data-on:click", AppShells.MOBILE_OPEN)}>${icon("menu", "size-[1.25rem]")}</button>
${b != null && ShellBrand.hasImage(b) ? html`<a${attr("href", url(p.logoHref))} class="fc-topbar-logo fc-topbar-logo-image"><img${attr("src", ShellBrand.imageSrc(b))}${attr("alt", ShellBrand.imageAlt(b))}></a>` : html`<a${attr("href", url(p.logoHref))} class="fc-topbar-logo">${logo({ label: ShellBrand.boltLabel(b) })}</a>`}
</header>
<main class="p-[24px]">${body}</main>
</div>`;
}

export function appSidebar(props: AppShellProps | AppShellModel): SafeHtml {
  const p = props instanceof AppShellModel ? props : new AppShellModel(props);
  const b = p.brand;
  const h = ShellBrand.height(b);
  const open = Nav.initialOpen(p.nav, p.navOpen);
  return html`<aside id="fc-sidebar" class="fc-sidebar">
<div class="fc-sidebar-header">
<a${attr("href", url(p.logoHref))} class="fc-sidebar-logo" style="height: ${h}px">${b != null && ShellBrand.hasImage(b) ? html`<img${attr("src", ShellBrand.imageSrc(b))}${attr("alt", ShellBrand.imageAlt(b))}${attr("style", ShellBrand.sidebarImageStyle(b))}>` : html`<span style="width: ${h}px; height: ${h}px">${logo({ label: ShellBrand.boltLabel(b) })}</span>`}</a>
<button type="button" id="fc-sidebar-close" class="fc-sidebar-close"${attr("aria-label", t("kit.appshell.close_nav"))}${attr("data-on:click", AppShells.MOBILE_CLOSE)}>${icon("x", "size-[1.25rem]")}</button>
<button type="button" class="fc-collapse-btn"${attr("aria-label", t("kit.appshell.collapse"))} aria-expanded="true" data-attr:aria-expanded="$sidebarCollapsed ? 'false' : 'true'"${attr("data-on:click", AppShells.COLLAPSE)}>${icon("chevron-left", "size-[1rem]")}</button>
</div>
<nav class="fc-sidebar-nav"${attr("aria-label", t("kit.appshell.main"))}${attr("data-signals", Nav.sections(p.nav).length === 0 ? undefined : Nav.signalsJson(p.nav, p.navOpen))}${attr("data-init", Nav.SCROLL_INIT)}${attr("data-on:click", Nav.SCROLL_SAVE)}${attr("data-on:scroll__debounce.100ms", Nav.SCROLL_SAVE)}${attr("style", Nav.scrollStyle(p.navScroll))}>
${p.nav != null ? (p.nav.map((g) => (!Nav.isSection(g) ? (g.items != null ? g.items.map((it) => navLink({ it, cls: "fc-nav-item" })) : "") : navSection({ g, open: Nav.key(g) === open })))) : ""}
</nav>
<div class="fc-sidebar-footer">
<button type="button" class="fc-user-trigger" popovertarget="fc-user-menu"${attr("aria-label", t("kit.appshell.account_menu"))}>
<span class="fc-avatar">${p.user?.initials}</span>
<span class="fc-user-text min-w-0 flex-1"><span class="fc-user-name">${p.user?.name}</span><span class="fc-user-email">${p.user?.email}</span></span>
${icon("chevron-up", "shrink-0 text-white/50 fc-user-text size-[11px]")}
</button>
</div>
</aside>`;
}

export function autocomplete(props: AutocompleteProps | AutocompleteModel): SafeHtml {
  const p = props instanceof AutocompleteModel ? props : new AutocompleteModel(props);
  return html`<input type="text"${attr("class", cx("h-9 w-full min-w-0 rounded-lg border border-input bg-card px-3 text-sm transition-colors outline-none placeholder:text-muted-foreground file:mr-3 file:h-full file:border-0 file:bg-transparent file:text-sm file:font-medium focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 aria-invalid:border-destructive aria-invalid:focus-visible:ring-destructive focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50", p.class))}${attr("id", id(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("placeholder", nz(p.placeholder))}${attr("list", AutocompleteModel.listId(p.id))} autocomplete="off"${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attr("data-on:input__debounce.300ms", !p.disabled && nz(p.source) != null ? p.searchExpr : undefined)}${attrs(p.attrs)}>
${autocompleteOptions({ id: AutocompleteModel.listId(p.id), options: p.options })}`;
}

export function autocompleteOptions(p: AutocompleteOptionsProps): SafeHtml {
  return html`<datalist${attr("id", id(p.id))}>${p.options != null ? p.options.map((o) => html`<option${attr("value", o.value)}>${o.label}</option>`) : ""}</datalist>`;
}

export function avatar(p: AvatarProps): SafeHtml {
  const size = Classes.oneOf(p.size, "md", "avatar size", "sm", "md", "lg");
  const src = url(p.src);
  return html`<span${attr("class", cx("relative flex shrink-0 overflow-hidden rounded-full", size === "sm" ? "size-8 text-xs" : size === "lg" ? "size-12 text-base" : "size-10 text-sm", p.class))}>${src != null ? html`<img${attr("src", src)}${attr("alt", or(p.alt, ""))} class="absolute inset-0 size-full object-cover">` : ""}<span class="flex size-full items-center justify-center bg-foreground/10 font-medium text-foreground select-none">${p.initials}</span></span>`;
}

export function badge(p: BadgeProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`${nz(p.href) != null ? html`<a${attr("href", url(p.href))}${attr("class", cx("inline-flex w-fit shrink-0 items-center justify-center gap-1 rounded-[var(--fc-radius-tag)] border px-2.5 py-0.5 text-xs font-semibold whitespace-nowrap", Classes.badgeVariant(p.variant), p.class))}${attrs(p.attrs)}>${body}</a>` : html`<span${attr("class", cx("inline-flex w-fit shrink-0 items-center justify-center gap-1 rounded-[var(--fc-radius-tag)] border px-2.5 py-0.5 text-xs font-semibold whitespace-nowrap", Classes.badgeVariant(p.variant), p.class))}${attrs(p.attrs)}>${body}</span>`}`;
}

export function breadcrumb(p: BreadcrumbProps): SafeHtml {
  return html`<nav${attr("aria-label", t("kit.breadcrumb.label"))}>
<ol class="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
${p.items.map((_, i) => html`${i > 0 ? html`<li aria-hidden="true">${icon("chevron-right", "size-3.5")}</li>` : ""}
<li class="inline-flex items-center gap-2">${nz(p.items[i]!.href) != null && i < p.items.length - 1 ? html`<a${attr("href", url(p.items[i]!.href))} class="transition-colors hover:text-foreground">${p.items[i]!.label}</a>` : html`<span aria-current="page" class="font-medium text-foreground">${p.items[i]!.label}</span>`}</li>
`)}
</ol>
</nav>`;
}

export function button(p: ButtonProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`${nz(p.href) != null ? (p.disabled ? html`<a${attr("class", cx(Classes.button(p.variant, p.size), "pointer-events-none opacity-50", p.class))} aria-disabled="true" tabindex="-1"${attrs(p.attrs)}>${nz(p.icon) != null ? icon(p.icon) : ""}${body}</a>` : html`<a${attr("href", url(p.href))}${attr("class", cx(Classes.button(p.variant, p.size), p.class))}${attrs(p.attrs)}>${nz(p.icon) != null ? icon(p.icon) : ""}${body}</a>`) : html`<button${attr("class", cx(Classes.button(p.variant, p.size), p.class))}${attr("type", or(p.type, "button"))}${attr("disabled", p.disabled)}${attrs(p.attrs)}>${nz(p.icon) != null ? icon(p.icon) : ""}${body}</button>`}`;
}

export function calendar(props: CalendarProps | CalendarModel): SafeHtml {
  const p = props instanceof CalendarModel ? props : new CalendarModel(props);
  const m = p.model;
  const form = p.form;
  return html`<div${attr("id", id(p.id))}${attr("class", cx("fc-calendar", p.class))} role="group"${attr("aria-labelledby", id(p.id) + "-caption")}>
<div class="fc-calendar-header">
${calendarNav({ href: p.prevHref, label: t("kit.calendar.previous"), icon: "chevron-left", attrs: p.navAttrs })}
<span${attr("id", id(p.id) + "-caption")} class="fc-calendar-caption" aria-live="polite">${m.caption}</span>
${calendarNav({ href: p.nextHref, label: t("kit.calendar.next"), icon: "chevron-right", attrs: p.navAttrs })}
</div>
<table class="fc-calendar-grid">
<thead><tr>${m.heads.map((h) => html`<th scope="col"${attr("abbr", h.longName)}>${h.shortName}</th>`)}</tr></thead>
<tbody>
${m.weeks.map((week) => html`<tr>${week.map((d) => html`<td>${d.day !== 0 ? (form ? html`<label${attr("class", d.classes)}><input type="radio" class="fc-calendar-radio"${attr("name", p.name)}${attr("value", d.date)}${attr("checked", d.selected)}${attr("disabled", d.disabled || p.disabled)}${attr("required", p.required)}${attrs(p.dayAttrs)}>${calendarDay({ d })}</label>` : d.disabled ? html`<span${attr("class", d.classes)} aria-disabled="true">${calendarDay({ d })}</span>` : html`<a${attr("class", d.classes)}${attr("href", url(p.dayHref(d.date)))}${attr("aria-current", d.selected ? "date" : undefined)}${attrs(p.dayAttrs)}>${calendarDay({ d })}</a>`) : ""}</td>`)}</tr>
`)}
</tbody>
</table>
</div>`;
}

export function calendarDay({ d }: { d: CalendarDay }): SafeHtml {
  return html`<span aria-hidden="true">${d.day}</span><span class="fc-sr-only">${d.name}</span>${d.marked ? html`<span class="fc-calendar-mark" aria-hidden="true"></span>` : ""}`;
}

export function calendarNav({ href, label, icon: name, attrs: extra }: { href?: string | null; label: string | null; icon: string | null; attrs?: Attrs | null }): SafeHtml {
  return html`${nz(href) != null ? html`<a class="fc-icon-btn"${attr("href", url(href))}${attr("aria-label", label)}${attrs(extra)}>${icon(name, "size-4")}</a>` : html`<button type="button" class="fc-icon-btn" aria-disabled="true"${attr("aria-label", label)}>${icon(name, "size-4")}</button>`}`;
}

export function card(props: CardProps | CardModel, slots: { body?: HtmlPart; footer?: HtmlPart } = {}): SafeHtml {
  const body = filled(slots.body);
  const footer = filled(slots.footer);
  const p = props instanceof CardModel ? props : new CardModel(props);
  const level = p.level;
  const hasTitle = nz(p.title) != null;
  const hasDesc = nz(p.description) != null;
  return html`<div${attr("class", cx("flex flex-col gap-5 rounded-xl border border-border bg-card py-6 text-card-foreground shadow-sm", p.class))}>
${hasTitle || hasDesc ? html`<div class="flex flex-col gap-1.5 px-6">${hasTitle ? (level === 1 ? html`<h1 class="text-base leading-none font-semibold">${p.title}</h1>` : level === 2 ? html`<h2 class="text-base leading-none font-semibold">${p.title}</h2>` : level === 3 ? html`<h3 class="text-base leading-none font-semibold">${p.title}</h3>` : level === 4 ? html`<h4 class="text-base leading-none font-semibold">${p.title}</h4>` : level === 5 ? html`<h5 class="text-base leading-none font-semibold">${p.title}</h5>` : html`<h6 class="text-base leading-none font-semibold">${p.title}</h6>`) : ""}${hasDesc ? html`<p class="text-sm text-muted-foreground">${p.description}</p>` : ""}</div>` : ""}
${body != null ? html`<div class="px-6">${body}</div>` : ""}
${footer != null ? html`<div class="flex items-center gap-2 px-6">${footer}</div>` : ""}
</div>`;
}

export function chart(p: BarChartModel | LineChartModel): SafeHtml {
  const title = p.chartTitle;
  const plot = p.plot;
  const series = p.seriesList;
  return html`<figure${attr("class", cx("fc-chart", p.class))}${attr("id", nz(p.id) == null ? undefined : id(p.id))}>
${!p.hideTitle ? html`<figcaption class="fc-chart-title">${title}</figcaption>` : ""}
${plot.empty ? html`<p class="fc-chart-empty">${t("kit.chart.empty")}</p>
` : html`
${series.length > 1 ? html`<ul class="fc-chart-legend">
${series.map((_, j) => html`<li><span${attr("class", "fc-chart-swatch fc-chart-s" + (j + 1))} aria-hidden="true"></span>${series[j]!.label}</li>
`)}
</ul>` : ""}
<svg class="fc-chart-plot"${attr("viewBox", "0 0 " + plot.w + " " + plot.h)} role="img"${attr("aria-label", title)}>
${plot.ticks.map((t) => html`<line${attr("class", t.zero ? "fc-chart-axis" : "fc-chart-grid")}${attr("x1", plot.x0)}${attr("x2", plot.x1)}${attr("y1", t.y)}${attr("y2", t.y)}></line><text class="fc-chart-tick" x="40"${attr("y", t.y)} text-anchor="end" dominant-baseline="middle">${t.label}</text>
`)}
${plot.labels.map((l) => html`<text class="fc-chart-label"${attr("x", l.x)}${attr("y", plot.labelY)} text-anchor="middle">${l.text}</text>
`)}
${plot.bars.map((b) => html`${b.d != null ? html`<path${attr("class", "fc-chart-bar fc-chart-s" + b.series)}${attr("d", b.d)}><title>${b.tip}</title></path>
` : html`<rect${attr("class", "fc-chart-bar fc-chart-s" + b.series)}${attr("x", b.x)}${attr("y", b.y)}${attr("width", b.w)}${attr("height", b.h)}><title>${b.tip}</title></rect>
`}
`)}
${plot.lines.map((l) => html`${l.area != null ? html`<polygon${attr("class", "fc-chart-area fc-chart-s" + l.series)}${attr("points", l.area)}></polygon>` : ""}
<polyline${attr("class", "fc-chart-line fc-chart-s" + l.series)}${attr("points", l.points)}></polyline>
${l.dots.map((d) => html`<g><circle class="fc-chart-hit"${attr("cx", d.x)}${attr("cy", d.y)} r="10"></circle><circle${attr("class", "fc-chart-dot fc-chart-s" + l.series)}${attr("cx", d.x)}${attr("cy", d.y)} r="4"></circle><title>${d.tip}</title></g>
`)}
`)}
</svg>
<details class="fc-chart-data">
<summary>${or(p.dataLabel, t("kit.chart.show_data"))}</summary>
<table>
<thead><tr><th scope="col">${or(p.categoryLabel, t("kit.chart.category"))}</th>${series.map((se) => html`<th scope="col">${or(se.label, t("kit.chart.value"))}</th>`)}</tr></thead>
<tbody>
${plot.rows.map((row) => html`<tr><th scope="row">${row[0]!}</th>${row.slice(1).map((v) => html`<td>${v}</td>`)}</tr>
`)}
</tbody>
</table>
</details>
`}
</figure>`;
}

export function checkbox(p: CheckboxProps): SafeHtml {
  return html`<span${attr("class", cx("peer relative inline-flex shrink-0 has-[:disabled]:opacity-50", p.class))}><input type="checkbox" class="peer size-4 shrink-0 appearance-none rounded-[4px] border border-input bg-background transition-colors outline-none checked:border-primary checked:bg-primary focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none"${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("checked", p.checked)}${attr("disabled", p.disabled)}${attrs(p.attrs)}>${icon("check", "pointer-events-none absolute inset-0 m-auto size-3.5 text-primary-foreground opacity-0 peer-checked:opacity-100")}</span>
${nz(p.label) != null ? html`<label class="flex items-center gap-2 text-sm leading-none font-medium select-none peer-disabled:pointer-events-none peer-disabled:opacity-50 peer-has-[:disabled]:pointer-events-none peer-has-[:disabled]:opacity-50 has-[+:disabled]:pointer-events-none has-[+:disabled]:opacity-50 has-[:disabled]:pointer-events-none has-[:disabled]:opacity-50"${attr("for", p.id)}>${p.label}</label>` : ""}`;
}

export function codeBlock(p: CodeBlockProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<pre${attr("id", nz(p.id) != null ? id(p.id) : undefined)}${attr("class", cx("fc-code-block", p.class))} tabindex="0"${attr("aria-label", p.label)}><code>${body}</code></pre>`;
}

export function codeChips(p: CodeChipsProps): SafeHtml {
  const segs = (p.code == null ? "" : p.code).split(":");
  const kinds = ["app", "subdomain", "aggregate", "event"];
  return html`<span${attr("class", cx("fc-code", p.class))}>${segs.map((_, i) => html`${i > 0 ? html`<span class="fc-code-sep">:</span>` : ""}<span${attr("class", "fc-code-seg " + kinds[Math.min(i, 3)])}${attrs(p.segmentAttrs != null && i < p.segmentAttrs.length ? p.segmentAttrs[i]! : undefined)}>${segs[i]}</span>`)}</span>`;
}

export function codeEditor(p: CodeEditorProps): SafeHtml {
  return html`<fc-code-editor${attr("class", cx("block", p.class))}${attr("language", nz(p.language))}${attr("readonly", p.readOnly)}><textarea${attr("class", cx(Classes.TEXTAREA, "font-mono"))}${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("aria-label", nz(p.label))}${attr("rows", pos(p.rows))}${attr("readonly", p.readOnly)} spellcheck="false"${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}>${p.value}</textarea></fc-code-editor>`;
}

export function commandItems(props: CommandPaletteProps | CommandPaletteModel, { items }: { items: readonly CommandItemModel[] }): SafeHtml {
  const p = props instanceof CommandPaletteModel ? props : new CommandPaletteModel(props);
  return html`${items.map((it) => html`${nz(it.href) != null ? html`<a${attr("href", url(it.href))} class="fc-command-item"${attr("data-filter-text", it.filterText)}${attr("data-show", p.itemShow)}${attrs(it.attrs)}>${nz(it.icon) != null ? icon(it.icon, "size-4") : ""}<span class="fc-command-label">${it.label}</span>${nz(it.hint) != null ? html`<span class="fc-command-hint">${it.hint}</span>` : ""}</a>
` : html`<button type="button" class="fc-command-item"${attr("data-filter-text", it.filterText)}${attr("data-show", p.itemShow)}${attrs(it.attrs)}>${nz(it.icon) != null ? icon(it.icon, "size-4") : ""}<span class="fc-command-label">${it.label}</span>${nz(it.hint) != null ? html`<span class="fc-command-hint">${it.hint}</span>` : ""}</button>
`}
`)}`;
}

export function commandPalette(props: CommandPaletteProps | CommandPaletteModel): SafeHtml {
  const p = props instanceof CommandPaletteModel ? props : new CommandPaletteModel(props);
  return html`<dialog${attr("id", id(p.id))} class="fc-command"${attr("aria-label", p.labelText)}${attrs(p.dialogAttrs)}${attr("data-on:keydown", CommandPaletteModel.KEY_EXPR)}${attr("data-on:click", CommandPaletteModel.CLICK_EXPR)}${attr("data-on:close", p.closeExpr)}>
<div class="fc-command-panel">
<div class="fc-command-search">${icon("search", "size-4")}<input type="search" class="fc-command-input"${attr("placeholder", p.placeholderText)}${attr("aria-label", p.placeholderText)} autofocus autocomplete="off"${attrs(p.bindAttrs)}${attrs(p.inputAttrs)}></div>
${commandPaletteList(p)}
</div>
</dialog>`;
}

export function commandPaletteList(props: CommandPaletteProps | CommandPaletteModel): SafeHtml {
  const p = props instanceof CommandPaletteModel ? props : new CommandPaletteModel(props);
  const groups = p.groupList;
  return html`<div${attr("id", id(p.id) + "-list")} class="fc-command-list">
${groups.map((g, i) => html`
${nz(g.label) != null ? html`<div role="group"${attr("aria-labelledby", p.groupId(i))}>
<p${attr("id", p.groupId(i))} class="fc-command-heading"${attr("data-show", p.groupShow)}>${g.label}</p>
${commandItems(p, { items: g.itemList })}
</div>
` : html`<div>
${commandItems(p, { items: g.itemList })}
</div>
`}
`)}
<p class="fc-command-empty" style="display: none"${attr("data-show", p.emptyShow)}>${p.emptyLabel}</p>
</div>`;
}

export function confirmDialog(p: ConfirmDialogProps): SafeHtml {
  const tone = Classes.oneOf(p.tone, "default", "confirm tone", "default", "danger", "warn");
  return html`<dialog${attr("id", id(p.id))} class="fc-dialog w-[28rem] max-w-[calc(100vw-2rem)]" closedby="any"${attr("aria-labelledby", p.id + "-title")}${attr("data-on:click", LIGHT_DISMISS)}>
<form method="post"${attr("action", url(p.action))}${attrs(p.formAttrs)}>
<div class="fc-dialog-header"><span${attr("id", p.id + "-title")}>${p.title}</span></div>
<div class="fc-dialog-body flex items-start gap-3 text-subtle-foreground">
${icon("triangle-alert", tone === "danger" ? "size-6 mt-0.5 shrink-0 text-red-600" : "size-6 mt-0.5 shrink-0 text-amber-600")}
<p>${p.message}</p>
</div>
${p.hidden != null ? p.hidden.map((h) => html`<input type="hidden"${attr("name", h.name)}${attr("value", h.value)}${attrs(h.attrs)}>`) : ""}
<div class="fc-dialog-footer">
<button type="button" class="fc-btn fc-btn-text" autofocus${attr("data-on:click", CLOSE_DIALOG)}>${t("kit.dialog.cancel")}</button>
<button type="submit"${attr("class", tone === "danger" ? "fc-btn fc-btn-danger" : tone === "warn" ? "fc-btn fc-btn-warn" : "fc-btn fc-btn-primary")}>${p.confirmLabel}</button>
</div>
</form>
</dialog>`;
}

export function contextMenu(props: ContextMenuProps | ContextMenuModel): SafeHtml {
  const p = props instanceof ContextMenuModel ? props : new ContextMenuModel(props);
  const items = p.itemList;
  return html`<div${attr("id", id(p.id))} popover class="fc-row-menu"${attr("role", nz(p.label) != null ? "group" : undefined)}${attr("aria-label", nz(p.label))}>
${items.map((a, i) => {
      const item = a.destructive ? "fc-menu-item danger" : "fc-menu-item";
      return html`
${p.separatorBefore(i) ? html`<div role="separator" class="fc-menu-separator"></div>` : ""}
${nz(a.disabledReason) != null ? html`<button type="button"${attr("class", item)} aria-disabled="true"${attr("aria-label", a.label)}${attr("aria-describedby", p.hintId(i))}>${icon(a.icon, "size-[1rem]")}<span>${a.label}<span${attr("id", p.hintId(i))} class="fc-menu-hint">${a.disabledReason}</span></span></button>
` : nz(a.href) != null ? html`<a${attr("href", url(a.href))}${attr("class", item)}${attr("data-on:click__capture", CLOSE_MENU)}${attrs(a.attrs)}>${icon(a.icon, "size-[1rem]")}<span>${a.label}</span></a>
` : html`<button type="button"${attr("class", item)}${attr("data-on:click__capture", CLOSE_MENU)}${attrs(a.attrs)}>${icon(a.icon, "size-[1rem]")}<span>${a.label}</span></button>
`}
`;
    })}
</div>`;
}

export function contextRegion(p: ContextRegionProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<div${attr("class", nz(p.class))}${attrs(openContextMenu(p.menu))}${attrs(p.attrs)}>${body}</div>`;
}

export function cursorPager(p: CursorPagerProps): SafeHtml {
  return html`<div${attr("id", nz(p.id))} class="fc-table-footer">
<span>${p.summary}</span>
<nav class="flex items-center gap-2"${attr("aria-label", t("kit.cursor_pager.label"))}>
${nz(p.newestHref) != null ? html`<a class="fc-btn fc-btn-outline fc-btn-sm"${attr("href", url(p.newestHref))}${attrs(p.linkAttrs)}>${icon("chevrons-left")} ${t("kit.cursor_pager.newest")}</a>` : html`<span class="fc-btn fc-btn-outline fc-btn-sm" aria-disabled="true">${icon("chevrons-left")} ${t("kit.cursor_pager.newest")}</span>`}
${nz(p.olderHref) != null ? html`<a class="fc-btn fc-btn-outline fc-btn-sm"${attr("href", url(p.olderHref))}${attrs(p.linkAttrs)}>${icon("chevron-right")} ${t("kit.cursor_pager.older")}</a>` : html`<span class="fc-btn fc-btn-outline fc-btn-sm" aria-disabled="true">${icon("chevron-right")} ${t("kit.cursor_pager.older")}</span>`}
</nav>
</div>`;
}

export function dataTable(p: DataTableProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<div${attr("id", nz(p.id))} class="w-full overflow-x-auto">
<table${attr("class", cx("w-full caption-bottom border-collapse text-sm", "[&_td]:py-[0.4rem] [&_td]:px-3 [&_th]:px-3"))}>
<thead${attr("class", cx("[&_tr]:border-b", "bg-subtle [&_th]:h-9 [&_th]:text-[12px] [&_th]:font-semibold [&_th]:text-muted-foreground"))}>
<tr class="border-b border-border transition-colors hover:bg-foreground/5 hover:bg-transparent">
${p.columns != null ? (p.columns.map((c) => (nz(c.href) != null ? sortableHeader({ label: c.label, href: c.href, direction: c.direction, class: c.class, linkAttrs: c.linkAttrs }) : html`<th${attr("class", cx("h-10 px-3 text-left align-middle font-medium whitespace-nowrap text-muted-foreground", c.class))} scope="col">${c.label}</th>`))) : ""}
</tr>
</thead>
<tbody${attr("id", nz(p.bodyId))}${attr("class", cx("[&_tr:last-child]:border-0", "[&_tr:nth-child(even)]:bg-subtle"))}>
${p.empty != null ? (emptyRow({ colspan: p.columns == null ? 0 : p.columns.length, empty: p.empty })) : body != null ? body : ""}
</tbody>
</table>
</div>`;
}

export function dateInput(p: DateInputProps): SafeHtml {
  return html`<input type="date"${attr("class", cx(Classes.INPUT, p.class))}${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("min", nz(p.min))}${attr("max", nz(p.max))}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}>`;
}

export function dateRange(p: DateRangeProps): SafeHtml {
  return html`<div${attr("id", id(p.id))} class="fc-form-field" role="group"${attr("aria-labelledby", p.id + "-label")}>
<span${attr("id", p.id + "-label")} class="fc-field-label">${p.label}</span>
<div class="flex items-center gap-2">
<input type="date"${attr("id", p.id + "-from")}${attr("name", or(p.fromName, "from"))} class="fc-input min-w-0 flex-1"${attr("aria-label", or(p.fromLabel, t("kit.date_range.from")))}${attr("value", nz(p.from))}${attr("max", nz(p.to))}${attr("data-on:focus", "el.max = document.getElementById('" + id(p.id + "-to") + "').value")}${attrs(p.attrs)}>
<span class="text-muted-foreground" aria-hidden="true">–</span>
<input type="date"${attr("id", p.id + "-to")}${attr("name", or(p.toName, "to"))} class="fc-input min-w-0 flex-1"${attr("aria-label", or(p.toLabel, t("kit.date_range.to")))}${attr("value", nz(p.to))}${attr("min", nz(p.from))}${attr("data-on:focus", "el.min = document.getElementById('" + id(p.id + "-from") + "').value")}${attrs(p.attrs)}>
</div>
</div>`;
}

export function detailField(p: DetailFieldProps, { body: given }: { body?: HtmlPart } = {}): SafeHtml {
  const body = filled(given);
  return html`<div${attr("class", p.span ? "fc-detail-field fc-span-2" : "fc-detail-field")}>
<span class="fc-field-label">${p.label}</span>
<div class="fc-detail-value">${nz(p.value) != null ? p.value : body != null ? body : html`—`}</div>
</div>`;
}

export function diagram(p: DiagramProps, { source }: { source?: HtmlPart } = {}): SafeHtml {
  return html`<fc-diagram${attr("class", cx("block", p.class))}${attr("data-bundle", url(p.bundle))}><div class="fc-diagram-view overflow-auto rounded-md border border-border bg-card p-4 [&_svg]:mx-auto [&_svg]:block [&_svg]:h-auto [&_svg]:max-w-full" role="img"${attr("aria-label", nz(p.label))} hidden data-ignore></div><details class="mt-3 text-sm"><summary class="cursor-pointer text-muted-foreground">${t("kit.diagram.source")}</summary><pre class="fc-code-block mt-2" tabindex="0"${attr("aria-label", t("kit.diagram.source_label", "label", p.label == null ? "" : p.label))}><code>${source}</code></pre></details></fc-diagram>`;
}

export function dialog(p: DialogProps, { body, footer }: { body?: HtmlPart; footer?: HtmlPart } = {}): SafeHtml {
  const dark = Classes.oneOf(p.mask, "frosted", "dialog mask", "frosted", "dark") === "dark";
  const w = Classes.oneOf(p.width, "default", "dialog width", "default", "narrow", "wide");
  return html`<dialog${attr("id", id(p.id))}${attr("role", nz(p.role))}${attr("aria-labelledby", p.id + "-title")}${attr("aria-describedby", nz(p.description) != null ? p.id + "-desc" : undefined)}${attr("data-on:click", p.persistent ? undefined : LIGHT_DISMISS)}${attr("class", dark ? cx("fixed inset-0 z-50 size-full max-h-none max-w-none items-start justify-center overflow-y-auto bg-background/80 p-4 text-foreground backdrop-blur-sm open:flex opacity-0 open:opacity-100 starting:open:opacity-0 [transition:opacity_200ms_ease-out,display_200ms_allow-discrete]", "[&]:w-screen [&]:bg-[rgb(15_23_42/0.4)] [&]:backdrop-blur-none backdrop:bg-transparent") : "fixed inset-0 z-50 size-full max-h-none max-w-none items-start justify-center overflow-y-auto bg-background/80 p-4 text-foreground backdrop-blur-sm open:flex opacity-0 open:opacity-100 starting:open:opacity-0 [transition:opacity_200ms_ease-out,display_200ms_allow-discrete]")}${attrs(p.attrs)}>
<div${attr("class", cx("relative my-auto flex w-full max-w-lg flex-col gap-4 rounded-xl border border-border bg-card p-6 text-card-foreground shadow-sm scale-95 opacity-0 in-[[open]]:scale-100 in-[[open]]:opacity-100 starting:in-[[open]]:scale-95 starting:in-[[open]]:opacity-0 [transition:scale_200ms_ease-out,opacity_200ms_ease-out]", w === "narrow" ? "[&]:max-w-[450px]" : w === "wide" ? "[&]:max-w-[700px]" : undefined))}>
<div class="flex flex-col gap-1.5">
<h2${attr("id", p.id + "-title")} class="text-lg leading-none font-semibold">${p.title}</h2>
${nz(p.description) != null ? html`<p${attr("id", p.id + "-desc")} class="text-sm text-muted-foreground">${p.description}</p>` : ""}
</div>
${p.closable ? html`<button type="button"${attr("class", cx(Classes.button("ghost", "icon"), "absolute top-3 right-3 [&]:size-8 [&]:rounded-full text-muted-foreground"))}${attr("aria-label", t("kit.dialog.close"))}${attr("data-on:click", CLOSE_DIALOG)}>${icon("x", "size-[1.1rem]")}</button>` : ""}
${body}
${footer != null ? html`<div class="flex flex-wrap items-center justify-end gap-2">${footer}</div>` : ""}
</div>
</dialog>`;
}

export function dirtyForm(props: DirtyFormProps | DirtyFormModel, { body }: { body?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof DirtyFormModel ? props : new DirtyFormModel(props);
  return html`<form${attr("id", id(p.id))}${attr("class", cx("flex flex-col gap-3", p.class))}${attrs(p.formAttrs)}>
${body}
<div class="flex gap-2">
<button type="submit"${attr("data-attr:disabled", "!" + p.dirty)} disabled${attr("class", Classes.button("primary", "md"))}>${or(p.saveLabel, t("kit.dirty_form.save"))}</button>
<button type="reset"${attr("data-show", p.dirty)} style="display: none"${attr("class", Classes.button("ghost", "md"))}>${or(p.discardLabel, t("kit.dirty_form.discard"))}</button>
</div>
</form>`;
}

export function documentPage(props: DocumentProps | DocumentModel, { body }: { body?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof DocumentModel ? props : new DocumentModel(props);
  return html`<!DOCTYPE html>
<html${attr("lang", or(p.lang, locale()))}${attrs(p.htmlAttrs)}>
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${p.title}</title>
<link rel="icon" href="data:,">
<link rel="stylesheet"${attr("href", or(p.cssUrl, UiAssets.url("kit.css")))}>
${(p.stylesheets ?? []).map((s) => html`<link rel="stylesheet"${attr("href", s)}>
`)}
<script type="module"${attr("src", or(p.jsUrl, UiAssets.url("datastar.js")))}></script>
${(p.scripts ?? []).map((s) => html`<script type="module"${attr("src", s)}></script>
`)}
</head>
<body${attr("data-on:datastar-fetch", p.sessionExpiredExpr)}>
${body}
</body>
</html>`;
}

export function drawer(props: DrawerProps | DrawerModel, { body, extras, footer }: { body?: HtmlPart; extras?: HtmlPart; footer?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof DrawerModel ? props : new DrawerModel(props);
  return html`<aside${attr("id", nz(p.id) != null ? id(p.id) : undefined)}${attr("class", cx("fc-drawer", p.size === "wide" ? "fc-drawer-wide" : p.size === "two-thirds" ? "fc-drawer-two-thirds" : undefined))} role="complementary"${attr("aria-label", p.label)} data-drawer style="display: none"${attr("data-show", p.showExpr)}${attr("data-on:keydown__window", p.escapeExpr)}>
${drawerContent(p, { body, extras, footer })}
</aside>`;
}

export function drawerContent(props: DrawerProps | DrawerModel, { body, extras, footer }: { body?: HtmlPart; extras?: HtmlPart; footer?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof DrawerModel ? props : new DrawerModel(props);
  return html`<button type="button" class="fc-icon-btn absolute top-[1.1rem] right-[1.1rem] z-10"${attr("aria-label", t("kit.dialog.close"))}${attr("data-on:click", p.closeExpr)}>${icon("x", "size-[1.2rem]")}</button>
<header class="fc-drawer-header pr-14">
<div class="fc-drawer-titles">
<div class="min-w-0">
${nz(p.titleSignal) != null ? html`<h2${attr("id", nz(p.id) != null ? id(p.id) + "-title" : undefined)}${attr("tabindex", nz(p.id) != null ? "-1" : undefined)} class="fc-drawer-title"${attr("data-text", "$" + signal(p.titleSignal))}></h2>` : html`<h2${attr("id", nz(p.id) != null ? id(p.id) + "-title" : undefined)}${attr("tabindex", nz(p.id) != null ? "-1" : undefined)} class="fc-drawer-title">${p.title}</h2>`}
${nz(p.subtitleSignal) != null ? html`<p class="fc-drawer-subtitle"${attr("data-text", "$" + signal(p.subtitleSignal))}></p>` : nz(p.subtitle) != null ? html`<p class="fc-drawer-subtitle">${p.subtitle}</p>` : ""}
</div>
${extras != null ? html`<div class="flex shrink-0 items-center gap-2">${extras}</div>` : ""}
</div>
</header>
<div${attr("id", nz(p.bodyId))} class="fc-drawer-body">${body}</div>
${footer != null ? html`<div class="fc-drawer-footer">${footer}</div>` : ""}`;
}

export function dropdownMenu(p: DropdownMenuProps, { trigger, items }: { trigger?: HtmlPart; items?: HtmlPart } = {}): SafeHtml {
  const align = Classes.oneOf(p.align, "left", "dropdown menu align", "left", "right");
  return html`<details${attr("id", id(p.id))}${attr("class", cx("group relative inline-block", p.class))} data-on:click__window="el.open && !el.contains(evt.target) && (el.open = false)" data-on:keydown__window="evt.key === 'Escape' && el.open && (el.open = false, el.querySelector('summary').focus())">
<summary class="cursor-pointer list-none [&::-webkit-details-marker]:hidden">${trigger}</summary>
<div${attr("class", "absolute z-50 min-w-40 rounded-lg border border-border bg-popover p-1 text-popover-foreground shadow-sm " + (align === "right" ? "top-full right-0 mt-1" : "top-full left-0 mt-1"))}>${items}</div>
</details>`;
}

export function emptyRow(p: EmptyRowProps): SafeHtml {
  return html`<tr><td${attr("colspan", p.colspan)}>${emptyState(p.empty)}</td></tr>`;
}

export function emptyState(p: EmptyStateProps): SafeHtml {
  return html`<div class="fc-empty"${attr("role", p.status ? "status" : undefined)}>
${icon(or(p.icon, "inbox"), "size-12")}
<span>${p.message}</span>
${nz(p.clearHref) != null ? html`<a${attr("href", url(p.clearHref))} class="fc-btn fc-btn-text-primary">${t("kit.empty_state.clear_filters")}</a>` : ""}
</div>`;
}

export function field(p: FieldProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  const errorId = nz(p.errorId) != null ? p.errorId : p.for + "-err";
  return html`<div role="group" data-slot="field"${attr("class", cx("group/field flex min-w-0", Classes.fieldOrientation(p.orientation), p.class))}${attrs(p.attrs)}>
${nz(p.label) != null ? html`<label${attr("class", cx("flex items-center gap-2 text-sm leading-none font-medium select-none peer-disabled:pointer-events-none peer-disabled:opacity-50 peer-has-[:disabled]:pointer-events-none peer-has-[:disabled]:opacity-50 has-[+:disabled]:pointer-events-none has-[+:disabled]:opacity-50 has-[:disabled]:pointer-events-none has-[:disabled]:opacity-50", "leading-snug group-has-[:disabled]/field:opacity-50 group-has-[[aria-invalid=true]]/field:text-destructive group-data-[invalid=true]/field:text-destructive"))}${attr("for", p.for)} data-slot="field-label">${p.label}${p.required ? html`<span class="text-destructive" aria-hidden="true">*</span>` : ""}</label>` : ""}
${body}
${nz(p.description) != null ? html`<p class="text-sm leading-relaxed text-muted-foreground [&_a]:underline [&_a]:underline-offset-4">${p.description}</p>` : ""}
${nz(p.error) != null ? html`<div${attr("id", errorId)} role="alert" class="text-sm text-destructive">${p.error}</div>` : ""}
</div>`;
}

export function fieldGroup(p: FieldGroupProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<div${attr("class", cx("@container/field-group flex flex-col gap-5", p.class))}>${body}</div>`;
}

export function fileUpload(props: FileUploadProps | FileUploadModel): SafeHtml {
  const p = props instanceof FileUploadModel ? props : new FileUploadModel(props);
  const check = p.maxBytes > 0;;
  return html`<div${attr("class", cx("fc-upload", p.class))}${attr("data-on:dragover__prevent", FileUploadModel.OVER_EXPR)}${attr("data-on:dragleave", FileUploadModel.LEAVE_EXPR)}${attr("data-on:drop__prevent", FileUploadModel.DROP_EXPR)}>
${icon("upload", "fc-upload-icon")}
<p class="fc-upload-title">${p.titleText}</p>
${nz(p.hint) != null ? html`<p${attr("id", id(p.id) + "-hint")} class="fc-upload-hint">${p.hint}</p>` : ""}
<input type="file"${attr("id", id(p.id))}${attr("name", nz(p.name))} class="fc-upload-input"${attr("accept", nz(p.accept))}${attr("multiple", p.multiple)}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", p.describedByIds)}${attr("data-max-bytes", check ? String(p.maxBytes) : undefined)}${attr("data-too-large", check ? t("kit.upload.too_large") : undefined)}${attr("data-on:change", check ? FileUploadModel.CHECK_EXPR : undefined)}${attrs(p.attrs)}>
</div>`;
}

export function filterSelect(p: FilterSelectProps): SafeHtml {
  return html`<div class="fc-form-field">
<label class="fc-field-label"${attr("for", "filter-" + p.name)}>${p.label}</label>
<select${attr("id", "filter-" + p.name)}${attr("name", p.name)} class="fc-select"${attr("data-on:change", p.autoSubmit ? SUBMIT_ON_CHANGE : undefined)}${attrs(p.attrs)}>
<option value="">${p.placeholder}</option>
${p.options != null ? p.options.map((o) => html`<option${attr("value", o.value)}${attr("selected", o.value === p.selected)}>${o.label}</option>`) : ""}
</select>
</div>`;
}

export function flashBanner(p: FlashBannerProps): SafeHtml {
  return html`<div${attr("role", or(p.role, "status"))}${attr("class", "fc-banner fc-banner-" + Classes.oneOf(p.kind, "success", "flash banner kind", "success", "error") + " mb-4")}${attr("data-init__delay.5s", p.autoDismiss ? "el.remove()" : undefined)}>${p.message}</div>`;
}

export function flashMessage(p: FlashMessageProps): SafeHtml {
  return html`<div${attr("class", "fc-flash fc-flash-" + Flash.kind(p.kind))}${attr("role", Flash.isAlert(p.kind) ? "alert" : undefined)}${attr("data-init__delay.3s", Flash.lifetime(p.kind, p.persistent) === "3s" ? "el.remove()" : undefined)}${attr("data-init__delay.5s", Flash.lifetime(p.kind, p.persistent) === "5s" ? "el.remove()" : undefined)}${attrs(p.attrs)}>
${icon(Flash.icon(p.kind), "fc-flash-icon")}
<div class="fc-flash-body"><span class="fc-flash-summary">${p.summary}</span>${nz(p.detail) != null ? html`<span class="fc-flash-detail">${p.detail}</span>` : ""}</div>
<button type="button" class="fc-flash-dismiss"${attr("aria-label", t("kit.flash.dismiss"))} data-on:click="el.parentElement.remove()">${icon("x", "size-[0.9rem]")}</button>
</div>`;
}

export function flashStack(p: FlashStackProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<div${attr("id", id(p.id))} class="fc-flash-stack" aria-live="polite"${attr("data-on:datastar-fetch", Flash.FALLBACK_EXPR)}>
${Flash.fallbacks().map((f) => html`<template${attr("data-flash-template", f.key)}>${flashMessage(f.message)}</template>
`)}
${body}
</div>`;
}

export function formDialog(props: FormDialogProps | FormDialogModel, { body }: { body?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof FormDialogModel ? props : new FormDialogModel(props);
  return html`${dialog({ id: p.id, title: p.title, description: p.description, width: p.width as DialogProps["width"], persistent: true, attrs: p.dialogAttrs }, { body: html`
<form${attr("id", FormDialogModel.formId(p.id))} method="post"${attr("action", url(p.action))} class="flex flex-col gap-4"${attr("data-signals", p.signalsExpr)}${attr("data-indicator", p.busyName)}${attr("data-init", "el.dataset.snapshot = " + FormDialogModel.SNAPSHOT)}${attr("data-on:input", p.dirtyExpr)}${attr("data-on:submit", SUBMIT_FORM)}${attr("data-attr:aria-busy", p.ariaBusyExpr)}>
${formDialogError({ dialogId: p.id, message: p.error })}
${p.hidden != null ? p.hidden.map((h) => html`<input type="hidden"${attr("name", h.name)}${attr("value", h.value)}${attrs(h.attrs)}>`) : ""}
${body}
</form>
<dialog${attr("id", p.id + "-discard")} role="alertdialog" class="fc-dialog w-[28rem] max-w-[calc(100vw-2rem)]"${attr("aria-labelledby", p.id + "-discard-title")}${attr("aria-describedby", p.id + "-discard-desc")}${attr("data-on:click", LIGHT_DISMISS)}>
<div class="fc-dialog-header"><span${attr("id", p.id + "-discard-title")}>${t("kit.form_dialog.discard_title")}</span></div>
<div class="fc-dialog-body flex items-start gap-3 text-subtle-foreground">
${icon("triangle-alert", "size-6 mt-0.5 shrink-0 text-red-600")}
<p${attr("id", p.id + "-discard-desc")}>${t("kit.form_dialog.discard_message")}</p>
</div>
<div class="fc-dialog-footer">
<button type="button" class="fc-btn fc-btn-text" autofocus${attr("data-on:click", CLOSE_DIALOG)}>${t("kit.form_dialog.keep_editing")}</button>
<button type="button" class="fc-btn fc-btn-danger"${attr("data-on:click", "el.closest('dialog').close(); document.getElementById('" + id(p.id) + "').close()")}>${t("kit.form_dialog.discard")}</button>
</div>
</dialog>
`, footer: html`
<button type="button"${attr("class", Classes.button("ghost", "md"))}${attr("data-attr:disabled", p.busy)}${attr("data-on:click", p.dismissExpr)}>${t("kit.dialog.cancel")}</button>
<button type="submit"${attr("form", FormDialogModel.formId(p.id))}${attr("class", Classes.button("primary", "md"))}${attr("disabled", p.requireChange)}${attr("data-attr:disabled", p.submitDisabledExpr)}>${p.submitLabel}</button>
` })}`;
}

export function formDialogError({ dialogId, message }: { dialogId: string; message?: string | null }): SafeHtml {
  return html`<div${attr("id", FormDialogModel.errorId(dialogId))}>${message ? alert({ variant: "destructive", role: "alert", icon: "circle-x", title: message }) : ""}</div>`;
}

export function formField(p: FormFieldProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<div${attr("class", p.span ? "fc-form-field fc-span-2" : "fc-form-field")}>
<label${attr("for", p.for)} class="fc-field-label">${p.label}${p.required ? html`<span class="fc-required">*</span>` : ""}</label>
${body}
${nz(p.error) != null ? html`<small${attr("id", p.for + "-msg")} class="fc-field-error">${p.error}</small>` : nz(p.help) != null ? html`<small class="fc-field-help">${p.help}</small>` : ""}
</div>`;
}

export function formSection(p: FormSectionProps, { body, actions }: { body?: HtmlPart; actions?: HtmlPart } = {}): SafeHtml {
  return html`<section${attr("class", cx("fc-form-section", p.danger ? "fc-danger-zone" : undefined, p.card ? "fc-card" : undefined))}>
<header class="fc-section-header">
<div><h3 class="fc-section-title">${p.title}</h3>${nz(p.description) != null ? html`<p class="fc-section-description">${p.description}</p>` : ""}</div>
${actions}
</header>
<div class="fc-section-body">${body}</div>
</section>`;
}

export function hoverCard(p: HoverCardProps, { trigger, body }: { trigger?: HtmlPart; body?: HtmlPart } = {}): SafeHtml {
  return html`<span${attr("class", cx("group relative inline-flex", p.class))}>${trigger}<span${attr("id", id(p.id))} class="flex flex-col gap-2 invisible absolute top-full left-0 z-50 mt-2 w-64 rounded-lg border border-border bg-popover p-4 text-popover-foreground opacity-0 shadow-sm [transition:opacity_150ms_ease-out_300ms,visibility_150ms_allow-discrete_300ms] group-hover:visible group-hover:opacity-100 group-focus-within:visible group-focus-within:opacity-100">${body}</span></span>`;
}

export function iconButton(p: IconButtonProps): SafeHtml {
  return html`<button${attr("type", or(p.type, "button"))}${attr("class", cx("fc-icon-btn", p.class))}${attr("aria-label", p.label)}${attrs(p.attrs)}>${icon(p.icon, "size-[1rem]")}</button>`;
}

export function input(p: InputProps): SafeHtml {
  return html`<input${attr("type", or(p.type, "text"))}${attr("class", cx("h-9 w-full min-w-0 rounded-lg border border-input bg-card px-3 text-sm transition-colors outline-none placeholder:text-muted-foreground file:mr-3 file:h-full file:border-0 file:bg-transparent file:text-sm file:font-medium focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 aria-invalid:border-destructive aria-invalid:focus-visible:ring-destructive focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50", p.class))}${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("placeholder", nz(p.placeholder))}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}>`;
}

export function jsonBlock(p: JsonBlockProps): SafeHtml {
  return html`<pre${attr("class", cx("fc-json", p.class))}${attrs(p.attrs)}>${JSON.stringify(p.value ?? null, undefined, 2)}</pre>`;
}

export function kbd(p: KbdProps): SafeHtml {
  const keys = p.keys == null ? [] : p.keys;
  return html`${keys.length === 1 ? html`<kbd${attr("class", cx("inline-flex h-5 w-fit min-w-5 shrink-0 items-center justify-center gap-1 rounded-sm border border-border bg-foreground/5 px-1.5 font-sans text-xs font-medium text-muted-foreground", p.class))}>${keys[0]!}</kbd>` : keys.length > 1 ? html`<span${attr("class", cx("inline-flex items-center gap-1 whitespace-nowrap", p.class))}>${keys.map((k) => html`<kbd class="inline-flex h-5 w-fit min-w-5 shrink-0 items-center justify-center gap-1 rounded-sm border border-border bg-foreground/5 px-1.5 font-sans text-xs font-medium text-muted-foreground">${k}</kbd>`)}</span>` : ""}`;
}

export function label(p: LabelProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<label${attr("class", cx("flex items-center gap-2 text-sm leading-none font-medium select-none peer-disabled:pointer-events-none peer-disabled:opacity-50 peer-has-[:disabled]:pointer-events-none peer-has-[:disabled]:opacity-50 has-[+:disabled]:pointer-events-none has-[+:disabled]:opacity-50 has-[:disabled]:pointer-events-none has-[:disabled]:opacity-50", p.class))}${attr("for", p.for)}${attrs(p.attrs)}>${body}</label>`;
}

export function legacyButton(p: LegacyButtonProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  const classes = cx("fc-btn fc-btn-" + Classes.oneOf(p.variant, "primary", "legacy button variant", "primary", "primary-outline", "secondary", "outline", "warn-outline", "danger-outline", "danger", "warn", "text", "text-primary", "link") + (p.small ? " fc-btn-sm" : "") + (p.block ? " fc-btn-block" : ""), p.class);
  return html`${nz(p.href) != null ? html`<a${attr("href", url(p.disabled ? undefined : p.href))}${attr("aria-disabled", p.disabled ? "true" : undefined)}${attr("class", classes)}${attrs(p.attrs)}>${nz(p.icon) != null ? icon(p.icon, "size-[1rem]") : ""}${body}</a>` : html`<button${attr("type", or(p.type, "button"))}${attr("class", classes)}${attr("disabled", p.disabled)}${attrs(p.attrs)}>${nz(p.icon) != null ? icon(p.icon, "size-[1rem]") : ""}${body}</button>`}`;
}

export function localMoney(props: LocalMoneyProps | LocalMoneyModel): SafeHtml {
  const p = props instanceof LocalMoneyModel ? props : new LocalMoneyModel(props);
  return html`${nz(p.amount) == null ? or(p.empty, "-") : html`<data${attr("value", p.amount)}${attr("data-currency", p.code)}${attr("data-init", p.expr)}><span data-ignore-morph>${p.amount + " " + p.currency}</span></data>`}`;
}

export function localNumber(props: LocalNumberProps | LocalNumberModel): SafeHtml {
  const p = props instanceof LocalNumberModel ? props : new LocalNumberModel(props);
  return html`${nz(p.value) == null ? or(p.empty, "-") : html`<data${attr("value", p.value)}${attr("data-init", p.expr)}><span data-ignore-morph>${p.value}</span></data>`}`;
}

export function localQuantity(props: LocalQuantityProps | LocalQuantityModel): SafeHtml {
  const p = props instanceof LocalQuantityModel ? props : new LocalQuantityModel(props);
  return html`${nz(p.value) == null ? or(p.empty, "-") : nz(p.unit) == null ? html`<data${attr("value", p.value)}${attr("data-init", p.expr)}><span data-ignore-morph>${p.value}</span></data>` : html`<data${attr("value", p.value)}${attr("data-unit", p.unit)}${attr("data-init", p.expr)}><span data-ignore-morph>${p.value}</span>${" " + p.unit}</data>`}`;
}

export function localTime(p: LocalTimeProps): SafeHtml {
  const at = p.at == null ? "" : `${new Date(p.at).toISOString().slice(0, 19)}Z`;
  return html`${p.at == null ? or(p.empty, "-") : html`<time${attr("datetime", at)}${attr("data-init", "el.firstElementChild.textContent = new Date('" + at + "')." + (p.dateOnly ? "toLocaleDateString" : "toLocaleString") + "(" + LOCALE_EXPR + ")")}><span data-ignore-morph>${p.dateOnly ? at.slice(0, 10) : `${at.slice(0, 19).replace("T", " ")} UTC`}</span></time>`}`;
}

export function logo({ label }: { label?: string | null } = {}): SafeHtml {
  return html`<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" width="100%" height="100%"${attr("aria-label", label)}><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.5" d="M13 10V3L4 14h7v7l9-11h-7z"></path></svg>`;
}

export function longRun(props: LongRunProps | LongRunModel): SafeHtml {
  const p = props instanceof LongRunModel ? props : new LongRunModel(props);
  const live = p.livePath;
  const cancel = p.cancelPath;
  const result = p.resultLink;
  const count = p.countText;
  return html`<div${attr("class", cx("fc-long-run", p.class))}${attr("id", id(p.id))}${attr("data-state", p.stateAttr)} role="group"${attr("aria-labelledby", p.titleId)}${attr("data-live-url", live)}${attr("data-init", p.liveInit)}>
<div class="fc-long-run-head"><span class="fc-long-run-title"${attr("id", p.titleId)}>${p.titleText}</span><span role="status">${tag({ severity: p.severity, label: p.stateText })}</span></div>
${p.active ? progress(p.bar) : ""}
${count != null ? html`<p class="fc-long-run-count">${count}</p>` : ""}
${p.checkedState === "RUNNING" && p.retrying ? html`<p class="fc-long-run-note">${t("kit.long_run.retrying")}</p>` : ""}
${p.active && p.cancelRequested ? html`<p class="fc-long-run-note">${t("kit.long_run.stopping")}</p>` : ""}
${p.checkedState === "FAILED" ? alert({ variant: "destructive", icon: "circle-x", title: t("kit.long_run.failed"), description: p.errorMessage }) : ""}
${result != null || cancel != null ? html`<div class="fc-long-run-actions">${result != null ? (button(p.resultButton, { body: (nz(p.resultName) != null ? p.resultName : t("kit.long_run.download")) })) : ""}${cancel != null ? button(p.cancelButton, { body: t("kit.long_run.cancel") }) : ""}</div>` : ""}
</div>`;
}

/**
 * Tarva's TypeScript packages have no Markdown parser. Pass `html` that your own parser made and a
 * sanitiser cleaned; without it the source is shown as plain text.
 */
export function markdown(p: MarkdownProps, { html: rendered }: { html?: SafeHtml } = {}): SafeHtml {
  return html`<div${attr("class", cx("fc-markdown", p.class))}>${rendered ?? (p.source ? html`<pre>${p.source}</pre>` : "")}</div>`;
}

export function multiSelect(props: MultiSelectProps | MultiSelectModel): SafeHtml {
  const p = props instanceof MultiSelectModel ? props : new MultiSelectModel(props);
  return html`<div${attr("id", id(p.id) + "-field")}${attr("class", cx("fc-form-field", p.class))}>
<span${attr("id", p.id + "-label")} class="fc-field-label">${p.label}</span>
<details class="fc-multiselect"${attrs(p.detailsAttrs)}>
<summary class="fc-select fc-multiselect-trigger"${attr("aria-labelledby", p.id + "-label " + p.id + "-summary")}>${multiSelectSummary(p)}</summary>
${p.search ? html`<div class="fc-multiselect-panel"${attrs(p.signalAttrs("data-signals"))}>
<input type="search" class="fc-input fc-multiselect-search"${attr("placeholder", t("kit.multiselect.search"))}${attr("aria-label", t("kit.multiselect.search_for", "label", p.label))} autocomplete="off"${attrs(p.signalAttrs("data-bind"))}>
${multiSelectOptions(p)}
</div>` : html`<div class="fc-multiselect-panel">${multiSelectOptions(p)}</div>`}
</details>
${p.chips ? html`<div${attr("id", id(p.id) + "-chips")} class="fc-multiselect-chips"${attr("data-on:click", MultiSelectModel.REMOVE_CHIP_EXPR)}>${p.chosen.map((o) => html`<span class="fc-multiselect-chip"${attr("data-value", o.value)}><span>${o.label}</span><button type="button" class="fc-multiselect-chip-remove"${attr("aria-label", t("kit.multiselect.remove", "label", o.label))}>&times;</button></span>`)}</div>` : ""}
</div>`;
}

export function multiSelectOptions(props: MultiSelectProps | MultiSelectModel): SafeHtml {
  const p = props instanceof MultiSelectModel ? props : new MultiSelectModel(props);
  return html`<div${attr("id", MultiSelectModel.optionsId(p.id))} class="fc-multiselect-options" role="group"${attr("aria-labelledby", p.id + "-label")}${attr("aria-describedby", nz(p.describedBy))}>
${p.options == null || p.options.length === 0 ? html`<p class="fc-multiselect-empty">${or(p.emptyText, t("kit.multiselect.no_options"))}</p>` : ""}
${p.options != null ? p.options.map((o) => html`<label class="fc-multiselect-option"${attrs(p.optionLabelAttrs(o))}><input type="checkbox"${attr("name", p.name)}${attr("value", o.value)}${attr("checked", p.selected != null && p.selected.includes(o.value))}${attrs(p.optionAttrs)}><span>${o.label}</span></label>`) : ""}
</div>`;
}

export function multiSelectSummary(props: MultiSelectProps | MultiSelectModel): SafeHtml {
  const p = props instanceof MultiSelectModel ? props : new MultiSelectModel(props);
  return html`<span${attr("id", MultiSelectModel.summaryId(p.id))} class="fc-multiselect-summary">${p.summary}</span>`;
}

export function navFlyouts(props: AppShellProps | AppShellModel): SafeHtml {
  const p = props instanceof AppShellModel ? props : new AppShellModel(props);
  return html`${Nav.sections(p.nav).map((g) => {
      const key = Nav.key(g);
      const name = Nav.icon(g);
      return html`<div${attr("id", Nav.flyoutId(key))} popover class="fc-nav-flyout" role="group"${attr("aria-label", g.label)}${attr("data-on:beforetoggle", Nav.FLYOUT_BEFORE_TOGGLE)}${attr("data-on:toggle", Nav.FLYOUT_TOGGLE)}>
<div class="fc-nav-flyout-head" aria-hidden="true">${icon(name, "fc-nav-icon")}<span class="fc-nav-label">${g.label}</span></div>
${g.items != null ? g.items.map((it) => navLink({ it, cls: "fc-nav-flyout-item" })) : ""}
</div>
`;
    })}`;
}

export function navLink({ it, cls }: { it: NavItemProps; cls: string | null }): SafeHtml {
  return html`<a${attr("href", url(it.href))}${attr("class", cls)}${attr("title", it.label)}${attr("aria-current", it.current ? "page" : undefined)}>${icon(it.icon, "fc-nav-icon")}<span class="fc-nav-label">${it.label}</span></a>`;
}

export function navSection({ g, open }: { g: NavGroupModel; open: boolean }): SafeHtml {
  const key = Nav.key(g);
  const name = Nav.icon(g);
  return html`<div${attr("class", Nav.hasCurrent(g) ? "fc-nav-section fc-nav-section-current" : "fc-nav-section")}>
<button type="button"${attr("id", Nav.buttonId(key))} class="fc-nav-section-btn"${attr("aria-controls", Nav.sectionId(key))}${attr("aria-expanded", open ? "true" : "false")}${attr("data-attr:aria-expanded", Nav.expandedExpr(key))}${attr("data-on:click", Nav.toggleExpr(key))}>${icon(name, "fc-nav-icon")}<span class="fc-nav-label">${g.label}</span>${icon("chevron-down", "fc-nav-chevron fc-nav-chevron-open")}${icon("chevron-right", "fc-nav-chevron fc-nav-chevron-closed")}</button>
<button type="button" class="fc-nav-rail-btn"${attr("popovertarget", Nav.flyoutId(key))}${attr("title", g.label)}>${icon(name, "fc-nav-icon")}<span class="fc-nav-label">${g.label}</span></button>
<div${attr("id", Nav.sectionId(key))} class="fc-nav-section-items" role="group"${attr("aria-labelledby", Nav.buttonId(key))}${attr("data-show", Nav.openExpr(key))}${attr("style", open ? undefined : "display: none")}>
${g.items != null ? g.items.map((it) => navLink({ it, cls: "fc-nav-item" })) : ""}
</div>
</div>`;
}

export function numberInput(props: NumberInputProps | NumberInputModel): SafeHtml {
  const p = props instanceof NumberInputModel ? props : new NumberInputModel(props);
  return html`<div${attr("class", cx("fc-number", p.class))}><button type="button" class="fc-number-step" tabindex="-1"${attr("aria-label", t("kit.number.decrease"))}${attr("disabled", p.disabled)}${attr("data-on:click", NumberInputModel.STEP_DOWN_EXPR)}>${icon("minus", "size-4")}</button><input type="number"${attr("class", Classes.INPUT + " fc-number-input")}${attr("id", id(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("min", nz(p.min))}${attr("max", nz(p.max))}${attr("step", nz(p.step))}${attr("placeholder", nz(p.placeholder))}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}><button type="button" class="fc-number-step" tabindex="-1"${attr("aria-label", t("kit.number.increase"))}${attr("disabled", p.disabled)}${attr("data-on:click", NumberInputModel.STEP_UP_EXPR)}>${icon("plus", "size-4")}</button></div>`;
}

export function pageHeader(p: PageHeaderProps, { actions }: { actions?: HtmlPart } = {}): SafeHtml {
  return html`<header class="fc-page-header">
<div><h1 class="fc-page-title">${p.title}</h1>${nz(p.subtitle) != null ? html`<p class="fc-page-subtitle">${p.subtitle}</p>` : ""}</div>
<div class="flex items-center gap-2">${actions}</div>
</header>`;
}

export function pagination(p: PaginationProps): SafeHtml {
  const ghost = Classes.button("ghost", "md");
  const ghostIcon = Classes.button("ghost", "icon");
  const current = Classes.button("outline", "icon") + (p.primaryCurrent ? " [&]:border-primary [&]:bg-primary [&]:text-primary-foreground" : "");
  return html`<nav${attr("aria-label", t("kit.pagination.label"))} class="@container mx-auto flex w-full justify-center">
<ul class="flex flex-row flex-wrap items-center justify-center gap-1">
<li>${nz(p.prevHref) != null ? html`<a${attr("href", url(p.prevHref))}${attr("class", ghost)}${attrs(p.linkAttrs)}>${icon("chevron-left")}<span class="sr-only @xs:not-sr-only">${t("kit.pagination.previous")}</span></a>` : html`<a aria-disabled="true"${attr("class", cx(ghost, "pointer-events-none opacity-50"))}>${icon("chevron-left")}<span class="sr-only @xs:not-sr-only">${t("kit.pagination.previous")}</span></a>`}</li>
${p.items != null ? (p.items.map((it) => html`<li>${it.ellipsis ? html`<span class="flex size-9 items-center justify-center text-muted-foreground">${icon("ellipsis", "size-4")}<span class="sr-only">${t("kit.pagination.more_pages")}</span></span>` : it.page === p.current ? html`<a${attr("href", url(it.href))} aria-current="page"${attr("class", current)}${attrs(p.linkAttrs)}>${it.page}</a>` : html`<a${attr("href", url(it.href))}${attr("class", ghostIcon)}${attrs(p.linkAttrs)}>${it.page}</a>`}</li>`)) : ""}
<li>${nz(p.nextHref) != null ? html`<a${attr("href", url(p.nextHref))}${attr("class", ghost)}${attrs(p.linkAttrs)}><span class="sr-only @xs:not-sr-only">${t("kit.pagination.next")}</span>${icon("chevron-right")}</a>` : html`<a aria-disabled="true"${attr("class", cx(ghost, "pointer-events-none opacity-50"))}><span class="sr-only @xs:not-sr-only">${t("kit.pagination.next")}</span>${icon("chevron-right")}</a>`}</li>
</ul>
</nav>`;
}

export function paginator(props: PaginatorProps | PaginatorModel): SafeHtml {
  const p = props instanceof PaginatorModel ? props : new PaginatorModel(props);
  return html`<nav${attr("id", nz(p.id))} class="fc-paginator"${attr("aria-label", t("kit.paginator.label"))}>
${p.currentPage > 1 ? html`<a class="fc-page-link"${attr("href", url(p.href(1)))}${attr("aria-label", t("kit.paginator.first"))}${attrs(p.linkAttrs)}>${icon("chevrons-left", "size-[1rem]")}</a>
<a class="fc-page-link"${attr("href", url(p.href(p.currentPage - 1)))}${attr("aria-label", t("kit.paginator.previous"))}${attrs(p.linkAttrs)}>${icon("chevron-left", "size-[1rem]")}</a>
` : html`<span class="fc-page-link" aria-disabled="true"${attr("aria-label", t("kit.paginator.first"))}>${icon("chevrons-left", "size-[1rem]")}</span>
<span class="fc-page-link" aria-disabled="true"${attr("aria-label", t("kit.paginator.previous"))}>${icon("chevron-left", "size-[1rem]")}</span>
`}
${p.window.map((n) => (n === p.currentPage ? html`<span class="fc-page-link" aria-current="page">${n}</span>` : html`<a class="fc-page-link"${attr("href", url(p.href(n)))}${attrs(p.linkAttrs)}>${n}</a>`))}
${p.currentPage < p.pageCount ? html`<a class="fc-page-link"${attr("href", url(p.href(p.currentPage + 1)))}${attr("aria-label", t("kit.paginator.next"))}${attrs(p.linkAttrs)}>${icon("chevron-right", "size-[1rem]")}</a>
<a class="fc-page-link"${attr("href", url(p.href(p.pageCount)))}${attr("aria-label", t("kit.paginator.last"))}${attrs(p.linkAttrs)}>${icon("chevrons-right", "size-[1rem]")}</a>
` : html`<span class="fc-page-link" aria-disabled="true"${attr("aria-label", t("kit.paginator.next"))}>${icon("chevron-right", "size-[1rem]")}</span>
<span class="fc-page-link" aria-disabled="true"${attr("aria-label", t("kit.paginator.last"))}>${icon("chevrons-right", "size-[1rem]")}</span>
`}
${nz(p.formId) != null ? html`<select name="rows"${attr("form", p.formId)} class="fc-select ml-2"${attr("aria-label", t("kit.paginator.rows_per_page"))} data-on:change="el.form.requestSubmit()">
${p.rowChoices.map((n) => html`<option${attr("value", n)}${attr("selected", n === p.rowCount)}>${n}</option>`)}
</select>` : ""}
<span class="fc-page-report">${p.report}</span>
</nav>`;
}

export function passwordInput(props: PasswordInputProps | PasswordInputModel): SafeHtml {
  const p = props instanceof PasswordInputModel ? props : new PasswordInputModel(props);
  return html`<div${attr("class", cx("fc-password", p.class))}${attr("data-signals", p.signals)}>
<div class="relative">
<input type="password"${attr("class", cx(Classes.INPUT, "pr-10"))}${attr("id", id(p.id))}${attr("name", nz(p.name))}${attr("autocomplete", or(p.autocomplete, "new-password"))}${attr("placeholder", nz(p.placeholder))}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", p.describedByIds)}${attr("data-attr:type", p.shown + " ? 'text' : 'password'")}${attr("data-on:input", p.meter ? p.scoreExpr : undefined)}>
<button type="button" class="fc-password-toggle"${attr("aria-label", t("kit.password.show"))}${attr("aria-controls", id(p.id))}${attr("disabled", p.disabled)}${attr("data-attr:aria-label", p.shown + " ? " + jsq(t("kit.password.hide")) + " : " + jsq(t("kit.password.show")))}${attr("data-on:click", p.shown + " = !" + p.shown)}>
<span${attr("data-show", "!" + p.shown)}>${icon("eye", "size-4")}</span>
<span${attr("data-show", p.shown)} style="display: none">${icon("eye-off", "size-4")}</span>
</button>
</div>
${p.meter ? html`<div class="fc-password-meter" aria-hidden="true" data-score="0"${attr("data-attr:data-score", p.scoreAttr)}><span></span><span></span><span></span><span></span></div>
<p${attr("id", id(p.id) + "-strength")} class="fc-password-strength" aria-live="polite"${attr("data-text", p.strengthText)}></p>
<p class="fc-password-help">${t("kit.password.help")}</p>` : ""}
</div>`;
}

export function permissionDeniedDialog(props: PermissionDeniedDialogProps | PermissionDeniedDialogModel): SafeHtml {
  const p = props instanceof PermissionDeniedDialogModel ? props : new PermissionDeniedDialogModel(props);
  const expired = p.expired;
  return html`<dialog${attr("id", id(p.id))} class="fc-dialog w-[26rem] max-w-[calc(100vw-2rem)]" role="alertdialog"${attr("aria-labelledby", p.id + "-title")}${attr("aria-describedby", p.id + "-desc")}${attrs(p.dialogAttrs)}>
<div class="fc-dialog-header"><span${attr("id", p.id + "-title")}>${expired ? t("kit.permission_denied.expired_title") : t("kit.permission_denied.denied_title")}</span></div>
<div class="fc-dialog-body flex flex-col items-center gap-3 text-center">
${expired ? html`<span class="flex size-16 items-center justify-center rounded-full bg-yellow-500/15 text-yellow-600">${icon("clock", "size-7")}</span>` : html`<span class="flex size-16 items-center justify-center rounded-full bg-red-500/15 text-red-600">${icon("lock", "size-7")}</span>`}
<p${attr("id", p.id + "-desc")} class="text-[15px] leading-normal">${p.message}</p>
${!expired && nz(p.requiredPermission) != null ? html`<p class="text-[13px] text-muted-foreground">${htmlMessage("kit.permission_denied.required", { permission: "<code class=\"rounded bg-foreground/10 px-1.5 py-0.5 text-xs\">" + escapeHtml(p.requiredPermission) + "</code>" })}</p>` : ""}
${!expired ? html`<p class="text-[13px] text-muted-foreground">${t("kit.permission_denied.contact_admin")}</p>` : ""}
</div>
<div class="fc-dialog-footer">
${expired ? html`<a class="fc-btn fc-btn-primary" autofocus${attr("href", url(p.login))}>${t("kit.permission_denied.log_in_again")}</a>` : html`<button type="button" class="fc-btn fc-btn-text" autofocus data-on:click="history.back()">${t("kit.permission_denied.go_back")}</button>
<a class="fc-btn fc-btn-primary"${attr("href", url(p.home))}>${t("kit.permission_denied.go_dashboard")}</a>`}
</div>
</dialog>`;
}

export function pickList(props: PickListProps | PickListModel): SafeHtml {
  const p = props instanceof PickListModel ? props : new PickListModel(props);
  return html`${p.embedded ? html`<div${attr("id", id(p.id))} class="grid grid-cols-1 gap-4 sm:grid-cols-2"${attr("data-signals", p.signals)}>
${pickPanes(p)}
</div>` : html`<form${attr("id", id(p.id))} class="grid grid-cols-1 gap-4 sm:grid-cols-2"${attr("data-signals", p.signals)}${attr("data-init", "el.dataset.snapshot = JSON.stringify($" + signal(p.signal) + ")")}${attrs(p.formAttributes)}>
${pickPanes(p)}
<div class="sm:col-span-2 flex justify-end gap-2">
<button type="submit" disabled${attr("data-attr:disabled", "JSON.stringify($" + signal(p.signal) + ") === el.form.dataset.snapshot")}${attr("class", Classes.button("primary", "md"))}>${icon("check")} ${p.saveLabel}</button>
</div>
</form>`}`;
}

export function pickPanes(props: PickListProps | PickListModel): SafeHtml {
  const p = props instanceof PickListModel ? props : new PickListModel(props);
  return html`<div class="flex min-w-0 flex-col overflow-hidden rounded-lg border border-border">
<div class="flex flex-col gap-2 border-b border-border bg-subtle p-3">
<h4 class="text-[12px] font-semibold tracking-wider text-subtle-foreground uppercase">${p.availableTitle}</h4>
<input class="h-9 w-full min-w-0 rounded-lg border border-input bg-card px-3 text-sm transition-colors outline-none placeholder:text-muted-foreground file:mr-3 file:h-full file:border-0 file:bg-transparent file:text-sm file:font-medium focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 aria-invalid:border-destructive aria-invalid:focus-visible:ring-destructive focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50" type="search"${attr("placeholder", p.filterPlaceholder)}${attr("aria-label", p.filterPlaceholder)}${attrs({ ["data-bind:" + signalAttr(p.filterSignal)]: true })}>
${p.bulk ? html`<div class="flex gap-2"><button type="button"${attr("class", Classes.button("outline", "sm"))}${attr("data-on:click", p.selectShownExpr)}>${t("kit.picklist.select_shown")}</button> <button type="button"${attr("class", Classes.button("ghost", "sm"))}${attr("data-on:click", p.clearExpr)}>${t("kit.picklist.clear")}</button></div>` : ""}
</div>
<div class="h-[200px] overflow-y-auto p-1">
${p.runs.map((run) => html`${run.group != null ? html`<div${attr("data-show", p.filterExpr)}${attr("data-filter-text", run.filterText)} class="px-2 pt-2 pb-1 text-[11px] font-semibold tracking-wider text-subtle-foreground uppercase">${run.group}</div>` : ""}
${(run.items ?? []).map((it) => html`<label${attr("for", p.itemId(it.token))}${attr("data-show", p.filterExpr)}${attr("data-filter-text", PickListModel.filterText(it))}${attr("class", cx("flex cursor-pointer items-center justify-between gap-3 rounded-md px-2 py-1.5 hover:bg-foreground/5 has-[:checked]:bg-primary/10", it.locked ? "cursor-default opacity-70" : undefined))}>
${pickText({ it })}
<span class="peer relative inline-flex shrink-0 has-[:disabled]:opacity-50"><input type="checkbox" class="peer size-4 shrink-0 appearance-none rounded-[4px] border border-input bg-background transition-colors outline-none checked:border-primary checked:bg-primary focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none"${attr("id", p.itemId(it.token))}${attr("name", it.locked ? undefined : p.name)}${attr("value", it.locked ? undefined : it.value)}${attr("checked", it.picked)}${attr("disabled", it.locked)}${attrs(p.bindAttrs(it))}>${icon("check", "pointer-events-none absolute inset-0 m-auto size-3.5 text-primary-foreground opacity-0 peer-checked:opacity-100")}${it.locked ? html`<input type="hidden"${attr("name", p.name)}${attr("value", it.value)}>` : ""}</span>
</label>`)}`)}
</div>
</div>
<div class="flex min-w-0 flex-col overflow-hidden rounded-lg border border-border">
<div class="border-b border-border bg-subtle p-3"><h4 class="text-[12px] font-semibold tracking-wider text-subtle-foreground uppercase">${or(p.selectedTitle, t("kit.picklist.selected"))} (<span${attr("data-text", p.countExpr)}>${p.picked}</span>)</h4></div>
<div class="h-[200px] overflow-y-auto p-1">
${p.runs.map((run) => html`${run.group != null && run.hasLocked ? html`<div class="px-2 pt-2 pb-1 text-[11px] font-semibold tracking-wider text-subtle-foreground uppercase">${run.group}</div>` : run.group != null ? html`<div${attr("data-members", run.members)}${attr("data-show", p.groupPickedExpr)}${attr("style", run.hasPick ? undefined : "display: none")} class="px-2 pt-2 pb-1 text-[11px] font-semibold tracking-wider text-subtle-foreground uppercase">${run.group}</div>` : ""}
${(run.items ?? []).map((it) => (it.locked ? html`<div class="flex items-center justify-between gap-3 rounded-md px-2 py-1.5">
${pickText({ it })}
<span class="inline-flex size-7 shrink-0 items-center justify-center text-muted-foreground" role="img"${attr("title", t("kit.picklist.locked"))}${attr("aria-label", t("kit.picklist.locked_named", "name", it.name))}>${icon("lock", "size-[0.9rem]")}</span>
</div>` : html`<div${attr("data-value", it.value)}${attr("data-show", "$" + signal(p.signal) + ".includes(el.dataset.value)")}${attr("style", it.checked ? undefined : "display: none")} class="flex items-center justify-between gap-3 rounded-md px-2 py-1.5">
${pickText({ it })}
<label${attr("for", p.itemId(it.token))}${attr("title", t("kit.picklist.remove"))}${attr("aria-label", t("kit.picklist.remove_named", "name", it.name))}${attr("class", cx(Classes.button("ghost", "icon"), "[&]:size-7 [&]:rounded-full cursor-pointer text-destructive"))}>${icon("x", "size-[0.9rem]")}</label>
</div>`))}`)}
<p${attr("data-show", p.countExpr + " === 0")}${attr("style", p.picked > 0 ? "display: none" : undefined)} class="p-3 text-center text-muted-foreground">${p.emptyText}</p>
</div>
</div>`;
}

export function pickText({ it }: { it: PickItemModel }): SafeHtml {
  return html`<span class="flex min-w-0 flex-col">
<span class="truncate font-medium">${it.name}</span>
<span class="truncate font-mono text-[12px] text-muted-foreground">${it.code}</span>
${nz(it.description) != null ? html`<span class="truncate text-[12px] text-muted-foreground"${attr("title", it.description)}>${it.description}</span>` : ""}
${nz(it.note) != null ? html`<span class="text-[11px] font-semibold tracking-wide text-muted-foreground uppercase">${it.note}</span>` : ""}
</span>`;
}

export function progress(p: ProgressProps): SafeHtml {
  return html`<progress${attr("class", cx("h-2 w-full appearance-none overflow-hidden rounded-full bg-foreground/10 [&::-webkit-progress-bar]:bg-transparent [&::-webkit-progress-value]:rounded-full [&::-webkit-progress-value]:bg-primary [&::-webkit-progress-value]:transition-all [&::-moz-progress-bar]:rounded-full [&::-moz-progress-bar]:bg-primary", p.class))}${attr("id", nz(p.id) == null ? undefined : id(p.id))}${attr("value", p.value == null ? undefined : Number(p.value))}${attr("max", Number(p.max ?? 100))}${attr("aria-label", nz(p.label))}></progress>`;
}

export function radioGroup(props: RadioGroupProps | RadioGroupModel): SafeHtml {
  const p = props instanceof RadioGroupModel ? props : new RadioGroupModel(props);
  return html`<div role="radiogroup"${attr("aria-label", nz(p.label))}${attr("aria-labelledby", nz(p.labelledBy))}${attr("class", cx("grid gap-3", p.class))}>
${p.optionList.map((o) => html`<div class="flex items-center gap-2"><span class="peer relative inline-flex shrink-0 has-[:disabled]:opacity-50"><input type="radio" class="peer size-4 shrink-0 appearance-none rounded-full border border-input bg-background transition-colors outline-none checked:border-primary focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none"${attr("id", id(o.id))}${attr("name", p.name)}${attr("value", o.value)}${attr("checked", o.value === p.value)}${attr("disabled", o.disabled)}><span class="pointer-events-none absolute inset-0 m-auto size-2 rounded-full bg-primary opacity-0 transition-opacity peer-checked:opacity-100"></span></span><label class="flex items-center gap-2 text-sm leading-none font-medium select-none peer-disabled:pointer-events-none peer-disabled:opacity-50 peer-has-[:disabled]:pointer-events-none peer-has-[:disabled]:opacity-50 has-[+:disabled]:pointer-events-none has-[+:disabled]:opacity-50 has-[:disabled]:pointer-events-none has-[:disabled]:opacity-50"${attr("for", o.id)}>${o.label}</label></div>
`)}
</div>`;
}

export function rowActions(props: RowActionsProps | RowActionsModel): SafeHtml {
  const p = props instanceof RowActionsModel ? props : new RowActionsModel(props);
  const actions = p.actions == null ? [] : p.actions;
  const menu = p.menu == null ? [] : p.menu;
  return html`<td${attr("class", cx("p-3 align-middle whitespace-nowrap", "w-px text-right"))}${attrs(p.attrs)}>
<div class="flex items-center justify-end gap-1">
${actions.map((a, i) => {
      const inline = a.destructive ? "fc-icon-btn fc-icon-btn-danger" : "fc-icon-btn";
      return html`
${nz(a.disabledReason) != null ? html`<button type="button"${attr("class", inline)}${attr("title", a.label + ": " + a.disabledReason)}${attr("aria-label", p.withRow(a.label))} aria-disabled="true"${attr("aria-describedby", p.partId("a", i))}>${icon(a.icon, "size-[1rem]")}</button>
<span${attr("id", p.partId("a", i))} hidden>${a.disabledReason}</span>
` : nz(a.href) != null ? html`<a${attr("href", url(a.href))}${attr("class", inline)}${attr("title", a.label)}${attr("aria-label", p.withRow(a.label))}${attrs(a.attrs)}>${icon(a.icon, "size-[1rem]")}</a>
` : html`<button type="button"${attr("class", inline)}${attr("title", a.label)}${attr("aria-label", p.withRow(a.label))}${attrs(a.attrs)}>${icon(a.icon, "size-[1rem]")}</button>
`}
`;
    })}
${menu.length > 0 ? html`<button type="button" class="fc-icon-btn"${attr("title", t("kit.row_actions.more"))}${attr("aria-label", p.moreLabel)}${attr("popovertarget", p.menuId)}>${icon("ellipsis", "size-[1rem]")}</button>
<div${attr("id", p.menuId)} popover class="fc-row-menu"${attr("data-on:toggle__capture", POPOVER_ANCHOR)}>
${menu.map((a, i) => {
      const item = a.destructive ? "fc-menu-item danger" : "fc-menu-item";
      return html`
${p.separatorBefore(i) ? html`<div role="separator" class="fc-menu-separator"></div>` : ""}
${nz(a.disabledReason) != null ? html`<button type="button"${attr("class", item)} aria-disabled="true"${attr("aria-label", a.label)}${attr("aria-describedby", p.partId("m", i))}>${icon(a.icon, "size-[1rem]")}<span>${a.label}<span${attr("id", p.partId("m", i))} class="fc-menu-hint">${a.disabledReason}</span></span></button>
` : nz(a.href) != null ? html`<a${attr("href", url(a.href))}${attr("class", item)}${attr("data-on:click__capture", CLOSE_MENU)}${attrs(a.attrs)}>${icon(a.icon, "size-[1rem]")}<span>${a.label}</span></a>
` : html`<button type="button"${attr("class", item)}${attr("data-on:click__capture", CLOSE_MENU)}${attrs(a.attrs)}>${icon(a.icon, "size-[1rem]")}<span>${a.label}</span></button>
`}
`;
    })}
</div>
` : ""}
</div>
</td>`;
}

export function searchInput(p: SearchInputProps): SafeHtml {
  return html`<div${attr("class", nz(p.class) != null ? "fc-input-icon " + p.class : "fc-input-icon w-80 max-w-full")}>
${icon("search", "size-[1rem]")}
<input type="search"${attr("name", or(p.name, "q"))} class="fc-input"${attr("placeholder", p.placeholder)}${attr("aria-label", p.placeholder)}${attr("value", nz(p.value))}${attrs(p.attrs)}>
</div>`;
}

export function searchSelect(props: SearchSelectProps | SearchSelectModel): SafeHtml {
  const p = props instanceof SearchSelectModel ? props : new SearchSelectModel(props);
  return html`${!p.embedded ? html`<div${attr("id", id(p.id) + "-field")}${attr("class", cx("fc-form-field", p.class))}>` : ""}
<span${attr("id", p.id + "-label")}${attr("class", p.labelClass)}>${p.label}</span>
<details${attr("class", p.detailsClass)}${attrs(p.detailsAttributes)}>
<summary class="fc-select fc-multiselect-trigger"${attr("aria-labelledby", p.id + "-label " + p.id + "-summary")}${attrs(p.summaryAttributes)}><span${attr("id", p.id + "-summary")} class="fc-multiselect-summary">${p.summary}</span></summary>
<div class="fc-multiselect-panel"${attrs({ ["data-signals:" + signalAttr(p.signal)]: "''" })}>
<input type="search" class="fc-input fc-multiselect-search"${attr("placeholder", t("kit.search_select.search"))}${attr("aria-label", t("kit.search_select.search_for", "label", p.label == null ? "" : p.label))} autocomplete="off"${attrs({ ["data-bind:" + signalAttr(p.signal)]: true })}>
${p.form ? html`
<div${attr("id", p.id + "-options")} class="fc-multiselect-options" role="radiogroup"${attr("aria-labelledby", p.id + "-label")}>
${p.showNone ? html`<label class="fc-multiselect-option"><input type="radio" class="fc-multiselect-radio"${attr("name", p.name)} value=""${attr("checked", !p.hasSelected)}${attr("disabled", p.disabled)}${attrs(p.optionAttrs)}><span>${p.placeholder}</span></label>` : ""}
${p.opts.length === 0 ? html`<p class="fc-multiselect-empty">${or(p.emptyText, t("kit.search_select.no_options"))}</p>` : ""}
${p.opts.map((o) => html`<label class="fc-multiselect-option"${attrs(p.optionLabelAttributes(o))}><input type="radio" class="fc-multiselect-radio"${attr("name", p.name)}${attr("value", o.value)}${attr("checked", o.value === p.selected)}${attr("required", p.required)}${attr("disabled", p.disabled)}${attrs(p.optionAttrs)}><span>${o.label}</span></label>
`)}
${p.opts.length > 0 ? html`<p class="fc-multiselect-empty" style="display: none"${attr("data-show", p.emptyExpr)}>${t("kit.search_select.no_matches")}</p>` : ""}
</div>
` : html`
<div${attr("id", p.id + "-options")} class="fc-multiselect-options" role="listbox"${attr("aria-labelledby", p.id + "-label")}>
${p.opts.length === 0 ? html`<p class="fc-multiselect-empty">${or(p.emptyText, t("kit.search_select.no_options"))}</p>` : ""}
${p.opts.map((o) => html`<a class="fc-multiselect-option" role="option"${attr("href", url(p.hrefOf(o.value)))}${attr("aria-selected", o.value === p.selected ? "true" : "false")}${attrs(p.optionAttributes(o))}>${o.label}</a>
`)}
${p.opts.length > 0 ? html`<p class="fc-multiselect-empty" style="display: none"${attr("data-show", p.emptyExpr)}>${t("kit.search_select.no_matches")}</p>` : ""}
</div>
`}
</div>
</details>
${!p.embedded ? html`</div>` : ""}`;
}

export function secretRefInput(props: SecretRefInputProps | SecretRefInputModel): SafeHtml {
  const p = props instanceof SecretRefInputModel ? props : new SecretRefInputModel(props);
  return html`<div${attr("class", cx("flex flex-col gap-2", p.class))}>
<input type="text"${attr("class", cx(Classes.INPUT, "font-mono"))}${attr("id", id(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("placeholder", or(p.placeholder, t("kit.secretref.placeholder")))}${attr("pattern", SecretRefInputModel.PATTERN)}${attr("title", t("kit.secretref.title"))} autocomplete="off" autocapitalize="off" spellcheck="false"${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", p.describedByIds)}>
<p${attr("id", id(p.id) + "-help")}${attr("class", Classes.FIELD_DESC)}>${htmlMessage("kit.secretref.help", { example: "<code>billing-api-key</code>", vaultExample: "<code>vault:billing-api-key</code>" })}</p>
</div>`;
}

export function select(p: SelectProps): SafeHtml {
  return html`<span${attr("class", cx("relative block has-[:disabled]:opacity-50 [&>select]:[appearance:base-select] [&:has(select:open)>svg]:rotate-180", p.class))} style="--select-checkmark: url(&quot;data:image/svg+xml,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 24 24'><path fill='none' stroke='currentColor' stroke-linecap='round' stroke-linejoin='round' stroke-width='2' d='M20 6L9 17l-5-5'/></svg>&quot;)">
<select class="h-9 w-full appearance-none items-center rounded-lg border border-input bg-card pr-8 pl-3 text-left text-sm transition-colors outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 aria-invalid:border-destructive aria-invalid:focus-visible:ring-destructive focus-visible:ring-offset-background disabled:pointer-events-none [&::picker(select)]:[appearance:base-select] [&::picker(select)]:mt-1 [&::picker(select)]:rounded-lg [&::picker(select)]:border [&::picker(select)]:border-border [&::picker(select)]:bg-popover [&::picker(select)]:p-1 [&::picker(select)]:text-popover-foreground [&::picker(select)]:shadow-sm [&::picker-icon]:hidden [&_optgroup>legend]:px-2 [&_optgroup>legend]:py-1.5 [&_optgroup>legend]:text-xs [&_optgroup>legend]:font-medium [&_optgroup>legend]:text-muted-foreground [&_optgroup>legend]:cursor-default [&_optgroup>legend]:select-none [&_option]:flex [&_option]:items-center [&_option]:gap-2 [&_option]:rounded-md [&_option]:px-2 [&_option]:py-1.5 [&_option]:text-sm [&_option]:outline-none [&_option:hover]:bg-foreground/5 [&_option:focus]:bg-foreground/5 [&_option:checked]:font-medium [&_option::checkmark]:order-1 [&_option::checkmark]:ml-auto [&_option::checkmark]:size-4 [&_option::checkmark]:shrink-0 [&_option::checkmark]:content-[''] [&_option::checkmark]:bg-muted-foreground [&_option::checkmark]:[mask-size:100%_100%] [&_option::checkmark]:[mask-image:var(--select-checkmark)]"${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}>
${nz(p.placeholder) != null ? html`<option value="">${p.placeholder}</option>` : ""}
${p.options != null ? p.options.map((o) => html`<option${attr("value", o.value)}${attr("selected", o.value === p.selected)}>${o.label}</option>`) : ""}
</select>
${icon("chevron-down", "pointer-events-none absolute top-1/2 right-3 size-4 -translate-y-1/2 text-muted-foreground transition-transform")}
</span>`;
}

export function separator(p: SeparatorProps): SafeHtml {
  const vertical = Classes.oneOf(p.orientation, "horizontal", "separator orientation", "horizontal", "vertical") === "vertical";
  return html`${vertical ? html`<hr aria-orientation="vertical"${attr("class", cx("shrink-0 border-0 bg-border h-full w-px", p.class))}>` : html`<hr${attr("class", cx("shrink-0 border-0 bg-border h-px w-full", p.class))}>`}`;
}

export function sheet(p: SheetProps, { body, footer }: { body?: HtmlPart; footer?: HtmlPart } = {}): SafeHtml {
  const side = Classes.oneOf(p.side, "right", "sheet side", "right", "left", "top", "bottom");
  return html`<dialog${attr("id", id(p.id))}${attr("aria-labelledby", p.id + "-title")}${attr("data-on:click", LIGHT_DISMISS)} class="fixed inset-0 z-50 size-full max-h-none max-w-none overflow-hidden bg-background/80 text-foreground backdrop-blur-sm open:flex opacity-0 open:opacity-100 starting:open:opacity-0 [transition:opacity_200ms_ease-out,display_200ms_allow-discrete]">
<div${attr("class", cx("flex flex-col gap-4 overflow-y-auto border-border bg-card p-6 text-card-foreground shadow-sm [transition:translate_200ms_ease-out]", side === "left" ? "mr-auto h-full w-full max-w-sm border-r -translate-x-full in-[[open]]:translate-x-0 starting:in-[[open]]:-translate-x-full" : side === "top" ? "mb-auto max-h-full w-full border-b -translate-y-full in-[[open]]:translate-y-0 starting:in-[[open]]:-translate-y-full" : side === "bottom" ? "mt-auto max-h-full w-full border-t translate-y-full in-[[open]]:translate-y-0 starting:in-[[open]]:translate-y-full" : "ml-auto h-full w-full max-w-sm border-l translate-x-full in-[[open]]:translate-x-0 starting:in-[[open]]:translate-x-full", p.class))}>
<div class="flex flex-col gap-1.5">
<h2${attr("id", p.id + "-title")} class="text-lg leading-none font-semibold">${p.title}</h2>
${nz(p.description) != null ? html`<p class="text-sm text-muted-foreground">${p.description}</p>` : ""}
</div>
<div class="flex-1">${body}</div>
${footer != null ? html`<div class="flex flex-wrap items-center justify-end gap-2">${footer}</div>` : ""}
</div>
</dialog>`;
}

export function skeleton(p: SkeletonProps): SafeHtml {
  return html`<div${attr("class", cx("animate-pulse rounded-md bg-foreground/10", p.class))} aria-hidden="true"></div>`;
}

export function sortableHeader(p: SortableHeaderProps): SafeHtml {
  const dir = Classes.oneOf(p.direction, "", "sort direction", "asc", "desc");
  return html`<th${attr("class", cx("h-10 px-3 text-left align-middle font-medium whitespace-nowrap text-muted-foreground", p.class))} scope="col"${attr("aria-sort", dir === "asc" ? "ascending" : dir === "desc" ? "descending" : undefined)}>
<a${attr("href", url(p.href))} class="inline-flex items-center gap-1 text-inherit no-underline hover:text-foreground"${attrs(p.linkAttrs)}>${p.label}
${dir === "asc" ? icon("arrow-up", "size-[0.85rem]") : dir === "desc" ? icon("arrow-down", "size-[0.85rem]") : icon("arrow-up-down", "size-[0.85rem] opacity-40")}
</a>
</th>`;
}

export function sparkline(props: SparklineProps | SparklineModel): SafeHtml {
  const p = props instanceof SparklineModel ? props : new SparklineModel(props);
  const s = p.plot;
  return html`${s != null ? html`<svg${attr("class", cx("fc-sparkline", p.class))}${attr("width", s.w)}${attr("height", s.h)}${attr("viewBox", s.viewBox)}${attr("role", nz(p.label) != null ? "img" : undefined)}${attr("aria-label", nz(p.label))}${attr("aria-hidden", nz(p.label) == null ? "true" : undefined)}><polyline class="fc-chart-line fc-chart-s1"${attr("points", s.points)}></polyline><circle class="fc-chart-dot fc-chart-s1"${attr("cx", s.lastX)}${attr("cy", s.lastY)} r="3"></circle></svg>` : ""}`;
}

export function spinner(p: SpinnerProps): SafeHtml {
  return html`${p.decorative ? icon("loader-circle", cx("animate-spin", p.size)) : icon("loader-circle", cx("animate-spin", or(p.size, "size-6")), or(p.label, t("kit.spinner.loading")))}`;
}

export function stepBody({ i, s, state }: { i: number; s: StepProps; state: string | null }): SafeHtml {
  return html`<span class="fc-step-marker" aria-hidden="true">${state === "complete" ? icon("check", "size-4") : i + 1}</span><span class="fc-step-text"><span class="fc-step-title">${s.title}</span>${nz(s.description) != null ? html`<span class="fc-step-description">${s.description}</span>` : ""}</span>${state === "complete" ? html`<span class="fc-sr-only">${t("kit.stepper.completed")}</span>` : ""}`;
}

export function stepper(props: StepperProps | StepperModel): SafeHtml {
  const p = props instanceof StepperModel ? props : new StepperModel(props);
  const steps = p.stepList;
  const current = p.currentIndex;
  return html`<ol${attr("class", p.classes)}${attr("aria-label", nz(p.label))}>
${steps.map((s, i) => {
      const state = p.state(i, current);
      return html`
<li class="fc-step"${attr("data-state", state)}${attr("aria-current", state === "current" ? "step" : undefined)}>${state === "complete" && nz(s.href) != null ? html`<a class="fc-step-body"${attr("href", url(s.href))}>${stepBody({ i, s, state })}</a>` : html`<span class="fc-step-body">${stepBody({ i, s, state })}</span>`}</li>
`;
    })}
</ol>`;
}

export function switchControl(p: SwitchProps): SafeHtml {
  return html`<span${attr("class", cx("peer relative inline-flex shrink-0 has-[:disabled]:opacity-50", p.class))}><input type="checkbox" role="switch" class="peer h-4.5 w-8 shrink-0 appearance-none rounded-full bg-foreground/20 shadow-xs transition-colors outline-none checked:bg-primary focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background disabled:pointer-events-none"${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("checked", p.checked)}${attr("disabled", p.disabled)}${attrs(p.attrs)}><span class="pointer-events-none absolute top-1/2 left-0.5 size-3.5 -translate-y-1/2 rounded-full bg-background shadow-xs transition-transform peer-checked:translate-x-3.5"></span></span>
${nz(p.label) != null ? html`<label class="flex items-center gap-2 text-sm leading-none font-medium select-none peer-disabled:pointer-events-none peer-disabled:opacity-50 peer-has-[:disabled]:pointer-events-none peer-has-[:disabled]:opacity-50 has-[+:disabled]:pointer-events-none has-[+:disabled]:opacity-50 has-[:disabled]:pointer-events-none has-[:disabled]:opacity-50"${attr("for", p.id)}>${p.label}</label>` : ""}`;
}

export function tabList(props: TabListProps | TabListModel, { panels }: { panels?: Slots } = {}): SafeHtml {
  const p = props instanceof TabListModel ? props : new TabListModel(props);
  return html`<div${attr("class", cx("flex flex-col gap-4", p.class))}${attrs({ ["data-signals:" + signalAttr(p.signal)]: "'" + p.initial + "'" })}>
<div role="tablist"${attr("aria-label", nz(p.label))}${attr("class", cx("inline-flex w-fit items-center gap-1 rounded-lg border border-border p-1", p.listClass))}${attr("data-on:keydown", TabListModel.KEYS_EXPR)}>
${p.tabs.map((t) => html`<a role="tab"${attr("id", p.tabId(t.value))}${attr("href", url("?" + p.queryParam + "=" + id(t.value)))}${attr("aria-controls", p.panelId(t.value))}${attr("aria-selected", t.value === p.initial ? "true" : "false")}${attr("tabindex", t.value === p.initial ? "0" : "-1")}${attr("class", Classes.TAB_LIST_TRIGGER)}${attr("data-attr:aria-selected", p.is(t.value) + " ? 'true' : 'false'")}${attr("data-attr:tabindex", p.is(t.value) + " ? 0 : -1")}${attr("data-on:click__prevent", p.select(t.value))}>${t.label}</a>`)}
</div>
${p.tabs.map((t) => html`${t.value === p.initial ? html`<div role="tabpanel"${attr("id", p.panelId(t.value))}${attr("aria-labelledby", p.tabId(t.value))} tabindex="0"${attr("data-show", p.is(t.value))}>${slot(panels, t.value) != null ? slot(panels, t.value) : ""}</div>
` : html`<div role="tabpanel"${attr("id", p.panelId(t.value))}${attr("aria-labelledby", p.tabId(t.value))} tabindex="0"${attr("data-show", p.is(t.value))} style="display: none">${slot(panels, t.value) != null ? slot(panels, t.value) : ""}</div>
`}
`)}
</div>`;
}

export function table(p: TableProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<div${attr("id", nz(p.id))} class="w-full overflow-x-auto">
<table${attr("class", cx("w-full caption-bottom border-collapse text-sm", p.dense ? "[&_td]:py-[0.4rem] [&_td]:px-3 [&_th]:px-3" : undefined, p.class))}${attrs(p.attrs)}>
${nz(p.caption) != null ? html`<caption class="mt-4 text-sm text-muted-foreground">${p.caption}</caption>` : ""}
${body}
</table>
</div>`;
}

export function tableCell(p: TDProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<td${attr("class", cx("p-3 align-middle whitespace-nowrap", p.class))}${attr("colspan", pos(p.colspan))}${attrs(p.attrs)}>${body}</td>`;
}

export function tableHead(p: THProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<th${attr("class", cx("h-10 px-3 text-left align-middle font-medium whitespace-nowrap text-muted-foreground", p.class))} scope="col"${attrs(p.attrs)}>${body}</th>`;
}

export function tableRow(p: TRProps, { body }: { body?: HtmlPart } = {}): SafeHtml {
  return html`<tr${attr("id", nz(p.id))}${attr("class", cx("border-b border-border transition-colors hover:bg-foreground/5" + (p.static ? " hover:bg-transparent" : "") + (p.clickable ? " cursor-pointer" : ""), p.class))}${attrs(p.attrs)}>${body}</tr>`;
}

export function tableToolbar(props: TableToolbarProps | TableToolbarModel, { filters, actions }: { filters?: HtmlPart; actions?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof TableToolbarModel ? props : new TableToolbarModel(props);
  return html`${actions != null ? html`<div class="fc-toolbar-row">
${tableToolbarForm(p, { filters })}
<div class="fc-toolbar-actions">${actions}</div>
</div>` : tableToolbarForm(p, { filters })}`;
}

export function tableToolbarForm(props: TableToolbarProps | TableToolbarModel, { filters }: { filters?: HtmlPart } = {}): SafeHtml {
  const p = props instanceof TableToolbarModel ? props : new TableToolbarModel(props);
  return html`<form${attr("id", id(p.id))} method="get"${attr("action", url(p.action))} class="fc-table-toolbar"${attrs(p.formAttrs)}>
<div class="fc-toolbar-start">
${!p.hideSearch ? html`<div class="fc-input-icon fc-toolbar-search">
${icon("search", "size-[1rem]")}
<input type="search" name="q" class="fc-input"${attr("placeholder", p.searchPlaceholder)}${attr("aria-label", p.searchPlaceholder)}${attr("value", nz(p.searchValue))}${attrs(p.searchAttrs)}>
</div>` : ""}
</div>
<div class="fc-toolbar-end">
${p.size != null ? html`<select name="size" class="fc-select w-24"${attr("title", t("kit.toolbar.result_size"))}${attr("aria-label", t("kit.toolbar.result_size"))}${attr("data-on:change", SUBMIT_ON_CHANGE)}>
${p.size.options != null ? p.size.options.map((n) => html`<option${attr("value", n)}${attr("selected", n === p.size?.selected)}>${n}</option>`) : ""}
</select>` : ""}
${!p.hideRefresh ? html`<button type="submit" class="fc-icon-btn"${attr("title", t("kit.toolbar.refresh"))}${attr("aria-label", t("kit.toolbar.refresh"))}>${icon("refresh-cw", "size-[1rem]")}</button>` : ""}
${tableToolbarState(p.state(filters != null))}
${filters != null ? html`<div${attr("id", p.id + "-filters")} popover class="fc-filter-popover"${attr("data-on:toggle__capture", POPOVER_ANCHOR)}>
<div class="fc-filter-popover-body">${filters}</div>
</div>` : ""}
</div>
</form>`;
}

export function tableToolbarState(p: TableToolbarStateProps): SafeHtml {
  return html`<div${attr("id", id(p.formId) + "-state")} class="fc-toolbar-state">
${p.hidden != null ? p.hidden.map((h) => html`<input type="hidden"${attr("name", h.name)}${attr("value", h.value)}${attrs(h.attrs)}>`) : ""}
${nz(p.clearHref) != null ? html`<a${attr("href", url(p.clearHref))} class="fc-btn fc-btn-text"${attrs(p.clearAttrs)}>${icon("funnel-x", "size-[1rem]")} ${t("kit.toolbar.clear_all")}</a>` : ""}
${p.filters ? html`<button type="button" class="fc-btn fc-btn-primary-outline"${attr("popovertarget", id(p.formId) + "-filters")}>${icon("funnel", "size-[1rem]")} ${t("kit.toolbar.filters")}
${(p.activeFilterCount ?? 0) > 0 ? html`<span class="fc-badge">${p.activeFilterCount}</span>` : ""}
</button>` : ""}
</div>`;
}

export function tabs(props: TabsProps | TabsModel, { panels }: { panels?: Slots } = {}): SafeHtml {
  const p = props instanceof TabsModel ? props : new TabsModel(props);
  return html`<div${attr("class", cx("flex flex-col gap-4", p.class))}${attrs({ ["data-signals:" + signalAttr(p.signal)]: "'" + p.initial + "'" })}>
<div${attr("class", cx("inline-flex w-fit items-center gap-1 rounded-lg border border-border p-1", p.listClass))}>
${p.tabs.map((t) => html`<a${attr("href", url("#" + p.panelId(t.value)))} class="inline-flex shrink-0 cursor-pointer items-center justify-center gap-2 rounded-md px-3 py-1.5 text-sm font-medium whitespace-nowrap transition-colors outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background text-muted-foreground hover:bg-foreground/5 hover:text-foreground aria-[current=page]:bg-foreground/10 aria-[current=page]:text-foreground aria-[current=page]:hover:bg-foreground/10"${attr("data-attr:aria-current", p.is(t.value) + " && 'page'")}${attr("data-on:click__prevent", p.select(t.value))}>${t.label}</a>
`)}
</div>
${p.tabs.map((t) => html`${t.value === p.initial ? html`<div${attr("id", p.panelId(t.value))}${attr("data-show", p.is(t.value))}>${slot(panels, t.value) != null ? slot(panels, t.value) : ""}</div>
` : html`<div${attr("id", p.panelId(t.value))}${attr("data-show", p.is(t.value))} style="display: none">${slot(panels, t.value) != null ? slot(panels, t.value) : ""}</div>
`}
`)}
</div>`;
}

export function tag(p: TagProps): SafeHtml {
  return html`<span${attr("class", "fc-tag fc-tag-" + Classes.oneOf(p.severity, "secondary", "tag severity", "success", "info", "warn", "danger", "secondary", "primary"))}>${p.label}</span>`;
}

export function tagInput(props: TagInputProps | TagInputModel): SafeHtml {
  const p = props instanceof TagInputModel ? props : new TagInputModel(props);
  const name = p.fieldName;
  return html`<div${attr("id", id(p.id))}${attr("class", cx("fc-tags", p.class))}${attr("data-max", pos(p.max))}${attr("data-on:click", TagInputModel.CLICK_EXPR)}${attr("data-on:keydown", TagInputModel.KEY_EXPR)}${attr("data-on:change", p.addExpr)}>
<ul${attr("id", p.id + "-list")} class="fc-tags-list">
${p.valueList.map((v) => html`<li class="fc-tags-item"><span>${v}</span><input type="hidden"${attr("name", name)}${attr("value", v)}${attr("disabled", p.disabled)}><button type="button" class="fc-tags-remove"${attr("aria-label", t("kit.tags.remove", "label", v))}${attr("disabled", p.disabled)}>${icon("x", "size-3")}</button></li>
`)}
</ul>
<input type="text"${attr("id", p.id + "-entry")} class="fc-tags-entry"${attr("name", name)}${attr("placeholder", nz(p.placeholder))} autocomplete="off"${attr("maxlength", pos(p.maxLength))}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}>
<ul hidden class="fc-tags-proto"><li class="fc-tags-item"><span></span><input type="hidden"${attr("name", name)} disabled><button type="button" class="fc-tags-remove">${icon("x", "size-3")}</button></li></ul>
</div>`;
}

export function textarea(p: TextareaProps): SafeHtml {
  return html`<textarea${attr("class", cx("field-sizing-content min-h-16 w-full rounded-lg border border-input bg-card px-3 py-2 text-sm transition-colors outline-none placeholder:text-muted-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 aria-invalid:border-destructive aria-invalid:focus-visible:ring-destructive focus-visible:ring-offset-background disabled:pointer-events-none disabled:opacity-50", p.class))}${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("placeholder", nz(p.placeholder))}${attr("rows", pos(p.rows))}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}>${p.value}</textarea>`;
}

export function themeChoices({ current }: { current?: string | null } = {}): SafeHtml {
  return html`<div class="fc-theme-choice" role="group"${attr("aria-label", t("kit.theme.label"))}>
${UiTheme.choices.map((o) => html`<button type="button" class="fc-theme-option"${attr("aria-pressed", String(UiTheme.normalize(current) === o.choice))}${attr("data-attr:aria-pressed", `$theme === '${o.choice}' ? 'true' : 'false'`)}${attr("data-on:click", o.click)}>${icon(o.icon, "size-[0.95rem]")} ${t(o.labelKey)}</button>`)}
</div>`;
}

export function timeInput(p: TimeInputProps): SafeHtml {
  return html`<input type="time"${attr("class", cx(Classes.INPUT, p.class))}${attr("id", nz(p.id))}${attr("name", nz(p.name))}${attr("value", nz(p.value))}${attr("min", nz(p.min))}${attr("max", nz(p.max))}${attr("step", nz(p.step))}${attr("required", p.required)}${attr("disabled", p.disabled)}${attr("aria-invalid", p.invalid ? "true" : undefined)}${attr("aria-describedby", nz(p.describedBy))}${attrs(p.attrs)}>`;
}

export function timeline(props: TimelineProps | TimelineModel, { bodies }: { bodies?: Slots } = {}): SafeHtml {
  const p = props instanceof TimelineModel ? props : new TimelineModel(props);
  return html`<ol${attr("class", cx("fc-timeline", p.class))}${attr("aria-label", nz(p.label))}>
${p.itemList.map((it) => {
      const body = slot(bodies, it.value);
      return html`
<li class="fc-timeline-item"${attr("data-tone", it.toneAttr)}>
<span class="fc-timeline-marker" aria-hidden="true">${nz(it.icon) != null ? icon(it.icon, "size-4") : ""}</span>
<div class="fc-timeline-content">
<p class="fc-timeline-title">${it.title}</p>
${it.at != null || nz(it.meta) != null ? html`<p class="fc-timeline-meta">${it.at != null ? localTime({ at: it.at, dateOnly: it.dateOnly }) : ""}${it.at != null && nz(it.meta) != null ? " · " : ""}${it.meta}</p>` : ""}
${nz(it.description) != null ? html`<p class="fc-timeline-description">${it.description}</p>` : ""}
${body != null ? html`<div class="fc-timeline-body">${body}</div>` : ""}
</div>
</li>
`;
    })}
</ol>`;
}

export function toggleGroup(p: ToggleGroupProps): SafeHtml {
  const type = p.kind === "exclusive" ? "radio" : "checkbox";
  return html`<div class="inline-flex w-fit items-center gap-1 rounded-lg border border-border p-1"${attrs(p.attrs)}>
${p.options != null ? p.options.map((o) => html`<label${attr("class", cx("inline-flex shrink-0 cursor-pointer items-center justify-center border border-transparent text-sm font-medium whitespace-nowrap transition-colors select-none text-muted-foreground hover:bg-foreground/5 hover:text-foreground has-[:checked]:bg-foreground/10 has-[:checked]:text-foreground has-[:focus-visible]:ring-2 has-[:focus-visible]:ring-ring has-[:focus-visible]:ring-offset-2 has-[:focus-visible]:ring-offset-background has-[:disabled]:pointer-events-none has-[:disabled]:opacity-50", Classes.toggleSize(p.size)))}><input${attr("type", type)}${attr("name", p.name)}${attr("value", o.value)} class="sr-only"${attr("checked", p.selected != null && p.selected.includes(o.value))}${attrs(p.inputAttrs)}>${o.label}</label>`) : ""}
</div>`;
}

export function tooltip(p: TooltipProps, { trigger }: { trigger?: HtmlPart } = {}): SafeHtml {
  return html`<span${attr("class", cx("group relative inline-flex", p.class))}>${trigger}<span${attr("id", id(p.id))} role="tooltip" class="pointer-events-none invisible absolute bottom-full left-1/2 z-50 mb-2 -translate-x-1/2 rounded-md bg-foreground px-2.5 py-1 text-xs font-medium text-background opacity-0 shadow-sm whitespace-nowrap [transition:opacity_150ms_ease-out,visibility_150ms_allow-discrete] group-hover:visible group-hover:opacity-100 group-focus-within:visible group-focus-within:opacity-100">${p.text}</span></span>`;
}

export function tree(props: TreeProps | TreeModel): SafeHtml {
  const p = props instanceof TreeModel ? props : new TreeModel(props);
  return html`<ul${attr("class", cx("fc-tree", p.class))}${attr("id", nz(p.id) == null ? undefined : id(p.id))}${attr("aria-label", nz(p.label))}>
${treeItems({ nodes: p.nodeList })}
</ul>`;
}

export function treeItems({ nodes: given }: { nodes: readonly (TreeNodeProps | TreeNodeModel)[] }): SafeHtml {
  const nodes = given.map((node) => (node instanceof TreeNodeModel ? node : new TreeNodeModel(node)));
  return html`${nodes.map((n) => html`<li>${n.isBranch ? html`<details class="fc-tree-branch"${attr("open", n.startsOpen)}${attrs(n.attrs)}><summary class="fc-tree-row">${icon("chevron-right", "fc-tree-chevron")}${nz(n.icon) != null ? icon(n.icon, "fc-tree-icon") : ""}${nz(n.href) != null ? html`<a class="fc-tree-label"${attr("href", url(n.href))}${attr("aria-current", n.current ? "page" : undefined)}>${n.label}</a>` : html`<span class="fc-tree-label"${attr("aria-current", n.current ? "page" : undefined)}>${n.label}</span>`}</summary>
<ul class="fc-tree-group"${attr("id", nz(n.id) == null ? undefined : id(n.id))}>
${treeItems({ nodes: n.childList })}
</ul>
</details>` : nz(n.href) != null ? html`<a class="fc-tree-row fc-tree-leaf"${attr("href", url(n.href))}${attr("aria-current", n.current ? "page" : undefined)}${attrs(n.attrs)}>${nz(n.icon) != null ? icon(n.icon, "fc-tree-icon") : ""}<span class="fc-tree-label">${n.label}</span></a>` : html`<span class="fc-tree-row fc-tree-leaf"${attr("aria-current", n.current ? "page" : undefined)}${attrs(n.attrs)}>${nz(n.icon) != null ? icon(n.icon, "fc-tree-icon") : ""}<span class="fc-tree-label">${n.label}</span></span>`}</li>
`)}`;
}

export function userMenu(props: AppShellProps | AppShellModel): SafeHtml {
  const p = props instanceof AppShellModel ? props : new AppShellModel(props);
  return html`<div id="fc-user-menu" popover class="fc-user-menu">
<div class="flex items-center gap-3 p-4">
<span class="fc-avatar fc-avatar-lg">${p.user?.initials}</span>
<div class="min-w-0"><p class="truncate text-[15px] font-semibold">${p.user?.name}</p><p class="truncate text-[13px] text-muted-foreground">${p.user?.email}</p></div>
</div>
<div class="border-t border-border p-2">
<a${attr("href", url(p.profileHref))} class="fc-menu-item">${icon("user", "size-[1.1rem]")} ${t("kit.appshell.profile")}</a>
${nz(p.resetPasswordHref) != null ? html`<a${attr("href", url(p.resetPasswordHref))} class="fc-menu-item">${icon("key-round", "size-[1.1rem]")} ${t("kit.appshell.reset_password")}</a>` : ""}
</div>
${nz(p.theme) != null ? html`<div class="border-t border-border p-2">${themeChoices({ current: p.theme })}</div>` : ""}
<div class="border-t border-border p-2">
<form method="post"${attr("action", url(p.signOutAction))}${attrs(p.signOutAttrs)}>
<button type="submit" class="fc-menu-item danger">${icon("log-out", "size-[1.1rem]")} ${t("kit.appshell.sign_out")}</button>
</form>
</div>
<div class="flex justify-between border-t border-border px-4 py-2.5 text-xs text-muted-foreground"><span>${t("kit.appshell.version")}</span><span>${p.version}</span></div>
</div>`;
}

export function workflowProgress(props: WorkflowProgressProps | WorkflowProgressModel): SafeHtml {
  const p = props instanceof WorkflowProgressModel ? props : new WorkflowProgressModel(props);
  const live = p.livePath;
  const stages = p.stageList;
  const wait = nz(p.waitLabel);
  return html`<div${attr("class", cx("fc-long-run", p.class))}${attr("id", id(p.id))}${attr("data-state", p.stateAttr)} role="group"${attr("aria-labelledby", p.titleId)}${attr("data-live-url", live)}${attr("data-init", p.liveInit)}>
<div class="fc-long-run-head"><span class="fc-long-run-title"${attr("id", p.titleId)}>${p.titleText}</span><span role="status">${tag({ severity: p.severity, label: p.stateText })}</span></div>
${stages.length > 0 ? html`<ol class="flex flex-wrap gap-2">${stages.map((st) => html`<li>${badge({ variant: st.badgeVariant as UiBadgeVariant }, { body: st.label })}</li>`)}</ol>` : ""}
${wait != null && p.checkedState === "WAITING" ? html`<p class="fc-long-run-note">${wait}</p>` : ""}
${p.checkedState === "FAILED" ? alert({ variant: "destructive", icon: "circle-x", title: t("kit.workflow.failed"), description: p.errorMessage }) : ""}
</div>`;
}
