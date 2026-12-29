/**
 * @fileoverview Pure state derivation, note copy, validation support lines, and
 * request builders for the 1P single-device configuration dialog v2.
 */

import {
  ConfigEditAccess,
  ConfigSection,
  ConfigurableDimension,
  ConfiguredDimension,
  DeviceConfig,
  DeviceWifi,
  DimensionList,
  GetDeviceConfigResult,
  HostWifiSummary,
  UpdateDeviceConfigRequest,
  UpdateOptions,
  WifiConfig,
} from '../../../../../core/models/device_config_models';
import {
  formatCount,
  formatNames,
} from '../../../../../shared/components/config_common/config_format_utils';
import {
  getPrincipalLabel,
  getRealPrincipals,
  isUnclaimedOwners,
  PLACEHOLDER_OWNER,
  PrincipalSupport,
} from '../../../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  ANYONE_CAN_CHANGE_TEXT,
  buildOpenFilesLink,
  buildOpenHostLink,
  ConfigNoteLink,
  isWifiPasswordOmitted,
  resolveRebootLimits,
  toConfiguredDimensions,
  toDeviceDimensions,
  toEditableWifi,
  toWifiConfig,
} from '../single_config_common/single_config_utils';
import {DeviceConfigV2SectionId} from './device_config_v2_models';

/** Ordered section IDs of the 1P single-device configuration dialog. */
export const DEVICE_CONFIG_V2_SECTIONS: readonly DeviceConfigV2SectionId[] = [
  'permissions',
  'wifi',
  'dimensions',
  'stability',
];

/** Maximum combined count of real owners and executors on a device. */
export const MAX_DEVICE_PRINCIPALS = 100;

/** Row threshold above which the dimension filter and counts are shown. */
export const DIMENSION_FILTER_THRESHOLD = 10;

/** One neutral note displayed beneath the active section heading. */
export interface DeviceConfigNote {
  readonly text: string;
  readonly link?: ConfigNoteLink;
}

/** Normalized saved baseline loaded from `GetDeviceConfig`. */
export interface SavedDeviceConfigState {
  readonly hostName: string;
  readonly owners: readonly string[];
  readonly executors: readonly string[];
  readonly wifi: DeviceWifi;
  readonly rawWifi: WifiConfig | undefined;
  readonly wifiPasswordOmitted: boolean;
  readonly dimensions: readonly ConfiguredDimension[];
  readonly maxConsecutiveFail: number;
  readonly maxConsecutiveTest: number;
}

/** Effective lifecycle mode of the loaded device configuration. */
export type DeviceConfigV2Mode =
  | 'normal'
  | 'new_device'
  | 'unclaimed'
  | 'follows_host'
  | 'host_managed'
  | 'read_only';

/** Derived view state for `DeviceConfigV2Dialog` after a successful load. */
export interface DerivedDeviceConfigView {
  readonly mode: DeviceConfigV2Mode;
  readonly readOnly: boolean;
  readonly startsDirty: boolean;
  readonly saved: SavedDeviceConfigState;
  readonly notes: readonly DeviceConfigNote[];
  readonly wifiOverrideNote: string;
  readonly hostDefaultWifi: HostWifiSummary | null;
  readonly curatedDimensions: readonly ConfigurableDimension[];
  readonly blockedDimensionNames: readonly string[];
  readonly hasDimFilter: boolean;
  readonly supportedDimensions: readonly ConfiguredDimension[];
  readonly requiredDimensions: readonly ConfiguredDimension[];
}

/** Context line text and optional button label under the Wi-Fi form. */
export interface DeviceWifiContext {
  readonly text: string;
  readonly actionLabel: string;
}

/** Inputs for {@link buildUpdateDeviceConfigRequest}. */
export interface BuildDeviceUpdateInput {
  readonly deviceId: string;
  readonly hostName: string;
  readonly sections: readonly DeviceConfigV2SectionId[];
  readonly owners: readonly string[];
  readonly executors: readonly string[];
  readonly wifi: DeviceWifi;
  readonly copyHostDefaultWifi: boolean;
  readonly dimensions: readonly ConfiguredDimension[];
  readonly maxConsecutiveFail: number;
  readonly maxConsecutiveTest: number;
  readonly options: UpdateOptions;
}

/**
 * Returns whether a `GetDeviceConfigResult` should render the dialog's error
 * view with Try again instead of a configuration pane.
 */
export function isDeviceConfigLoadFailed(
  result: GetDeviceConfigResult | null | undefined,
): boolean {
  if (!result) return true;
  if (
    result.editAccess?.editable === false &&
    result.editAccess.reason === 'CONFIG_BLOCKED_REASON_LOAD_FAILED'
  ) {
    return true;
  }
  return (
    !result.deviceConfig && result.origin !== 'DEVICE_CONFIG_ORIGIN_NOT_STORED'
  );
}

/** Derives normalized saved values, editability, and notes from a response. */
export function deriveDeviceConfigView(
  result: GetDeviceConfigResult,
  fallbackHostName: string,
  commonParams: Readonly<Record<string, string>>,
): DerivedDeviceConfigView {
  const hostName = (result.hostName || fallbackHostName || '').trim();
  const cfg = result.deviceConfig ?? {};
  const origin = result.origin;
  const isNotStored = origin === 'DEVICE_CONFIG_ORIGIN_NOT_STORED';
  const isUnstored =
    origin === 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT' || isNotStored;
  const rawOwners = [...(cfg.permissions?.owners ?? [])];
  const rawExecutors = cfg.permissions?.executors ?? [];
  // Matches ConfigUtil.buildInitialDeviceConfig, which seeds the placeholder
  // owner on an unstored 1P device when both owner and executor lists are empty.
  const owners =
    isUnstored && rawOwners.length === 0 && rawExecutors.length === 0
      ? [PLACEHOLDER_OWNER]
      : rawOwners;
  const executors = getRealPrincipals(rawExecutors);
  const dimensions = toConfiguredDimensions(cfg.dimensions);
  const limits = resolveRebootLimits(cfg.settings);

  const saved: SavedDeviceConfigState = {
    hostName,
    owners,
    executors,
    wifi: toEditableWifi(cfg.wifi),
    rawWifi: cfg.wifi,
    wifiPasswordOmitted: isWifiPasswordOmitted(cfg.wifi),
    dimensions,
    maxConsecutiveFail: limits.maxConsecutiveFail,
    maxConsecutiveTest: limits.maxConsecutiveTest,
  };

  const editAccess = result.editAccess;
  const isHostManaged = Boolean(
    result.isHostManaged ||
      origin === 'DEVICE_CONFIG_ORIGIN_HOST_SHARED' ||
      (editAccess &&
        !editAccess.editable &&
        editAccess.reason === 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG'),
  );
  const readOnly = isHostManaged || editAccess?.editable === false;

  const notes: DeviceConfigNote[] = [];
  let mode: DeviceConfigV2Mode = 'normal';
  let startsDirty = false;

  if (isHostManaged) {
    mode = 'host_managed';
    const targetHost = editAccess?.managingHostName || hostName;
    notes.push(
      makeNote(
        'All devices on this host share one configuration. Change it on the host.',
        buildOpenHostLink(targetHost, 'shared', commonParams),
      ),
    );
  } else if (readOnly) {
    mode = 'read_only';
    notes.push(buildReadOnlyNote(editAccess, owners, commonParams));
  } else {
    if (isUnstored && Boolean(result.hasVolatileId)) {
      mode = 'follows_host';
      notes.push(
        makeNote(
          'This device always uses its host\u2019s default device config, ' +
            'including later changes, because its ID can change. Saving ' +
            'gives it its own configuration for as long as the ID stays ' +
            'the same.',
          buildOpenHostLink(hostName, 'defaults', commonParams),
        ),
      );
    } else if (
      origin === 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT' &&
      !isUnclaimedOwners(owners)
    ) {
      mode = 'new_device';
      startsDirty = true;
      notes.push({
        text:
          'This device has no configuration yet. Saving creates one from ' +
          'its host\u2019s default device config.',
      });
    } else if (isUnstored) {
      mode = 'unclaimed';
      notes.push({
        text: 'This device has no configuration yet. Saving creates one.',
      });
    }

    const generatedPath = result.generatedSourcePath?.trim() ?? '';
    if (generatedPath) {
      notes.push({
        text:
          `This configuration is generated from ${generatedPath}. ` +
          'The next update of that file replaces changes made here.',
      });
    }
    if (result.hostConfigPusherScope === 'CONFIG_PUSHER_SCOPE_DEFAULT') {
      notes.push(
        makeNote(
          'Config Pusher manages this host. If this device is listed in its ' +
            'files, the next push replaces changes made here.',
          buildOpenFilesLink(hostName, result.hostConfigSourceUrl),
        ),
      );
    }
  }

  const hostDefaultWifi = result.hostDefaultWifi?.ssid
    ? result.hostDefaultWifi
    : null;
  const wifiOverrideNote = hostDefaultWifi?.overridesDevice
    ? `This host sets one network for all its devices, ` +
      `${hostDefaultWifi.ssid}. The network below isn\u2019t used.`
    : '';

  return {
    mode,
    readOnly,
    startsDirty,
    saved,
    notes,
    wifiOverrideNote,
    hostDefaultWifi,
    curatedDimensions: result.curatedDimensions ?? [],
    blockedDimensionNames: result.blockedDimensionNames ?? [],
    hasDimFilter: dimensions.length > DIMENSION_FILTER_THRESHOLD,
    supportedDimensions: dimensions.filter(
      (dim) =>
        dim.dimensionList !== DimensionList.DIMENSION_LIST_REQUIRED &&
        dim.values.length > 0,
    ),
    requiredDimensions: dimensions.filter(
      (dim) =>
        dim.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED &&
        dim.values.length > 0,
    ),
  };
}

function buildReadOnlyNote(
  editAccess: ConfigEditAccess | undefined,
  savedOwners: readonly string[],
  commonParams: Readonly<Record<string, string>>,
): DeviceConfigNote {
  switch (editAccess?.reason) {
    case 'CONFIG_BLOCKED_REASON_NO_PERMISSION': {
      const who = editAccess.contacts?.length
        ? editAccess.contacts
        : savedOwners;
      if (who.length === 0) {
        return {text: 'Only owners can change this configuration.'};
      }
      const verb = who.length === 1 ? 'Its owner is' : 'Its owners are';
      const list = formatNames(who.map(getPrincipalLabel), 3);
      return {
        text: `Only owners can change this configuration. ${verb} ${list}.`,
      };
    }
    case 'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST':
      return makeNote(
        'Another host reports this device ID too and controls its configuration.',
        buildOpenHostLink(
          editAccess.managingHostName ?? '',
          'auto',
          commonParams,
        ),
      );
    case 'CONFIG_BLOCKED_REASON_NOT_REPORTED':
      return {
        text: 'No host reports this device. Check that it is connected, then try again.',
      };
    case 'CONFIG_BLOCKED_REASON_UNSUPPORTED_DEVICE_ID':
      return {
        text: 'This device ID has characters that the configuration service doesn\u2019t accept.',
      };
    default:
      return {text: 'This configuration can\u2019t be changed here.'};
  }
}

function makeNote(text: string, link: ConfigNoteLink | null): DeviceConfigNote {
  return link ? {text, link} : {text};
}

/** Returns the combined count of real owners and executors on a device. */
export function getDevicePrincipalCount(
  owners: readonly string[],
  executors: readonly string[],
): number {
  return getRealPrincipals(owners).length + executors.length;
}

function getOverLimitSupport(
  owners: readonly string[],
  executors: readonly string[],
): PrincipalSupport | null {
  const total = getDevicePrincipalCount(owners, executors);
  if (total <= MAX_DEVICE_PRINCIPALS) return null;
  return {
    text: `${formatCount(total)} owners and executors. The limit is 100.`,
    tone: 'error',
  };
}

/** Computes the supporting line below the editable Owners field. */
export function getDeviceOwnersSupport(
  owners: readonly string[],
  executors: readonly string[],
): PrincipalSupport {
  const over = getOverLimitSupport(owners, executors);
  if (over) return over;
  if (isUnclaimedOwners(owners)) {
    return {text: `Nobody owns this device yet. ${ANYONE_CAN_CHANGE_TEXT}`};
  }
  if (owners.length > 0) {
    return {text: 'Owners can change this configuration and run tests.'};
  }
  return {text: `No owners. ${ANYONE_CAN_CHANGE_TEXT}`, tone: 'warn'};
}

/** Computes the supporting line below the editable Executors field. */
export function getDeviceExecutorsSupport(
  owners: readonly string[],
  executors: readonly string[],
): PrincipalSupport {
  const over = getOverLimitSupport(owners, executors);
  if (over) return over;
  const realOwners = getRealPrincipals(owners).length;
  if (executors.length > 0) {
    return {
      text:
        realOwners > 0
          ? 'Executors can run tests.'
          : 'Only executors can run tests.',
    };
  }
  if (realOwners > 0) {
    return {text: 'None. Only owners can run tests.'};
  }
  return isUnclaimedOwners(owners)
    ? {
        text: 'None. Nobody can run tests until the device has an owner or an executor.',
      }
    : {text: 'None. Anyone at Google can run tests.', tone: 'warn'};
}

/** Formats the read-only Owners text. */
export function formatReadOnlyOwners(owners: readonly string[]): string {
  return owners.length > 0
    ? owners.map(getPrincipalLabel).join(', ')
    : `None. ${ANYONE_CAN_CHANGE_TEXT}`;
}

/** Formats the read-only Executors text. */
export function formatReadOnlyExecutors(executors: readonly string[]): string {
  return executors.length > 0
    ? executors.join(', ')
    : 'None. Only owners can run tests.';
}

/** Computes the context line and optional `Use <SSID>` action for Wi-Fi. */
export function buildDeviceWifiContext(
  wifi: DeviceWifi,
  hostDefaultWifi: HostWifiSummary | null,
): DeviceWifiContext {
  if (hostDefaultWifi?.overridesDevice || wifi.ssid.trim()) {
    return {text: '', actionLabel: ''};
  }
  if (hostDefaultWifi?.ssid) {
    return {
      text:
        `No network set. The host\u2019s default, ${hostDefaultWifi.ssid}, ` +
        'is only for new devices.',
      actionLabel: `Use ${hostDefaultWifi.ssid}`,
    };
  }
  return {text: 'No network set.', actionLabel: ''};
}

/**
 * Returns whether the Wi-Fi draft still keeps an omitted stored host-default
 * password from `saved` (same SSID and hidden flag, empty password, not
 * explicitly cleared or switched to another network).
 */
export function isKeepingStoredHostWifiPassword(
  saved: SavedDeviceConfigState,
  draft: DeviceWifi,
  storedPasswordDismissed: boolean,
): boolean {
  return (
    saved.wifiPasswordOmitted &&
    !storedPasswordDismissed &&
    draft.ssid === saved.wifi.ssid &&
    Boolean(draft.scanSsid) === Boolean(saved.wifi.scanSsid) &&
    !draft.psk
  );
}

/**
 * Resolves the section IDs to include in `UpdateDeviceConfigRequest.sections`.
 * Omits `wifi` while keeping an omitted stored host-default password so the
 * server keeps the seeded password intact.
 */
export function resolveSectionsToSave(
  edited: readonly DeviceConfigV2SectionId[],
  startsDirty: boolean,
  keepStoredWifiPassword: boolean,
): DeviceConfigV2SectionId[] {
  const base =
    edited.length > 0 || !startsDirty ? edited : DEVICE_CONFIG_V2_SECTIONS;
  return keepStoredWifiPassword
    ? base.filter((id) => id !== 'wifi')
    : [...base];
}

/** Maps a UI section ID to the `ConfigSection` wire enum. */
export function toConfigSection(id: DeviceConfigV2SectionId): ConfigSection {
  switch (id) {
    case 'permissions':
      return ConfigSection.PERMISSIONS;
    case 'wifi':
      return ConfigSection.WIFI;
    case 'dimensions':
      return ConfigSection.DIMENSIONS;
    case 'stability':
      return ConfigSection.STABILITY;
    default: {
      const exhaustive: never = id;
      return exhaustive;
    }
  }
}

/** Builds an `UpdateDeviceConfigRequest` covering only `input.sections`. */
export function buildUpdateDeviceConfigRequest(
  input: BuildDeviceUpdateInput,
): UpdateDeviceConfigRequest {
  const config: DeviceConfig = {};
  const includeWifi = input.sections.includes('wifi');
  if (input.sections.includes('permissions')) {
    config.permissions = {
      owners: [...input.owners],
      executors: [...input.executors],
    };
  }
  if (includeWifi) {
    const wifi = toWifiConfig(input.wifi);
    if (wifi) {
      config.wifi = wifi;
    }
  }
  if (input.sections.includes('dimensions')) {
    config.dimensions = toDeviceDimensions(input.dimensions);
  }
  if (input.sections.includes('stability')) {
    config.settings = {
      maxConsecutiveFail: input.maxConsecutiveFail,
      maxConsecutiveTest: input.maxConsecutiveTest,
    };
  }
  const hostName = input.hostName.trim();
  return {
    id: input.deviceId,
    ...(hostName ? {hostName} : {}),
    sections: input.sections.map(toConfigSection),
    config,
    ...(includeWifi && input.copyHostDefaultWifi
      ? {copyHostDefaultWifi: true}
      : {}),
    options: {...input.options, checkPublicAccess: true},
  };
}
