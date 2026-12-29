/**
 * @fileoverview Dimension editor. Shows the Supported and Required dimension
 * sections and lets the operator add, edit and remove their dimensions.
 */

import {DOCUMENT} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  linkedSignal,
  viewChildren,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

import {
  ConfigDimensionKey,
  ConfigurableDimension,
  ConfiguredDimension,
  DimensionList,
} from '../../../../core/models/device_config_models';
import {formatCount, formatCountedNoun} from '../config_format_utils';
import {
  DIMENSION_SECTIONS,
  DimensionFormLabels,
  DimensionFormRow,
  hasSameDimensions,
  toDimensionKeyOptions,
} from './dimension_form_utils';
import {DimensionRowComponent} from './dimension_row';
import {DimensionSectionHeadComponent} from './dimension_section_head';

const LONG_LIST_THRESHOLD = 10;

/** Editor for the Supported and Required dimensions of a device config. */
@Component({
  selector: 'app-dimension-form',
  templateUrl: './dimension_form.ng.html',
  styleUrl: './dimension_form.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    DimensionRowComponent,
    DimensionSectionHeadComponent,
    MatIconModule,
  ],
})
export class DimensionFormComponent {
  /**
   * Dimensions that are already saved, or the initial draft when paired with
   * `savedDimensions`.
   */
  readonly dimensions = input<readonly ConfiguredDimension[]>([]);
  /** Optional saved baseline override for `isDirty`, removal, and `reset`. */
  readonly savedDimensions = input<readonly ConfiguredDimension[] | undefined>(
    undefined,
  );
  /** Wording that depends on what the dimensions belong to. */
  readonly labels = input.required<DimensionFormLabels>();
  /** Recommended keys, which the key picker offers. */
  readonly curatedDimensions = input<readonly ConfigurableDimension[]>([]);
  /** Keys that devices of the controller use, which the key picker offers. */
  readonly candidateKeys = input<readonly ConfigDimensionKey[]>([]);
  /** The keys that the key picker offers. */
  readonly keyOptions = computed(() =>
    toDimensionKeyOptions(this.curatedDimensions(), this.candidateKeys()),
  );
  /** Keys that are detected automatically and cannot be configured. */
  readonly blockedDimensionNames = input<readonly string[]>([]);
  /**
   * The device that the dimensions belong to, if any. Suggested values then
   * tell how many other devices use them.
   */
  readonly targetDeviceId = input<string>();
  /**
   * Whether to keep errors in the row header, preserve removed-row height and
   * Clear values space, and use 1P row sizing and outlines.
   */
  readonly stableLayout = input(false);
  /** Whether duplicate keys are checked per list instead of across both lists. */
  readonly keysPerList = input(false);
  /** Optional filter matching dimension keys or values case-insensitively. */
  readonly filterQuery = input('');
  /**
   * Overrides whether per-section counts appear. When `undefined`, counts show
   * in `stableLayout` mode if the form opens with more than 10 dimensions.
   */
  readonly showCounts = input<boolean | undefined>(undefined);

  private readonly document = inject(DOCUMENT);
  private readonly rowComponents = viewChildren(DimensionRowComponent);
  private nextRowId = 0;
  private lastProblemRowId: number | null = null;

  private readonly baseline = computed(
    () => this.savedDimensions() ?? this.dimensions(),
  );

  /** The edited dimensions; they start as `dimensions`. */
  private readonly rows = linkedSignal<readonly DimensionFormRow[]>(() =>
    this.toRows(this.dimensions()),
  );

  /** Captured once on first evaluation so counts stay across `fill()` calls. */
  private readonly initialLong = linkedSignal<
    readonly ConfiguredDimension[],
    boolean
  >({
    source: this.dimensions,
    computation: (dims, previous) =>
      previous !== undefined
        ? previous.value
        : dims.length > LONG_LIST_THRESHOLD,
  });

  protected readonly displaysCounts = computed(() => {
    const explicit = this.showCounts();
    if (explicit !== undefined) return explicit;
    return this.stableLayout() && this.initialLong();
  });

  private readonly normalizedQuery = computed(() =>
    this.filterQuery().trim().toLowerCase(),
  );

  /**
   * Keys that a dimension cannot take, each with the reason shown to the
   * user: the automatically detected keys and the keys already in use. By
   * default a key in use in one list cannot be added to the other list either;
   * set `keysPerList` to scope uniqueness to each list.
   */
  readonly unavailableKeys = computed(() =>
    buildUnavailableKeys(
      this.rows(),
      this.blockedDimensionNames(),
      this.labels().keyInUse,
    ),
  );

  /** The dimension sections with their dimensions. */
  readonly sections = computed(() => {
    const rows = this.rows();
    const {emptySupported, emptyRequired, keyInUse} = this.labels();
    const blocked = this.blockedDimensionNames();
    const perList = this.keysPerList();
    const sharedUnavailable = perList ? null : this.unavailableKeys();
    const query = this.normalizedQuery();
    return DIMENSION_SECTIONS.map((section) => {
      const sectionRows = rows.filter(
        (row) => row.dimensionList === section.dimensionList,
      );
      const rowViews = sectionRows.map((row) => ({
        row,
        hidden: !rowMatches(row, query),
      }));
      const activeRows = sectionRows.filter(
        (row) => row.name && !row.isRemoved,
      );
      let countText = '';
      if (query) {
        const matched = activeRows.filter((row) =>
          rowMatches(row, query),
        ).length;
        countText = `${formatCount(matched)} of ${formatCount(activeRows.length)}`;
      } else if (activeRows.length > 0) {
        countText = formatCountedNoun(activeRows.length, 'dimension');
      }
      return {
        ...section,
        emptyLabel:
          section.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED
            ? emptyRequired
            : emptySupported,
        rows: sectionRows,
        rowViews,
        countText,
        isNoMatch: Boolean(query) && rowViews.every((view) => view.hidden),
        unavailableKeys:
          sharedUnavailable ??
          buildUnavailableKeys(sectionRows, blocked, keyInUse),
      };
    });
  });

  /** Total number of rows, including removed placeholders and new rows. */
  readonly rowCount = computed(() => this.rows().length);

  /** The edited dimensions that stay in the config. */
  private readonly keptRows = computed(() =>
    this.rows().filter((row) => !row.isRemoved),
  );

  private readonly rowComponentsById = computed(() => {
    const map = new Map<number, DimensionRowComponent>();
    for (const comp of this.rowComponents()) {
      const id = comp.rowId();
      if (id !== null) map.set(id, comp);
    }
    return map;
  });

  /** The edited dimensions in the form they are saved in. */
  readonly draft = computed<ConfiguredDimension[]>(() =>
    this.keptRows().map(({name, dimensionList, values}) => ({
      name,
      dimensionList,
      values: [...values],
    })),
  );

  /** Whether the edited dimensions differ from the saved dimensions. */
  readonly isDirty = computed(() => {
    const saved = this.baseline();
    if (!this.stableLayout()) {
      return !hasSameDimensions(
        this.draft().filter((dimension) => dimension.name),
        saved,
      );
    }
    const byId = this.rowComponentsById();
    if (this.keptRows().some((row) => byId.get(row.id)?.hasPendingText())) {
      return true;
    }
    return !hasSameDimensions(
      this.draft().filter((dim) => dim.name && dim.values.length > 0),
      saved.filter((dim) => dim.values.length > 0),
    );
  });

  /** Number of kept rows with a validation problem (empty new rows excluded). */
  readonly problemCount = computed(() => {
    const byId = this.rowComponentsById();
    let count = 0;
    for (const row of this.keptRows()) {
      const comp = byId.get(row.id);
      if (comp) {
        if (comp.hasProblem()) count++;
      } else if (
        Boolean(row.rejectedValue) ||
        (Boolean(row.name) && row.values.length === 0)
      ) {
        count++;
      }
    }
    return count;
  });

  /** Whether every kept row is free of validation problems. */
  readonly isValid = computed(() => this.problemCount() === 0);

  /**
   * Whether the edited dimensions can be saved: they differ from the saved
   * dimensions, each of them has a key and a value, and no typed value is
   * rejected.
   */
  readonly canSave = computed(
    () =>
      this.isDirty() &&
      this.keptRows().every(
        (row) => row.name && row.values.length > 0 && !row.rejectedValue,
      ),
  );

  /**
   * Adds a dimension without a key to the list. A dimension of the list that
   * still has no key is replaced, so that a list has at most one of them.
   */
  addRow(dimensionList: DimensionList): void {
    this.rows.update((rows) => [
      ...rows.filter((row) => row.dimensionList !== dimensionList || row.name),
      {
        id: this.nextRowId++,
        dimensionList,
        name: '',
        values: [],
        isRemoved: false,
        isNew: true,
      },
    ]);
  }

  setRowName(rowId: number, name: string): void {
    this.updateRow(rowId, {name});
  }

  setRowValues(rowId: number, values: readonly string[]): void {
    this.updateRow(rowId, {values});
  }

  setRowRejectedValue(rowId: number, rejectedValue: string): void {
    this.updateRow(rowId, {rejectedValue});
  }

  /**
   * Removes a dimension. A saved dimension stays visible as removed until the
   * config is saved, so that the removal can be undone.
   */
  removeRow(rowId: number): void {
    const removed = this.rows().find((row) => row.id === rowId);
    const isSaved = this.baseline().some(
      (dimension) =>
        dimension.name === removed?.name &&
        dimension.dimensionList === removed.dimensionList,
    );
    if (isSaved) {
      const removedHeight = this.stableLayout()
        ? this.rowComponentsById().get(rowId)?.getHeight()
        : undefined;
      this.updateRow(rowId, {
        isRemoved: true,
        rejectedValue: '',
        ...(removedHeight ? {removedHeight} : {}),
      });
    } else {
      this.rows.update((rows) => rows.filter((row) => row.id !== rowId));
    }
  }

  /**
   * Undoes the removal of a saved dimension. A dimension that had no values
   * left gets its saved values back.
   */
  restoreRow(rowId: number): void {
    const restored = this.rows().find((row) => row.id === rowId);
    const savedValues =
      this.baseline().find(
        (dimension) =>
          dimension.name === restored?.name &&
          dimension.dimensionList === restored.dimensionList,
      )?.values ?? [];
    this.updateRow(rowId, {
      isRemoved: false,
      removedHeight: undefined,
      values: restored?.values.length ? restored.values : savedValues,
    });
  }

  /**
   * Commits typed drafts on all kept rows, drops empty unnamed rows, and
   * returns whether the form is valid.
   */
  commitPending(): boolean {
    const byId = this.rowComponentsById();
    for (const row of this.keptRows()) {
      byId.get(row.id)?.commitPending();
    }
    this.rows.update((rows) =>
      rows.filter((row) => {
        if (row.isRemoved || row.name || row.values.length > 0) return true;
        const comp = byId.get(row.id);
        return Boolean(comp?.keyQuery().trim());
      }),
    );
    return this.isValid();
  }

  /**
   * Flags and focuses the next invalid row in screen order after the focused
   * row (or the last visited invalid row), wrapping from last to first.
   */
  focusNextProblem(): void {
    const invalid = this.rowComponents().filter((comp) => comp.hasProblem());
    if (invalid.length === 0) return;
    const active = this.document.activeElement;
    const focused = invalid.find((comp) => comp.containsElement(active));
    const fromId = focused ? focused.rowId() : this.lastProblemRowId;
    const index =
      fromId !== null
        ? invalid.findIndex((comp) => comp.rowId() === fromId)
        : -1;
    const target = invalid[(index + 1) % invalid.length];
    this.lastProblemRowId = target.rowId();
    target.flagAndFocus();
  }

  /** Restores the rows to the saved baseline. */
  reset(): void {
    this.fill(this.baseline());
  }

  /** Replaces the rows with `dimensions` without changing the saved baseline. */
  fill(dimensions: readonly ConfiguredDimension[]): void {
    this.lastProblemRowId = null;
    this.rows.set(this.toRows(dimensions));
  }

  private toRows(list: readonly ConfiguredDimension[]): DimensionFormRow[] {
    return list.map(({name, dimensionList, values}) => ({
      id: this.nextRowId++,
      name,
      dimensionList,
      values,
      isRemoved: false,
    }));
  }

  private updateRow(rowId: number, change: Partial<DimensionFormRow>): void {
    this.rows.update((rows) =>
      rows.map((row) => (row.id === rowId ? {...row, ...change} : row)),
    );
  }
}

function buildUnavailableKeys(
  rows: readonly DimensionFormRow[],
  blockedNames: readonly string[],
  keyInUse: string,
): Map<string, string> {
  const reasons = new Map<string, string>();
  for (const name of blockedNames) {
    reasons.set(
      name,
      `${name} is detected automatically by OmniLab and can't be set here.`,
    );
  }
  for (const {name, isRemoved} of rows) {
    if (name) {
      reasons.set(
        name,
        isRemoved
          ? `${name} is marked for removal. Click Undo to restore it.`
          : `${name} is already ${keyInUse}.`,
      );
    }
  }
  return reasons;
}

function rowMatches(row: DimensionFormRow, query: string): boolean {
  if (!query || !row.name) return true;
  return (
    row.name.toLowerCase().includes(query) ||
    row.values.some((value) => value.toLowerCase().includes(query))
  );
}
