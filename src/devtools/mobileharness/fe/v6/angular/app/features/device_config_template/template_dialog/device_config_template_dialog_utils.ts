/**
 * @fileoverview Helpers of the ATS Device config template dialog.
 */

import {
  TemplateDimensionTarget,
  UpdateDeviceConfigTemplateResponse,
} from '../../../core/models/device_config_models';

/**
 * What the user did in the Device config template dialog that the flow
 * continues with. The dialog closes with nothing on Close and Cancel.
 */
export type DeviceConfigTemplateDialogResult =
  | {
      /** The user saved or cleared the template. */
      readonly kind: 'updated';
      /** The response to storing the template. */
      readonly response: UpdateDeviceConfigTemplateResponse;
    }
  | {
      /** The user picked a saved dimension that devices differ from. */
      readonly kind: 'apply';
      /** The saved dimension to apply to the devices that differ from it. */
      readonly dimension: TemplateDimensionTarget;
    };
