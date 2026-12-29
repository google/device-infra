/**
 * @fileoverview Sequential chunked-apply and target-selection helpers for 1P v2
 * batch configuration wizards.
 */

import {firstValueFrom, Observable} from 'rxjs';

import {
  BatchConfigChangeGroup,
  BatchUpdateDeviceConfigsResponse,
  DeviceTarget,
} from '../../../core/models/device_config_models';
import {BatchUpdateHostConfigsResponse} from '../../../core/models/host_config_models';
import {ApplyFailure} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';
import {
  getTargetKey,
  getTargets,
} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table_utils';
import {getDeviceKey} from '../../../shared/utils/device_target_utils';
import {MAX_INTERNAL_BULK_CONFIG_TARGETS} from '../models/bulk_config_models';

/** Number of targets sent per sequential batch update RPC. */
export const BATCH_APPLY_CHUNK_SIZE = 100;

/** Options for {@link runChunkedDeviceApply}. */
export interface ChunkedDeviceApplyOptions {
  readonly targets: readonly DeviceTarget[];
  readonly send: (
    chunk: DeviceTarget[],
  ) => Observable<BatchUpdateDeviceConfigsResponse>;
  readonly onProgress?: (done: number, total: number) => void;
  readonly isCancelled?: () => boolean;
  readonly chunkSize?: number;
}

/** Aggregated outcome of {@link runChunkedDeviceApply}. */
export interface ChunkedDeviceApplyResult {
  readonly updatedCount: number;
  readonly failures: readonly ApplyFailure[];
  readonly unsureCount: number;
  readonly retryTargets: readonly DeviceTarget[];
}

/** Options for {@link runChunkedHostApply}. */
export interface ChunkedHostApplyOptions {
  readonly hostNames: readonly string[];
  readonly send: (
    chunk: string[],
  ) => Observable<BatchUpdateHostConfigsResponse>;
  readonly onProgress?: (done: number, total: number) => void;
  readonly isCancelled?: () => boolean;
  readonly chunkSize?: number;
}

/** Aggregated outcome of {@link runChunkedHostApply}. */
export interface ChunkedHostApplyResult {
  readonly updatedCount: number;
  readonly failures: readonly ApplyFailure[];
  readonly unsureCount: number;
  readonly retryHostNames: readonly string[];
  readonly perDeviceWifiTargets: readonly DeviceTarget[];
  readonly perDeviceWifiDeviceCount: number;
}

const DEFAULT_REJECT_REASON = 'The update was rejected';

/**
 * Splits device targets into chunks of up to `chunkSize`, keeping targets that
 * share a `deviceId` in the same chunk so duplicate IDs are evaluated together.
 */
export function chunkDeviceTargets(
  targets: readonly DeviceTarget[],
  chunkSize = BATCH_APPLY_CHUNK_SIZE,
): DeviceTarget[][] {
  const byId = new Map<string, DeviceTarget[]>();
  for (const target of targets) {
    const existing = byId.get(target.deviceId);
    if (existing) {
      existing.push(target);
    } else {
      byId.set(target.deviceId, [target]);
    }
  }
  const chunks: DeviceTarget[][] = [];
  let current: DeviceTarget[] = [];
  for (const group of byId.values()) {
    if (current.length > 0 && current.length + group.length > chunkSize) {
      chunks.push(current);
      current = [];
    }
    current.push(...group);
  }
  if (current.length > 0) chunks.push(current);
  return chunks;
}

/** Splits host names into sequential chunks of up to `chunkSize`. */
export function chunkHostNames(
  hostNames: readonly string[],
  chunkSize = BATCH_APPLY_CHUNK_SIZE,
): string[][] {
  const chunks: string[][] = [];
  for (let i = 0; i < hostNames.length; i += chunkSize) {
    chunks.push(hostNames.slice(i, i + chunkSize));
  }
  return chunks;
}

/**
 * Sends device config updates sequentially in chunks and aggregates updated
 * counts, per-device failures, unconfirmed chunks, and retryable targets.
 */
export async function runChunkedDeviceApply(
  options: ChunkedDeviceApplyOptions,
): Promise<ChunkedDeviceApplyResult> {
  const chunks = chunkDeviceTargets(options.targets, options.chunkSize);
  const total = options.targets.length;
  const failures: ApplyFailure[] = [];
  const retryByKey = new Map<string, DeviceTarget>();
  let updatedCount = 0;
  let unsureCount = 0;
  let done = 0;

  const addRetry = (target: DeviceTarget) => {
    const key = getDeviceKey(target);
    if (!retryByKey.has(key)) retryByKey.set(key, target);
  };

  for (const chunk of chunks) {
    if (options.isCancelled?.()) break;
    const byKey = new Map<string, DeviceTarget>();
    const byId = new Map<string, DeviceTarget[]>();
    for (const target of chunk) {
      byKey.set(getDeviceKey(target), target);
      const list = byId.get(target.deviceId);
      if (list) {
        list.push(target);
      } else {
        byId.set(target.deviceId, [target]);
      }
    }
    try {
      const response = await firstValueFrom(options.send(chunk));
      updatedCount += response.updatedCount ?? 0;
      for (const failure of response.failures ?? []) {
        const device = failure.device;
        const deviceId = device?.deviceId ?? '';
        const hostName = device?.hostName || undefined;
        failures.push({
          id: deviceId,
          ...(hostName ? {hostName} : {}),
          reason: failure.error?.message || DEFAULT_REJECT_REASON,
        });
        if (!failure.retryable || !deviceId) continue;
        if (hostName && device) {
          addRetry(byKey.get(getDeviceKey(device)) ?? device);
        } else {
          const matched = byId.get(deviceId);
          if (matched) {
            for (const target of matched) addRetry(target);
          } else {
            addRetry({deviceId});
          }
        }
      }
    } catch {
      unsureCount += chunk.length;
      for (const target of chunk) addRetry(target);
    }
    done += chunk.length;
    if (!options.isCancelled?.()) options.onProgress?.(done, total);
  }

  return {
    updatedCount,
    failures,
    unsureCount,
    retryTargets: Array.from(retryByKey.values()),
  };
}

/**
 * Sends host config updates sequentially in chunks and aggregates updated
 * counts, per-host failures, unconfirmed chunks, retryable hosts, and
 * per-device Wi-Fi follow-up targets (capped at 1,000).
 */
export async function runChunkedHostApply(
  options: ChunkedHostApplyOptions,
): Promise<ChunkedHostApplyResult> {
  const chunks = chunkHostNames(options.hostNames, options.chunkSize);
  const total = options.hostNames.length;
  const failures: ApplyFailure[] = [];
  const retrySet = new Set<string>();
  const wifiTargetsByKey = new Map<string, DeviceTarget>();
  let updatedCount = 0;
  let unsureCount = 0;
  let perDeviceWifiDeviceCount = 0;
  let done = 0;

  for (const chunk of chunks) {
    if (options.isCancelled?.()) break;
    try {
      const response = await firstValueFrom(options.send(chunk));
      updatedCount += response.updatedCount ?? 0;
      perDeviceWifiDeviceCount += response.perDeviceWifiDeviceCount ?? 0;
      for (const target of response.perDeviceWifiTargets ?? []) {
        if (wifiTargetsByKey.size >= MAX_INTERNAL_BULK_CONFIG_TARGETS) break;
        const key = getDeviceKey(target);
        if (!wifiTargetsByKey.has(key)) wifiTargetsByKey.set(key, target);
      }
      for (const failure of response.failures ?? []) {
        failures.push({
          id: failure.hostName,
          reason: failure.error?.message || DEFAULT_REJECT_REASON,
        });
        if (failure.retryable && failure.hostName) {
          retrySet.add(failure.hostName);
        }
      }
    } catch {
      unsureCount += chunk.length;
      for (const hostName of chunk) retrySet.add(hostName);
    }
    done += chunk.length;
    if (!options.isCancelled?.()) options.onProgress?.(done, total);
  }

  return {
    updatedCount,
    failures,
    unsureCount,
    retryHostNames: Array.from(retrySet),
    perDeviceWifiTargets: Array.from(wifiTargetsByKey.values()),
    perDeviceWifiDeviceCount,
  };
}

/** Returns the set of selection keys for every target in `groups`. */
export function getAllGroupTargetKeys(
  groups: readonly BatchConfigChangeGroup[],
): Set<string> {
  const keys = new Set<string>();
  for (const group of groups) {
    for (const target of getTargets(group)) {
      keys.add(getTargetKey(target));
    }
  }
  return keys;
}

/** Returns the selected device targets across `groups` in group order. */
export function getSelectedDeviceTargets(
  groups: readonly BatchConfigChangeGroup[],
  selectedKeys: ReadonlySet<string>,
): DeviceTarget[] {
  const selected: DeviceTarget[] = [];
  for (const group of groups) {
    for (const device of group.devices ?? []) {
      if (selectedKeys.has(getDeviceKey(device))) selected.push(device);
    }
  }
  return selected;
}

/** Returns the selected host names across `groups` in group order. */
export function getSelectedHostNames(
  groups: readonly BatchConfigChangeGroup[],
  selectedKeys: ReadonlySet<string>,
): string[] {
  const selected: string[] = [];
  for (const group of groups) {
    for (const hostName of group.hostNames ?? []) {
      if (selectedKeys.has(hostName)) selected.push(hostName);
    }
  }
  return selected;
}
