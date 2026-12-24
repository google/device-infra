import {computed, Signal, signal} from '@angular/core';

/** A column of an Overview entity table that the Columns menu lists. */
export interface OverviewTableColumn {
  /** The column's `matColumnDef` name, which the saved choice stores. */
  readonly id: string;
  /** The column's header text, which the Columns menu shows. */
  readonly label: string;
  /**
   * Whether the column always shows (the table's ID column). The Columns menu
   * shows it checked, disabled, and with a lock.
   */
  readonly locked?: boolean;
  /** Whether the column stays hidden until the user shows it. */
  readonly hiddenByDefault?: boolean;
}

/** The shown columns of an Overview entity table, which the user picks. */
export interface OverviewTableColumns {
  /** Every column that the table can show, in table order. */
  readonly columns: readonly OverviewTableColumn[];
  /** IDs of the shown columns in table order, for the table's row defs. */
  readonly displayedColumns: Signal<readonly string[]>;
  /** Whether the table shows its default columns. */
  readonly isDefault: Signal<boolean>;
  /** Returns whether the column with `id` shows. */
  isShown(id: string): boolean;
  /**
   * Shows or hides the column with `id` and saves the choice. Locked and
   * unknown columns stay as they are.
   */
  setShown(id: string, shown: boolean): void;
  /** Shows the default columns again and forgets the saved choice. */
  reset(): void;
}

/**
 * Returns the IDs of the shown columns saved under `storageKey`, in table
 * order and with the locked columns, or null when storage is blocked or holds
 * no list naming a known column. Unknown IDs are dropped.
 */
function readSavedColumnIds(
  storageKey: string,
  columns: readonly OverviewTableColumn[],
): string[] | null {
  let saved: unknown;
  try {
    const savedText = window.localStorage.getItem(storageKey);
    if (savedText === null) {
      return null;
    }
    saved = JSON.parse(savedText);
  } catch {
    return null;
  }
  if (!Array.isArray(saved)) {
    return null;
  }
  const savedIds = new Set<unknown>(saved);
  if (!columns.some((column) => savedIds.has(column.id))) {
    return null;
  }
  return columns
    .filter((column) => column.locked || savedIds.has(column.id))
    .map((column) => column.id);
}

/**
 * Saves the IDs of the shown columns under `storageKey`, or removes the key
 * for null. Blocked storage keeps the choice for the page view only.
 */
function saveColumnIds(
  storageKey: string,
  ids: readonly string[] | null,
): void {
  try {
    if (ids) {
      window.localStorage.setItem(storageKey, JSON.stringify(ids));
    } else {
      window.localStorage.removeItem(storageKey);
    }
  } catch {
    // Storage is blocked (for example in some embedding pages).
  }
}

/**
 * Creates the shown columns of an Overview entity table (Job Child Tests,
 * Test Sub-tests, Session Child Jobs). The table starts with the choice saved
 * in localStorage under `storageKey`, or with its default columns (every
 * column but those hidden by default) when nothing usable is saved. The
 * choice is saved only while it differs from the default, and locked columns
 * always show.
 */
export function createOverviewTableColumns(
  columns: readonly OverviewTableColumn[],
  storageKey: string,
): OverviewTableColumns {
  const defaultIds = columns
    .filter((column) => column.locked || !column.hiddenByDefault)
    .map((column) => column.id);
  const shownIds = signal<ReadonlySet<string>>(
    new Set(readSavedColumnIds(storageKey, columns) ?? defaultIds),
  );
  const displayedColumns = computed<readonly string[]>(() =>
    columns
      .filter((column) => shownIds().has(column.id))
      .map((column) => column.id),
  );
  const isDefault = computed(() => {
    const displayed = displayedColumns();
    return (
      displayed.length === defaultIds.length &&
      displayed.every((id, index) => id === defaultIds[index])
    );
  });

  return {
    columns,
    displayedColumns,
    isDefault,
    isShown: (id) => shownIds().has(id),
    setShown: (id, shown) => {
      const column = columns.find((candidate) => candidate.id === id);
      if (!column || column.locked || shownIds().has(id) === shown) {
        return;
      }
      const nextShownIds = new Set(shownIds());
      if (shown) {
        nextShownIds.add(id);
      } else {
        nextShownIds.delete(id);
      }
      shownIds.set(nextShownIds);
      saveColumnIds(storageKey, isDefault() ? null : displayedColumns());
    },
    reset: () => {
      if (isDefault()) {
        return;
      }
      shownIds.set(new Set(defaultIds));
      saveColumnIds(storageKey, null);
    },
  };
}
