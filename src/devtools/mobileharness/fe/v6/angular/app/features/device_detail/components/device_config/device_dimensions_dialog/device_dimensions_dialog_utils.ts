/**
 * @fileoverview Models and copy of the Device configuration dialog that
 * edits the dimensions of a device.
 */

import {DimensionFormLabels} from '../../../../../shared/components/config_common/dimension_form/dimension_form_utils';

/** Data the dialog is opened with. */
export interface DeviceDimensionsDialogData {
  readonly deviceId: string;
  /** Tells apart devices with the same ID on different hosts. */
  readonly hostName?: string;
}

/** What the dialog closes with once the dimensions are saved. */
export type DeviceDimensionsDialogResult = 'saved';

/** Wording of the dimension editor for the dimensions of a device. */
export const DEVICE_DIMENSION_LABELS: DimensionFormLabels = {
  emptySupported: 'No supported dimensions configured.',
  emptyRequired: 'No required dimensions configured.',
  keyInUse: 'configured on this device',
};
