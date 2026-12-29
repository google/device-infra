/**
 * @fileoverview Public dialog data and result types for the 1P single-device
 * configuration dialog v2. Kept in a standalone target so callers can mount the
 * dialog host inside a `@defer` block without eagerly importing the dialog.
 */

/** Section identifiers in the 1P single-device configuration dialog rail. */
export type DeviceConfigV2SectionId =
  | 'permissions'
  | 'wifi'
  | 'dimensions'
  | 'stability';

/** Input data passed to `DeviceConfigV2Dialog`. */
export interface DeviceConfigV2DialogData {
  readonly deviceId: string;
  readonly hostName: string;
  readonly initialSection?: DeviceConfigV2SectionId;
}

/** Close result emitted by `DeviceConfigV2Dialog` after a successful save. */
export type DeviceConfigV2DialogResult = 'saved';
