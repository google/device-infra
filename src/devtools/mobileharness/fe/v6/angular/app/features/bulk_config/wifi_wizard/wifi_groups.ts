/**
 * @fileoverview View models and pure helpers for the Wi-Fi networks shown in the bulk Wi-Fi wizard.
 */

import {DeviceWifi} from '../../../core/models/device_config_models';
import {describeWifiSecurity} from '../../../shared/components/config_common/wifi_form/wifi_form';
import {formatPlural} from '../../../shared/utils/plural_utils';
import {BulkConfigEntityNoun} from '../models/bulk_config_models';

/** Selected entities that currently share one Wi-Fi network. */
export interface BulkWifiGroup {
  /** Key identifying the shared network (empty when no Wi-Fi is set). */
  readonly key: string;
  readonly wifi: DeviceWifi;
  /** Whether no Wi-Fi is set on the entities in this group. */
  readonly isUnset: boolean;
  readonly ids: readonly string[];
  /** Pluralized entity count (e.g. '3 hosts' or '3 devices'). */
  readonly countLabel: string;
  /** Security summary (e.g. 'Password protected, Hidden'). */
  readonly securityText: string;
}

/** Returns a Wi-Fi network with a trimmed SSID and explicit defaults. */
export function normalizeWifi(wifi: DeviceWifi | undefined): DeviceWifi {
  const ssid = (wifi?.ssid ?? '').trim();
  return ssid
    ? {ssid, psk: wifi?.psk ?? '', scanSsid: Boolean(wifi?.scanSsid)}
    : {ssid: '', psk: '', scanSsid: false};
}

/** Returns a stable key for a normalized network, or empty when unset. */
export function wifiKey(wifi: DeviceWifi): string {
  return wifi.ssid ? JSON.stringify([wifi.ssid, wifi.psk, wifi.scanSsid]) : '';
}

/** What a Wi-Fi change does to hosts, as the chips of `DiffChipsComponent`. */
export interface WifiChange {
  readonly kept: readonly string[];
  readonly removed: readonly string[];
  readonly added: readonly string[];
}

/**
 * Tells what changes on hosts whose Wi-Fi is `current` when they get
 * `target`, or have their Wi-Fi removed when `target` is undefined. The
 * password is never shown: a change of it is told as "Password" or "New
 * password".
 */
export function getWifiChange(
  current: DeviceWifi | undefined,
  target: DeviceWifi | undefined,
): WifiChange {
  const from = normalizeWifi(current);
  const to = normalizeWifi(target);
  if (from.ssid !== to.ssid) {
    return {
      kept: [],
      removed: from.ssid ? [from.ssid] : [],
      added: [
        ...(to.ssid ? [to.ssid] : []),
        ...(!from.ssid && to.scanSsid ? ['Hidden'] : []),
      ],
    };
  }
  const removed: string[] = [];
  const added: string[] = [];
  if (from.psk !== to.psk) {
    if (!to.psk) {
      removed.push('Password');
    } else {
      added.push(from.psk ? 'New password' : 'Password');
    }
  }
  if (from.scanSsid !== to.scanSsid) {
    (to.scanSsid ? added : removed).push('Hidden');
  }
  return {kept: from.ssid ? [from.ssid] : [], removed, added};
}

/**
 * Builds the view model of the groups returned by the backend. The backend
 * groups the entities and orders the groups; the group without Wi-Fi is shown
 * last.
 */
export function toWifiGroups(
  groups: ReadonlyArray<{currentWifi?: DeviceWifi; ids: readonly string[]}>,
  entityNoun: BulkConfigEntityNoun,
): BulkWifiGroup[] {
  const viewGroups = groups.map(({currentWifi, ids}) => {
    const wifi = normalizeWifi(currentWifi);
    return {
      key: wifiKey(wifi),
      wifi,
      isUnset: !wifi.ssid,
      ids,
      countLabel: formatPlural(ids.length, entityNoun),
      securityText: describeWifiSecurity(wifi),
    };
  });
  return [
    ...viewGroups.filter((group) => !group.isUnset),
    ...viewGroups.filter((group) => group.isUnset),
  ];
}
