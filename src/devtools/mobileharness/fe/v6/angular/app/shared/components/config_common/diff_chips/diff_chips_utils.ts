/**
 * @fileoverview Helper of the diff chips.
 */

/** The values of a list, split by what a change does to them. */
export interface ValueDiff {
  /** Values that the change keeps. */
  readonly kept: readonly string[];
  /** Values that the change removes. */
  readonly removed: readonly string[];
  /** Values that the change adds. */
  readonly added: readonly string[];
}

/**
 * Returns what a change does to the values of a list. Values are compared
 * ignoring case.
 */
export function getValueDiff(
  before: readonly string[],
  after: readonly string[],
): ValueDiff {
  const toKey = (value: string) => value.trim().toLowerCase();
  const beforeKeys = new Set(before.map(toKey));
  const afterKeys = new Set(after.map(toKey));
  return {
    kept: before.filter((value) => afterKeys.has(toKey(value))),
    removed: before.filter((value) => !afterKeys.has(toKey(value))),
    added: after.filter((value) => !beforeKeys.has(toKey(value))),
  };
}
