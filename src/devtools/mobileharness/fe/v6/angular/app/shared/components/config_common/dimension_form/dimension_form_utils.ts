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
  /** Whether the row was added in this editing session. */
  readonly isNew?: boolean;
  /** Measured height in pixels of the row before removal (stable layout). */
  readonly removedHeight?: number;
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

const VALUE_SEPARATOR = /[,;\r\n]/;

function isTokenBoundary(text: string, index: number): boolean {
  let i = index;
  while (i < text.length && (text[i] === ' ' || text[i] === '\t')) i++;
  return i === text.length || VALUE_SEPARATOR.test(text[i]);
}

function findClosingQuote(text: string, openIndex: number, quote: string) {
  for (let i = openIndex + 1; i < text.length; i++) {
    if (quote === '"' && text[i] === '\\') {
      i++;
      continue;
    }
    if (text[i] === quote) {
      return isTokenBoundary(text, i + 1) ? i : -1;
    }
  }
  return -1;
}

function unquoteDimensionToken(token: string): string {
  const trimmed = token.trim();
  const quote = trimmed[0];
  const isQuoted =
    trimmed.length >= 2 &&
    (quote === '"' || quote === "'") &&
    trimmed.endsWith(quote) &&
    findClosingQuote(trimmed, 0, quote) === trimmed.length - 1;
  if (!isQuoted) return trimmed;
  if (quote === "'") return trimmed.slice(1, -1).trim();

  try {
    const parsed: unknown = JSON.parse(trimmed);
    return typeof parsed === 'string' ? parsed.trim() : trimmed;
  } catch {
    return trimmed.slice(1, -1).trim();
  }
}

/**
 * Splits on commas, semicolons and line breaks outside quoted values.
 * Double-quoted tokens support JSON escapes so formatted values round-trip.
 * An unfinished quote is literal on commit without breaking later quoted
 * tokens, and sets `hasOpenQuote` so typing still protects separators.
 */
export function parseDimensionValues(text: string): {
  values: string[];
  hasOpenQuote: boolean;
} {
  const tokens: string[] = [];
  let start = 0;
  let hasOpenQuote = false;
  for (let i = 0; i < text.length; i++) {
    const char = text[i];
    if (VALUE_SEPARATOR.test(char)) {
      tokens.push(text.slice(start, i));
      start = i + 1;
    }
    const isOpeningQuote =
      (char === '"' || char === "'") && !text.slice(start, i).trim();
    if (!isOpeningQuote) continue;

    const end = findClosingQuote(text, i, char);
    if (end === -1) {
      hasOpenQuote = true;
      continue;
    }
    i = end;
  }
  tokens.push(text.slice(start));
  const values = tokens.map(unquoteDimensionToken).filter(Boolean);
  return {values, hasOpenQuote};
}

/** Distinguishes a single value containing separators, quotes, or escapes. */
export function formatDimensionValues(values: readonly string[]): string {
  return values
    .map((value) =>
      /[,;\r\n"\\]|^['"]/.test(value) ? JSON.stringify(value) : value,
    )
    .join(', ');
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
