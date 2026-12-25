/**
 * @fileoverview CDK Connected Overlay value picker supporting multi-select value lists, date ranges, key-value pairs, plain text, and advanced matching.
 */

import {ConnectionPositionPair, OverlayModule} from '@angular/cdk/overlay';
import {
  CdkVirtualScrollViewport,
  ScrollingModule,
} from '@angular/cdk/scrolling';
import {DecimalPipe, NgTemplateOutlet} from '@angular/common';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  linkedSignal,
  Signal,
  viewChild,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';
import {MatTooltipModule} from '@angular/material/tooltip';

import {useCopyToClipboard} from '../../../../shared/composables/copy';
import {KeyDescriptionTooltipDirective} from '../../../../shared/directives/key_description_tooltip/key_description_tooltip';
import {TooltipIfTruncatedDirective} from '../../../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';
import {
  AdvancedMatchMode,
  DateRangeState,
  DEFAULT_INT_COMPARISON_OP,
  IntComparisonOp,
  PickerValueItem,
} from '../../models';
import {SearchPageStore} from '../../services/search_page_store';
import {
  buildDisplayValues,
  buildValuePickerApplyEvent,
  computeFilteredAndSortedValues,
  computePickerFooterStatusText,
  computePinnedValues,
  getPacificTimezoneName,
  parseDateRange,
  parseStrictInt32,
  shouldShowAddCustomRow,
} from '../../utils';
import {AdvancedMatchView} from './advanced_match_view/advanced_match_view';

/**
 * Unified facade value picker component with embedded CDK Connected Overlay.
 * Manages local draft state for filtering, sorting, selecting, and advanced match modes.
 */
@Component({
  selector: 'app-filter-value-picker',
  standalone: true,
  templateUrl: './filter_value_picker.ng.html',
  styleUrl: './filter_value_picker.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    DecimalPipe,
    NgTemplateOutlet,
    FormsModule,
    OverlayModule,
    MatButtonModule,
    MatIconModule,
    MatTooltipModule,
    ScrollingModule,
    KeyDescriptionTooltipDirective,
    TooltipIfTruncatedDirective,
    AdvancedMatchView,
  ],
})
export class FilterValuePicker {
  /** Global search page store reference injected via Angular dependency injection. */
  readonly store = inject(SearchPageStore);
  private readonly copyToClipboard = useCopyToClipboard();

  /** Active value picker configuration signal from store. */
  readonly config = this.store.pickerConfig;
  /** Effective picker state (candidate values, selected items, loading status) from store. */
  readonly state = this.store.effectivePickerState;

  /** Reference to the search input element inside the picker popover. */
  readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');

  /** Angular CDK Overlay positioning strategies with intelligent fallbacks. */
  readonly pickerOverlayPositions: ConnectionPositionPair[] = (
    ['start', 'end', 'center'] as const
  ).flatMap((x) => [
    {originX: x, originY: 'bottom', overlayX: x, overlayY: 'top', offsetY: 6},
    {originX: x, originY: 'top', overlayX: x, overlayY: 'bottom', offsetY: -6},
  ]);

  // ===================== Local Draft Reactive State =====================
  /** Set of selected value strings linked to store effective state. */
  readonly selectedSet = linkedSignal(
    () => new Set(this.state().selectedValues),
  );
  /** Polarity flag (true = IS NOT / exclude, false = IS / include). */
  readonly isNegated = linkedSignal(() => !!this.state().negated);
  /** Flag indicating whether advanced match view is active. */
  readonly isAdvanced = linkedSignal(() => !!this.state().advanced?.active);

  /** Advanced match mode ('compare_int', 'prefix', 'substring', 'regex', etc.). */
  readonly advMode = linkedSignal<AdvancedMatchMode>(
    () => this.state().advanced?.mode || 'prefix',
  );
  /** Advanced mode text query. */
  readonly advText = linkedSignal(() => this.state().advanced?.text || '');
  /** Advanced mode array of value items. */
  readonly advValues = linkedSignal(() => this.state().advanced?.values || []);
  /** Operator token ('gt' | 'gte' | 'lt' | 'lte') for compare_int mode. */
  readonly intOp = linkedSignal<IntComparisonOp>(
    () => this.state().advanced?.intOp || DEFAULT_INT_COMPARISON_OP,
  );

  /** Selected values as an ordered array, preserving duplicate positional entries for range and namedPair modes. */
  readonly selectedValuesList = computed(
    () => this.state().rawValues ?? Array.from(this.state().selectedValues),
  );

  /** Parsed date range state object for date-range picker type. */
  readonly rangeState = linkedSignal<DateRangeState>(() =>
    parseDateRange(this.selectedValuesList()),
  );
  /** 'From' timestamp string for date-range picker type. */
  readonly rangeFrom = linkedSignal(() => this.rangeState().from);
  /** 'To' timestamp string for date-range picker type. */
  readonly rangeTo = linkedSignal(() => this.rangeState().to);

  /** Property key name for namedPair picker type. */
  readonly propName = linkedSignal(() => {
    const vals = this.selectedValuesList();
    if (this.config()?.needsName) {
      return vals[0] || '';
    }
    return this.config()?.title || '';
  });
  /** Property value string for namedPair picker type. */
  readonly propVal = linkedSignal(() => {
    const vals = this.selectedValuesList();
    if (this.config()?.needsName) {
      return vals[1] || '';
    }
    return vals.join(', ');
  });
  /** Text value string for plain text picker type. */
  readonly textVal = linkedSignal(() => this.selectedValuesList().join(', '));

  /** Local search query entered in popover filter input, reset whenever picker key or visibility changes. */
  readonly searchQuery = linkedSignal({
    source: () => `${this.config()?.key || ''}:${this.store.showValuePicker()}`,
    computation: () => '',
  });
  /** Whether the candidate items are plain values without count columns. */
  readonly isPlain = computed(() => {
    const list = this.state().values || [];
    return (
      list.length > 0 &&
      list.every((v) => v.filtered === undefined && v.total === undefined)
    );
  });

  /** Active column to sort candidate items by ('value' | 'filtered' | 'total'), adhering to search_fleet.proto contract. */
  readonly sortBy = linkedSignal<boolean, 'value' | 'filtered' | 'total'>({
    source: () => this.isPlain(),
    computation: (plain) => (plain ? 'value' : 'filtered'),
  });
  /** Sort direction flag (true = ascending, false = descending), adhering to search_fleet.proto contract. */
  readonly sortAsc = linkedSignal<boolean, boolean>({
    source: () => this.isPlain(),
    computation: (plain) => (plain ? true : false),
  });
  /** Polarity menu open state flag. */
  readonly showPolarityMenu = linkedSignal({
    source: () => `${this.config()?.key || ''}:${this.store.showValuePicker()}`,
    computation: () => false,
  });
  /** More/Overflow options menu open state flag. */
  readonly showOverflowMenu = linkedSignal({
    source: () => `${this.config()?.key || ''}:${this.store.showValuePicker()}`,
    computation: () => false,
  });

  // ===================== Computed Derived Signals =====================
  /** Whether the target filter key represents plural items. */
  readonly isPlural = computed(() => !!this.config()?.isPlural);
  /** Positive verb text ('is' or 'are'). */
  readonly posVerb = computed(() => (this.isPlural() ? 'are' : 'is'));
  /** Negative verb text ('is not' or 'are not'). */
  readonly negVerb = computed(() => (this.isPlural() ? 'are not' : 'is not'));

  /** Active Pacific timezone abbreviation ('PDT' or 'PST'). */
  readonly pdtTimezone = getPacificTimezoneName();

  /** Whether the value picker should display in a compact width (non-list types or list with only values). */
  readonly isCompact = computed(() => {
    if (this.isAdvanced()) return false;
    const type = this.config()?.type;
    if (type && type !== 'list') return true;
    return this.isPlain();
  });

  /** Whether polarity negate toggle button is visible (Fleet list-type filters only). */
  readonly showNegateToggle = computed(
    () =>
      !this.store.isTjs() &&
      this.config()?.type === 'list' &&
      !this.isAdvanced(),
  );
  /** Whether advanced match options menu button is visible. */
  readonly showAdvancedMenu = computed(
    () =>
      this.config()?.type === 'list' &&
      !!this.config()?.canUseAdvanced &&
      !this.isAdvanced(),
  );
  /** Whether main filter search input box is visible. */
  readonly showSearchInput = computed(
    () => this.config()?.type === 'list' && !this.isAdvanced(),
  );

  /** Whether the Apply button should be disabled (e.g. key-value type requires both key and value, or non-empty invalid integer). */
  readonly isApplyDisabled = computed<boolean>(() => {
    if (this.config()?.type === 'namedPair') {
      return !this.propName().trim() || !this.propVal().trim();
    }
    if (
      this.isAdvanced() &&
      this.advMode() === 'compare_int' &&
      this.advText().trim().length > 0
    ) {
      return parseStrictInt32(this.advText()) === undefined;
    }
    return false;
  });
  /** Whether row actions ('only', 'copy') are enabled (Fleet list-type filters with counts only). */
  readonly showRowActions = computed(
    () =>
      !this.store.isTjs() && this.config()?.type === 'list' && !this.isPlain(),
  );

  /** Height of an individual candidate item row in pixels. */
  readonly itemSize = 36;

  /** Reference to the CDK virtual scroll viewport. */
  readonly virtualViewport = viewChild<CdkVirtualScrollViewport>(
    CdkVirtualScrollViewport,
  );

  /** Memoized base display values combining candidate items with selected custom inputs. */
  private readonly baseDisplayValues = computed(() =>
    buildDisplayValues(
      this.state().values || [],
      this.selectedSet(),
      this.isPlain(),
      !!this.state().loading,
    ),
  );

  /** Values that can't be combined with others, from the picker config. */
  private readonly exclusiveValues = computed(
    () => new Set(this.config()?.exclusiveValues ?? []),
  );

  /** Filtered and sorted candidate value items, exclusive ones included. */
  private readonly filteredValues = computed(() =>
    computeFilteredAndSortedValues({
      items: this.baseDisplayValues(),
      query: this.searchQuery(),
      sortBy: this.sortBy(),
      sortAsc: this.sortAsc(),
      isPlain: this.isPlain(),
      key: this.config()?.key,
    }),
  );

  /** Filtered and sorted candidate value items for list view. */
  readonly displayList: Signal<PickerValueItem[]> = computed(() =>
    this.filteredValues().filter((i) => !this.exclusiveValues().has(i.value)),
  );

  /** Exclusive candidate value items, listed below the others after a divider. */
  readonly exclusiveList: Signal<PickerValueItem[]> = computed(() =>
    this.filteredValues().filter((i) => this.exclusiveValues().has(i.value)),
  );

  /** Dynamic height for virtual scroll viewport based on item count and pinned state. */
  readonly viewportHeight = computed(() => {
    const count = this.displayList().length;
    const maxViewportHeight = this.pinnedValues().length > 0 ? 220 : 260;
    return Math.min(maxViewportHeight, Math.max(36, count * this.itemSize));
  });

  /** Pinned selected items pinned to top when list exceeds threshold. */
  readonly pinnedValues = computed(() =>
    computePinnedValues(
      this.baseDisplayValues(),
      this.selectedSet(),
      this.searchQuery(),
      !!this.state().loading,
      20,
      this.isPlain(),
      this.config()?.key,
    ),
  );

  /** Whether "Add custom input" row should be displayed while loading. */
  readonly showAddRow = computed(() =>
    shouldShowAddCustomRow(
      this.state().loading,
      this.searchQuery(),
      this.selectedSet(),
      this.state().values,
    ),
  );

  /** Footer status summary text indicating selected/excluded count or advanced values count. */
  readonly footerStatusText = computed(() =>
    computePickerFooterStatusText({
      isAdvanced: this.isAdvanced(),
      advMode: this.advMode(),
      advText: this.advText(),
      advValues: this.advValues(),
      type: this.config()?.type,
      selectedCount: this.selectedSet().size,
      isNegated: this.isNegated(),
    }),
  );

  constructor() {
    afterNextRender(() => {
      this.searchInput()?.nativeElement.focus();
    });
  }

  // ===================== User Interaction Handlers =====================
  /** Toggles the polarity dropdown menu open state. */
  togglePolarityMenu() {
    const next = !this.showPolarityMenu();
    this.showPolarityMenu.set(next);
    if (next) {
      this.searchInput()?.nativeElement.blur();
    }
  }

  /** Toggles sort direction or changes the active sorting column. */
  toggleSort(col: 'value' | 'filtered' | 'total') {
    if (this.sortBy() === col) {
      this.sortAsc.set(!this.sortAsc());
      return;
    }
    this.sortBy.set(col);
    this.sortAsc.set(col === 'value');
  }

  /** Toggles selection state of a candidate value item. */
  toggleValue(item: PickerValueItem) {
    const next = new Set(this.selectedSet());
    if (next.has(item.value)) {
      next.delete(item.value);
    } else {
      this.selectWithExclusivity(next, item.value);
    }
    this.selectedSet.set(next);
  }

  /** Deselects all items and selects only the specified value item. */
  selectOnlyValue(val: string) {
    this.selectedSet.set(new Set([val]));
  }

  /** Copies string value to system clipboard. */
  copyValue(val: string) {
    if (!val) return;
    this.copyToClipboard(val);
  }

  /** Clears all selected value items in local draft state. */
  clearAll() {
    this.selectedSet.set(new Set());
  }

  /** Stages a custom free-text input value entered by user. */
  addCustomInput(raw: string) {
    const q = raw.trim();
    if (!q) return;

    const nextSel = new Set(this.selectedSet());
    this.selectWithExclusivity(nextSel, q);
    this.selectedSet.set(nextSel);
    this.searchQuery.set('');
  }

  /** Handles Enter keypress inside popover search input box. */
  onSearchEnter() {
    if (this.isApplyDisabled()) {
      return;
    }
    const q = this.searchQuery().trim();
    if (this.state().loading && q) {
      this.addCustomInput(q);
      return;
    }
    this.onApply();
  }

  /** Dispatches ValuePickerApplyEvent to store and closes popover overlay. */
  onApply() {
    if (this.isApplyDisabled()) {
      return;
    }
    const isAdv = this.isAdvanced();
    const event = buildValuePickerApplyEvent({
      type: this.config()?.type,
      isAdvanced: isAdv,
      negated: isAdv ? false : this.isNegated(),
      selectedSet: this.selectedSet(),
      advMode: this.advMode(),
      advText: this.advText(),
      advValues: this.advValues(),
      intOp: this.intOp(),
      rangeFrom: this.rangeFrom(),
      rangeTo: this.rangeTo(),
      propName: this.propName(),
      propVal: this.propVal(),
      textVal: this.textVal(),
    });
    this.store.applyValuePicker(event);
  }

  /** Switches back from Advanced matching view to Simple list matching view. */
  onBackToSimple() {
    this.isAdvanced.set(false);
    this.isNegated.set(false);
  }

  /** Closes popover overlay without applying changes. */
  onCancel() {
    this.store.closeValuePicker();
  }

  /** TrackBy function for virtual scroll list items. */
  trackByItemValue(index: number, item: PickerValueItem): string {
    return item.value;
  }

  /** Adds `value` to `next`, enforcing exclusivity against `exclusiveValues`. */
  private selectWithExclusivity(next: Set<string>, value: string): void {
    const exclusive = this.exclusiveValues();
    if (exclusive.has(value)) {
      next.clear();
    } else {
      for (const exclusiveValue of exclusive) {
        next.delete(exclusiveValue);
      }
    }
    next.add(value);
  }
}
