/**
 * @fileoverview Models and helpers of the fields of a Wi-Fi network.
 */

import {DeviceWifi} from '../../../../core/models/device_config_models';

/** A network with no name, password or visibility set. */
export const EMPTY_WIFI: DeviceWifi = {ssid: '', psk: '', scanSsid: false};

/** Fills omitted proto defaults without trimming the SSID or password. */
export function toEditedWifi(wifi?: DeviceWifi): DeviceWifi {
  return {
    ssid: wifi?.ssid ?? '',
    psk: wifi?.psk ?? '',
    scanSsid: Boolean(wifi?.scanSsid),
  };
}

/** A suggested Wi-Fi network offered by `WifiFormComponent`. */
export interface WifiSuggestion {
  readonly wifi?: DeviceWifi;
  readonly usedOnOtherHostsCount?: number;
  /** Whether the network uses a password when `psk` is not populated. */
  readonly hasPsk?: boolean;
  /** Optional trailing label overriding "Used on N other host(s)". */
  readonly meta?: string;
}

/** Options controlling {@link describeWifiSecurity}. */
export interface WifiSecurityOptions {
  /** Whether the network uses a password when `psk` is not populated. */
  readonly hasPsk?: boolean;
  /** Whether to render "hidden" in lowercase instead of "Hidden". */
  readonly lowercaseHidden?: boolean;
}

/** Summarizes a network's security (e.g. 'Password protected, Hidden'). */
export function describeWifiSecurity(
  wifi: DeviceWifi,
  options: WifiSecurityOptions = {},
): string {
  const hasPassword = Boolean(wifi.psk || options.hasPsk);
  const security = hasPassword ? 'Password protected' : 'Open network';
  const hiddenLabel = options.lowercaseHidden ? 'hidden' : 'Hidden';
  return wifi.scanSsid ? `${security}, ${hiddenLabel}` : security;
}

/**
 * Whether the stored network matches the target after the backend trims
 * the target SSID. The stored SSID and both passwords are compared as is.
 */
export function matchesWifiTarget(
  current: DeviceWifi,
  target: DeviceWifi,
): boolean {
  return (
    current.ssid === target.ssid.trim() && hasSameSettings(current, target)
  );
}

/** An untouched stored name can itself contain surrounding spaces. */
export function hasWifiEdits(saved: DeviceWifi, edited: DeviceWifi): boolean {
  return (
    (saved.ssid !== edited.ssid && saved.ssid !== edited.ssid.trim()) ||
    !hasSameSettings(saved, edited)
  );
}

function hasSameSettings(a: DeviceWifi, b: DeviceWifi): boolean {
  return (
    (a.psk ?? '') === (b.psk ?? '') &&
    Boolean(a.scanSsid) === Boolean(b.scanSsid)
  );
}
