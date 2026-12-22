/**
 * @fileoverview Wording of counts.
 */

/**
 * Formats a count with its noun, adding "s" unless the count is one (e.g.
 * "1 device", "1,200 devices"). In templates, use the `plural` pipe.
 */
export function formatPlural(count: number, word: string): string {
  return `${count.toLocaleString()} ${word}${count === 1 ? '' : 's'}`;
}
