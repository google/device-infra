/**
 * @fileoverview Pure state derivation, Config Pusher lock and note copy, and
 * request builders for the 1P single-host configuration dialog v2.
 */

import {
  ConfigEditAccess,
  ConfigPusherScope,
  ConfigurableDimension,
  ConfiguredDimension,
  DeviceConfig,
  DeviceWifi,
  UpdateOptions,
} from '../../../../../core/models/device_config_models';
import {
  DeviceConfigMode,
  DeviceDiscoverySettings,
  GetHostConfigResult,
  HostConfig,
  HostProperty,
  OverSshDevice,
  UpdateHostConfigRequest,
} from '../../../../../core/models/host_config_models';
import {normalizeHostConfig} from '../../../../../core/utils/host_config_utils';
import {
  formatCount,
  formatCountedNoun,
  formatNames,
} from '../../../../../shared/components/config_common/config_format_utils';
import {
  buildDefaultConfigItems,
  DefaultConfigItem,
} from '../../../../../shared/components/config_common/default_config_table/default_config_table';
import {
  getPrincipalLabel,
  getRealPrincipals,
  PrincipalSupport,
} from '../../../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  HOST_CONTROL_PROPERTIES,
  HOST_DETECTED_PROPERTIES,
} from '../../../../../shared/components/config_common/property_form/property_form';
import {ConfigSectionItem} from '../../../../../shared/components/config_common/section_list/section_list';
import {CopyConfigPart} from '../../../../device_detail/components/device_config/single_config_common/copy_config_dialog';
import {
  buildOpenFilesLink,
  ConfigNoteLink,
  hasStoredWifiPassword,
  isWifiPasswordOmitted,
  resolveRebootLimits,
  SingleConfigConfirmSpec,
  toConfiguredDimensions,
  toDeviceDimensions,
  toEditableWifi,
  toWifiConfig,
} from '../../../../device_detail/components/device_config/single_config_common/single_config_utils';
import {HostConfigV2SectionId} from './host_config_v2_models';

/** Row threshold above which the inline dimension filter and counts appear. */
export const HOST_DIMENSION_FILTER_THRESHOLD = 10;

const RESERVED_PROPERTY_KEYS = new Set<string>([
  ...HOST_CONTROL_PROPERTIES,
  ...HOST_DETECTED_PROPERTIES,
]);

/** Interactive actions supported inside a host configuration note. */
export type HostConfigNoteAction =
  | 'use_standard_pusher'
  | 'stop_pusher'
  | 'switch_to_per_device';

/** One neutral note displayed in the host configuration dialog. */
export interface HostConfigNote {
  readonly text: string;
  readonly link?: ConfigNoteLink;
  readonly actions: readonly HostConfigNoteAction[];
}

/** Normalized saved baseline loaded from `GetHostConfig`. */
export interface SavedHostConfigState {
  readonly deviceConfigMode: DeviceConfigMode;
  readonly admins: readonly string[];
  readonly executors: readonly string[];
  readonly wifi: DeviceWifi;
  readonly wifiHadPassword: boolean;
  readonly wifiPasswordOmitted: boolean;
  readonly dimensions: readonly ConfiguredDimension[];
  readonly maxConsecutiveFail: number;
  readonly maxConsecutiveTest: number;
  readonly discovery: DeviceDiscoverySettings;
  readonly properties: readonly HostProperty[];
  readonly defaultItems: readonly DefaultConfigItem[];
}

/** Derived view state for `HostConfigV2Dialog` after a successful load. */
export interface DerivedHostConfigView {
  readonly shared: boolean;
  readonly readOnly: boolean;
  readonly pusherScope: ConfigPusherScope;
  readonly lockAll: boolean;
  readonly lockProps: boolean;
  readonly compare: boolean;
  readonly setTitle: 'Shared device config' | 'Default device config';
  readonly setName: 'shared device config' | 'default device config';
  readonly defaultsIntroText: string;
  readonly hasDimFilter: boolean;
  readonly topNote: HostConfigNote | null;
  readonly sectionNotes: ReadonlyMap<HostConfigV2SectionId, HostConfigNote>;
  readonly saved: SavedHostConfigState;
  readonly curatedDimensions: readonly ConfigurableDimension[];
  readonly blockedDimensionNames: readonly string[];
  readonly blockedPropertyKeys: readonly string[];
}

/** Dirty flags for the editable subfields of the default/shared device config. */
export interface HostDefaultsDirtyFlags {
  readonly executors: boolean;
  readonly wifi: boolean;
  readonly dimensions: boolean;
  readonly settings: boolean;
}

/** Dirty flags across all sections of the host configuration dialog. */
export interface HostDirtyFlags extends HostDefaultsDirtyFlags {
  readonly admins: boolean;
  readonly discovery: boolean;
  readonly properties: boolean;
}

/** Inputs for {@link buildUpdateHostConfigRequest}. */
export interface BuildHostUpdateInput {
  readonly hostName: string;
  readonly deviceConfigMode: DeviceConfigMode;
  readonly dirty: HostDirtyFlags;
  readonly admins: readonly string[];
  readonly executors: readonly string[];
  readonly wifi: DeviceWifi;
  readonly dimensions: readonly ConfiguredDimension[];
  readonly maxConsecutiveFail: number;
  readonly maxConsecutiveTest: number;
  readonly discovery: DeviceDiscoverySettings;
  readonly properties: readonly HostProperty[];
  readonly options: UpdateOptions;
}

/**
 * Returns whether a `GetHostConfigResult` should render the error view with
 * Try again. An omitted `hostConfig` represents an unstored host, not an error.
 */
export function isHostConfigLoadFailed(
  result: GetHostConfigResult | null | undefined,
): boolean {
  if (!result) return true;
  return (
    result.editAccess?.editable === false &&
    result.editAccess.reason === 'CONFIG_BLOCKED_REASON_LOAD_FAILED'
  );
}

/** Filters out control, auto-detected, and backend-blocked host properties. */
export function filterEditableHostProperties(
  properties: readonly HostProperty[],
  blockedPropertyKeys: readonly string[] = [],
): HostProperty[] {
  const blocked = new Set(
    blockedPropertyKeys.map((key) => key.trim().toLowerCase()),
  );
  return properties
    .filter((prop) => {
      const key = prop.key.trim().toLowerCase();
      return !RESERVED_PROPERTY_KEYS.has(key) && !blocked.has(key);
    })
    .map((prop) => ({key: prop.key, value: prop.value}));
}

/** Returns a detached copy of `DeviceDiscoverySettings`. */
export function cloneDeviceDiscovery(
  discovery: DeviceDiscoverySettings,
): DeviceDiscoverySettings {
  return {
    monitoredDeviceUuids: [...(discovery.monitoredDeviceUuids ?? [])],
    testbedUuids: [...(discovery.testbedUuids ?? [])],
    miscDeviceUuids: [...(discovery.miscDeviceUuids ?? [])],
    overTcpIps: [...(discovery.overTcpIps ?? [])],
    overSshDevices: (discovery.overSshDevices ?? []).map(cloneSshDevice),
    manekiSpecs: (discovery.manekiSpecs ?? []).map((spec) => ({
      type: spec.type ?? '',
      macAddress: spec.macAddress ?? '',
    })),
  };
}

function cloneSshDevice(device: OverSshDevice): OverSshDevice {
  return {
    ipAddress: device.ipAddress ?? '',
    username: device.username ?? '',
    password: device.password ?? '',
    sshDeviceType: device.sshDeviceType ?? '',
    ...(device.port && device.port > 0 ? {port: device.port} : {}),
    ...(device.hasPassword ? {hasPassword: true} : {}),
  };
}

/** Builds the intro sentence above the Default device config overview table. */
export function buildDefaultsIntroText(volatileIdDeviceCount: number): string {
  const base =
    'Devices get a copy when they first connect. ' +
    'Later changes reach them when you apply them.';
  if (volatileIdDeviceCount <= 0) return base;
  const verb = volatileIdDeviceCount === 1 ? 'uses' : 'use';
  return (
    `${base} ${formatCountedNoun(volatileIdDeviceCount, 'device')} ` +
    `without a stable ID always ${verb} this config.`
  );
}

/** Derives normalized saved state, locks, and notes from `GetHostConfig`. */
export function deriveHostConfigView(
  result: GetHostConfigResult,
  hostName: string,
  previewDeviceCount: number | null = null,
  hasSwitchPreview = false,
): DerivedHostConfigView {
  const normalized = normalizeHostConfig(result.hostConfig ?? null);
  const rawDeviceConfig = result.hostConfig?.deviceConfig;
  const rawWifi = rawDeviceConfig?.wifi;
  const admins = [...(normalized.permissions.hostAdmins ?? [])];
  const executors = getRealPrincipals(
    rawDeviceConfig?.permissions?.executors ?? [],
  );
  const wifi = toEditableWifi(rawWifi);
  const dimensions = toConfiguredDimensions(rawDeviceConfig?.dimensions);
  const limits = resolveRebootLimits(rawDeviceConfig?.settings);
  const blockedPropertyKeys = [...(result.blockedPropertyKeys ?? [])];
  const properties = filterEditableHostProperties(
    normalized.hostProperties,
    blockedPropertyKeys,
  );
  const defaultItems = buildDefaultConfigItems({
    owners: admins,
    executors,
    wifi,
    dimensions,
    maxConsecutiveFail: limits.maxConsecutiveFail,
    maxConsecutiveTest: limits.maxConsecutiveTest,
  });

  const saved: SavedHostConfigState = {
    deviceConfigMode: normalized.deviceConfigMode,
    admins,
    executors,
    wifi,
    wifiHadPassword: Boolean(wifi.ssid) && hasStoredWifiPassword(rawWifi),
    wifiPasswordOmitted: isWifiPasswordOmitted(rawWifi),
    dimensions,
    maxConsecutiveFail: limits.maxConsecutiveFail,
    maxConsecutiveTest: limits.maxConsecutiveTest,
    discovery: cloneDeviceDiscovery(normalized.deviceDiscovery),
    properties,
    defaultItems,
  };

  const shared = normalized.deviceConfigMode === 'SHARED';
  const readOnly = result.editAccess?.editable === false;
  const pusherScope = result.configPusherScope ?? 'CONFIG_PUSHER_SCOPE_NONE';
  const lockAll = pusherScope === 'CONFIG_PUSHER_SCOPE_DEFAULT';
  const lockProps =
    lockAll || pusherScope === 'CONFIG_PUSHER_SCOPE_SSH_AND_HOST_PROPERTY';
  const setTitle = shared ? 'Shared device config' : 'Default device config';
  const setName = shared ? 'shared device config' : 'default device config';
  const filesLink = buildOpenFilesLink(hostName, result.configSourceUrl);

  const deviceCount =
    result.deviceCountInfo?.shown?.deviceCount ?? previewDeviceCount ?? 0;
  const devicesUse =
    deviceCount === 1
      ? 'The device on this host uses'
      : `${deviceCount > 0 ? `All ${formatCount(deviceCount)}` : 'All'} ` +
        'devices on this host use';

  const makeLockNote = (isShared: boolean): HostConfigNote => ({
    text: isShared
      ? `${devicesUse} this config. Config Pusher manages it. ` +
        'Change it in this lab\u2019s files.'
      : lockAll
        ? 'Config Pusher manages this section. ' +
          'Change it in this lab\u2019s files.'
        : 'Config Pusher manages this section and SSH access to this host. ' +
          'Change them in this lab\u2019s files.',
    ...(filesLink ? {link: filesLink} : {}),
    actions: ['stop_pusher'],
  });

  const makeSharedNote = (): HostConfigNote => ({
    text: `${devicesUse} this config.`,
    actions:
      readOnly || lockProps || !hasSwitchPreview
        ? []
        : ['switch_to_per_device'],
  });

  const sectionNotes = new Map<HostConfigV2SectionId, HostConfigNote>();
  const addNote = (
    id: HostConfigV2SectionId,
    locked: boolean,
    isShared: boolean,
  ) => {
    if (isShared && !(locked && !readOnly)) {
      sectionNotes.set(id, makeSharedNote());
    } else if (locked && !readOnly) {
      sectionNotes.set(id, makeLockNote(isShared));
    }
  };
  addNote('admins', lockAll, false);
  addNote('defaults', lockAll, shared);
  addNote('properties', lockProps, false);

  const topNote = buildTopNote(
    readOnly,
    result.editAccess,
    admins,
    pusherScope,
    filesLink,
  );
  const volatileCount =
    result.deviceCountInfo?.shown?.volatileIdDeviceCount ?? 0;

  return {
    shared,
    readOnly,
    pusherScope,
    lockAll,
    lockProps,
    compare: !shared && !lockAll,
    setTitle,
    setName,
    defaultsIntroText: buildDefaultsIntroText(volatileCount),
    hasDimFilter: dimensions.length > HOST_DIMENSION_FILTER_THRESHOLD,
    topNote,
    sectionNotes,
    saved,
    curatedDimensions: result.curatedDimensions ?? [],
    blockedDimensionNames: result.blockedDimensionNames ?? [],
    blockedPropertyKeys,
  };
}

function buildTopNote(
  readOnly: boolean,
  editAccess: ConfigEditAccess | undefined,
  savedAdmins: readonly string[],
  pusherScope: ConfigPusherScope,
  filesLink: ConfigNoteLink | null,
): HostConfigNote | null {
  if (readOnly) {
    if (editAccess?.reason !== 'CONFIG_BLOCKED_REASON_NO_PERMISSION') {
      return {text: 'This configuration can\u2019t be changed here.', actions: []};
    }
    const who = editAccess.contacts?.length ? editAccess.contacts : savedAdmins;
    if (who.length === 0) {
      return {
        text: 'Only host admins can change this configuration.',
        actions: [],
      };
    }
    const verb = who.length === 1 ? 'Its host admin is' : 'Its host admins are';
    const list = formatNames(who.map(getPrincipalLabel), 3);
    return {
      text: `Only host admins can change this configuration. ${verb} ${list}.`,
      actions: [],
    };
  }
  if (pusherScope === 'CONFIG_PUSHER_SCOPE_SSH_ONLY') {
    return {
      text: 'Config Pusher manages SSH access to this host.',
      ...(filesLink ? {link: filesLink} : {}),
      actions: ['stop_pusher'],
    };
  }
  if (pusherScope === 'CONFIG_PUSHER_SCOPE_INVALID_MODE') {
    return {
      text:
        'This host has a Config Pusher setting that isn\u2019t recognized, ' +
        'so nothing is locked.',
      ...(filesLink ? {link: filesLink} : {}),
      actions: ['use_standard_pusher', 'stop_pusher'],
    };
  }
  return null;
}

/** Computes the supporting line below the editable Host admins field. */
export function getHostAdminsSupport(
  admins: readonly string[],
  shared: boolean,
): PrincipalSupport {
  if (admins.length > 0) {
    return {
      text: shared
        ? 'Host admins can change this host. They also own all its devices.'
        : 'Host admins can change this host. ' +
          'They are also the default owners of its devices.',
    };
  }
  return {
    text: 'No host admins. Anyone at Google can change this host\u2019s configuration.',
    tone: 'warn',
  };
}

/** Computes the supporting line below the editable host Executors field. */
export function getHostExecutorsSupport(
  executors: readonly string[],
  shared: boolean,
): PrincipalSupport {
  if (shared) {
    return {
      text:
        executors.length > 0
          ? 'Executors can run tests on every device on this host.'
          : 'None. Only owners can run tests on these devices.',
    };
  }
  return {
    text:
      executors.length > 0
        ? 'Executors can run tests.'
        : 'None. Only owners can run tests.',
  };
}

/** Builds the confirmation shown before calling `UnlockHostProperties`. */
export function buildStopPusherConfirm(
  sections: readonly ConfigSectionItem[],
): SingleConfigConfirmSpec {
  const locked = sections
    .filter((section) => section.locked)
    .map((section) => section.label);
  const resets = sections
    .filter(
      (section) =>
        section.id === 'admins' ||
        section.id === 'defaults' ||
        section.id === 'properties',
    )
    .map((section) => section.label);
  return {
    title: 'Stop using Config Pusher for this host?',
    paragraphs:
      locked.length > 0
        ? ['You can then edit these here. Their values stay as they are:']
        : ['The console stops showing this host as managed by Config Pusher.'],
    ...(locked.length > 0 ? {listItems: locked} : {}),
    trailingParagraphs: [
      'The next change to this lab\u2019s Config Pusher files turns it back ' +
        'on and replaces your changes. To leave for good, remove the host ' +
        `from those files. That also resets ${formatNames(resets, 4)}.`,
    ],
    primary: 'Stop using Config Pusher',
    secondary: 'Cancel',
  };
}

/** Derives unlocked copyable sections in navigation-rail order. */
export function buildHostCopyParts(
  sections: readonly ConfigSectionItem[],
): CopyConfigPart[] {
  const parts: CopyConfigPart[] = [];
  for (const section of sections) {
    if (section.locked) continue;
    switch (section.id) {
      case 'admins':
        parts.push({key: section.id, label: section.label, checked: false});
        break;
      case 'defaults':
      case 'properties':
        parts.push({key: section.id, label: section.label, checked: true});
        break;
      default:
        break;
    }
  }
  return parts;
}

/**
 * Builds a minimal partial `UpdateHostConfigRequest` covering only dirty
 * fields. Includes current `admins` in `deviceConfig.permissions.owners`
 * whenever `device_config.permissions.executors` is updated.
 */
export function buildUpdateHostConfigRequest(
  input: BuildHostUpdateInput,
): UpdateHostConfigRequest {
  const {dirty} = input;
  const paths: string[] = [];
  const deviceConfig: DeviceConfig = {};
  let hasDeviceConfig = false;

  if (dirty.admins) {
    paths.push('permissions');
  }
  if (dirty.executors) {
    paths.push('device_config.permissions.executors');
    deviceConfig.permissions = {
      owners: [...input.admins],
      executors: [...input.executors],
    };
    hasDeviceConfig = true;
  }
  if (dirty.wifi) {
    paths.push('device_config.wifi');
    const wifi = toWifiConfig(input.wifi);
    if (wifi) deviceConfig.wifi = wifi;
    hasDeviceConfig = true;
  }
  if (dirty.dimensions) {
    paths.push('device_config.dimensions');
    deviceConfig.dimensions = toDeviceDimensions(input.dimensions);
    hasDeviceConfig = true;
  }
  if (dirty.settings) {
    paths.push('device_config.settings');
    deviceConfig.settings = {
      maxConsecutiveFail: input.maxConsecutiveFail,
      maxConsecutiveTest: input.maxConsecutiveTest,
    };
    hasDeviceConfig = true;
  }
  if (dirty.discovery) {
    paths.push('device_discovery');
  }
  if (dirty.properties) {
    paths.push('host_properties');
  }

  const config: HostConfig = {
    permissions: {hostAdmins: [...input.admins]},
    deviceConfigMode: input.deviceConfigMode,
    ...(hasDeviceConfig ? {deviceConfig} : {}),
    hostProperties: dirty.properties
      ? input.properties.map((prop) => ({key: prop.key, value: prop.value}))
      : [],
    deviceDiscovery: dirty.discovery
      ? cloneDeviceDiscovery(input.discovery)
      : emptyDiscovery(),
  };

  return {
    hostName: input.hostName,
    config,
    scope: {updateMask: {paths}},
    options: {...input.options, checkPublicAccess: true},
  };
}

/** Builds the request restoring an unrecognized Config Pusher mode to DEFAULT. */
export function buildStandardPusherRequest(
  hostName: string,
  saved: SavedHostConfigState,
): UpdateHostConfigRequest {
  return {
    hostName,
    config: {
      permissions: {hostAdmins: [...saved.admins]},
      deviceConfigMode: saved.deviceConfigMode,
      hostProperties: [
        ...saved.properties.map((prop) => ({key: prop.key, value: prop.value})),
        {key: 'host_config_mode', value: 'config_pusher'},
        {key: 'config_pusher_mode', value: 'DEFAULT'},
      ],
      deviceDiscovery: emptyDiscovery(),
    },
    scope: {updateMask: {paths: ['host_properties']}},
    options: {checkPublicAccess: true},
  };
}

function emptyDiscovery(): DeviceDiscoverySettings {
  return {
    monitoredDeviceUuids: [],
    testbedUuids: [],
    miscDeviceUuids: [],
    overTcpIps: [],
    overSshDevices: [],
    manekiSpecs: [],
  };
}
