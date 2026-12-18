/**
 * @fileoverview Models and helpers of the Apply template changes dialog.
 */

import {
  DeviceTarget,
  TemplateDimensionApply,
  TemplateDimensionApplyResult,
  TemplateDimensionChange,
  TemplateDimensionDrift,
  TemplateDimensionTarget,
} from '../../../core/models/device_config_models';
import {formatPlural} from '../../../shared/utils/plural_utils';

/**
 * Data the Apply template changes dialog is opened with: what to apply to
 * the existing devices that differ from it.
 */
export type DeviceConfigTemplateApplyDialogData =
  | {
      /** The dimensions that changed when the template was saved. */
      readonly kind: 'changes';
      readonly changes: readonly TemplateDimensionChange[];
    }
  | {
      /**
       * One dimension of the saved template, picked from its "N devices
       * differ". Back returns to the saved template.
       */
      readonly kind: 'saved';
      readonly dimension: TemplateDimensionTarget;
    };

/**
 * What the Apply template changes dialog closes with to go back to the saved
 * template.
 */
export type DeviceConfigTemplateApplyDialogResult = 'back';

/**
 * One dimension with the existing devices that differ from its template
 * values.
 */
export interface ApplyStep {
  readonly drift: TemplateDimensionDrift;
  /** What changed in the template; absent for a saved dimension. */
  readonly change?: TemplateDimensionChange;
}

/** Returns whether both are about the same dimension of the same list. */
export function isSameDimension(
  first: TemplateDimensionTarget,
  second: TemplateDimensionTarget,
): boolean {
  return (
    first.name === second.name && first.dimensionList === second.dimensionList
  );
}

/**
 * Identifies a device among the devices of the controller. A device ID alone
 * may not be unique, so the host of the device is part of it.
 */
export function getDeviceKey({deviceId, hostName}: DeviceTarget): string {
  return JSON.stringify([hostName ?? '', deviceId]);
}

/**
 * Builds the results of a request that failed as a whole: no device of the
 * requested dimensions was updated.
 */
export function toFailedResults(
  applies: readonly TemplateDimensionApply[],
  reason: string,
): TemplateDimensionApplyResult[] {
  return applies.map(({name, dimensionList, devices}) => ({
    name,
    dimensionList,
    errors: Object.fromEntries(
      devices.map(({deviceId}) => [
        deviceId,
        {code: 'UNKNOWN' as const, message: reason},
      ]),
    ),
  }));
}

/**
 * Returns what else is to know once the only change is applied: how many
 * devices already matched and how many the user left out.
 */
export function getSingleApplyNote(
  {drift}: ApplyStep,
  selectedCount: number,
): string {
  const {alreadyMatchesCount = 0, groups = []} = drift;
  const notes: string[] = [];
  if (alreadyMatchesCount > 0) {
    notes.push(
      `${formatPlural(alreadyMatchesCount, 'device')} already matched.`,
    );
  }
  const excludedCount =
    groups.reduce((count, group) => count + (group.devices?.length ?? 0), 0) -
    selectedCount;
  if (excludedCount > 0) {
    notes.push(
      `${formatPlural(excludedCount, 'device')} ` +
        `${excludedCount === 1 ? 'was' : 'were'} excluded.`,
    );
  }
  return notes.join(' ') || 'Every updated device now matches the template.';
}
