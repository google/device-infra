/**
 * @fileoverview Pure state, suggestion, copy, and Review-mapping helpers for
 * the 1P v2 batch Wi-Fi configuration wizard.
 */

import {
  BatchConfigChangeGroup,
  BatchWifiGroup,
  BatchWifiSuggestion,
  DeviceWifi,
  TargetDeviceWifi,
} from '../../../core/models/device_config_models';
import {
  formatCount,
  formatCountedNoun,
} from '../../../shared/components/config_common/config_format_utils';
import {CurrentGroup} from '../../../shared/components/config_common/current_groups_table/current_groups_table_models';
import {SelectableGroup} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table_utils';
import {
  describeWifiSecurity,
  EMPTY_WIFI,
  matchesWifiTarget,
  toEditedWifi,
  WifiSuggestion,
} from '../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {
  BulkConfigActionMode,
  MAX_INTERNAL_BULK_CONFIG_TARGETS,
} from '../models/bulk_config_models';
import {
  buildGroupCautions,
  BulkV2AccessKind,
  BulkV2Noun,
} from '../v2_common/bulk_v2_copy';

/** Initial Wi-Fi form draft and whether a password must be entered. */
export interface WifiInitialDraft {
  readonly wifi: DeviceWifi;
  readonly passwordRequired: boolean;
}

/** Row rendered in the Step 1 current-networks table. */
export interface CurrentWifiRow extends CurrentGroup {
  readonly wifi: DeviceWifi;
  readonly securityText: string;
  readonly requiresPassword: boolean;
}

/** Row rendered in the Review selectable-groups table. */
export interface WifiReviewGroup extends SelectableGroup {
  readonly keptChips: readonly string[];
  readonly removedChips: readonly string[];
  readonly addedChips: readonly string[];
}

/** Options for {@link getWifiContextNote}. */
export interface WifiContextNoteOptions {
  readonly groups: readonly BatchWifiGroup[];
  readonly target: DeviceWifi;
  readonly updatableCount: number;
  readonly selectedCount: number;
  readonly noun: BulkV2Noun;
  readonly hasSuggestions: boolean;
}

/** Options for {@link getWifiRemoveSharedNote}. */
export interface WifiRemoveSharedNoteOptions {
  readonly groups: readonly BatchWifiGroup[];
  readonly updatableCount: number;
  readonly selectedCount: number;
  readonly noun: BulkV2Noun;
}

/** Options for {@link getWifiSameText} and {@link getWifiEmptyReviewText}. */
export interface WifiReviewCountOptions {
  readonly sameCount: number;
  readonly selectedCount: number;
  readonly noun: BulkV2Noun;
  readonly isRemove: boolean;
}

/** Options for {@link getWifiSuccessFallback}. */
export interface WifiSuccessFallbackOptions {
  readonly noun: BulkV2Noun;
  readonly isRemove: boolean;
  readonly ssid: string;
}

/** Options for {@link getWifiFollowUpCopy}. */
export interface WifiFollowUpOptions {
  readonly totalDeviceCount: number;
  readonly targetCount: number;
  readonly updatedHostCount: number;
}

/** Post-apply follow-up prompt for devices keeping their own Wi-Fi setting. */
export interface WifiFollowUpCopy {
  readonly line: string;
  readonly buttonLabel: string;
}

/** Returns whether a group has a stored password that is omitted in the state. */
export function isPasswordOmittedGroup(group: BatchWifiGroup): boolean {
  return Boolean(group.ssid && group.hasPsk && !group.psk);
}

/** Computes the initial Step 1 draft from a preset or homogeneous selection. */
export function getWifiInitialDraft(
  groups: readonly BatchWifiGroup[],
  presetWifi?: DeviceWifi,
): WifiInitialDraft {
  if (presetWifi) {
    return {wifi: toEditedWifi(presetWifi), passwordRequired: false};
  }
  if (groups.length === 1 && groups[0].ssid) {
    const only = groups[0];
    if (isPasswordOmittedGroup(only)) {
      return {
        wifi: {ssid: only.ssid, psk: '', scanSsid: Boolean(only.scanSsid)},
        passwordRequired: true,
      };
    }
    return {wifi: groupToWifi(only), passwordRequired: false};
  }
  return {wifi: {...EMPTY_WIFI}, passwordRequired: false};
}

/** Converts a backend Wi-Fi suggestion into a `WifiFormComponent` option. */
export function toWifiSuggestion(item: BatchWifiSuggestion): WifiSuggestion {
  let meta = '';
  if (item.hostDefault) {
    meta = `Default on ${formatCountedNoun(item.hostDefault.hostCount, 'host')}`;
  } else if (item.fleetInUse && item.fleetInUse.deviceCount > 0) {
    meta = `Used on ${formatCountedNoun(item.fleetInUse.deviceCount, 'other device')}`;
  } else if (item.curatedPreset) {
    meta = 'Preset network';
  }
  return {
    wifi: toEditedWifi(item.wifi),
    hasPsk: Boolean(item.hasPsk || item.wifi.psk),
    meta,
  };
}

/** Maps current Wi-Fi groups to table rows; omitted-password rows stay inactive. */
export function toCurrentWifiRows(
  groups: readonly BatchWifiGroup[],
  target: DeviceWifi,
  mode: BulkConfigActionMode,
): CurrentWifiRow[] {
  const hasTargetSsid = Boolean(target.ssid.trim());
  return groups.map((group) => {
    const isUnset = !group.ssid;
    const requiresPassword = isPasswordOmittedGroup(group);
    const wifi = groupToWifi(group);
    return {
      devices: group.devices,
      hostNames: group.hostNames,
      hostCount: group.hostCount,
      wifi,
      requiresPassword,
      securityText: describeWifiSecurity(wifi, {
        hasPsk: group.hasPsk,
        lowercaseHidden: true,
      }),
      isUnset,
      isActive:
        mode === 'set' &&
        !isUnset &&
        !requiresPassword &&
        hasTargetSsid &&
        matchesWifiTarget(wifi, target),
      label: isUnset ? 'No Wi-Fi' : group.ssid,
    };
  });
}

/** Returns whether every updatable group is known to match `target`. */
export function allGroupsMatchWifiTarget(
  groups: readonly BatchWifiGroup[],
  target: DeviceWifi,
): boolean {
  if (groups.length === 0 || !target.ssid.trim()) return false;
  return groups.every(
    (group) =>
      Boolean(group.ssid) &&
      !isPasswordOmittedGroup(group) &&
      matchesWifiTarget(groupToWifi(group), target),
  );
}

/** Formats the Step 1 context note shown under the Wi-Fi form in Set mode. */
export function getWifiContextNote({
  groups,
  target,
  updatableCount,
  selectedCount,
  noun,
  hasSuggestions,
}: WifiContextNoteOptions): string {
  if (updatableCount === 0 || groups.length !== 1) return '';
  const shared = groups[0];
  const those = formatThose(updatableCount, selectedCount, noun);
  if (allGroupsMatchWifiTarget(groups, target)) {
    const hint = hasSuggestions
      ? 'Edit fields or select another network.'
      : 'Edit fields to update.';
    return updatableCount === 1
      ? `Currently using ${shared.ssid}. ${hint}`
      : `All ${those} currently use ${shared.ssid}. ${hint}`;
  }
  if (shared.ssid) {
    return updatableCount === 1
      ? `Currently using ${shared.ssid}.`
      : `All ${those} currently use ${shared.ssid}.`;
  }
  if (updatableCount === 1) {
    return selectedCount > 1
      ? `No Wi-Fi is currently set on the ${noun} that can be updated.`
      : `No Wi-Fi is currently set on the selected ${noun}.`;
  }
  return `No Wi-Fi is currently set on any of the ${those}.`;
}

/** Formats the shared-network hint shown in Remove mode when homogeneous. */
export function getWifiRemoveSharedNote({
  groups,
  updatableCount,
  selectedCount,
  noun,
}: WifiRemoveSharedNoteOptions): string {
  if (updatableCount === 0 || groups.length !== 1 || !groups[0].ssid) return '';
  const ssid = groups[0].ssid;
  if (updatableCount === 1) return `Currently using ${ssid}.`;
  return `All ${formatThose(updatableCount, selectedCount, noun)} currently use ${ssid}.`;
}

/** Formats the Review summary line for targets that already match. */
export function getWifiSameText({
  sameCount,
  noun,
  isRemove,
}: Omit<WifiReviewCountOptions, 'selectedCount'>): string {
  if (sameCount <= 0) return '';
  const things = formatCountedNoun(sameCount, `selected ${noun}`);
  const tail = isRemove
    ? sameCount === 1
      ? 'has Wi-Fi unset.'
      : 'have Wi-Fi unset.'
    : sameCount === 1
      ? 'uses this Wi-Fi network.'
      : 'use this Wi-Fi network.';
  return `${things} already ${tail}`;
}

/** Formats the empty-state message when Review has no changing groups. */
export function getWifiEmptyReviewText({
  sameCount,
  selectedCount,
  noun,
  isRemove,
}: WifiReviewCountOptions): string {
  if (sameCount === selectedCount && selectedCount > 0) {
    if (sameCount === 1) {
      return `The selected ${noun} already ${isRemove ? 'has Wi-Fi unset.' : 'uses this Wi-Fi network.'}`;
    }
    const things = formatCountedNoun(sameCount, `selected ${noun}`);
    return `All ${things} already ${isRemove ? 'have Wi-Fi unset.' : 'use this Wi-Fi network.'}`;
  }
  if (sameCount > 0) {
    if (sameCount === 1) {
      return `The ${noun} that can be updated already ${isRemove ? 'has Wi-Fi unset.' : 'uses this Wi-Fi network.'}`;
    }
    const things = formatCountedNoun(sameCount, noun);
    return `All ${things} that can be updated already ${isRemove ? 'have Wi-Fi unset.' : 'use this Wi-Fi network.'}`;
  }
  return `No selected ${noun}s can be updated.`;
}

/** Formats the clean-success line when no targets matched, were excluded, or were blocked. */
export function getWifiSuccessFallback({
  noun,
  isRemove,
  ssid,
}: WifiSuccessFallbackOptions): string {
  if (isRemove) {
    return noun === 'host'
      ? 'Removed the default Wi-Fi from every updated host.'
      : 'Removed default Wi-Fi from every updated device.';
  }
  return `Every updated ${noun} now uses ${ssid}.`;
}

/**
 * Formats the clean Set-mode follow-up prompt after updating host default Wi-Fi
 * when devices on the updated hosts keep their own Wi-Fi configuration.
 */
export function getWifiFollowUpCopy({
  totalDeviceCount,
  targetCount,
  updatedHostCount,
}: WifiFollowUpOptions): WifiFollowUpCopy | null {
  if (totalDeviceCount <= 0 || targetCount <= 0) return null;
  const where = updatedHostCount === 1 ? 'this host' : 'these hosts';
  const buttonLabel = `Configure Wi-Fi on ${formatCountedNoun(targetCount, 'device')}`;
  if (totalDeviceCount > MAX_INTERNAL_BULK_CONFIG_TARGETS) {
    const cap = formatCount(MAX_INTERNAL_BULK_CONFIG_TARGETS);
    return {
      line: `${formatCount(totalDeviceCount)} devices on ${where} keep their own Wi-Fi setting. You can configure ${cap} at a time.`,
      buttonLabel,
    };
  }
  const line =
    totalDeviceCount === 1
      ? `1 device on ${where} keeps its own Wi-Fi setting.`
      : `${formatCountedNoun(totalDeviceCount, 'device')} on ${where} keep their own Wi-Fi setting.`;
  return {line, buttonLabel};
}

/** Builds the `TargetDeviceWifi` payload for preview and apply RPCs. */
export function toTargetDeviceWifi(
  mode: BulkConfigActionMode,
  wifi: DeviceWifi,
): TargetDeviceWifi {
  if (mode === 'remove') return {clearWifi: {}};
  return {
    wifi: {
      ssid: wifi.ssid.trim(),
      psk: wifi.psk ?? '',
      scanSsid: Boolean(wifi.scanSsid),
    },
  };
}

/** Maps backend change groups into Review rows with cautions. */
export function toWifiReviewGroups(
  groups: readonly BatchConfigChangeGroup[],
  kind: BulkV2AccessKind,
): WifiReviewGroup[] {
  return groups.map((group) => ({
    devices: group.devices,
    hostNames: group.hostNames,
    hostCount: group.hostCount,
    keptChips: group.keptValues ?? [],
    removedChips: group.removedValues ?? [],
    addedChips: group.addedValues ?? [],
    cautions: buildGroupCautions(group, kind),
  }));
}

function groupToWifi(group: BatchWifiGroup): DeviceWifi {
  return toEditedWifi({
    ssid: group.ssid,
    psk: group.psk,
    scanSsid: group.scanSsid,
  });
}

function formatThose(
  updatableCount: number,
  selectedCount: number,
  noun: BulkV2Noun,
): string {
  const count = formatCount(updatableCount);
  return updatableCount < selectedCount
    ? `${count} ${noun}s that can be updated`
    : `${count} selected ${noun}s`;
}
