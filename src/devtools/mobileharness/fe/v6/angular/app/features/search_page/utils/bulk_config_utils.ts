/**
 * @fileoverview Pure utility functions for bulk device configuration (target extraction, dimension token parsing, and review summaries).
 */

import {
  CandidateDimensionKey,
  CandidateDimensionValue,
  CandidateWifi,
  DeviceConfigChangeStatus,
  DeviceDimensionConfigEntry,
  DeviceTarget,
  DeviceWifi,
} from '../../../core/models/device_config_models';
import {Row} from '../../../core/models/search';
import {BulkConfigReviewSummary} from '../models';

/** Scans a search result row's cells to extract the primary deviceId, hostName, and universe. */
function scanRowLinkTarget(row: Pick<Row, 'id' | 'cells'>): {
  deviceId: string;
  hostName?: string;
  universe?: string;
} {
  const deviceId = row.id ?? '';
  let hostName: string | undefined;
  let universe: string | undefined;
  for (const cell of row.cells || []) {
    const target = cell.link?.target;
    if (!target) continue;
    hostName ??=
      target.device?.hostName ||
      (target.host?.hostName !== deviceId ? target.host?.hostName : undefined);
    universe ??= target.device?.universe || target.host?.universe;
    if (hostName && universe) break;
  }
  return {deviceId, hostName, universe};
}

/**
 * Extracts a DeviceTarget ({deviceId, hostName}) from a search result Row.
 * Reads hostName from the locked device link cell (DeviceRef.hostName) or
 * from the host link cell (HostRef.hostName) without filtering out unrecognizable device IDs.
 */
export function extractDeviceTarget(
  row: Pick<Row, 'id' | 'cells'>,
): DeviceTarget {
  const {deviceId, hostName} = scanRowLinkTarget(row);
  return hostName ? {deviceId, hostName} : {deviceId};
}

/**
 * Returns a unique composite key (`deviceId@@hostName@@universe`,
 * `deviceId@@hostName`, or `deviceId`) for either a DeviceTarget/review entry
 * or a search result Row.
 */
export function getDeviceTargetKey(
  item: DeviceTarget | Pick<Row, 'id' | 'cells'>,
): string {
  const {
    deviceId = '',
    hostName,
    universe,
  } = 'deviceId' in item
    ? {...item, universe: undefined}
    : scanRowLinkTarget(item);
  const baseKey = hostName ? `${deviceId}@@${hostName}` : deviceId;
  return universe ? `${baseKey}@@${universe}` : baseKey;
}

/** Formats a device count with locale-aware grouping and pluralization (e.g. '1 device', '1,200 devices'). */
export function formatDeviceCount(count: number): string {
  return `${count.toLocaleString()} ${count === 1 ? 'device' : 'devices'}`;
}

/** Formats a selected device count (e.g. '1 selected device', '3 selected devices'). */
export function formatSelectedDeviceCount(count: number): string {
  return `${count.toLocaleString()} ${count === 1 ? 'selected device' : 'selected devices'}`;
}

/** Formats a non-selected device count (e.g. '1 other device', '14 other devices'). */
export function formatOtherDeviceCount(count: number): string {
  return `${count.toLocaleString()} ${count === 1 ? 'other device' : 'other devices'}`;
}

/** Formats a host count with locale-aware grouping and pluralization (e.g. '1 host', '10 hosts'). */
export function formatHostCount(count: number): string {
  return `${count.toLocaleString()} ${count === 1 ? 'host' : 'hosts'}`;
}

/** Formats badge text indicating how many selected devices match a dimension key or value set. */
export function formatCurrentSelectionBadge(
  count: number | undefined,
  totalSelected: number,
): string | null {
  if (!count || count <= 0) return null;
  if (count === totalSelected && totalSelected > 1) {
    return `On all ${totalSelected.toLocaleString()} selected`;
  }
  return `On ${count.toLocaleString()} selected`;
}

/** Resolves the dialog headline across terminal apply states and active step phases. */
export function formatWizardHeadline(
  viewMode: string,
  targetName: string,
  stepHeadline: string,
): string {
  if (viewMode === 'applying') return `Applying ${targetName}`;
  if (viewMode === 'success') return `${targetName} updated`;
  if (viewMode === 'errors') return `Configure ${targetName}`;
  return stepHeadline;
}

/** Resolves the dialog support subtitle across terminal apply states and active step phases. */
export function formatWizardSupportText(
  viewMode: string,
  stepSupportText: string,
): string {
  if (viewMode === 'applying' || viewMode === 'success') return '';
  if (viewMode === 'errors') return 'Apply completed with errors';
  return stepSupportText;
}

/**
 * Formats the informational banner text when `willUpdateCount === 0` in the
 * review step. `allMatchPhrase` gives the verb phrase for devices that already
 * match in both numbers (e.g. 'already uses this Wi-Fi configuration' and
 * 'already use this Wi-Fi configuration'), so a single device reads correctly.
 */
export function formatNothingToUpdateMessage(
  summary: {alreadyMatchCount: number; readOnlyCount: number},
  allMatchPhrase: {singular: string; plural: string},
  targetLabel: string,
): string {
  const {alreadyMatchCount: same, readOnlyCount: skipped} = summary;
  if (same > 0 && skipped === 0) {
    return same === 1
      ? `The selected device ${allMatchPhrase.singular}. No update is needed.`
      : `All ${formatDeviceCount(same)} ${allMatchPhrase.plural}. No update is needed.`;
  }
  if (same > 0 && skipped > 0) {
    const matchVerb = same === 1 ? 'matches' : 'match';
    const readOnlyVerb = skipped === 1 ? 'is' : 'are';
    return `${formatDeviceCount(same)} already ${matchVerb} this ${targetLabel} and ${formatDeviceCount(skipped)} ${readOnlyVerb} read-only. No devices can be updated.`;
  }
  return skipped === 1
    ? 'The selected device is read-only and cannot be updated.'
    : `All ${formatDeviceCount(skipped)} are read-only and cannot be updated.`;
}

/**
 * Formats the supporting subtitle text displayed on the post-apply success screen
 * when some selected devices were skipped (already matched, excluded, or read-only).
 * Returns an empty string when all selected devices were updated.
 */
export function formatSuccessSupportText(
  summary: {
    alreadyMatchCount: number;
    readOnlyCount: number;
  },
  excludedCount = 0,
): string {
  const {alreadyMatchCount: same, readOnlyCount: skipped} = summary;
  const extraNotes: string[] = [];
  if (same > 0) {
    extraNotes.push(`${formatDeviceCount(same)} already matched`);
  }
  if (excludedCount > 0) {
    extraNotes.push(`${formatDeviceCount(excludedCount)} excluded`);
  }
  if (skipped > 0) {
    extraNotes.push(`${formatDeviceCount(skipped)} read-only`);
  }
  return extraNotes.length > 0 ? `${extraNotes.join('; ')}.` : '';
}

const DIMENSION_TOKEN_REGEX =
  /"([^"]*)"?|'([^']*)'?|([^,;\r\n"'\s][^,;\r\n"']*)/g;
const CLOSED_QUOTES_REGEX = /^(?:[^"']+|"[^"]*"|'[^']*')*$/;

/** Extracts trimmed, non-empty dimension value tokens from user input or pasted text. */
export function extractDimensionTokens(raw: string): string[] {
  if (!raw) return [];
  return Array.from(
    raw.matchAll(DIMENSION_TOKEN_REGEX),
    ([, dq, sq, unquoted]) => (dq ?? sq ?? unquoted).trim(),
  ).filter(Boolean);
}

/** Returns true if all single and double quotes in `text` are balanced/closed. */
export function hasClosedQuotes(text: string): boolean {
  return CLOSED_QUOTES_REGEX.test(text);
}

/**
 * Trims, drops blank entries, and deduplicates `values` while preserving
 * first-occurrence order (matching backend `BatchDeviceConfigUtil.normalizeValues`).
 */
export function normalizeDimensionValues(values: readonly string[]): string[] {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const raw of values) {
    const trimmed = raw.trim();
    if (!trimmed || seen.has(trimmed)) continue;
    seen.add(trimmed);
    out.push(trimmed);
  }
  return out;
}

/**
 * Produces a canonical order-insensitive key for a normalized set of dimension
 * values (trimmed, deduplicated, sorted case-sensitively, and joined with `'::'`).
 */
export function canonicalizeValueSet(values: readonly string[]): string {
  return normalizeDimensionValues(values).sort().join('::');
}

const VALID_CUSTOM_DIM_KEY_REGEX = /^[a-z0-9_\-\.]+$/;
const RESERVED_SUBDEVICE_DIMENSIONS_KEY = 'subdevice_dimensions';
const RESERVED_REGEX_VALUE_PREFIX = 'regex:';
const RESERVED_EXCLUDE_VALUE = 'exclude';

/** Validates a custom dimension key against the system blocklist and character rules. */
export function validateCustomDimensionKey(
  cleanKey: string,
  systemDimensionNames: ReadonlySet<string>,
): string {
  if (!cleanKey) return '';
  if (
    systemDimensionNames.has(cleanKey) ||
    cleanKey === RESERVED_SUBDEVICE_DIMENSIONS_KEY
  ) {
    return `"${cleanKey}" is automatically detected by OmniLab and cannot be configured manually.`;
  }
  if (!VALID_CUSTOM_DIM_KEY_REGEX.test(cleanKey)) {
    return 'Dimension key may only contain lowercase letters, numbers, underscores, dashes, and dots.';
  }
  return '';
}

/** Validates a single dimension value against reserved Mobile Harness matching syntax. */
export function validateDimensionValue(rawValue: string): string {
  const trimmed = rawValue.trim();
  if (!trimmed) return '';
  const low = trimmed.toLowerCase();
  if (
    low === RESERVED_EXCLUDE_VALUE ||
    low.startsWith(RESERVED_REGEX_VALUE_PREFIX)
  ) {
    return `"${trimmed}" is reserved for job matching and cannot be stored as a value.`;
  }
  return '';
}

/** Visual diff classification for a single dimension value chip in bulk review. */
export interface DimensionDiffChip {
  readonly value: string;
  readonly kind: 'kept' | 'removed' | 'added';
}

/** Computes ordered diff chips (`kept`, then `removed`, then `added`) between two value sets. */
export function computeDimensionValueDiff(
  currentValues: readonly string[],
  targetValues: readonly string[],
): readonly DimensionDiffChip[] {
  const prev = normalizeDimensionValues(currentValues);
  const next = normalizeDimensionValues(targetValues);
  const prevSet = new Set(prev);
  const nextSet = new Set(next);

  const kept: DimensionDiffChip[] = prev
    .filter((v) => nextSet.has(v))
    .map((value) => ({value, kind: 'kept'}));
  const removed: DimensionDiffChip[] = prev
    .filter((v) => !nextSet.has(v))
    .map((value) => ({value, kind: 'removed'}));
  const added: DimensionDiffChip[] = next
    .filter((v) => !prevSet.has(v))
    .map((value) => ({value, kind: 'added'}));

  return [...kept, ...removed, ...added];
}

/** A group of writable devices that share the same current value-set in bulk review. */
export interface DimensionReviewGroup {
  readonly key: string;
  readonly currentValues: readonly string[];
  readonly diffChips: readonly DimensionDiffChip[];
  readonly devices: readonly DeviceDimensionConfigEntry[];
  readonly hostCount: number;
}

/** Groups `WILL_UPDATE` entries by canonical current value-set, largest group first. */
export function buildDimensionReviewGroups(
  entries: readonly DeviceDimensionConfigEntry[],
  targetValues: readonly string[],
): readonly DimensionReviewGroup[] {
  const byKey = new Map<
    string,
    {
      currentValues: readonly string[];
      devices: DeviceDimensionConfigEntry[];
      hosts: Set<string>;
    }
  >();

  for (const entry of entries) {
    if (
      entry.status !==
      DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE
    ) {
      continue;
    }
    const normalized = normalizeDimensionValues(entry.values ?? []);
    const key = canonicalizeValueSet(normalized);
    let bucket = byKey.get(key);
    if (!bucket) {
      bucket = {currentValues: normalized, devices: [], hosts: new Set()};
      byKey.set(key, bucket);
    }
    bucket.devices.push(entry);
    if (entry.hostName) {
      bucket.hosts.add(entry.hostName);
    }
  }

  return Array.from(byKey.entries(), ([key, bucket]) => ({
    key,
    currentValues: bucket.currentValues,
    diffChips: computeDimensionValueDiff(bucket.currentValues, targetValues),
    devices: bucket.devices,
    hostCount: bucket.hosts.size,
  })).sort(
    (a, b) => b.devices.length - a.devices.length || a.key.localeCompare(b.key),
  );
}

/** Summary of current configured values across the selected devices on Step 1. */
export interface SelectedDimensionValuesAnalysis {
  /** Shared non-empty value list when every selected device has the exact same set; otherwise null. */
  readonly sharedValues: readonly string[] | null;
  /** Number of distinct canonical value sets present across the selected devices. */
  readonly distinctSetCount: number;
  /** True when every selected device currently has the dimension unset. */
  readonly allUnset: boolean;
  /** Count of selected devices matching each canonical value-set key. */
  readonly countByCanon: ReadonlyMap<string, number>;
}

/** Analyzes current device dimension entries to support shared-value prefill and selection pills. */
export function analyzeSelectedDimensionValues(
  entries: readonly DeviceDimensionConfigEntry[],
  totalSelected: number,
): SelectedDimensionValuesAnalysis {
  const countByCanon = new Map<string, number>();
  let sampleValues: readonly string[] = [];

  for (const entry of entries) {
    const normalized = normalizeDimensionValues(entry.values ?? []);
    const key = canonicalizeValueSet(normalized);
    countByCanon.set(key, (countByCanon.get(key) ?? 0) + 1);
    if (normalized.length > 0 && sampleValues.length === 0) {
      sampleValues = normalized;
    }
  }

  const coversAllSelected =
    totalSelected > 0 && entries.length === totalSelected;
  const distinctSetCount = countByCanon.size;
  const allUnset =
    coversAllSelected && distinctSetCount === 1 && countByCanon.has('');
  const sharedValues =
    coversAllSelected && distinctSetCount === 1 && sampleValues.length > 0
      ? sampleValues
      : null;

  return {
    sharedValues,
    distinctSetCount,
    allUnset,
    countByCanon,
  };
}

/** A group of selected devices sharing the same current value set on Step 1. */
export interface SelectedDimensionValueGroup {
  readonly key: string;
  readonly values: readonly string[];
  readonly displayText: string;
  readonly isEmpty: boolean;
  readonly devices: readonly DeviceDimensionConfigEntry[];
  readonly hostCount: number;
}

/**
 * Groups selected devices' current dimension entries by canonical value set for
 * Step 1: configured groups first (largest first, then alphabetically), followed
 * by the unset ("Not set") group at the bottom.
 */
export function buildSelectedDimensionValueGroups(
  entries: readonly DeviceDimensionConfigEntry[],
): readonly SelectedDimensionValueGroup[] {
  const byKey = new Map<
    string,
    {
      values: readonly string[];
      devices: DeviceDimensionConfigEntry[];
      hosts: Set<string>;
    }
  >();

  for (const entry of entries) {
    const normalized = normalizeDimensionValues(entry.values ?? []);
    const key = canonicalizeValueSet(normalized);
    let bucket = byKey.get(key);
    if (!bucket) {
      bucket = {values: normalized, devices: [], hosts: new Set()};
      byKey.set(key, bucket);
    }
    bucket.devices.push(entry);
    if (entry.hostName) {
      bucket.hosts.add(entry.hostName);
    }
  }

  return Array.from(byKey.entries(), ([key, bucket]) => ({
    key,
    values: bucket.values,
    displayText: bucket.values.join(', '),
    isEmpty: bucket.values.length === 0,
    devices: bucket.devices,
    hostCount: bucket.hosts.size,
  })).sort((a, b) => {
    if (a.isEmpty !== b.isEmpty) return a.isEmpty ? 1 : -1;
    if (b.devices.length !== a.devices.length) {
      return b.devices.length - a.devices.length;
    }
    return a.displayText.localeCompare(b.displayText);
  });
}

/** Enriched candidate dimension key for Custom Step 1 disjoint selected vs other lists. */
export interface CandidateDimensionKeyRow extends CandidateDimensionKey {
  readonly onSelected: boolean;
  readonly metaText: string;
  readonly usageText: string;
  readonly badge: string | null;
  readonly isActive: boolean;
}

/** Filters and enriches candidate dimension keys with disjoint selected/other usage text. */
export function filterCandidateDimensionKeys(
  candidates: readonly CandidateDimensionKey[],
  query: string,
  totalSelected: number,
): readonly CandidateDimensionKeyRow[] {
  const matched = query
    ? candidates.filter((c) => c.dimensionName.includes(query))
    : candidates;
  return matched.slice(0, 50).map((c) => {
    const selCount = c.selectedDeviceCount ?? 0;
    const onSelected = selCount > 0;
    const otherCount = Math.max(0, (c.fleetDeviceCount ?? 0) - selCount);
    let metaText = '';
    if (onSelected) {
      if (totalSelected === 1) {
        metaText = 'On selected device';
      } else if (selCount === totalSelected) {
        metaText = `On all ${totalSelected.toLocaleString()} selected`;
      } else {
        metaText = `${selCount.toLocaleString()} of ${totalSelected.toLocaleString()} selected`;
      }
    } else if (otherCount > 0) {
      metaText = `Used on ${formatOtherDeviceCount(otherCount)}`;
    }
    return {
      ...c,
      onSelected,
      metaText,
      usageText:
        (c.fleetDeviceCount ?? 0) > 0
          ? `Used on ${formatDeviceCount(c.fleetDeviceCount ?? 0)}`
          : '',
      badge: formatCurrentSelectionBadge(c.selectedDeviceCount, totalSelected),
      isActive: c.dimensionName === query,
    };
  });
}

/** Option row rendered inside the Step 1 floating autocomplete for other-device value sets. */
export interface OtherDimensionValueOption {
  readonly values: readonly string[];
  readonly displayText: string;
  readonly usageText: string;
  readonly canonKey: string;
  readonly isActive: boolean;
  readonly otherDeviceCount: number;
}

/**
 * Builds autocomplete options for value sets used on non-selected devices.
 * Strictly disjoint from value sets already present on any selected device,
 * and filtered live by `rawQuery` when the operator types.
 */
export function buildOtherDimensionValueOptions(
  candidates: readonly CandidateDimensionValue[],
  selectedCountByCanon: ReadonlyMap<string, number>,
  isClearDimension: boolean,
  targetValues: readonly string[],
  rawQuery = '',
): readonly OtherDimensionValueOption[] {
  const targetCanon =
    isClearDimension || targetValues.length === 0
      ? null
      : canonicalizeValueSet(targetValues);
  const query = rawQuery.trim().toLowerCase();
  const out: OtherDimensionValueOption[] = [];

  for (const sug of candidates) {
    const normalized = normalizeDimensionValues(sug.values);
    if (normalized.length === 0) continue;
    const canonKey = canonicalizeValueSet(normalized);
    if ((selectedCountByCanon.get(canonKey) ?? 0) > 0) continue;
    const otherDeviceCount = Math.max(0, sug.deviceCount ?? 0);
    if (otherDeviceCount <= 0) continue;
    const displayText = normalized.join(', ');
    if (query && !displayText.toLowerCase().includes(query)) continue;
    out.push({
      values: normalized,
      displayText,
      usageText: `Used on ${formatOtherDeviceCount(otherDeviceCount)}`,
      canonKey,
      isActive: targetCanon !== null && canonKey === targetCanon,
      otherDeviceCount,
    });
  }

  return out;
}

/** Enriches candidate dimension value suggestions with canonical keys, usage text, selection badge, and active state. */
export function buildDimensionSuggestionRows(
  candidates: readonly CandidateDimensionValue[],
  isClearDimension: boolean,
  targetValues: readonly string[],
  selectedCountByCanon: ReadonlyMap<string, number> = new Map(),
  totalSelected = 0,
): ReadonlyArray<
  CandidateDimensionValue & {
    readonly displayText: string;
    readonly usageText: string;
    readonly selectionBadge: string | null;
    readonly canonKey: string;
    readonly isActive: boolean;
  }
> {
  const targetCanon =
    isClearDimension || targetValues.length === 0
      ? null
      : canonicalizeValueSet(targetValues);
  return candidates
    .filter((sug) => sug.values.length > 0)
    .map((sug) => {
      const canonKey = canonicalizeValueSet(sug.values);
      return {
        ...sug,
        displayText: sug.values.join(', '),
        usageText: `Used on ${formatDeviceCount(sug.deviceCount ?? 0)}`,
        selectionBadge: formatCurrentSelectionBadge(
          selectedCountByCanon.get(canonKey),
          totalSelected,
        ),
        canonKey,
        isActive: targetCanon !== null && canonKey === targetCanon,
      };
    });
}

/** Filters candidate Wi-Fi networks and enriches them with subtitle and active selection state. */
export function filterCandidateWifiOptions(
  list: readonly CandidateWifi[],
  rawQuery: string,
  isClear: boolean,
  target: DeviceWifi,
): ReadonlyArray<{
  readonly wifi: DeviceWifi;
  readonly subtitle: string;
  readonly isActive: boolean;
}> {
  const q = rawQuery.trim().toLowerCase();
  const targetSsid = target.ssid.trim();
  const matched = q
    ? list.filter((c) => c.wifi.ssid.toLowerCase().includes(q))
    : list;
  return matched.map((c) => ({
    wifi: c.wifi,
    subtitle:
      c.fleetInUse?.deviceCount != null
        ? `Used on ${formatDeviceCount(c.fleetInUse.deviceCount)}`
        : c.curatedPreset
          ? 'Preset network'
          : '',
    isActive:
      !isClear &&
      c.wifi.ssid === targetSsid &&
      (c.wifi.psk || '') === target.psk &&
      Boolean(c.wifi.scanSsid) === target.scanSsid,
  }));
}

/** Computes a single-pass review summary consolidating device status counts and labels. */
export function computeBulkReviewSummary(
  entries: ReadonlyArray<{status?: DeviceConfigChangeStatus}>,
): BulkConfigReviewSummary {
  let willUpdateCount = 0;
  let alreadyMatchCount = 0;
  let readOnlyCount = 0;

  for (const entry of entries) {
    switch (entry.status) {
      case DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE:
        willUpdateCount++;
        break;
      case DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES:
        alreadyMatchCount++;
        break;
      case DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY:
        readOnlyCount++;
        break;
      default:
        break;
    }
  }

  return {
    willUpdateCount,
    willUpdateLabel: formatDeviceCount(willUpdateCount),
    alreadyMatchCount,
    alreadyMatchLabel: formatDeviceCount(alreadyMatchCount),
    readOnlyCount,
    readOnlyLabel: formatDeviceCount(readOnlyCount),
  };
}

/** Extracts DeviceTarget items marked as WILL_UPDATE from review entries. */
export function extractWillUpdateTargets(
  entries: ReadonlyArray<{
    deviceId: string;
    hostName?: string;
    status?: DeviceConfigChangeStatus;
  }>,
): DeviceTarget[] {
  const updateTargets: DeviceTarget[] = [];
  for (const r of entries) {
    if (
      r.status ===
      DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE
    ) {
      updateTargets.push(
        r.hostName
          ? {deviceId: r.deviceId, hostName: r.hostName}
          : {deviceId: r.deviceId},
      );
    }
  }
  return updateTargets;
}
