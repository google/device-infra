/**
 * @fileoverview Pure validation, suggestion, copy, and payload helpers for the
 * 1P v2 batch host property configuration wizard.
 */

import {BatchConfigChangeGroup} from '../../../core/models/device_config_models';
import {
  BatchHostPropertyChange,
  BatchHostPropertyKeySuggestion,
  BatchHostPropertyValueGroup,
  BatchHostPropertyValueSuggestion,
} from '../../../core/models/host_config_models';
import {
  formatCount,
  formatCountedNoun,
} from '../../../shared/components/config_common/config_format_utils';
import {CurrentGroup} from '../../../shared/components/config_common/current_groups_table/current_groups_table_models';
import {getHostPropertyKeyProblem} from '../../../shared/components/config_common/property_form/property_form';
import {SelectableGroup} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table_utils';
import {BulkConfigActionMode} from '../models/bulk_config_models';
import {buildGroupCautions} from '../v2_common/bulk_v2_copy';

/** Maximum number of autocomplete options shown in Steps 1 and 2. */
export const MAX_HOST_PROPERTY_OPTIONS = 50;

/** Supporting hint shown under the host property key input. */
export const HOST_PROPERTY_KEY_HINT = 'Keys are case-sensitive.';

const SHORT_VALUE_LIMIT = 40;

/** Row shown in the Step 1 current host properties table. */
export interface HostPropertyKeyRow {
  readonly key: string;
  readonly selectedHostCount: number;
  readonly meta: string;
  readonly isSelected: boolean;
}

/** Autocomplete option for a host property value from other hosts. */
export interface HostPropertyValueOption {
  readonly value: string;
  readonly meta: string;
}

/** Row shown in the Step 2 current values table. */
export interface CurrentHostPropertyRow extends CurrentGroup {
  readonly values: readonly string[];
  readonly singleValue: string;
}

/** Row shown in the Step 3 Review table. */
export interface HostPropertyReviewGroup extends SelectableGroup {
  readonly keptChips: readonly string[];
  readonly removedChips: readonly string[];
  readonly addedChips: readonly string[];
}

/** Options for {@link getHostPropertyValueContextNote}. */
export interface HostPropertyValueNoteOptions {
  readonly groups: readonly BatchHostPropertyValueGroup[];
  readonly trimmedValue: string;
  readonly updatableCount: number;
  readonly selectedCount: number;
  readonly hasSuggestions: boolean;
}

/** Options for {@link getHostPropertySameText} and {@link getHostPropertyEmptyReviewText}. */
export interface HostPropertyReviewTextOptions {
  readonly key: string;
  readonly sameCount: number;
  readonly selectedCount: number;
  readonly isRemove: boolean;
}

/** Trims surrounding whitespace from a host property key, preserving case. */
export function normalizeHostPropertyKey(raw: string): string {
  return raw.trim();
}

/** Validates a trimmed host property key against reserved and blocked keys. */
export function validateHostPropertyKey(
  raw: string,
  blockedKeys: readonly string[],
): string {
  const clean = normalizeHostPropertyKey(raw);
  return clean ? getHostPropertyKeyProblem(clean, blockedKeys) : '';
}

/** Formats how many updatable hosts currently carry a property key. */
export function formatHostPropertyKeyMeta(
  selectedHostCount: number,
  updatableCount: number,
  totalSelectedCount: number,
): string {
  if (updatableCount === 1) {
    return totalSelectedCount === 1 ? 'On selected host' : 'On 1 host';
  }
  if (selectedHostCount === updatableCount) {
    return `On all ${formatCount(updatableCount)} hosts`;
  }
  return `On ${formatCount(selectedHostCount)} of ${formatCount(updatableCount)} hosts`;
}

/** Formats the Step 1 empty message when no updatable host has properties. */
export function getEmptyHostPropertyKeysText(
  updatableCount: number,
  selectedCount: number,
): string {
  if (updatableCount < selectedCount) {
    return updatableCount === 1
      ? 'No host properties are currently set on the host that can be updated.'
      : `None of the ${formatCount(updatableCount)} hosts that can be updated have host properties configured.`;
  }
  return updatableCount === 1
    ? 'No host properties are currently set on the selected host.'
    : `None of the ${formatCount(updatableCount)} selected hosts have host properties configured.`;
}

/** Formats the Step 1 table count badge when more than 5 properties exist. */
export function formatHostPropertyCount(count: number): string {
  return count > 5 ? `${formatCount(count)} properties` : '';
}

/** Options for {@link buildHostPropertyKeyRows}. */
export interface HostPropertyKeyRowsOptions {
  readonly suggestions: readonly BatchHostPropertyKeySuggestion[];
  readonly activeKey: string;
  readonly updatableCount: number;
  readonly totalSelectedCount: number;
}

/** Builds sorted Step 1 rows for keys present on at least one updatable host. */
export function buildHostPropertyKeyRows({
  suggestions,
  activeKey,
  updatableCount,
  totalSelectedCount,
}: HostPropertyKeyRowsOptions): HostPropertyKeyRow[] {
  const clean = normalizeHostPropertyKey(activeKey);
  return suggestions
    .filter((item) => item.key && item.selectedHostCount > 0)
    .sort(
      (a, b) =>
        b.selectedHostCount - a.selectedHostCount || a.key.localeCompare(b.key),
    )
    .map((item) => ({
      key: item.key,
      selectedHostCount: item.selectedHostCount,
      meta: formatHostPropertyKeyMeta(
        item.selectedHostCount,
        updatableCount,
        totalSelectedCount,
      ),
      isSelected: Boolean(clean && item.key === clean),
    }));
}

/** Returns whether every updatable host group already equals `[trimmedValue]`. */
export function allGroupsMatchHostPropertyValue(
  groups: readonly BatchHostPropertyValueGroup[],
  trimmedValue: string,
): boolean {
  if (groups.length === 0 || !trimmedValue) return false;
  return groups.every((group) => {
    const values = group.values ?? [];
    return values.length === 1 && values[0] === trimmedValue;
  });
}

/** Returns the initial Step 2 value when every updatable host shares one value. */
export function getInitialHostPropertyValue(
  groups: readonly BatchHostPropertyValueGroup[],
): string {
  if (groups.length !== 1) return '';
  const values = groups[0].values ?? [];
  return values.length === 1 ? values[0] : '';
}

/** Builds up to 50 value autocomplete options from hosts outside the selection. */
export function buildHostPropertyValueOptions(
  suggestions: readonly BatchHostPropertyValueSuggestion[],
  query: string,
): HostPropertyValueOption[] {
  const needle = query.trim().toLowerCase();
  const seen = new Set<string>();
  const options: HostPropertyValueOption[] = [];
  for (const item of suggestions) {
    const values = item.values ?? [];
    if (values.length !== 1 || !values[0].trim() || item.hostCount <= 0) {
      continue;
    }
    const value = values[0];
    if (seen.has(value)) continue;
    if (needle && !value.toLowerCase().includes(needle)) continue;
    seen.add(value);
    options.push({
      value,
      meta: `Used on ${formatCountedNoun(item.hostCount, 'other host')}`,
    });
    if (options.length >= MAX_HOST_PROPERTY_OPTIONS) break;
  }
  return options;
}

/** Maps Step 2 current value groups into table rows. */
export function toCurrentHostPropertyRows(
  groups: readonly BatchHostPropertyValueGroup[],
  trimmedValue: string,
  mode: BulkConfigActionMode,
): CurrentHostPropertyRow[] {
  return groups.map((group) => {
    const values = group.values ?? [];
    const isUnset = values.length === 0;
    const singleValue = values.length === 1 ? values[0] : '';
    return {
      hostNames: group.hostNames,
      values,
      singleValue,
      isUnset,
      hideUse: values.length > 1,
      isActive:
        mode === 'set' &&
        !isUnset &&
        Boolean(trimmedValue) &&
        values.length === 1 &&
        values[0] === trimmedValue,
      label: isUnset ? 'Not set' : values.join(', '),
    };
  });
}

/** Formats the Step 2 context note under the value field in Set mode. */
export function getHostPropertyValueContextNote({
  groups,
  trimmedValue,
  updatableCount,
  selectedCount,
  hasSuggestions,
}: HostPropertyValueNoteOptions): string {
  if (updatableCount === 0 || groups.length !== 1) return '';
  const those = formatThoseHosts(updatableCount, selectedCount);
  if (allGroupsMatchHostPropertyValue(groups, trimmedValue)) {
    const hint = hasSuggestions
      ? 'Edit or select another value.'
      : 'Edit to update.';
    const desc =
      trimmedValue.length <= SHORT_VALUE_LIMIT ? trimmedValue : 'this value';
    return updatableCount === 1
      ? `Currently set to ${desc}. ${hint}`
      : `All ${those} currently have ${desc}. ${hint}`;
  }
  const shared = groups[0].values ?? [];
  if (shared.length > 0) {
    return formatSharedValues(shared, updatableCount, those);
  }
  if (updatableCount === 1) {
    return selectedCount > 1
      ? 'Not currently set on the host that can be updated.'
      : 'Not currently set on the selected host.';
  }
  return `Not currently set on any of the ${those}.`;
}

/** Formats the Step 2 shared-value hint in Remove mode when homogeneous. */
export function getHostPropertyRemoveSharedNote(
  groups: readonly BatchHostPropertyValueGroup[],
  updatableCount: number,
  selectedCount: number,
): string {
  if (updatableCount === 0 || groups.length !== 1) return '';
  const shared = groups[0].values ?? [];
  if (shared.length === 0) return '';
  return formatSharedValues(
    shared,
    updatableCount,
    formatThoseHosts(updatableCount, selectedCount),
    'have',
  );
}

/** Formats the Step 3 summary line for hosts that already match. */
export function getHostPropertySameText({
  key,
  sameCount,
  isRemove,
}: Omit<HostPropertyReviewTextOptions, 'selectedCount'>): string {
  if (sameCount <= 0) return '';
  const things = formatCountedNoun(sameCount, 'selected host');
  const have = sameCount === 1 ? 'has' : 'have';
  return isRemove
    ? `${things} already ${have} ${key} unset.`
    : `${things} already ${have} this value.`;
}

/** Formats the Step 3 empty message when no host group changes. */
export function getHostPropertyEmptyReviewText({
  key,
  sameCount,
  selectedCount,
  isRemove,
}: HostPropertyReviewTextOptions): string {
  if (sameCount === selectedCount && selectedCount > 0) {
    if (sameCount === 1) {
      return isRemove
        ? `The selected host already has ${key} unset.`
        : `The selected host already has this ${key} value.`;
    }
    const things = formatCountedNoun(sameCount, 'selected host');
    return isRemove
      ? `All ${things} already have ${key} unset.`
      : `All ${things} already have this ${key} value.`;
  }
  if (sameCount > 0) {
    if (sameCount === 1) {
      return isRemove
        ? `The host that can be updated already has ${key} unset.`
        : `The host that can be updated already has this ${key} value.`;
    }
    const things = formatCountedNoun(sameCount, 'host');
    return isRemove
      ? `All ${things} that can be updated already have ${key} unset.`
      : `All ${things} that can be updated already have this ${key} value.`;
  }
  return 'No selected hosts can be updated.';
}

/** Formats the clean-success fallback line when no other facts apply. */
export function getHostPropertySuccessFallback(
  key: string,
  isRemove: boolean,
): string {
  return isRemove
    ? `Removed ${key} from every updated host.`
    : `Every updated host now has the new ${key} value.`;
}

/** Builds a `BatchHostPropertyChange` preserving literal commas in one value. */
export function toHostPropertyChange(
  key: string,
  mode: BulkConfigActionMode,
  rawValue: string,
): BatchHostPropertyChange {
  if (mode === 'remove') return {key, clearValues: {}};
  return {key, valueList: {values: [rawValue.trim()]}};
}

/** Maps backend change groups into Review rows with cautions. */
export function toHostPropertyReviewGroups(
  groups: readonly BatchConfigChangeGroup[],
): HostPropertyReviewGroup[] {
  return groups.map((group) => ({
    hostNames: group.hostNames,
    keptChips: group.keptValues ?? [],
    removedChips: group.removedValues ?? [],
    addedChips: group.addedValues ?? [],
    cautions: buildGroupCautions(group, 'host_other'),
  }));
}

function formatSharedValues(
  shared: readonly string[],
  updatableCount: number,
  those: string,
  pluralVerb: 'share' | 'have' = 'share',
): string {
  if (shared.length === 1 && shared[0].length <= SHORT_VALUE_LIMIT) {
    return updatableCount === 1
      ? `Currently set to ${shared[0]}.`
      : `All ${those} currently have ${shared[0]}.`;
  }
  const count = formatCountedNoun(shared.length, 'value');
  return updatableCount === 1
    ? `Currently set to ${count}.`
    : `All ${those} currently ${pluralVerb} ${count}.`;
}

function formatThoseHosts(
  updatableCount: number,
  selectedCount: number,
): string {
  const count = formatCount(updatableCount);
  return updatableCount < selectedCount
    ? `${count} hosts that can be updated`
    : `${count} selected hosts`;
}
