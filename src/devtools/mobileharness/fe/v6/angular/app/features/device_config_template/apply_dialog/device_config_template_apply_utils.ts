/**
 * @fileoverview Models and helpers of the Apply template changes dialog.
 */

import {
  GetDeviceConfigTemplateDriftResponse,
  TemplateDimensionApply,
  TemplateDimensionApplyResult,
  TemplateDimensionChange,
} from '../../../core/models/device_config_models';
import {formatPlural} from '../../../shared/components/config_common/dimension_form/dimension_form_utils';

/** Data the Apply template changes dialog is opened with. */
export interface DeviceConfigTemplateApplyDialogData {
  /** The template changes to apply to existing devices. */
  readonly changes: readonly TemplateDimensionChange[];
  /**
   * Whether the dialog applies saved template values to the devices that
   * differ from them, instead of the changes of a template edit: Back
   * returns to the saved template.
   */
  readonly isForSavedTemplate?: boolean;
}

/**
 * What the Apply template changes dialog closes with to go back to the saved
 * template.
 */
export type DeviceConfigTemplateApplyDialogResult = 'back';

/**
 * One changed dimension with the existing devices that differ from its
 * template values.
 */
export interface ApplyStep {
  readonly change: TemplateDimensionChange;
  readonly drift: GetDeviceConfigTemplateDriftResponse;
}

/** A device that could not be updated. */
export interface ApplyFailure {
  readonly deviceId: string;
  readonly dimensionName: string;
  readonly reason: string;
}

/** What happened to one changed dimension when the changes were applied. */
export interface ApplyResult {
  readonly dimensionName: string;
  /** False when no device was selected for the change. */
  readonly isApplied: boolean;
  readonly updatedCount: number;
  readonly failures: readonly ApplyFailure[];
}

/**
 * Builds what happened to each step from the results of the applied
 * dimensions. A step without a result was not applied.
 */
export function toApplyResults(
  steps: readonly ApplyStep[],
  results: readonly TemplateDimensionApplyResult[],
): ApplyResult[] {
  return steps.map(({change}) => {
    const result = results.find(
      ({name, dimensionList}) =>
        name === change.name && dimensionList === change.dimensionList,
    );
    return {
      dimensionName: change.name,
      isApplied: result !== undefined,
      updatedCount: result?.updatedDeviceIds?.length ?? 0,
      failures: Object.entries(result?.errors ?? {}).map(
        ([deviceId, error]) => ({
          deviceId,
          dimensionName: change.name,
          reason: error.message || 'Unknown error',
        }),
      ),
    };
  });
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

/** Returns what happened to a changed dimension as text. */
export function getApplyResultLabel(result: ApplyResult): string {
  if (!result.isApplied) return 'Not applied';
  const updated = `${formatPlural(result.updatedCount, 'device')} updated`;
  return result.failures.length > 0
    ? `${updated}, ${formatPlural(result.failures.length, 'device')} could not be updated`
    : updated;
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
