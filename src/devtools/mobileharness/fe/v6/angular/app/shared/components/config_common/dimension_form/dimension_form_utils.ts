/**
 * @fileoverview Models, section metadata and copy for the dimension editor.
 */

import {
  ConfigDimensionKey,
  ConfigurableDimension,
  ConfiguredDimension,
  DimensionList,
} from '../../../../core/models/device_config_models';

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
}

/** A key that the key picker offers. */
export interface DimensionKeyOption {
  readonly name: string;
  readonly dimensionList: DimensionList;
  /** What the key controls; empty when unknown. */
  readonly description: string;
  /** How many devices use the key (e.g. "Used on 4 devices"), if any. */
  readonly deviceCountLabel: string;
}

/** A value set used on devices that the value picker offers to take over. */
export interface DimensionValueOption {
  readonly label: string;
  readonly values: readonly string[];
  /** How many devices use these values (e.g. "Used on 98 devices"). */
  readonly deviceCountLabel: string;
}

/**
 * Returns the keys that the key picker offers: the recommended keys with
 * their description, then the other keys that devices of the controller use.
 * A key that devices use tells on how many.
 */
export function toDimensionKeyOptions(
  curatedDimensions: readonly ConfigurableDimension[],
  candidateKeys: readonly ConfigDimensionKey[],
): DimensionKeyOption[] {
  const toId = (key: {dimensionName: string; dimensionList: DimensionList}) =>
    `${key.dimensionList}/${key.dimensionName}`;
  const toCountLabel = (deviceCount = 0) =>
    deviceCount > 0 ? `Used on ${formatPlural(deviceCount, 'device')}` : '';
  const deviceCounts = new Map(
    candidateKeys.map((key) => [toId(key), key.deviceCount]),
  );
  const curatedIds = new Set(curatedDimensions.map(toId));
  return [
    ...curatedDimensions.map((dimension) => ({
      name: dimension.dimensionName,
      dimensionList: dimension.dimensionList,
      description: dimension.description ?? '',
      deviceCountLabel: toCountLabel(deviceCounts.get(toId(dimension))),
    })),
    ...candidateKeys
      .filter((key) => !curatedIds.has(toId(key)))
      .map((key) => ({
        name: key.dimensionName,
        dimensionList: key.dimensionList,
        description: '',
        deviceCountLabel: toCountLabel(key.deviceCount),
      })),
  ];
}

/** Formats a locale-aware count with its noun (e.g. "98 devices"). */
export function formatPlural(count: number, word: string): string {
  return `${count.toLocaleString()} ${word}${count === 1 ? '' : 's'}`;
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
  const toKey = ({dimensionList, name, values}: ConfiguredDimension) =>
    JSON.stringify([dimensionList, name, values]);
  const secondKeys = new Set(second.map(toKey));
  return (
    first.length === second.length &&
    first.every((dimension) => secondKeys.has(toKey(dimension)))
  );
}
