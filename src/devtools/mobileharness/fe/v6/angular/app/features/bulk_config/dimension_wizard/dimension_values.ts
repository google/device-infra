/**
 * @fileoverview Helpers for the values that the bulk dimension wizard sets.
 */

import {VALID_KEY_PATTERN} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';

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

/** Why a dimension key cannot be configured; empty if it can. */
export type DimensionKeyProblem = '' | 'blocked' | 'invalid';

/**
 * Tells why the key cannot be configured: the backend lists it as detected
 * automatically, or it has characters that a key cannot have.
 */
export function getDimensionKeyProblem(
  key: string,
  blockedKeys: ReadonlySet<string>,
): DimensionKeyProblem {
  if (!key) return '';
  if (blockedKeys.has(key)) return 'blocked';
  return VALID_KEY_PATTERN.test(key) ? '' : 'invalid';
}
