/**
 * @fileoverview Formatting helpers shared by configuration dialogs.
 */

/** Formats an integer count using US English thousands separators. */
export function formatCount(count: number): string {
  return count.toLocaleString('en-US');
}

/** Formats a count with its singular or plural noun. */
export function formatCountedNoun(
  count: number,
  singular: string,
  plural = `${singular}s`,
): string {
  return `${formatCount(count)} ${count === 1 ? singular : plural}`;
}

/**
 * Formats a list of names as "a", "a and b", "a, b and c", or
 * "a, b, c and N more" when longer than `max`.
 */
export function formatNames(list: readonly string[], max = 3): string {
  if (list.length <= 1) return list.join('');
  if (list.length > max) {
    const remaining = formatCount(list.length - max);
    return `${list.slice(0, max).join(', ')} and ${remaining} more`;
  }
  return `${list.slice(0, -1).join(', ')} and ${list[list.length - 1]}`;
}
