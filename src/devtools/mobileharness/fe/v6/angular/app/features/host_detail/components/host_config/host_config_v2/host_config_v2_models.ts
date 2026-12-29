/**
 * @fileoverview Public dialog data, result types, and deep-link parsing for the
 * 1P single-host configuration dialog v2. Kept in a standalone target so
 * callers can mount the dialog host inside a `@defer` block without eagerly
 * importing the dialog or its shared UI components.
 */

/** Section identifiers in the 1P single-host configuration dialog rail. */
export type HostConfigV2SectionId =
  | 'admins'
  | 'defaults'
  | 'discovery'
  | 'properties';

/** Input data passed to `HostConfigV2Dialog`. */
export interface HostConfigV2DialogData {
  readonly hostName: string;
  readonly initialSection?: HostConfigV2SectionId;
}

/** Close result emitted by `HostConfigV2Dialog`. */
export interface HostConfigV2DialogResult {
  readonly changed: boolean;
}

/**
 * Maps an `open_config` query parameter value to the section to open in
 * `HostConfigV2Dialog`, or `null` when the value is unrecognized.
 */
export function parseOpenConfigSection(
  value: string | null | undefined,
): HostConfigV2SectionId | null {
  switch (value) {
    case 'shared':
    case 'defaults':
      return 'defaults';
    case 'auto':
      return 'admins';
    default:
      return null;
  }
}
