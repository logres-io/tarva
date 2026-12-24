import type { SafeHtml } from "../html.js";
import * as components from "./components.js";
import * as markup from "./markup.js";
import { BarChartModel, LineChartModel, PermissionDeniedDialogModel, shiftMonth, validMonth } from "./models.js";
import type { BarChartProps, LineChartProps } from "./props.js";
import { Nav } from "./shell.js";

export { UiTheme } from "./shell.js";
export type { Slots } from "./components.js";
export type { Attrs } from "./markup.js";
export type * from "./props.js";
export type {
  UiAlertVariant,
  UiBadgeVariant,
  UiButtonSize,
  UiButtonVariant,
  UiFieldOrientation,
  UiToggleSize,
} from "./classes.js";

/**
 * The tags someone entered in a `tagInput`: split at commas, trimmed, without empty ones and
 * repeats. The browser does the same, but a request can hold anything.
 */
function tagValues(posted: readonly string[] | null | undefined): string[] {
  const space = "[\\t-\\r \\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000]+";
  const ends = new RegExp(`^${space}|${space}$`, "g");
  const tags = (posted ?? []).flatMap((value) => value.split(",")).map((part) => part.replace(ends, ""));
  return [...new Set(tags)].filter((tag) => tag !== "");
}

/**
 * The components of Tarva Java's kit, with the same props and the same HTML. The first argument has
 * the props, the second the content: `UiKit.button({ variant: "outline" }, { body: "Save" })`.
 *
 * Text is escaped; pass markup as `html` or `rawHtml`. An unknown variant, or an id, signal or path
 * that isn't safe in an expression, throws a `TypeError`.
 */
export const UiKit = {
  icon: components.icon,
  accordion: components.accordion,
  alert: components.alert,
  alertDialog: components.alertDialog,
  appShell: components.appShell,
  appSidebar: components.appSidebar,
  autocomplete: components.autocomplete,
  autocompleteOptions: components.autocompleteOptions,
  avatar: components.avatar,
  badge: components.badge,
  breadcrumb: components.breadcrumb,
  button: components.button,
  calendar: components.calendar,
  card: components.card,
  checkbox: components.checkbox,
  codeBlock: components.codeBlock,
  codeChips: components.codeChips,
  codeEditor: components.codeEditor,
  commandPalette: components.commandPalette,
  commandPaletteList: components.commandPaletteList,
  confirmDialog: components.confirmDialog,
  contextMenu: components.contextMenu,
  contextRegion: components.contextRegion,
  cursorPager: components.cursorPager,
  dataTable: components.dataTable,
  dateInput: components.dateInput,
  dateRange: components.dateRange,
  detailField: components.detailField,
  diagram: components.diagram,
  dialog: components.dialog,
  dirtyForm: components.dirtyForm,
  documentPage: components.documentPage,
  drawer: components.drawer,
  drawerContent: components.drawerContent,
  dropdownMenu: components.dropdownMenu,
  emptyRow: components.emptyRow,
  emptyState: components.emptyState,
  field: components.field,
  fieldGroup: components.fieldGroup,
  fileUpload: components.fileUpload,
  filterSelect: components.filterSelect,
  flashBanner: components.flashBanner,
  flashMessage: components.flashMessage,
  flashStack: components.flashStack,
  formDialog: components.formDialog,
  formDialogError: components.formDialogError,
  formField: components.formField,
  formSection: components.formSection,
  hoverCard: components.hoverCard,
  iconButton: components.iconButton,
  input: components.input,
  jsonBlock: components.jsonBlock,
  kbd: components.kbd,
  label: components.label,
  legacyButton: components.legacyButton,
  localMoney: components.localMoney,
  localNumber: components.localNumber,
  localQuantity: components.localQuantity,
  localTime: components.localTime,
  longRun: components.longRun,
  markdown: components.markdown,
  multiSelect: components.multiSelect,
  multiSelectOptions: components.multiSelectOptions,
  multiSelectSummary: components.multiSelectSummary,
  navFlyouts: components.navFlyouts,
  numberInput: components.numberInput,
  pageHeader: components.pageHeader,
  pagination: components.pagination,
  paginator: components.paginator,
  passwordInput: components.passwordInput,
  permissionDeniedDialog: components.permissionDeniedDialog,
  pickList: components.pickList,
  progress: components.progress,
  radioGroup: components.radioGroup,
  rowActions: components.rowActions,
  searchInput: components.searchInput,
  searchSelect: components.searchSelect,
  secretRefInput: components.secretRefInput,
  select: components.select,
  separator: components.separator,
  sheet: components.sheet,
  skeleton: components.skeleton,
  sortableHeader: components.sortableHeader,
  sparkline: components.sparkline,
  spinner: components.spinner,
  stepper: components.stepper,
  switchControl: components.switchControl,
  tabList: components.tabList,
  table: components.table,
  tableCell: components.tableCell,
  tableHead: components.tableHead,
  tableRow: components.tableRow,
  tableToolbar: components.tableToolbar,
  tableToolbarState: components.tableToolbarState,
  tabs: components.tabs,
  tag: components.tag,
  tagInput: components.tagInput,
  textarea: components.textarea,
  themeChoices: components.themeChoices,
  timeInput: components.timeInput,
  timeline: components.timeline,
  toggleGroup: components.toggleGroup,
  tooltip: components.tooltip,
  tree: components.tree,
  treeItems: components.treeItems,
  userMenu: components.userMenu,
  workflowProgress: components.workflowProgress,
  barChart: (props: BarChartProps): SafeHtml => components.chart(new BarChartModel(props)),
  lineChart: (props: LineChartProps): SafeHtml => components.chart(new LineChartModel(props)),
  tagValues,
  validMonth,
  shiftMonth,
  /** Whether a refusal's message means that the session has ended, for `permissionDeniedDialog`. */
  permissionKindOf: PermissionDeniedDialogModel.kindOf,
  navScrollFromCookie: Nav.scrollFromCookie,
  openModal: markup.openModal,
  openConfirm: markup.openConfirm,
  openContextMenu: markup.openContextMenu,
  withSpriteUrl: markup.withSpriteUrl,
};
