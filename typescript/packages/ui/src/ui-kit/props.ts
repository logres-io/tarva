// The props of the components, named as in the kit's specs. Only what has no default is required.

import type { UiAlertVariant, UiBadgeVariant, UiButtonSize, UiButtonVariant, UiFieldOrientation, UiToggleSize } from "./classes.js";
import type { Attrs } from "./markup.js";

export interface OptionProps {
  readonly value: string;
  readonly label: string;
}

export interface AccordionItemProps {
  readonly value: string;
  readonly title: string;
}

export interface AccordionProps {
  readonly name?: string | null;
  readonly items?: readonly AccordionItemProps[] | null;
  readonly open?: string | null;
  readonly class?: string | null;
}

export interface AlertDialogProps {
  readonly id: string;
  readonly title?: string | null;
  readonly message?: string | null;
  readonly cancelLabel?: string | null;
  readonly confirmLabel?: string | null;
  readonly confirmVariant?: "destructive" | "primary" | null;
  readonly action?: string | null;
  readonly hiddenFields?: readonly NameValueProps[] | null;
  readonly class?: string | null;
}

export interface NameValueProps {
  readonly name?: string | null;
  readonly value?: string | null;
}

export interface AvatarProps {
  readonly size?: "sm" | "md" | "lg" | null;
  readonly src?: string | null;
  readonly alt?: string | null;
  readonly initials?: string | null;
  readonly class?: string | null;
}

export interface CardProps {
  readonly title?: string | null;
  readonly description?: string | null;
  readonly headingLevel?: number | null;
  readonly class?: string | null;
}

export interface DirtyFormProps {
  readonly id: string;
  readonly signal: string;
  readonly saveLabel?: string | null;
  readonly discardLabel?: string | null;
  readonly attrs?: Attrs | null;
  readonly class?: string | null;
}

export interface DropdownMenuProps {
  readonly id: string;
  readonly align?: "left" | "right" | null;
  readonly class?: string | null;
}

export interface HoverCardProps {
  readonly id: string;
  readonly class?: string | null;
}

export interface JsonBlockProps {
  readonly value?: unknown | null;
  readonly attrs?: Attrs | null;
  readonly class?: string | null;
}

export interface KbdProps {
  readonly keys?: readonly string[] | null;
  readonly class?: string | null;
}

export interface ProgressProps {
  readonly id?: string | null;
  readonly value?: number | string | null;
  readonly max?: number | string | null;
  readonly label?: string | null;
  readonly class?: string | null;
}

export interface RadioOptionProps {
  readonly id: string;
  readonly value: string;
  readonly label: string;
  readonly disabled?: boolean;
}

export interface RadioGroupProps {
  readonly name: string;
  readonly label?: string | null;
  readonly labelledBy?: string | null;
  readonly value?: string | null;
  readonly options?: readonly RadioOptionProps[] | null;
  readonly class?: string | null;
}

export interface SeparatorProps {
  readonly orientation?: "horizontal" | "vertical" | null;
  readonly class?: string | null;
}

export interface TooltipProps {
  readonly id: string;
  readonly text?: string | null;
  readonly class?: string | null;
}

export interface BadgeProps {
  readonly variant?: UiBadgeVariant | null;
  readonly href?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface TagProps {
  readonly severity?: string | null;
  readonly label?: string | null;
}

export interface AlertProps {
  readonly variant?: UiAlertVariant | null;
  readonly role?: string | null;
  readonly icon?: string | null;
  readonly title?: string | null;
  readonly description?: string | null;
  readonly id?: string | null;
  readonly class?: string | null;
}

export interface FlashBannerProps {
  readonly kind?: "success" | "info" | "warn" | "error" | null;
  readonly message?: string | null;
  readonly role?: string | null;
  readonly autoDismiss?: boolean;
}

export interface FlashMessageProps {
  readonly kind?: "success" | "info" | "warn" | "error" | null;
  readonly summary?: string | null;
  readonly detail?: string | null;
  readonly persistent?: boolean;
  readonly attrs?: Attrs | null;
}

export interface FlashStackProps {
  readonly id: string;
}

export interface SpinnerProps {
  readonly size?: string | null;
  readonly label?: string | null;
  readonly decorative?: boolean;
}

export interface SkeletonProps {
  readonly class?: string | null;
}

export interface CrumbProps {
  readonly label: string;
  readonly href?: string | null;
}

export interface BreadcrumbProps {
  readonly items: readonly CrumbProps[];
}

export interface EmptyStateProps {
  readonly message?: string | null;
  readonly icon?: string | null;
  readonly clearHref?: string | null;
  readonly status?: boolean;
}

export interface PageHeaderProps {
  readonly title?: string | null;
  readonly subtitle?: string | null;
}

export interface ButtonProps {
  readonly variant?: UiButtonVariant | null;
  readonly size?: UiButtonSize | null;
  readonly type?: string | null;
  readonly href?: string | null;
  readonly disabled?: boolean;
  readonly icon?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface LegacyButtonProps {
  readonly variant?: string | null;
  readonly small?: boolean;
  readonly block?: boolean;
  readonly type?: string | null;
  readonly href?: string | null;
  readonly disabled?: boolean;
  readonly icon?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface IconButtonProps {
  readonly icon: string;
  readonly label: string;
  readonly type?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface InputProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly type?: string | null;
  readonly value?: string | null;
  readonly placeholder?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface TextareaProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly placeholder?: string | null;
  readonly rows?: number;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface SelectProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly options?: readonly OptionProps[] | null;
  readonly selected?: string | null;
  readonly placeholder?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface CheckboxProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly checked?: boolean;
  readonly disabled?: boolean;
  readonly label?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface SwitchProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly checked?: boolean;
  readonly disabled?: boolean;
  readonly label?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface LabelProps {
  readonly for?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface FieldProps {
  readonly label?: string | null;
  readonly for?: string | null;
  readonly orientation?: UiFieldOrientation | null;
  readonly description?: string | null;
  readonly error?: string | null;
  readonly errorId?: string | null;
  readonly required?: boolean;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface FieldGroupProps {
  readonly class?: string | null;
}

export interface FormFieldProps {
  readonly label?: string | null;
  readonly for?: string | null;
  readonly required?: boolean;
  readonly span?: boolean;
  readonly help?: string | null;
  readonly error?: string | null;
}

export interface SearchInputProps {
  readonly name?: string | null;
  readonly placeholder?: string | null;
  readonly value?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface FilterSelectProps {
  readonly name?: string | null;
  readonly label?: string | null;
  readonly placeholder?: string | null;
  readonly options?: readonly OptionProps[] | null;
  readonly selected?: string | null;
  readonly autoSubmit?: boolean;
  readonly attrs?: Attrs | null;
}

export interface ToggleGroupProps {
  readonly kind?: "multiple" | "exclusive" | null;
  readonly size?: UiToggleSize | null;
  readonly name?: string | null;
  readonly options?: readonly OptionProps[] | null;
  readonly selected?: readonly string[] | null;
  readonly attrs?: Attrs | null;
  readonly inputAttrs?: Attrs | null;
}

export interface TableProps {
  readonly id?: string | null;
  readonly caption?: string | null;
  readonly dense?: boolean;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface TRProps {
  readonly static?: boolean;
  readonly clickable?: boolean;
  readonly id?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface THProps {
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface TDProps {
  readonly colspan?: number;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface SortableHeaderProps {
  readonly label?: string | null;
  readonly href?: string | null;
  readonly direction?: string | null;
  readonly class?: string | null;
  readonly linkAttrs?: Attrs | null;
}

export interface EmptyRowProps {
  readonly colspan?: number;
  readonly empty: EmptyStateProps;
}

export interface RowActionProps {
  readonly icon?: string | null;
  readonly label?: string | null;
  readonly href?: string | null;
  readonly attrs?: Attrs | null;
  readonly destructive?: boolean;
  readonly disabledReason?: string | null;
}

export interface RowActionsProps {
  readonly id?: string | null;
  readonly rowLabel?: string | null;
  readonly actions?: readonly RowActionProps[] | null;
  readonly menu?: readonly RowActionProps[] | null;
  readonly attrs?: Attrs | null;
}

export interface DataColumnProps {
  readonly label?: string | null;
  readonly href?: string | null;
  readonly direction?: string | null;
  readonly class?: string | null;
  readonly linkAttrs?: Attrs | null;
}

export interface DataTableProps {
  readonly id?: string | null;
  readonly bodyId?: string | null;
  readonly columns?: readonly DataColumnProps[] | null;
  readonly empty?: EmptyStateProps | null;
}

export interface HiddenFieldProps {
  readonly name?: string | null;
  readonly value?: string | null;
  readonly attrs?: Attrs | null;
}

export interface ResultSizeProps {
  readonly options?: readonly number[] | null;
  readonly selected?: number;
}

export interface TableToolbarProps {
  readonly id: string;
  readonly action?: string | null;
  readonly searchPlaceholder?: string | null;
  readonly searchValue?: string | null;
  readonly hideSearch?: boolean;
  readonly size?: ResultSizeProps | null;
  readonly hideRefresh?: boolean;
  readonly clearHref?: string | null;
  readonly clearAttrs?: Attrs | null;
  readonly activeFilterCount?: number;
  readonly hidden?: readonly HiddenFieldProps[] | null;
  readonly searchAttrs?: Attrs | null;
  readonly formAttrs?: Attrs | null;
}

export interface TableToolbarStateProps {
  readonly formId: string;
  readonly hidden?: readonly HiddenFieldProps[] | null;
  readonly clearHref?: string | null;
  readonly clearAttrs?: Attrs | null;
  readonly activeFilterCount?: number;
  readonly filters?: boolean;
}

export interface PageItemProps {
  readonly page?: number;
  readonly href?: string | null;
  readonly ellipsis?: boolean;
}

export interface PaginationProps {
  readonly items?: readonly PageItemProps[] | null;
  readonly current?: number;
  readonly prevHref?: string | null;
  readonly nextHref?: string | null;
  readonly primaryCurrent?: boolean;
  readonly linkAttrs?: Attrs | null;
}

export interface CursorPagerProps {
  readonly id?: string | null;
  readonly summary?: string | null;
  readonly newestHref?: string | null;
  readonly olderHref?: string | null;
  readonly linkAttrs?: Attrs | null;
}

export interface PaginatorProps {
  readonly id?: string | null;
  readonly page?: number;
  readonly pages?: number;
  readonly total?: number;
  readonly rows?: number;
  readonly rowsOptions?: readonly number[] | null;
  readonly noun?: string | null;
  readonly hrefPattern?: string | null;
  readonly formId?: string | null;
  readonly linkAttrs?: Attrs | null;
}

export interface TabItemProps {
  readonly value: string;
  readonly label: string;
}

export interface TabsProps {
  readonly signal: string;
  readonly tabs: readonly TabItemProps[];
  readonly selected?: string | null;
  readonly listClass?: string | null;
  readonly class?: string | null;
}

export interface LocalTimeProps {
  readonly at?: Date | string | null;
  readonly dateOnly?: boolean;
  readonly empty?: string | null;
}

export interface LocalNumberProps {
  readonly value?: string | null;
  readonly empty?: string | null;
}

export interface LocalMoneyProps {
  readonly amount?: string | null;
  readonly currency?: string | null;
  readonly digits?: number | null;
  readonly empty?: string | null;
}

export interface LocalQuantityProps {
  readonly value?: string | null;
  readonly unit?: string | null;
  readonly empty?: string | null;
}

export interface DateRangeProps {
  readonly id: string;
  readonly label?: string | null;
  readonly fromName?: string | null;
  readonly toName?: string | null;
  readonly from?: string | null;
  readonly to?: string | null;
  readonly fromLabel?: string | null;
  readonly toLabel?: string | null;
  readonly attrs?: Attrs | null;
}

export interface DialogProps {
  readonly id: string;
  readonly title?: string | null;
  readonly description?: string | null;
  readonly mask?: "frosted" | "dark" | null;
  readonly width?: "default" | "narrow" | "wide" | null;
  readonly persistent?: boolean;
  readonly closable?: boolean;
  readonly role?: string | null;
  readonly attrs?: Attrs | null;
}

export interface ConfirmDialogProps {
  readonly id: string;
  readonly action?: string | null;
  readonly title?: string | null;
  readonly message?: string | null;
  readonly confirmLabel?: string | null;
  readonly tone?: "default" | "danger" | "warn" | null;
  readonly hidden?: readonly HiddenFieldProps[] | null;
  readonly formAttrs?: Attrs | null;
}

export interface SheetProps {
  readonly id: string;
  readonly side?: "right" | "left" | "top" | "bottom" | null;
  readonly title?: string | null;
  readonly description?: string | null;
  readonly class?: string | null;
}

export interface DrawerProps {
  readonly id?: string | null;
  readonly signal: string;
  readonly label?: string | null;
  readonly size?: string | null;
  readonly title?: string | null;
  readonly subtitle?: string | null;
  readonly titleSignal?: string | null;
  readonly subtitleSignal?: string | null;
  readonly bodyId?: string | null;
}

export interface FormDialogProps {
  readonly id: string;
  readonly title?: string | null;
  readonly description?: string | null;
  readonly width?: string | null;
  readonly action?: string | null;
  readonly submitLabel?: string | null;
  readonly signal: string;
  readonly requireChange?: boolean;
  readonly open?: boolean;
  readonly error?: string | null;
  readonly hidden?: readonly HiddenFieldProps[] | null;
}

export interface FormSectionProps {
  readonly title?: string | null;
  readonly description?: string | null;
  readonly danger?: boolean;
  readonly card?: boolean;
}

export interface DetailFieldProps {
  readonly label?: string | null;
  readonly value?: string | null;
  readonly span?: boolean;
}

export interface AutocompleteProps {
  readonly id: string;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly placeholder?: string | null;
  readonly source?: string | null;
  readonly options?: readonly OptionProps[] | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface AutocompleteOptionsProps {
  readonly id: string;
  readonly options?: readonly OptionProps[] | null;
}

export interface PickItemProps {
  readonly value: string;
  readonly name?: string | null;
  readonly code?: string | null;
  readonly note?: string | null;
  readonly checked?: boolean;
  readonly key?: string | null;
  readonly group?: string | null;
  readonly description?: string | null;
  readonly locked?: boolean;
}

export interface PickRunProps {
  readonly group?: string | null;
  readonly items: readonly PickItemProps[];
}

export interface PickListProps {
  readonly id: string;
  readonly signal: string;
  readonly filterSignal: string;
  readonly name?: string | null;
  readonly itemIdPrefix?: string | null;
  readonly items?: readonly PickItemProps[] | null;
  readonly availableTitle?: string | null;
  readonly selectedTitle?: string | null;
  readonly filterPlaceholder?: string | null;
  readonly emptyText?: string | null;
  readonly saveLabel?: string | null;
  readonly action?: string | null;
  readonly formAttrs?: Attrs | null;
  readonly bulk?: boolean;
  readonly embedded?: boolean;
}

export interface MultiSelectProps {
  readonly id: string;
  readonly name?: string | null;
  readonly label?: string | null;
  readonly options?: readonly OptionProps[] | null;
  readonly selected?: readonly string[] | null;
  readonly placeholder?: string | null;
  readonly maxLabels?: number;
  readonly manyLabel?: string | null;
  readonly search?: boolean;
  readonly signal?: string | null;
  readonly emptyText?: string | null;
  readonly open?: boolean;
  readonly optionAttrs?: Attrs | null;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly chips?: boolean;
}

export interface CodeChipsProps {
  readonly code?: string | null;
  readonly segmentAttrs?: readonly Attrs[] | null;
  readonly class?: string | null;
}

export interface CodeBlockProps {
  readonly id?: string | null;
  readonly label?: string | null;
  readonly class?: string | null;
}

export interface SearchSelectProps {
  readonly id: string;
  readonly label?: string | null;
  readonly options?: readonly OptionProps[] | null;
  readonly selected?: string | null;
  /** The link of an option. Needed unless `name` makes it a form field. */
  readonly href?: ((value: string) => string) | null;
  readonly placeholder?: string | null;
  readonly signal: string;
  readonly emptyText?: string | null;
  readonly optionAttrs?: Attrs | null;
  readonly name?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly embedded?: boolean;
  readonly class?: string | null;
}

export interface CodeEditorProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly language?: string | null;
  readonly readOnly?: boolean;
  readonly label?: string | null;
  readonly rows?: number;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface DiagramProps {
  readonly label?: string | null;
  readonly bundle?: string | null;
  readonly class?: string | null;
}

export interface MarkdownProps {
  readonly source?: string | null;
  readonly class?: string | null;
}

export interface PasswordInputProps {
  readonly id: string;
  readonly name?: string | null;
  readonly signal: string;
  readonly placeholder?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly autocomplete?: string | null;
  readonly meter?: boolean;
  readonly class?: string | null;
}

export interface SecretRefInputProps {
  readonly id: string;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly placeholder?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
}

export interface PermissionDeniedDialogProps {
  readonly id: string;
  readonly kind?: "denied" | "session" | null;
  readonly message?: string | null;
  readonly requiredPermission?: string | null;
  readonly homeUrl?: string | null;
  readonly loginUrl?: string | null;
  readonly open?: boolean;
}

export interface TabListProps {
  readonly id: string;
  readonly signal: string;
  readonly label?: string | null;
  readonly tabs: readonly TabItemProps[];
  readonly selected?: string | null;
  readonly param?: string | null;
  readonly listClass?: string | null;
  readonly class?: string | null;
}

export interface NavItemProps {
  readonly label?: string | null;
  readonly href?: string | null;
  readonly icon?: string | null;
  readonly current?: boolean;
}

export interface NavGroupProps {
  readonly label?: string | null;
  readonly key?: string | null;
  readonly icon?: string | null;
  readonly items?: readonly NavItemProps[] | null;
}

export interface ShellUserProps {
  readonly name?: string | null;
  readonly email?: string | null;
  readonly initials?: string | null;
}

export interface AppShellProps {
  readonly logoHref?: string | null;
  readonly nav?: readonly NavGroupProps[] | null;
  readonly navOpen?: string | null;
  readonly navScroll?: number;
  readonly user?: ShellUserProps | null;
  readonly version?: string | null;
  readonly profileHref?: string | null;
  readonly resetPasswordHref?: string | null;
  readonly signOutAction?: string | null;
  readonly signOutAttrs?: Attrs | null;
  readonly theme?: string | null;
  readonly brand?: BrandProps | null;
}

export interface BrandProps {
  readonly name?: string | null;
  readonly logoUrl?: string | null;
  readonly logoSvg?: string | null;
  readonly logoHeight?: number;
}

export interface DocumentProps {
  readonly title: string;
  readonly htmlAttrs?: Attrs | null;
  /** The kit's own stylesheet when left out. */
  readonly cssUrl?: string | null;
  /** The Datastar script that the package serves, when left out. */
  readonly jsUrl?: string | null;
  readonly loginPath?: string | null;
  readonly loginParam?: string | null;
  readonly scripts?: readonly string[];
  readonly lang?: string | null;
  readonly stylesheets?: readonly string[];
}

export interface DateInputProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly min?: string | null;
  readonly max?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface TimeInputProps {
  readonly id?: string | null;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly min?: string | null;
  readonly max?: string | null;
  readonly step?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface NumberInputProps {
  readonly id: string;
  readonly name?: string | null;
  readonly value?: string | null;
  readonly min?: string | null;
  readonly max?: string | null;
  readonly step?: string | null;
  readonly placeholder?: string | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface TagInputProps {
  readonly id: string;
  readonly name: string;
  readonly values?: readonly string[] | null;
  readonly placeholder?: string | null;
  readonly max?: number;
  readonly maxLength?: number;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface FileUploadProps {
  readonly id: string;
  readonly name?: string | null;
  readonly title?: string | null;
  readonly hint?: string | null;
  readonly accept?: string | null;
  readonly multiple?: boolean;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | null;
  readonly maxBytes?: number;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface StepProps {
  readonly value: string;
  readonly title: string;
  readonly description?: string | null;
  readonly href?: string | null;
}

export interface StepperProps {
  readonly label?: string | null;
  readonly steps?: readonly StepProps[] | null;
  readonly current?: string | null;
  readonly complete?: boolean;
  readonly orientation?: "horizontal" | "vertical" | null;
  readonly class?: string | null;
}

export interface TreeNodeProps {
  readonly label: string;
  readonly href?: string | null;
  readonly icon?: string | null;
  readonly current?: boolean;
  readonly open?: boolean;
  readonly children?: readonly TreeNodeProps[] | null;
  readonly branch?: boolean;
  readonly id?: string | null;
  readonly attrs?: Attrs | null;
}

export interface TreeProps {
  readonly id?: string | null;
  readonly label?: string | null;
  readonly nodes?: readonly TreeNodeProps[] | null;
  readonly class?: string | null;
}

export interface ContextMenuProps {
  readonly id: string;
  readonly label?: string | null;
  readonly items?: readonly RowActionProps[] | null;
}

export interface ContextRegionProps {
  readonly menu: string;
  readonly class?: string | null;
  readonly attrs?: Attrs | null;
}

export interface CommandItemProps {
  readonly label: string;
  readonly href?: string | null;
  readonly icon?: string | null;
  readonly hint?: string | null;
  readonly keywords?: string | null;
  readonly attrs?: Attrs | null;
}

export interface CommandGroupProps {
  readonly label?: string | null;
  readonly items?: readonly CommandItemProps[] | null;
}

export interface CommandPaletteProps {
  readonly id: string;
  readonly signal: string;
  readonly label?: string | null;
  readonly placeholder?: string | null;
  readonly groups?: readonly CommandGroupProps[] | null;
  readonly emptyText?: string | null;
  readonly noShortcut?: boolean;
  readonly inputAttrs?: Attrs | null;
}

export interface TimelineItemProps {
  readonly value?: string | null;
  readonly title: string;
  readonly at?: Date | string | null;
  readonly dateOnly?: boolean;
  readonly meta?: string | null;
  readonly description?: string | null;
  readonly icon?: string | null;
  readonly tone?: "default" | "success" | "info" | "warn" | "danger" | null;
}

export interface TimelineProps {
  readonly label?: string | null;
  readonly items?: readonly TimelineItemProps[] | null;
  readonly class?: string | null;
}

export interface CalendarMarkProps {
  readonly date: string;
  readonly label?: string | null;
}

export interface CalendarProps {
  readonly id: string;
  readonly month: string;
  readonly selected?: string | null;
  readonly today?: string | null;
  readonly min?: string | null;
  readonly max?: string | null;
  readonly disabledDates?: readonly string[] | null;
  readonly marks?: readonly CalendarMarkProps[] | null;
  readonly weekStart?: "monday" | "sunday" | "saturday" | null;
  readonly name?: string | null;
  readonly href?: ((date: string) => string) | null;
  readonly prevHref?: string | null;
  readonly nextHref?: string | null;
  readonly navAttrs?: Attrs | null;
  readonly dayAttrs?: Attrs | null;
  readonly required?: boolean;
  readonly disabled?: boolean;
  readonly class?: string | null;
}

export interface ChartSeriesProps {
  readonly label?: string | null;
  readonly values?: readonly number[] | null;
}

export interface BarChartProps {
  readonly title: string;
  readonly hideTitle?: boolean;
  readonly id?: string | null;
  readonly categories?: readonly string[] | null;
  readonly series?: readonly ChartSeriesProps[] | null;
  readonly stacked?: boolean;
  readonly width?: number;
  readonly height?: number;
  readonly dataLabel?: string | null;
  readonly categoryLabel?: string | null;
  readonly class?: string | null;
}

export interface LineChartProps {
  readonly title: string;
  readonly hideTitle?: boolean;
  readonly id?: string | null;
  readonly categories?: readonly string[] | null;
  readonly series?: readonly ChartSeriesProps[] | null;
  readonly area?: boolean;
  readonly width?: number;
  readonly height?: number;
  readonly dataLabel?: string | null;
  readonly categoryLabel?: string | null;
  readonly class?: string | null;
}

export interface SparklineProps {
  readonly values?: readonly number[] | null;
  readonly label?: string | null;
  readonly width?: number;
  readonly height?: number;
  readonly class?: string | null;
}

export interface LongRunProps {
  readonly id: string;
  readonly title?: string | null;
  readonly state: "QUEUED" | "RUNNING" | "SUCCEEDED" | "FAILED" | "CANCELLED";
  readonly done?: number;
  readonly total?: number;
  readonly retrying?: boolean;
  readonly cancelRequested?: boolean;
  readonly errorMessage?: string | null;
  readonly resultHref?: string | null;
  readonly resultName?: string | null;
  readonly cancelAction?: string | null;
  readonly live?: string | null;
  readonly class?: string | null;
}

export interface WorkflowStageProps {
  readonly key: string;
  readonly label: string;
  readonly status: "done" | "current" | "failed" | (string & {});
}

export interface WorkflowProgressProps {
  readonly id: string;
  readonly title?: string | null;
  readonly state: "QUEUED" | "RUNNING" | "SLEEPING" | "WAITING" | "RETRYING" | "COMPLETED" | "FAILED" | "CANCELLED";
  readonly stages?: readonly WorkflowStageProps[] | null;
  readonly waitLabel?: string | null;
  readonly errorMessage?: string | null;
  readonly live?: string | null;
  readonly class?: string | null;
}
