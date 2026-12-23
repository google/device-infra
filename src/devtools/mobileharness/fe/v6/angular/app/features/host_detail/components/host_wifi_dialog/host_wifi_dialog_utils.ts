/**
 * @fileoverview Models and helpers of the Configure Wi-Fi dialog of one host.
 */

import {UpdateHostWifiConfigResponse} from '../../../../core/models/device_config_models';

/** Data the dialog is opened with. */
export interface HostWifiDialogData {
  readonly hostName: string;
}

/** The failed Wi-Fi operation and the message shown in the dialog. */
export interface HostWifiFailure {
  readonly isRemoval: boolean;
  readonly message: string;
}

/** What the dialog closes with once the host Wi-Fi is saved or removed. */
export type HostWifiDialogResult =
  | {readonly kind: 'saved'; readonly ssid: string}
  | {readonly kind: 'removed'};

/** Return the confirmed change without exposing the password to the caller. */
export function toHostWifiResult(
  {currentWifi}: UpdateHostWifiConfigResponse,
  isRemoval: boolean,
): HostWifiDialogResult {
  if (currentWifi) {
    if (isRemoval && !currentWifi.ssid) return {kind: 'removed'};
    if (!isRemoval && currentWifi.ssid) {
      return {kind: 'saved', ssid: currentWifi.ssid};
    }
  }
  throw new Error('Could not confirm the saved Wi-Fi. Reopen to check it.');
}
