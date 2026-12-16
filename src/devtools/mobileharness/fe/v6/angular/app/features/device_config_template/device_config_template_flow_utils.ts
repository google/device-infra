/**
 * @fileoverview Wording of the device config template flow.
 */

import {TemplateDimensionChange} from '../../core/models/device_config_models';
import {formatPlural} from '../../shared/utils/plural_utils';

/**
 * Returns the question asked after the template changed: whether to apply
 * the changes to the existing devices that differ from them.
 */
export function getApplyPrompt(
  changes: readonly TemplateDimensionChange[],
  differingDeviceCount: number,
): string {
  const isOneDevice = differingDeviceCount === 1;
  const devices = `the ${formatPlural(differingDeviceCount, 'existing device')} that`;

  // Every change removes its dimension from the template.
  if (
    changes.every(
      (change) => !change.keptValues?.length && !change.addedValues?.length,
    )
  ) {
    const names = changes.map((change) => change.name);
    const nameList =
      names.length <= 2
        ? names.join(' and ')
        : `${names.slice(0, -1).join(', ')}, and ${names[names.length - 1]}`;
    return (
      `Remove ${nameList} from ${devices} ${isOneDevice ? 'has' : 'have'} ` +
      `${names.length === 1 ? 'it' : 'them'}?`
    );
  }

  const differ = isOneDevice ? 'differs' : 'differ';
  return changes.length === 1
    ? `Apply this change to ${devices} ${differ}?`
    : `Apply these ${changes.length} changes to ${devices} ${differ}? ` +
        'You review them one dimension at a time.';
}
