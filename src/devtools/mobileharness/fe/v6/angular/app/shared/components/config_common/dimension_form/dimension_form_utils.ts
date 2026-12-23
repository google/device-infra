/**
 * @fileoverview Models, section metadata and copy for the dimension editor.
 */

import {
  ConfigDimensionKey,
  ConfigurableDimension,
  ConfiguredDimension,
  DimensionList,
} from '../../../../core/models/device_config_models';

/** Characters allowed in a dimension key. */
export const VALID_KEY_PATTERN = /^[a-z0-9_.-]+$/;

/** Ordered dimension list sections shown by the dimension editor. */
export const DIMENSION_SECTIONS = [
  {
    dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
    title: 'Supported Dimensions',
    addLabel: 'Supported Dimension',
    helpText:
      'Additional dimensions that describe the device, such as label:some_label. ' +
      'A test can request these, along with automatically detected dimensions like ' +
      'model, to select the device.',
  },
  {
    dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
    title: 'Required Dimensions',
    addLabel: 'Required Dimension',
    helpText:
      'Dimensions a test must explicitly request with a matching value to use the ' +
      'device, such as pool:some_pool. This prevents general tests from using a ' +
      'specialized device.',
  },
] as const;

/**
 * Wording of the dimension editor that depends on what the dimensions belong
 * to, e.g. a template or a device.
 */
export interface DimensionFormLabels {
  /** Shown in the Supported section while it has no dimensions. */
  readonly emptySupported: string;
  /** Shown in the Required section while it has no dimensions. */
  readonly emptyRequired: string;
  /**
   * Where a key that is in use already is; completes "<key> is already ..."
   * (e.g. "in the template").
   */
  readonly keyInUse: string;
}

/** A dimension in the dimension editor. */
export interface DimensionFormRow {
  readonly id: number;
  readonly dimensionList: DimensionList;
  /** The dimension key; empty until a key is picked. */
  readonly name: string;
  readonly values: readonly string[];
  /** Whether the saved dimension is removed from the template on saving. */
  readonly isRemoved: boolean;
  /** The typed value that cannot be stored, while it is not corrected. */
  readonly rejectedValue?: string;
}

/**
 * Returns whether the value cannot be stored as a dimension value: "exclude"
 * and values starting with "regex:" are reserved for matching jobs to
 * devices, and the backend refuses them.
 */
export function isReservedDimensionValue(value: string): boolean {
  const lowerCaseValue = value.trim().toLowerCase();
  return lowerCaseValue === 'exclude' || lowerCaseValue.startsWith('regex:');
}

/**
 * A key that the key picker offers: a recommended key with its description,
 * a key that devices of the controller use with their count, or both.
 */
export type DimensionKeyOption = ConfigurableDimension & ConfigDimensionKey;

/**
 * Returns the keys that the key picker offers: the recommended keys, then
 * the other keys that devices of the controller use. A key in both lists is
 * offered once, with what both lists tell about it.
 */
export function toDimensionKeyOptions(
  curatedDimensions: readonly ConfigurableDimension[],
  candidateKeys: readonly ConfigDimensionKey[],
): DimensionKeyOption[] {
  const options = new Map<string, DimensionKeyOption>();
  for (const key of [...curatedDimensions, ...candidateKeys]) {
    const id = `${key.dimensionList}/${key.dimensionName}`;
    options.set(id, {...options.get(id), ...key});
  }
  return [...options.values()];
}

/** Splits typed text into values; commas and semicolons separate values. */
export function parseDimensionValues(text: string): string[] {
  return text
    .split(/[,;]/)
    .map((value) => value.trim())
    .filter((value) => value !== '');
}

/**
 * Returns whether both lists hold the same dimensions with the same values,
 * in any order.
 */
export function hasSameDimensions(
  first: readonly ConfiguredDimension[],
  second: readonly ConfiguredDimension[],
): boolean {
  // The backend compares the values of a dimension as a set, so their order
  // does not make two dimensions differ.
  const toKey = ({dimensionList, name, values}: ConfiguredDimension) =>
    JSON.stringify([dimensionList, name, [...values].sort()]);
  const secondKeys = new Set(second.map(toKey));
  return (
    first.length === second.length &&
    first.every((dimension) => secondKeys.has(toKey(dimension)))
  );
}
