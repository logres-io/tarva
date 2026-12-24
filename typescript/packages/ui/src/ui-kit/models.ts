import { escapeHtml } from "../html.js";
import { Messages } from "../i18n.js";
import { barPlot, linePlot, sparkline, type Plot, type Spark } from "./chart-geometry.js";
import { Classes } from "./classes.js";
import {
  LIGHT_DISMISS,
  LOCALE_EXPR,
  cx,
  id,
  jsMessage,
  jsq,
  nz,
  or,
  path,
  signal,
  signalAttr,
  t,
  type Attrs,
} from "./markup.js";
import type {
  AccordionItemProps,
  AccordionProps,
  AppShellProps,
  AutocompleteProps,
  BarChartProps,
  ButtonProps,
  CalendarProps,
  CardProps,
  ChartSeriesProps,
  CommandGroupProps,
  CommandItemProps,
  CommandPaletteProps,
  ContextMenuProps,
  DirtyFormProps,
  DocumentProps,
  DrawerProps,
  FileUploadProps,
  FormDialogProps,
  LineChartProps,
  LocalMoneyProps,
  LocalNumberProps,
  LocalQuantityProps,
  LongRunProps,
  MultiSelectProps,
  NavGroupProps,
  NumberInputProps,
  OptionProps,
  PaginatorProps,
  PasswordInputProps,
  PermissionDeniedDialogProps,
  PickItemProps,
  PickListProps,
  PickRunProps,
  ProgressProps,
  RadioGroupProps,
  RadioOptionProps,
  RowActionProps,
  RowActionsProps,
  SearchSelectProps,
  SecretRefInputProps,
  SparklineProps,
  StepProps,
  StepperProps,
  TabListProps,
  TableToolbarProps,
  TableToolbarStateProps,
  TabsProps,
  TagInputProps,
  TimelineItemProps,
  TimelineProps,
  TreeNodeProps,
  TreeProps,
  WorkflowProgressProps,
  WorkflowStageProps,
} from "./props.js";

// What a component works out from its props: ids, expressions and the text that depends on them.

const MAX_FRACTION_DIGITS = 20;

function fractionDigits(component: string, value: string): number {
  if (!/^-?[0-9]+(\.[0-9]+)?$/.test(value)) {
    throw new TypeError(`kit: ${component}: "${escapeHtml(value)}" is not a plain decimal (-?[0-9]+(.[0-9]+)?)`);
  }
  const digits = value.split(".")[1]?.length ?? 0;
  if (digits > MAX_FRACTION_DIGITS) {
    throw new TypeError(`kit: ${component}: more than ${MAX_FRACTION_DIGITS} fraction digits`);
  }
  return digits;
}

function digitsOptions(n: number): string {
  return `minimumFractionDigits: ${n}, maximumFractionDigits: ${n}`;
}

/** Formats a decimal in the browser, in the reader's language. The string keeps every digit. */
function numberFormatExpr(options: string, value: string): string {
  return `el.firstElementChild.textContent = new Intl.NumberFormat(${LOCALE_EXPR}, {${options}}).format('${value}')`;
}

export interface AccordionModel extends AccordionProps {}
export class AccordionModel {
  constructor(props: AccordionProps) {
    Object.assign(this, props);
  }

  get itemList(): readonly AccordionItemProps[] {
    return this.items == null ? [] : this.items;
  }
}

export interface CardModel extends CardProps {}
export class CardModel {
  constructor(props: CardProps) {
    Object.assign(this, props);
  }

  get level(): number {
    const n = this.headingLevel == null ? 3 : this.headingLevel;
    if (n < 1 || n > 6) {
      throw new TypeError("card heading level must be 1 to 6");
    }
    return n;
  }
}

export interface DirtyFormModel extends DirtyFormProps {}
export class DirtyFormModel {
  constructor(props: DirtyFormProps) {
    Object.assign(this, props);
  }

  static readonly SNAPSHOT = "new URLSearchParams(new FormData(el)).toString()";
  get formAttrs(): Attrs {
    const sig = signal(this.signal);
    const m: Record<string, unknown> = {};
    m["data-signals:" + signalAttr(sig)] = "false";
    m["data-init"] = "el.dataset.snapshot = " + DirtyFormModel.SNAPSHOT;
    m["data-on:input"] = "$" + sig + " = " + DirtyFormModel.SNAPSHOT + " !== el.dataset.snapshot";
    m["data-on:reset"] = "setTimeout(() => $" + sig + " = false)";
    m["data-on:submit"] = "void 0";
    if (this.attrs != null) {
      Object.assign(m, this.attrs);
    }
    return m;
  }
  get dirty(): string {
    return "$" + signal(this.signal);
  }
}

export interface RadioGroupModel extends RadioGroupProps {}
export class RadioGroupModel {
  constructor(props: RadioGroupProps) {
    Object.assign(this, props);
  }

  get optionList(): readonly RadioOptionProps[] {
    return this.options == null ? [] : this.options;
  }
}

export interface RowActionsModel extends RowActionsProps {}
export class RowActionsModel {
  constructor(props: RowActionsProps) {
    Object.assign(this, props);
  }

  withRow(label: string | null | undefined): string {
    const l = label == null ? "" : label;
    return nz(this.rowLabel) == null ? l : l + " " + this.rowLabel;
  }
  get moreLabel(): string {
    return nz(this.rowLabel) == null ? t("kit.row_actions.more") : t("kit.row_actions.more_for", "row", this.rowLabel);
  }
  partId(kind: string, i: number): string {
    return id(this.id) + "-" + kind + i;
  }
  get menuId(): string {
    return id(this.id) + "-menu";
  }
  separatorBefore(i: number): boolean {
    const m: readonly RowActionProps[] = this.menu == null ? [] : this.menu;
    if (!m[i]!.destructive) {
      return false;
    }
    let plain = false;
    for (const a of m.slice(0, i)) {
      if (a.destructive) {
        return false;
      }
      plain = true;
    }
    return plain;
  }
}

export interface TableToolbarModel extends Omit<TableToolbarProps, "activeFilterCount"> {
  readonly activeFilterCount: number;
}
export class TableToolbarModel {
  constructor(props: TableToolbarProps) {
    Object.assign(this, props, { activeFilterCount: props.activeFilterCount ?? 0 });
  }

  state(hasFilters: boolean): TableToolbarStateProps {
    return { formId: this.id, hidden: this.hidden, clearHref: this.clearHref, clearAttrs: this.clearAttrs, activeFilterCount: this.activeFilterCount, filters: hasFilters };
  }
}

export interface PaginatorModel extends Omit<PaginatorProps, "page" | "pages" | "total" | "rows"> {
  readonly page: number;
  readonly pages: number;
  readonly total: number;
  readonly rows: number;
}
export class PaginatorModel {
  constructor(props: PaginatorProps) {
    Object.assign(this, props, { page: props.page ?? 0, pages: props.pages ?? 0, total: props.total ?? 0, rows: props.rows ?? 0 });
  }

  static readonly DEFAULT_ROWS = [50, 100, 250, 500];
  get pageCount(): number {
    return Math.max(this.pages, 1);
  }
  get currentPage(): number {
    return Math.min(Math.max(this.page, 1), this.pageCount);
  }
  get rowCount(): number {
    return this.rows <= 0 ? PaginatorModel.DEFAULT_ROWS[0]! : this.rows;
  }
  get rowChoices(): readonly number[] {
    return this.rowsOptions == null || this.rowsOptions.length === 0 ? PaginatorModel.DEFAULT_ROWS : this.rowsOptions;
  }
  href(n: number): string {
    return (this.hrefPattern == null ? "" : this.hrefPattern).replaceAll("{page}", String(n));
  }
  get window(): readonly number[] {
    const pg = this.pageCount;
    const cur = this.currentPage;
    const start = Math.max(1, Math.min(Math.max(cur - 2, 1), Math.max(pg - 4, 1)));
    const end = Math.min(start + 4, pg);
    const out: number[] = [];
    for (let n = start; n <= end; n++) {
      out.push(n);
    }
    return out;
  }
  get report(): string {
    let first = 0;
    let last = 0;
    if (this.total > 0) {
      first = (this.currentPage - 1) * this.rowCount + 1;
      last = Math.min(this.currentPage * this.rowCount, this.total);
    }
    return Messages.current().t("kit.paginator.showing", { from: first, to: last, total: this.total, noun: this.noun == null ? "" : this.noun });
  }
}

export interface TabsModel extends TabsProps {}
export class TabsModel {
  constructor(props: TabsProps) {
    Object.assign(this, props);
  }

  get initial(): string {
    if (nz(this.selected) != null) {
      return id(this.selected);
    }
    return this.tabs.length === 0 ? "" : id(this.tabs[0]!.value);
  }
  panelId(value: string): string {
    return signal(this.signal) + "-" + id(value);
  }
  is(value: string): string {
    return "$" + signal(this.signal) + " === '" + id(value) + "'";
  }
  select(value: string): string {
    return "$" + signal(this.signal) + " = '" + id(value) + "'";
  }
}

export interface LocalNumberModel extends LocalNumberProps {}
export class LocalNumberModel {
  constructor(props: LocalNumberProps) {
    Object.assign(this, props);
  }

  get expr(): string {
    const v = or(this.value, "");
    return numberFormatExpr(digitsOptions(fractionDigits("LocalNumber", v)), v);
  }
}

export interface LocalMoneyModel extends LocalMoneyProps {}
export class LocalMoneyModel {
  constructor(props: LocalMoneyProps) {
    Object.assign(this, props);
  }

  get expr(): string {
    const a = or(this.amount, "");
    fractionDigits("LocalMoney", a);
    let opts = "style: 'currency', currency: '" + this.code + "'";
    if (this.digits != null) {
      if (this.digits < 0 || this.digits > MAX_FRACTION_DIGITS) {
        throw new TypeError("kit: LocalMoney: digits must be 0 to " + MAX_FRACTION_DIGITS);
      }
      opts += ", " + digitsOptions(this.digits);
    }
    return numberFormatExpr(opts, a);
  }
  get code(): string {
    if (this.currency == null || !/^[A-Z]{3}$/.test(this.currency)) {
      throw new TypeError("kit: LocalMoney: " + escapeHtml(this.currency ?? null) + " is not a currency code (three capital letters)");
    }
    return this.currency;
  }
}

export interface LocalQuantityModel extends LocalQuantityProps {}
export class LocalQuantityModel {
  constructor(props: LocalQuantityProps) {
    Object.assign(this, props);
  }

  get expr(): string {
    const v = or(this.value, "");
    return numberFormatExpr(digitsOptions(fractionDigits("LocalQuantity", v)), v);
  }
}

export interface DrawerModel extends DrawerProps {}
export class DrawerModel {
  constructor(props: DrawerProps) {
    Object.assign(this, props);
  }

  get showExpr(): string {
    return "$" + signal(this.signal) + " !== ''";
  }
  get escapeExpr(): string {
    const s = "$" + signal(this.signal);
    return "evt.key === 'Escape' && "
        + s
        + " !== '' && !document.querySelector('dialog[open]:not([data-drawer]), [popover]:popover-open') && ("
        + s
        + " = '')";
  }
  get closeExpr(): string {
    return "$" + signal(this.signal) + " = ''";
  }
}

export interface FormDialogModel extends FormDialogProps {}
export class FormDialogModel {
  constructor(props: FormDialogProps) {
    Object.assign(this, props);
  }

  static readonly SNAPSHOT = "new URLSearchParams(new FormData(el)).toString()";
  static errorId(dialogId: string): string {
    return id(dialogId) + "-error";
  }
  static formId(dialogId: string): string {
    return id(dialogId) + "-form";
  }
  get dirty(): string {
    return "$" + signal(this.signal) + "Dirty";
  }
  get busy(): string {
    return "$" + signal(this.signal) + "Busy";
  }
  get dismissExpr(): string {
    return this.dirty
        + " ? document.getElementById('"
        + id(this.id)
        + "-discard').showModal() : document.getElementById('"
        + id(this.id)
        + "').close()";
  }
  get dialogAttrs(): Attrs {
    const a: Record<string, unknown> = {};
    a["data-on:click"] = "evt.target === el && (" + this.dismissExpr + ")";
    a["data-on:cancel"] = this.dirty
            + " && (evt.preventDefault(), document.getElementById('"
            + id(this.id)
            + "-discard').showModal())";
    if (this.open) {
      a["open"] = true;
      a["data-init"] = "el.removeAttribute('open'); el.showModal()";
    }
    return a;
  }
  get signalsExpr(): string {
    return "{" + signal(this.signal) + "Dirty: false, " + signal(this.signal) + "Busy: false}";
  }
  get busyName(): string {
    return signal(this.signal) + "Busy";
  }
  get dirtyExpr(): string {
    return this.dirty + " = " + FormDialogModel.SNAPSHOT + " !== el.dataset.snapshot";
  }
  get ariaBusyExpr(): string {
    return this.busy + " ? 'true' : 'false'";
  }
  get submitDisabledExpr(): string {
    return this.requireChange ? this.busy + " || !" + this.dirty : this.busy;
  }
}

export interface AutocompleteModel extends AutocompleteProps {}
export class AutocompleteModel {
  constructor(props: AutocompleteProps) {
    Object.assign(this, props);
  }

  static listId(of: string): string {
    return id(of) + "-options";
  }
  get searchExpr(): string {
    return "@get('"
        + path(this.source)
        + "?list="
        + AutocompleteModel.listId(this.id)
        + "&q=' + encodeURIComponent(el.value))";
  }
}

export interface PickItemModel extends PickItemProps {}
export class PickItemModel {
  constructor(props: PickItemProps) {
    Object.assign(this, props);
  }

  get token(): string {
    return or(this.key, this.value);
  }
  get picked(): boolean {
    return !!(this.checked || this.locked);
  }
}

export interface PickRunModel extends Omit<PickRunProps, "items"> {
  readonly items: readonly PickItemModel[] | undefined;
}
export class PickRunModel {
  constructor(props: PickRunProps) {
    Object.assign(this, props, { items: props.items?.map((it) => new PickItemModel(it)) });
  }

  get filterText(): string {
    return (this.items ?? []).map((it) => PickListModel.filterText(it)).join(" ");
  }
  get hasLocked(): boolean {
    return (this.items ?? []).some((it) => it.locked);
  }
  get hasPick(): boolean {
    return (this.items ?? []).some((it) => it.picked);
  }
  get members(): string {
    return JSON.stringify((this.items ?? []).filter((it) => !it.locked).map((it) => it.value));
  }
}

export interface PickListModel extends Omit<PickListProps, "items"> {
  readonly items: readonly PickItemModel[] | undefined;
}
export class PickListModel {
  constructor(props: PickListProps) {
    Object.assign(this, props, { items: props.items?.map((it) => new PickItemModel(it)) });
  }

  static readonly NOTIFY_INPUT = "; const f = el.closest('form'); queueMicrotask(() => f && f.dispatchEvent(new Event('input', {bubbles: true})))";
  get list(): readonly PickItemModel[] {
    return this.items == null ? [] : this.items;
  }
  /** The items in their groups: one after another with the same group are shown together. */
  get runs(): readonly PickRunModel[] {
    const runs: { group: string | undefined; items: PickItemModel[] }[] = [];
    for (const it of this.list) {
      const group = nz(it.group);
      if (runs.length === 0 || runs.at(-1)!.group !== group) runs.push({ group, items: [] });
      runs.at(-1)!.items.push(it);
    }
    return runs.map((run) => new PickRunModel(run));
  }
  itemId(token: string): string {
    return id((this.itemIdPrefix == null ? "" : this.itemIdPrefix) + token);
  }
  bindAttrs(it: PickItemModel): Attrs {
    return it.locked ? {} : { ["data-bind:" + signalAttr(this.signal)]: true };
  }
  get signals(): string {
    const slots: string[] = [];
    for (const it of this.list) {
      if (!it.locked) {
        slots.push(it.checked ? PickListModel.quote(it.value) : "''");
      }
    }
    const arr = slots.length === 0 ? "[]" : "[" + slots.join(", ") + "]";
    return "{" + signal(this.signal) + ": " + arr + ", " + signal(this.filterSignal) + ": ''}";
  }
  static quote(v: string): string {
    return "'"
        + v.replaceAll("\\", "\\\\")
            .replaceAll("'", "\\'")
            .replaceAll("\r", "\\r")
            .replaceAll("\n", "\\n")
            .replaceAll("<", "\\x3c")
        + "'";
  }
  get formAttributes(): Attrs {
    const a: Record<string, unknown> = {};
    if (nz(this.action) != null) {
      a["method"] = "post";
      a["action"] = this.action;
    }
    if (this.formAttrs != null) {
      Object.assign(a, this.formAttrs);
    }
    return a;
  }
  get filterExpr(): string {
    const q = "$" + signal(this.filterSignal);
    return "!" + q + ".trim() || el.dataset.filterText.includes(" + q + ".trim().toLowerCase())";
  }
  get picked(): number {
    let n = 0;
    for (const it of this.list) {
      if (it.picked) {
        n++;
      }
    }
    return n;
  }
  get countExpr(): string {
    const locked = this.list.filter((it) => it.locked).length;
    const n = "$" + signal(this.signal) + ".filter(Boolean).length";
    return locked === 0 ? n : n + " + " + locked;
  }
  get groupPickedExpr(): string {
    return "JSON.parse(el.dataset.members).some(v => $" + signal(this.signal) + ".includes(v))";
  }
  get selectShownExpr(): string {
    const s = "$" + signal(this.signal);
    return "const c = [...document.getElementById('"
        + id(this.id)
        + "').querySelectorAll('input[type=checkbox]:not(:disabled)')]; "
        + s
        + " = c.map((x, i) => x.closest('label').style.display === 'none' ? "
        + s
        + "[i] : x.value)"
        + PickListModel.NOTIFY_INPUT;
  }
  get clearExpr(): string {
    const s = "$" + signal(this.signal);
    return s + " = " + s + ".map(() => '')" + PickListModel.NOTIFY_INPUT;
  }
  static filterText(it: PickItemModel): string {
    let text =
        or(it.name, "")
            + " "
            + or(it.code, "")
            + " "
            + or(it.description, "");
    return text.trim().toLowerCase();
  }
}

export interface MultiSelectModel extends Omit<MultiSelectProps, "maxLabels"> {
  readonly maxLabels: number;
}
export class MultiSelectModel {
  constructor(props: MultiSelectProps) {
    Object.assign(this, props, { maxLabels: props.maxLabels ?? 0 });
  }

  static readonly SUMMARY_EXPR = "const c = [...el.querySelectorAll('.fc-multiselect-option input:checked')].map(i => i.nextElementSibling.textContent); el.querySelector('.fc-multiselect-summary').textContent = c.length === 0 ? el.dataset.placeholder : c.length <= +el.dataset.maxLabels ? c.join(', ') : el.dataset.manyLabel.replace('{0}', c.length)";
  static chipsExpr(): string {
    return "; const ch = el.closest('.fc-form-field').querySelector('.fc-multiselect-chips'); ch.replaceChildren(...[...el.querySelectorAll('.fc-multiselect-option input:checked')].map(i => { const s = document.createElement('span'); s.className = 'fc-multiselect-chip'; s.dataset.value = i.value; const t = document.createElement('span'); t.textContent = i.nextElementSibling.textContent; const b = document.createElement('button'); b.type = 'button'; b.className = 'fc-multiselect-chip-remove'; b.setAttribute('aria-label', "
        + jsMessage("kit.multiselect.remove", "label", "t.textContent")
        + "); b.textContent = '\u00d7'; s.append(t, b); return s }))";
  }
  static readonly REMOVE_CHIP_EXPR = "const b = evt.target.closest('button'); if (b) { const d = el.closest('.fc-form-field').querySelector('details'); const i = [...d.querySelectorAll('input')].find(i => i.value === b.parentElement.dataset.value); i.checked = false; i.dispatchEvent(new Event('change', {bubbles: true})) }";
  static summaryId(of: string): string {
    return id(of) + "-summary";
  }
  static optionsId(of: string): string {
    return id(of) + "-options";
  }
  get list(): readonly OptionProps[] {
    return this.options == null ? [] : this.options;
  }
  checked(value: string): boolean {
    return this.selected != null && this.selected.includes(value);
  }
  get chosen(): readonly OptionProps[] {
    return this.list.filter((o) => this.checked(o.value));
  }
  get labelLimit(): number {
    return this.maxLabels <= 0 ? 2 : this.maxLabels;
  }
  get summary(): string {
    const labels: string[] = this.chosen.map((it) => it.label);
    if (labels.length === 0) {
      return this.placeholder == null ? "" : this.placeholder;
    }
    if (labels.length <= this.labelLimit) {
      return labels.join(", ");
    }
    return or(this.manyLabel, t("kit.multiselect.selected", "count", "{0}")).replaceAll("{0}", String(labels.length));
  }
  get detailsAttrs(): Attrs {
    const a: Record<string, unknown> = {};
    a["data-placeholder"] = this.placeholder == null ? "" : this.placeholder;
    a["data-max-labels"] = String(this.labelLimit);
    a["data-many-label"] = or(this.manyLabel, t("kit.multiselect.selected", "count", "{0}"));
    a["data-on:change"] = this.chips ? MultiSelectModel.SUMMARY_EXPR + MultiSelectModel.chipsExpr() : MultiSelectModel.SUMMARY_EXPR;
    if (this.open) {
      a["open"] = true;
    }
    return a;
  }
  get filterExpr(): string {
    const s = "$" + signal(this.signal);
    return "!" + s + ".trim() || el.dataset.filterText.includes(" + s + ".trim().toLowerCase())";
  }
  optionLabelAttrs(o: OptionProps): Attrs {
    if (!this.search) {
      return {};
    }
    let text =
        o.label === o.value
            ? o.label.toLowerCase()
            : (o.label + " " + o.value).toLowerCase();
    return { "data-filter-text": text, "data-show": this.filterExpr };
  }
  signalAttrs(kind: string): Attrs {
    const key = kind + ":" + signalAttr(signal(this.signal));
    return kind === "data-bind" ? { [key]: true } : { [key]: "''" };
  }
}

export interface SearchSelectModel extends SearchSelectProps {}
export class SearchSelectModel {
  constructor(props: SearchSelectProps) {
    Object.assign(this, props);
  }

  hrefOf(value: string): string {
    if (this.href == null) {
      throw new TypeError("kit: searchSelect: href is required in link mode (set name for form mode)");
    }
    return this.href(value);
  }
  static readonly TOGGLE_EXPR = "el.open && el.querySelector('.fc-multiselect-search').focus()";
  static readonly INVALID_EXPR = "el.open = true";
  static readonly FORM_CHANGE_EXPR = "if (evt.target.matches('input[type=radio]')) { const r = el.querySelector('.fc-multiselect-options input:checked'); el.querySelector('.fc-multiselect-summary').textContent = r && r.value ? r.nextElementSibling.textContent : el.dataset.placeholder; if (!evt.target.matches(':focus-visible')) el.open = false }";
  static readonly CHOOSE_EXPR = "const d = el.closest('details'); d.querySelector('.fc-multiselect-summary').textContent = el.textContent; d.querySelectorAll('[role=option]').forEach(o => o.setAttribute('aria-selected', o === el)); d.open = false";
  get opts(): readonly OptionProps[] {
    return this.options == null ? [] : this.options;
  }
  get summary(): string {
    for (const o of this.opts) {
      if (o.value === this.selected) {
        return o.label;
      }
    }
    return this.placeholder == null ? "" : this.placeholder;
  }
  get filterExpr(): string {
    const s = "$" + signal(this.signal);
    return "!" + s + ".trim() || el.dataset.filterText.includes(" + s + ".trim().toLowerCase())";
  }
  get emptyExpr(): string {
    const s = "$" + signal(this.signal);
    return s
        + ".trim() && ![...el.parentElement.querySelectorAll('[data-filter-text]')].some(o => o.dataset.filterText.includes("
        + s
        + ".trim().toLowerCase()))";
  }
  get form(): boolean {
    return this.name != null && this.name.length > 0;
  }
  get hasSelected(): boolean {
    return this.opts.some((o) => o.value === this.selected);
  }
  get showNone(): boolean {
    return this.form && this.placeholder != null && this.placeholder.length > 0 && !this.required;
  }
  get detailsClass(): string {
    const c = this.form && this.disabled ? "fc-multiselect fc-multiselect-disabled" : "fc-multiselect";
    return this.embedded ? cx(c, this.class) : c;
  }
  get labelClass(): string {
    return this.embedded ? "fc-sr-only" : "fc-field-label";
  }
  get detailsAttributes(): Attrs {
    const a: Record<string, unknown> = {};
    a["data-on:toggle"] = SearchSelectModel.TOGGLE_EXPR;
    if (this.form) {
      a["data-placeholder"] = this.placeholder == null ? "" : this.placeholder;
      a["data-on:change"] = SearchSelectModel.FORM_CHANGE_EXPR;
      if (this.required) {
        a["data-on:invalid__capture"] = SearchSelectModel.INVALID_EXPR;
      }
    }
    return a;
  }
  get summaryAttributes(): Attrs {
    const a: Record<string, unknown> = {};
    if (this.form) {
      if (this.disabled) {
        a["aria-disabled"] = "true";
        a["tabindex"] = "-1";
      }
      if (this.invalid) {
        a["aria-invalid"] = "true";
      }
      if (this.describedBy != null && this.describedBy.length > 0) {
        a["aria-describedby"] = this.describedBy;
      }
    }
    return a;
  }
  optionLabelAttributes(o: OptionProps): Attrs {
    const label = o.label;
    const a: Record<string, unknown> = {};
    a["data-filter-text"] = (label === o.value ? label : label + " " + o.value).toLowerCase();
    a["data-show"] = this.filterExpr;
    return a;
  }
  optionAttributes(o: OptionProps): Attrs {
    const label = o.label;
    const a: Record<string, unknown> = {};
    a["data-filter-text"] = (label === o.value ? label : label + " " + o.value).toLowerCase();
    a["data-show"] = this.filterExpr;
    a["data-on:click"] = SearchSelectModel.CHOOSE_EXPR;
    if (this.optionAttrs != null) {
      for (const [name, value] of Object.entries(this.optionAttrs)) {
        if (name === "data-on:click__prevent") {
          a[name] = SearchSelectModel.CHOOSE_EXPR + "; " + value;
          delete a["data-on:click"];
        } else {
          a[name] = value;
        }
      }
    }
    return a;
  }
}

export interface PasswordInputModel extends PasswordInputProps {}
export class PasswordInputModel {
  constructor(props: PasswordInputProps) {
    Object.assign(this, props);
  }

  get scoreExpr(): string {
    return "const v = el.value; $"
        + signal(this.signal)
        + "Score = !v ? 0 : v.length < 8 ? 1 : Math.min(4, 1 + (v.length >= 12) + (v.length >= 16) + (/[a-z]/.test(v) && /[A-Z]/.test(v)) + /\\d/.test(v) + /[^A-Za-z0-9]/.test(v))";
  }
  get signals(): string {
    return "{" + signal(this.signal) + "Show: false, " + signal(this.signal) + "Score: 0}";
  }
  get shown(): string {
    return "$" + signal(this.signal) + "Show";
  }
  get strengthText(): string {
    return "['', "
        + jsq(t("kit.password.weak"))
        + ", "
        + jsq(t("kit.password.fair"))
        + ", "
        + jsq(t("kit.password.good"))
        + ", "
        + jsq(t("kit.password.strong"))
        + "][$"
        + signal(this.signal)
        + "Score]";
  }
  get scoreAttr(): string {
    return "String($" + signal(this.signal) + "Score)";
  }
  get describedByIds(): string | undefined {
    const err = nz(this.describedBy);
    if (!this.meter) {
      return err;
    }
    return id(this.id) + "-strength" + (err == null ? "" : " " + err);
  }
}

export interface SecretRefInputModel extends SecretRefInputProps {}
export class SecretRefInputModel {
  constructor(props: SecretRefInputProps) {
    Object.assign(this, props);
  }

  static readonly PATTERN = "([a-z0-9]+(-[a-z0-9]+)*:)?[a-z0-9]+(-[a-z0-9]+)*";
  get describedByIds(): string {
    const err = nz(this.describedBy);
    return id(this.id) + "-help" + (err == null ? "" : " " + err);
  }
}

export interface PermissionDeniedDialogModel extends PermissionDeniedDialogProps {}
export class PermissionDeniedDialogModel {
  constructor(props: PermissionDeniedDialogProps) {
    Object.assign(this, props);
  }

  static kindOf(message: string): string {
    const m = message.toLowerCase();
    for (const w of ["session", "expired", "authenticated"]) {
      if (m.includes(w)) {
        return "session";
      }
    }
    return "denied";
  }
  get expired(): boolean {
    return Classes.oneOf(this.kind, "denied", "permission-denied kind", "denied", "session") === "session";
  }
  static required(rule: string, value: string | null | undefined): string {
    if (value == null || value.length === 0) {
      throw new TypeError(rule + " (the kit names no application path; contract section 7)");
    }
    return value;
  }
  get home(): string {
    return PermissionDeniedDialogModel.required("homeUrl is required when kind is denied", this.homeUrl);
  }
  get login(): string {
    return PermissionDeniedDialogModel.required("loginUrl is required when kind is session", this.loginUrl);
  }
  get dialogAttrs(): Attrs {
    const a: Record<string, unknown> = {};
    if (this.expired) {
      a["closedby"] = "none";
      a["data-on:cancel"] = "evt.preventDefault()";
    } else {
      a["closedby"] = "any";
      a["data-on:click"] = LIGHT_DISMISS;
    }
    if (this.open) {
      a["data-init"] = "el.showModal()";
    }
    return a;
  }
}

export interface TabListModel extends TabListProps {}
export class TabListModel {
  constructor(props: TabListProps) {
    Object.assign(this, props);
  }

  static readonly KEYS_EXPR = "const t = [...el.querySelectorAll('[role=tab]')]; const i = t.indexOf(document.activeElement); const k = evt.key; const n = k === 'ArrowRight' ? (i + 1) % t.length : k === 'ArrowLeft' ? (i - 1 + t.length) % t.length : k === 'Home' ? 0 : k === 'End' ? t.length - 1 : -1; if (i >= 0 && n >= 0) { evt.preventDefault(); t[n].focus(); t[n].click() }";
  get initial(): string {
    if (nz(this.selected) != null) {
      return id(this.selected);
    }
    return this.tabs.length === 0 ? "" : id(this.tabs[0]!.value);
  }
  get queryParam(): string {
    return id(or(this.param, "tab"));
  }
  tabId(value: string): string {
    return id(this.id) + "-tab-" + id(value);
  }
  panelId(value: string): string {
    return id(this.id) + "-panel-" + id(value);
  }
  is(value: string): string {
    return "$" + signal(this.signal) + " === '" + id(value) + "'";
  }
  select(value: string): string {
    return "$"
        + signal(this.signal)
        + " = '"
        + id(value)
        + "'; const u = new URL(location.href); u.searchParams.set('"
        + this.queryParam
        + "', '"
        + id(value)
        + "'); history.replaceState(null, '', u)";
  }
}

export interface NavGroupModel extends NavGroupProps {}
export class NavGroupModel {
  constructor(props: NavGroupProps) {
    Object.assign(this, props);
  }


}

export interface AppShellModel extends Omit<AppShellProps, "navScroll" | "nav"> {
  readonly navScroll: number;
  readonly nav: readonly NavGroupModel[] | undefined;
}
export class AppShellModel {
  constructor(props: AppShellProps) {
    Object.assign(this, props, { navScroll: props.navScroll ?? 0, nav: props.nav?.map((it) => new NavGroupModel(it)) });
  }


}

export interface TagInputModel extends Omit<TagInputProps, "max" | "maxLength"> {
  readonly max: number;
  readonly maxLength: number;
}
export class TagInputModel {
  constructor(props: TagInputProps) {
    Object.assign(this, props, { max: props.max ?? 0, maxLength: props.maxLength ?? 0 });
  }

  static readonly CLICK_EXPR = "const b = evt.target.closest('.fc-tags-remove'); if (b) { b.closest('.fc-tags-item').remove(); el.dispatchEvent(new Event('input', {bubbles: true})) }; el.querySelector('.fc-tags-entry').focus()";
  static readonly KEY_EXPR = "const t = evt.target; if (!evt.isComposing && t.matches('.fc-tags-entry')) { if (evt.key === ',' || (evt.key === 'Enter' && t.value.trim())) { evt.preventDefault(); t.dispatchEvent(new Event('change', {bubbles: true})) } else if (evt.key === 'Backspace' && !t.value) { const last = el.querySelector('.fc-tags-list > :last-child'); if (last) { last.remove(); el.dispatchEvent(new Event('input', {bubbles: true})) } } }";
  get addExpr(): string {
    return "const t = evt.target; if (t.matches('.fc-tags-entry')) { const list = el.querySelector('.fc-tags-list'); t.value.split(',').map(v => v.trim()).filter(Boolean).forEach(v => { if ([...list.querySelectorAll('input')].some(i => i.value === v) || (el.dataset.max && list.children.length >= Number(el.dataset.max))) { return } const item = el.querySelector('.fc-tags-proto > li').cloneNode(true); item.querySelector('span').textContent = v; const i = item.querySelector('input'); i.disabled = false; i.value = v; item.querySelector('button').setAttribute('aria-label', "
        + jsMessage("kit.tags.remove", "label", "v")
        + "); list.append(item) }); t.value = ''; el.dispatchEvent(new Event('input', {bubbles: true})) }";
  }
  get fieldName(): string {
    if (nz(this.name) == null) {
      throw new TypeError("kit: tag input: name is required: every value posts under it (tag-input.md)");
    }
    return this.name;
  }
  get valueList(): readonly string[] {
    return this.values == null ? [] : this.values;
  }
}

export interface FileUploadModel extends Omit<FileUploadProps, "maxBytes"> {
  readonly maxBytes: number;
}
export class FileUploadModel {
  constructor(props: FileUploadProps) {
    Object.assign(this, props, { maxBytes: props.maxBytes ?? 0 });
  }

  static readonly OVER_EXPR = "el.classList.add('fc-upload-over')";
  static readonly LEAVE_EXPR = "el.contains(evt.relatedTarget) || el.classList.remove('fc-upload-over')";
  static readonly DROP_EXPR = "el.classList.remove('fc-upload-over'); const i = el.querySelector('.fc-upload-input'); const f = evt.dataTransfer.files; if (!i.disabled && f.length) { if (i.multiple) { i.files = f } else { const d = new DataTransfer(); d.items.add(f[0]); i.files = d.files }; i.dispatchEvent(new Event('change', {bubbles: true})) }";
  static readonly CHECK_EXPR = "const big = [...el.files].some(f => f.size > Number(el.dataset.maxBytes)); el.setCustomValidity(big ? el.dataset.tooLarge : ''); big && el.reportValidity()";
  get titleText(): string {
    if (this.title != null && this.title.length > 0) {
      return this.title;
    }
    return t(this.multiple ? "kit.upload.title_multiple" : "kit.upload.title");
  }
  get describedByIds(): string | undefined {
    if (nz(this.hint) == null) {
      return nz(this.describedBy);
    }
    return cx(id(this.id) + "-hint", this.describedBy);
  }
}

export interface StepperModel extends StepperProps {}
export class StepperModel {
  constructor(props: StepperProps) {
    Object.assign(this, props);
  }

  get stepList(): readonly StepProps[] {
    return this.steps == null ? [] : this.steps;
  }
  get classes(): string {
    const vertical = Classes.oneOf(this.orientation, "horizontal", "orientation", "horizontal", "vertical") === "vertical";
    return cx("fc-stepper", vertical ? "fc-stepper-vertical" : undefined, this.class);
  }
  get currentIndex(): number {
    if (this.current == null || this.current.length === 0) {
      return -1;
    }
    const all: readonly StepProps[] = this.stepList;
    for (let i = 0; i < all.length; i++) {
      if (this.current === all[i]!.value) {
        return i;
      }
    }
    return -1;
  }
  state(i: number, currentIndex: number): string {
    if (this.complete || (currentIndex >= 0 && i < currentIndex)) {
      return "complete";
    }
    return i === currentIndex ? "current" : "upcoming";
  }
}

export interface TreeNodeModel extends Omit<TreeNodeProps, "children"> {
  readonly children: readonly TreeNodeModel[] | undefined;
}
export class TreeNodeModel {
  constructor(props: TreeNodeProps) {
    Object.assign(this, props, { children: props.children?.map((it) => new TreeNodeModel(it)) });
  }

  get childList(): readonly TreeNodeModel[] {
    return this.children == null ? [] : this.children;
  }
  get isBranch(): boolean {
    return this.branch || this.childList.length > 0;
  }
  get hasCurrent(): boolean {
    if (this.current) {
      return true;
    }
    for (const c of this.childList) {
      if (c.hasCurrent) {
        return true;
      }
    }
    return false;
  }
  get startsOpen(): boolean {
    if (this.open) {
      return true;
    }
    for (const c of this.childList) {
      if (c.hasCurrent) {
        return true;
      }
    }
    return false;
  }
}

export interface TreeModel extends Omit<TreeProps, "nodes"> {
  readonly nodes: readonly TreeNodeModel[] | undefined;
}
export class TreeModel {
  constructor(props: TreeProps) {
    Object.assign(this, props, { nodes: props.nodes?.map((it) => new TreeNodeModel(it)) });
  }

  get nodeList(): readonly TreeNodeModel[] {
    return this.nodes == null ? [] : this.nodes;
  }
}

export interface ContextMenuModel extends ContextMenuProps {}
export class ContextMenuModel {
  constructor(props: ContextMenuProps) {
    Object.assign(this, props);
  }

  get itemList(): readonly RowActionProps[] {
    return this.items == null ? [] : this.items;
  }
  separatorBefore(i: number): boolean {
    const all: readonly RowActionProps[] = this.itemList;
    if (i === 0 || !all[i]!.destructive) {
      return false;
    }
    for (const a of all.slice(0, i)) {
      if (a.destructive) {
        return false;
      }
    }
    return true;
  }
  hintId(i: number): string {
    return id(this.id) + "-m" + i;
  }
}

export interface CommandItemModel extends CommandItemProps {}
export class CommandItemModel {
  constructor(props: CommandItemProps) {
    Object.assign(this, props);
  }

  get filterText(): string {
    const l = or(this.label, "").toLowerCase();
    if (this.keywords == null || this.keywords.length === 0) {
      return l;
    }
    return l + " " + this.keywords.toLowerCase();
  }
}

export interface CommandGroupModel extends Omit<CommandGroupProps, "items"> {
  readonly items: readonly CommandItemModel[] | undefined;
}
export class CommandGroupModel {
  constructor(props: CommandGroupProps) {
    Object.assign(this, props, { items: props.items?.map((it) => new CommandItemModel(it)) });
  }

  get itemList(): readonly CommandItemModel[] {
    return this.items == null ? [] : this.items;
  }
}

export interface CommandPaletteModel extends Omit<CommandPaletteProps, "groups"> {
  readonly groups: readonly CommandGroupModel[] | undefined;
}
export class CommandPaletteModel {
  constructor(props: CommandPaletteProps) {
    Object.assign(this, props, { groups: props.groups?.map((it) => new CommandGroupModel(it)) });
  }

  static readonly SHORTCUT_EXPR = "if ((evt.metaKey || evt.ctrlKey) && evt.key.toLowerCase() === 'k') { evt.preventDefault(); el.open ? el.close() : el.showModal() }";
  static readonly KEY_EXPR = "const items = [...el.querySelectorAll('.fc-command-item')].filter(i => i.style.display !== 'none'); const at = items.indexOf(document.activeElement); if (evt.key === 'ArrowDown') { evt.preventDefault(); (items[at + 1] || items[0])?.focus() } else if (evt.key === 'ArrowUp') { evt.preventDefault(); (at > 0 ? items[at - 1] : el.querySelector('.fc-command-input')).focus() } else if (evt.key === 'Enter' && evt.target.matches('.fc-command-input')) { evt.preventDefault(); items[0]?.click() }";
  static readonly CLICK_EXPR = "(evt.target === el || evt.target.closest('.fc-command-item')) && el.close()";
  get groupList(): readonly CommandGroupModel[] {
    return this.groups == null ? [] : this.groups;
  }
  get query(): string {
    return "$" + signal(this.signal) + ".trim()";
  }
  get anyMatch(): string {
    return "[...el.parentElement.querySelectorAll('[data-filter-text]')].some(o => o.dataset.filterText.includes(" + this.query + ".toLowerCase()))";
  }
  get itemShow(): string {
    return "!" + this.query + " || el.dataset.filterText.includes(" + this.query + ".toLowerCase())";
  }
  get groupShow(): string {
    return "!" + this.query + " || " + this.anyMatch;
  }
  get emptyShow(): string {
    return this.query + " && !" + this.anyMatch;
  }
  get closeExpr(): string {
    return "$" + signal(this.signal) + " = ''";
  }
  get dialogAttrs(): Attrs {
    const a: Record<string, unknown> = {};
    a["data-signals:" + signalAttr(this.signal)] = "''";
    if (!this.noShortcut) {
      a["data-on:keydown__window"] = CommandPaletteModel.SHORTCUT_EXPR;
    }
    return a;
  }
  get bindAttrs(): Attrs {
    return { ["data-bind:" + signalAttr(this.signal)]: true };
  }
  groupId(i: number): string {
    return id(this.id) + "-g" + i;
  }
  get placeholderText(): string {
    return or(this.placeholder, t("kit.command.placeholder"));
  }
  get labelText(): string {
    return or(this.label, t("kit.command.label"));
  }
  get emptyLabel(): string {
    return or(this.emptyText, t("kit.command.no_matches"));
  }
}

export interface TimelineItemModel extends TimelineItemProps {}
export class TimelineItemModel {
  constructor(props: TimelineItemProps) {
    Object.assign(this, props);
  }

  get toneAttr(): string | undefined {
    const t = Classes.oneOf(this.tone, "default", "tone", "default", "success", "info", "warn", "danger");
    return t === "default" ? undefined : t;
  }
}

export interface TimelineModel extends Omit<TimelineProps, "items"> {
  readonly items: readonly TimelineItemModel[] | undefined;
}
export class TimelineModel {
  constructor(props: TimelineProps) {
    Object.assign(this, props, { items: props.items?.map((it) => new TimelineItemModel(it)) });
  }

  get itemList(): readonly TimelineItemModel[] {
    return this.items == null ? [] : this.items;
  }
}

export interface LongRunModel extends Omit<LongRunProps, "done" | "total"> {
  readonly done: number;
  readonly total: number;
}
export class LongRunModel {
  constructor(props: LongRunProps) {
    Object.assign(this, props, { done: props.done ?? 0, total: props.total ?? 0 });
  }

  static readonly STATES = ["QUEUED", "RUNNING", "SUCCEEDED", "FAILED", "CANCELLED"];
  get checkedState(): string {
    if (!LongRunModel.STATES.includes(this.state)) {
      throw new TypeError("unknown long-run state (contract section 3 rule 5: an unknown variant or size is refused)");
    }
    if (this.done < 0 || this.total < 0) {
      throw new TypeError("long-run counts must not be negative");
    }
    return this.state;
  }
  get active(): boolean {
    const s = this.checkedState;
    return s === "QUEUED" || s === "RUNNING";
  }
  get stateAttr(): string {
    return this.checkedState.toLowerCase();
  }
  get severity(): string {
    switch (this.checkedState) {
      case "QUEUED": return "secondary";
      case "RUNNING": return "info";
      case "SUCCEEDED": return "success";
      case "FAILED": return "danger";
      default: return "warn";
    }
  }
  get stateText(): string {
    switch (this.checkedState) {
      case "QUEUED": return t("kit.long_run.state.queued");
      case "RUNNING": return t("kit.long_run.state.running");
      case "SUCCEEDED": return t("kit.long_run.state.succeeded");
      case "FAILED": return t("kit.long_run.state.failed");
      default: return t("kit.long_run.state.cancelled");
    }
  }
  get titleId(): string {
    return id(this.id) + "-title";
  }
  get titleText(): string {
    const title = nz(this.title);
    return title ?? t("kit.long_run.title");
  }
  get livePath(): string | undefined {
    return nz(this.live) == null || !this.active ? undefined : path(this.live);
  }
  get liveInit(): string | undefined {
    return this.livePath == null ? undefined : "@get(el.dataset.liveUrl, {retry: 'always'})";
  }
  get cancelPath(): string | undefined {
    return nz(this.cancelAction) == null || !this.active || this.cancelRequested ? undefined : path(this.cancelAction);
  }
  get resultLink(): string | undefined {
    return this.checkedState === "SUCCEEDED" ? nz(this.resultHref) : undefined;
  }
  get bar(): ProgressProps {
    if (this.checkedState === "RUNNING" && this.total > 0) {
      return { value: Math.min(this.done, this.total), max: this.total, label: this.titleText };
    }
    return { label: this.titleText };
  }
  get countText(): string | undefined {
    if (this.total > 0) {
      return Messages.current().t("kit.long_run.count", { done: String(this.done), total: String(this.total) });
    }
    if (this.done > 0) {
      return t("kit.long_run.count_unknown", "done", String(this.done));
    }
    return undefined;
  }
  get resultButton(): ButtonProps {
    return { variant: "outline", size: "sm", href: this.resultLink, icon: "download" };
  }
  get cancelButton(): ButtonProps {
    const attrs: Record<string, unknown> = {};
    attrs["data-action"] = this.cancelPath;
    attrs["data-on:click"] = "@post(el.dataset.action, {retryMaxCount: 0})";
    return { variant: "outline", size: "sm", icon: "ban", attrs: attrs };
  }
}

export interface WorkflowStageModel extends WorkflowStageProps {}
export class WorkflowStageModel {
  constructor(props: WorkflowStageProps) {
    Object.assign(this, props);
  }

  get badgeVariant(): string {
    switch (this.status) {
      case "done": return "success";
      case "current": return "info";
      case "failed": return "destructive";
      default: return "outline";
    }
  }
}

export interface WorkflowProgressModel extends Omit<WorkflowProgressProps, "stages"> {
  readonly stages: readonly WorkflowStageModel[] | undefined;
}
export class WorkflowProgressModel {
  constructor(props: WorkflowProgressProps) {
    Object.assign(this, props, { stages: props.stages?.map((it) => new WorkflowStageModel(it)) });
  }

  static readonly STATES = [ "QUEUED", "RUNNING", "SLEEPING", "WAITING", "RETRYING", "COMPLETED", "FAILED", "CANCELLED"];
  get checkedState(): string {
    if (!WorkflowProgressModel.STATES.includes(this.state)) {
      throw new TypeError("unknown workflow state: " + this.state);
    }
    return this.state;
  }
  get active(): boolean {
    const s = this.checkedState;
    return !(s === "COMPLETED") && !(s === "FAILED") && !(s === "CANCELLED");
  }
  get stateAttr(): string {
    return this.checkedState.toLowerCase();
  }
  get severity(): string {
    switch (this.checkedState) {
      case "RUNNING": return "info";
      case "WAITING": case "RETRYING": return "warn";
      case "COMPLETED": return "success";
      case "FAILED": return "danger";
      default: return "secondary";
    }
  }
  get stateText(): string {
    switch (this.checkedState) {
      case "QUEUED": return t("kit.workflow.state.queued");
      case "RUNNING": return t("kit.workflow.state.running");
      case "SLEEPING": return t("kit.workflow.state.sleeping");
      case "WAITING": return t("kit.workflow.state.waiting");
      case "RETRYING": return t("kit.workflow.state.retrying");
      case "COMPLETED": return t("kit.workflow.state.completed");
      case "FAILED": return t("kit.workflow.state.failed");
      default: return t("kit.workflow.state.cancelled");
    }
  }
  get titleId(): string {
    return id(this.id) + "-title";
  }
  get titleText(): string {
    const title = nz(this.title);
    return title ?? t("kit.workflow.title");
  }
  get livePath(): string | undefined {
    return nz(this.live) == null || !this.active ? undefined : path(this.live);
  }
  get liveInit(): string | undefined {
    return this.livePath == null ? undefined : "@get(el.dataset.liveUrl, {retry: 'always'})";
  }
  get stageList(): readonly WorkflowStageModel[] {
    return this.stages == null ? [] : this.stages;
  }
}

export interface CalendarDay {
  /** 0 for a cell outside the month. */
  readonly day: number;
  readonly date: string;
  readonly name: string;
  readonly classes: string;
  readonly selected: boolean;
  readonly disabled: boolean;
  readonly marked: boolean;
}

const MONTHS = ["january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december"];
const WEEKDAYS = ["sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"];
const NO_DAY: CalendarDay = { day: 0, date: "", name: "", classes: "", selected: false, disabled: false, marked: false };

/** Whether the value is a month such as `2027-03`. Check it before you pass one from a request. */
export function validMonth(month: string | null | undefined): month is string {
  return month != null && /^[0-9]{4}-(0[1-9]|1[0-2])$/.test(month) && !month.startsWith("0000");
}

/** The month so many months later, or earlier for a negative number. */
export function shiftMonth(month: string | null | undefined, by: number): string | undefined {
  if (!validMonth(month)) return undefined;
  const n = Number(month.slice(0, 4)) * 12 + Number(month.slice(5)) - 1 + by;
  if (n < 12 || n >= 10_000 * 12) return undefined;
  return `${String(Math.floor(n / 12)).padStart(4, "0")}-${String((n % 12) + 1).padStart(2, "0")}`;
}

export interface CalendarModel extends CalendarProps {}
export class CalendarModel {
  constructor(props: CalendarProps) {
    Object.assign(this, props);
  }

  /** With a name, the calendar is a form field. Without one, its days are links. */
  get form(): boolean {
    return !!this.name;
  }

  dayHref(date: string): string {
    if (this.href == null) {
      throw new TypeError("kit: calendar: href is required in link mode (set name for form mode)");
    }
    return this.href(date);
  }

  get model(): { caption: string; heads: { longName: string; shortName: string }[]; weeks: CalendarDay[][] } {
    if (!validMonth(this.month)) {
      throw new TypeError(
        `kit: calendar: invalid month "${escapeHtml(this.month)}" (want YYYY-MM, year 0001 to 9999; check a request's value with validMonth)`,
      );
    }
    const start = { sunday: 0, monday: 1, saturday: 6 }[
      Classes.oneOf(this.weekStart, "monday", "week start", "monday", "sunday", "saturday")
    ]!;
    const { form } = this;
    if (!form) this.dayHref(`${this.month}-01`);
    const first = new Date(`${this.month}-01T00:00:00Z`);
    const days = new Date(first);
    days.setUTCMonth(days.getUTCMonth() + 1, 0);
    const last = days.getUTCDate();
    const lead = (first.getUTCDay() - start + 7) % 7;
    const month = t(`kit.calendar.month.${MONTHS[first.getUTCMonth()]}`);
    const year = String(Number(this.month.slice(0, 4)));
    const heads = WEEKDAYS.map((_, i) => WEEKDAYS[(start + i) % 7]!).map((day) => ({
      longName: t(`kit.calendar.weekday.${day}`),
      shortName: t(`kit.calendar.weekday_short.${day}`),
    }));
    const marks = new Map((this.marks ?? []).map((mark) => [mark.date, mark.label ?? ""]));
    const cells: CalendarDay[] = Array<CalendarDay>(lead).fill(NO_DAY);
    for (let day = 1; day <= last; day++) {
      const date = `${this.month}-${String(day).padStart(2, "0")}`;
      const disabled =
        (!!this.min && date < this.min) || (!!this.max && date > this.max) || (this.disabledDates ?? []).includes(date);
      const today = date === this.today;
      const mark = marks.get(date);
      const name = [
        Messages.current().t("kit.calendar.day", { weekday: heads[cells.length % 7]!.longName, day, month, year }),
        ...(today ? [t("kit.calendar.today")] : []),
        ...(mark === undefined ? [] : [mark]),
        ...(disabled && !form ? [t("kit.calendar.unavailable")] : []),
      ].join(", ");
      const classes = today ? "fc-calendar-day fc-calendar-today" : "fc-calendar-day";
      cells.push({ day, date, name, classes, selected: date === this.selected, disabled, marked: mark !== undefined });
    }
    while (cells.length % 7 !== 0) cells.push(NO_DAY);
    return {
      caption: Messages.current().t("kit.calendar.caption", { month, year }),
      heads,
      weeks: Array.from({ length: cells.length / 7 }, (_, i) => cells.slice(i * 7, i * 7 + 7)),
    };
  }
}

abstract class ChartModel {
  declare readonly title: string;
  declare readonly series?: readonly ChartSeriesProps[] | null;
  abstract get plot(): Plot;

  get chartTitle(): string {
    if (!this.title) throw new TypeError("kit: chart: title is required: it names the plot");
    return this.title;
  }

  get seriesList(): readonly ChartSeriesProps[] {
    return this.series ?? [];
  }
}

export interface BarChartModel extends BarChartProps {}
export class BarChartModel extends ChartModel {
  constructor(props: BarChartProps) {
    super();
    Object.assign(this, props);
  }

  get plot(): Plot {
    return barPlot(this.categories ?? [], this.seriesList, !!this.stacked, this.width ?? 0, this.height ?? 0);
  }
}

export interface LineChartModel extends LineChartProps {}
export class LineChartModel extends ChartModel {
  constructor(props: LineChartProps) {
    super();
    Object.assign(this, props);
  }

  get plot(): Plot {
    return linePlot(this.categories ?? [], this.seriesList, !!this.area, this.width ?? 0, this.height ?? 0);
  }
}

export interface SparklineModel extends SparklineProps {}
export class SparklineModel {
  constructor(props: SparklineProps) {
    Object.assign(this, props);
  }

  get plot(): Spark | undefined {
    return this.values?.length ? sparkline(this.values, this.width ?? 0, this.height ?? 0) : undefined;
  }
}

const step = (fn: string): string =>
  `const i = el.parentElement.querySelector('input'); i.${fn}(); i.dispatchEvent(new Event('input', {bubbles: true})); i.dispatchEvent(new Event('change', {bubbles: true}))`;

export interface NumberInputModel extends NumberInputProps {}
export class NumberInputModel {
  static readonly STEP_DOWN_EXPR = step("stepDown");
  static readonly STEP_UP_EXPR = step("stepUp");

  constructor(props: NumberInputProps) {
    Object.assign(this, props);
  }
}

export interface DocumentModel extends DocumentProps {}
export class DocumentModel {
  constructor(props: DocumentProps) {
    Object.assign(this, props);
  }

  /** Sends the visitor to the login page when a request answers 401. */
  get sessionExpiredExpr(): string | undefined {
    if (this.loginPath == null) return undefined;
    const param = or(this.loginParam, "returnTo");
    if (!/^[A-Za-z][A-Za-z0-9_]*$/.test(param)) {
      throw new TypeError("invalid login parameter (want [A-Za-z][A-Za-z0-9_]*)");
    }
    return `evt.detail.type === 'error' && evt.detail.argsRaw.status === '401' && window.location.assign('${path(this.loginPath)}?${param}=' + encodeURIComponent(location.pathname + location.search))`;
  }
}
