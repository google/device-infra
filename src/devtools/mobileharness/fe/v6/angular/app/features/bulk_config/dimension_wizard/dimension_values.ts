/**
 * @fileoverview Helpers for the values that the bulk dimension wizard sets.
 */

/** Whether both lists hold the same values, in any order. */
export function isSameValueSet(
  a: readonly string[],
  b: readonly string[],
): boolean {
  const values = new Set(a);
  return (
    values.size === new Set(b).size && b.every((value) => values.has(value))
  );
}
