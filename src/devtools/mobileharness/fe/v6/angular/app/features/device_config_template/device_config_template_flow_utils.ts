/**
 * @fileoverview Helpers of the ATS device config template flow.
 */

import {TemplateDimensionChange} from '../../core/models/device_config_models';
import {formatPlural} from '../../shared/components/config_common/dimension_form/dimension_form_utils';

/**
 * Returns the question asked after the template changed: whether to apply
 * the changes to the existing devices that differ from them.
 */
export function getApplyPrompt(
  changes: readonly TemplateDimensionChange[],
  differingDeviceCount: number,
): string {
  const devices = formatPlural(differingDeviceCount, 'existing device');
  const isOneDevice = differingDeviceCount === 1;
  if (changes.every((change) => !change.values?.length)) {
    const names = joinNames(changes.map((change) => change.name));
    return (
      `Remove ${names} from the ${devices} that ` +
      `${isOneDevice ? 'has' : 'have'} ${changes.length === 1 ? 'it' : 'them'}?`
    );
  }
  if (changes.length > 1) {
    return (
      `Apply these ${changes.length} changes to the ${devices} that ` +
      `${isOneDevice ? 'differs' : 'differ'}? You review them one dimension ` +
      'at a time.'
    );
  }
  return `Apply this change to the ${devices} that ${isOneDevice ? 'differs' : 'differ'}?`;
}

/** Joins names into a list (e.g. "a", "a and b", "a, b, and c"). */
function joinNames(names: readonly string[]): string {
  if (names.length <= 2) return names.join(' and ');
  return `${names.slice(0, -1).join(', ')}, and ${names[names.length - 1]}`;
}
