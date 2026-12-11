/**
 * @fileoverview Helpers of the ATS Device config template dialog.
 */

import {
  TemplateDimension,
  UpdateDeviceConfigTemplateResponse,
} from '../../../core/models/device_config_models';
import {
  DimensionFormLabels,
  formatPlural,
} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';

/**
 * What the Device config template dialog closes with when the user did
 * something that the flow continues with.
 */
export interface DeviceConfigTemplateDialogResult {
  /** The response to storing the template, when it was saved or cleared. */
  readonly updated?: UpdateDeviceConfigTemplateResponse;
  /** The saved dimension to apply to the devices that differ from it. */
  readonly dimensionToApply?: TemplateDimension;
}

/** Wording of the dimension editor for the dimensions of the template. */
export const TEMPLATE_DIMENSION_LABELS: DimensionFormLabels = {
  emptySupported: 'No supported dimensions in template.',
  emptyRequired: 'No required dimensions in template.',
  keyInUse: 'in the template',
};

/**
 * Returns how the devices of the controller compare to a saved dimension
 * (e.g. "12 devices differ", "Matches all 98 devices").
 */
export function getDriftLabel(
  differingDeviceCount: number,
  deviceCount: number,
): string {
  if (differingDeviceCount > 0) {
    const verb = differingDeviceCount === 1 ? 'differs' : 'differ';
    return `${formatPlural(differingDeviceCount, 'device')} ${verb}`;
  }
  if (deviceCount === 1) return 'Matches 1 device';
  return deviceCount > 0
    ? `Matches all ${formatPlural(deviceCount, 'device')}`
    : '';
}
