import {
  computed,
  linkedSignal,
  Signal,
  signal,
  WritableSignal,
} from '@angular/core';

/** Configuration for {@link createOverviewTableFilter}. */
export interface OverviewTableFilterOptions<T> {
  /**
   * Returns the searchable text for a row (for example ID, name, status,
   * result, host, and devices).
   */
  readonly getSearchText: (item: T) => string;
  /** Plural noun used in `Showing N of M <itemNoun>`. */
  readonly itemNoun: string;
  /**
   * Optional reactive key (such as an entity ID). Whenever this signal changes,
   * the search text resets automatically.
   */
  readonly resetKey?: Signal<unknown>;
}

/** Reactive filter state and derived results for an Overview entity table. */
export interface OverviewTableFilter<T> {
  readonly searchText: WritableSignal<string>;
  readonly filteredItems: Signal<readonly T[]>;
  readonly isActive: Signal<boolean>;
  readonly showingLabel: Signal<string>;
}

/**
 * Returns whether a row matches the text filter: whitespace-separated search
 * tokens are AND-ed case-insensitively against `rowText`.
 */
export function matchesTableFilter(
  rowText: string,
  searchText: string,
): boolean {
  const tokens = searchText.trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (tokens.length === 0) {
    return true;
  }
  const normalizedText = rowText.toLowerCase();
  return tokens.every((token) => normalizedText.includes(token));
}

/**
 * Creates reactive text filter state for an Overview entity table (Job Child
 * Tests, Test Sub-tests, Session Child Jobs).
 */
export function createOverviewTableFilter<T>(
  items: Signal<readonly T[]>,
  options: OverviewTableFilterOptions<T>,
): OverviewTableFilter<T> {
  const resetKey = options.resetKey;
  const searchText: WritableSignal<string> = resetKey
    ? linkedSignal({source: resetKey, computation: () => ''})
    : signal('');

  const isActive = computed(() => searchText().trim().length > 0);

  const filteredItems = computed<readonly T[]>(() => {
    const allItems = items();
    const query = searchText();
    if (!query.trim()) {
      return allItems;
    }
    return allItems.filter((item) =>
      matchesTableFilter(options.getSearchText(item), query),
    );
  });

  const showingLabel = computed(() => {
    if (!isActive()) {
      return '';
    }
    return `Showing ${filteredItems().length} of ${items().length} ${options.itemNoun}`;
  });

  return {
    searchText,
    filteredItems,
    isActive,
    showingLabel,
  };
}
