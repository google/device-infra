/**
 * @fileoverview Shared conversion, formatting, link, and confirmation helpers
 * for the 1P single-device and single-host configuration dialogs.
 */

import {
  ConfiguredDimension,
  DeviceConfig,
  DeviceDimension,
  DeviceWifi,
  DimensionList,
  GetWifiSuggestionsResponse,
  HostWifiSummary,
  UpdateError,
  UpdateOptions,
  WifiConfig,
} from '../../../../../core/models/device_config_models';
import {buildQueryString, isHttpUrl} from '../../../../../core/utils/url_utils';
import {
  formatCount,
  formatCountedNoun,
  formatNames,
} from '../../../../../shared/components/config_common/config_format_utils';
import {DimensionFormLabels} from '../../../../../shared/components/config_common/dimension_form/dimension_form_utils';
import {
  DEFAULT_MAX_CONSECUTIVE_FAIL,
  DEFAULT_MAX_CONSECUTIVE_TEST,
  REBOOT_LIMITS,
} from '../../../../../shared/components/config_common/limit_field/limit_field';
import {WifiSuggestion} from '../../../../../shared/components/config_common/wifi_form/wifi_form_utils';

/** Sentence shown when a configuration has no restricting owners. */
export const ANYONE_CAN_CHANGE_TEXT =
  'Anyone at Google can change this configuration.';

/** Shared dimension-editor wording for 1P single-target dialogs. */
export const SINGLE_CONFIG_DIMENSION_LABELS: DimensionFormLabels = {
  emptySupported: 'No supported dimensions configured.',
  emptyRequired: 'No required dimensions configured.',
  keyInUse: 'in this list',
};

/** External or new-tab action link rendered inside a configuration note. */
export interface ConfigNoteLink {
  readonly label: string;
  readonly href: string;
  readonly ariaLabel: string;
}

/** One row in the read-only Stability & reboot definition list. */
export interface ReadOnlyLimitRow {
  readonly label: string;
  readonly name: string;
  readonly valueText: string;
  readonly description: string;
}

/** Content and actions for an M3 basic confirmation dialog. */
export interface SingleConfigConfirmSpec {
  readonly title: string;
  readonly paragraphs: readonly string[];
  readonly listItems?: readonly string[];
  readonly trailingParagraphs?: readonly string[];
  readonly primary: string;
  readonly secondary?: string;
  readonly danger?: boolean;
}

/** Confirmation prompt plus the override flags to send once accepted. */
export interface SaveConfirmation {
  readonly spec: SingleConfigConfirmSpec;
  readonly options: UpdateOptions;
}

/** Context needed to map a backend update error to a confirmation prompt. */
export interface SaveConfirmationContext {
  readonly noun: 'device' | 'host';
  readonly hadPrincipals: boolean;
  readonly afterPrincipals: readonly string[];
  /** Whether a host uses shared device config mode. */
  readonly sharedHost?: boolean;
  /** Whether the saved configuration keeps at least one real executor. */
  readonly hasExecutorsAfter?: boolean;
  readonly previousOptions: UpdateOptions;
}

/** Builds an Open host link preserving common query parameters. */
export function buildOpenHostLink(
  hostName: string,
  section: 'shared' | 'defaults' | 'auto',
  commonParams: Readonly<Record<string, string>>,
): ConfigNoteLink | null {
  const trimmed = hostName.trim();
  if (!trimmed) return null;
  const query = buildQueryString({...commonParams, 'open_config': section});
  return {
    label: 'Open host',
    href: `/hosts/${encodeURIComponent(trimmed)}${query}`,
    ariaLabel: `Open host ${trimmed}`,
  };
}

/** Builds an Open files link when `sourceUrl` is a valid http(s) URL. */
export function buildOpenFilesLink(
  hostName: string,
  sourceUrl: string | undefined,
): ConfigNoteLink | null {
  const trimmed = sourceUrl?.trim() ?? '';
  if (!isHttpUrl(trimmed)) return null;
  return {
    label: 'Open files',
    href: trimmed,
    ariaLabel: `Open Config Pusher files for ${hostName}`,
  };
}

/** Returns whether two principal or ID lists match as case-insensitive sets. */
export function hasSamePrincipalSet(
  first: readonly string[],
  second: readonly string[],
): boolean {
  const canon = (list: readonly string[]): string =>
    Array.from(new Set(list.map((item) => item.toLowerCase())))
      .sort()
      .join('\n');
  return canon(first) === canon(second);
}

/** Groups flat device dimensions into supported then required editor rows. */
export function toConfiguredDimensions(
  dimensions: DeviceConfig['dimensions'] | undefined,
): ConfiguredDimension[] {
  return [
    ...groupDimensionList(
      dimensions?.supported ?? [],
      DimensionList.DIMENSION_LIST_SUPPORTED,
    ),
    ...groupDimensionList(
      dimensions?.required ?? [],
      DimensionList.DIMENSION_LIST_REQUIRED,
    ),
  ];
}

function groupDimensionList(
  entries: readonly DeviceDimension[],
  dimensionList: DimensionList,
): ConfiguredDimension[] {
  const byName = new Map<string, string[]>();
  for (const entry of entries) {
    if (!entry.name || !entry.value) continue;
    const values = byName.get(entry.name);
    if (!values) {
      byName.set(entry.name, [entry.value]);
    } else if (!values.includes(entry.value)) {
      values.push(entry.value);
    }
  }
  return Array.from(byName.entries(), ([name, values]) => ({
    name,
    dimensionList,
    values,
  }));
}

/** Expands grouped editor dimensions into flat supported and required pairs. */
export function toDeviceDimensions(
  dimensions: readonly ConfiguredDimension[],
): {supported: DeviceDimension[]; required: DeviceDimension[]} {
  const supported: DeviceDimension[] = [];
  const required: DeviceDimension[] = [];
  for (const dim of dimensions) {
    if (!dim.name || dim.values.length === 0) continue;
    const target =
      dim.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED
        ? required
        : supported;
    for (const value of dim.values) {
      if (value) target.push({name: dim.name, value});
    }
  }
  return {supported, required};
}

/**
 * Converts a stored `WifiConfig` into editable form fields. Treats
 * `type === 'none'` as empty because `DEFAULT_DEVICE_CONFIG.wifi` supplies a
 * default SSID when proto3 JSON omits an empty string.
 */
export function toEditableWifi(wifi: WifiConfig | null | undefined): DeviceWifi {
  if (!wifi || wifi.type === 'none' || !wifi.ssid) {
    return {ssid: '', psk: '', scanSsid: false};
  }
  return {
    ssid: wifi.ssid,
    psk: wifi.psk ?? '',
    scanSsid: Boolean(wifi.scanSsid),
  };
}

/** Returns whether a stored Wi-Fi network has a password (present or omitted). */
export function hasStoredWifiPassword(
  wifi: WifiConfig | HostWifiSummary | null | undefined,
): boolean {
  return Boolean(wifi && (wifi.psk || wifi.hasPsk));
}

/**
 * Returns whether a configured Wi-Fi network stores a password that was omitted
 * from the response.
 */
export function isWifiPasswordOmitted(
  wifi: WifiConfig | HostWifiSummary | null | undefined,
): boolean {
  if (!wifi || !wifi.ssid) return false;
  if ('type' in wifi && wifi.type === 'none') return false;
  return Boolean(wifi.hasPsk && !wifi.psk);
}

/**
 * Converts edited Wi-Fi fields into a request `WifiConfig`, or `undefined` when
 * cleared so the backend removes the stored `default_wifi`.
 */
export function toWifiConfig(wifi: DeviceWifi): WifiConfig | undefined {
  const ssid = wifi.ssid.trim();
  if (!ssid) return undefined;
  return {
    type: 'custom',
    ssid,
    psk: wifi.psk ?? '',
    scanSsid: Boolean(wifi.scanSsid),
  };
}

/** Formats a stored Wi-Fi network for read-only display without any password. */
export function formatReadOnlyWifi(
  wifi: WifiConfig | null | undefined,
): string {
  if (!wifi || wifi.type === 'none' || !wifi.ssid) {
    return 'No network set.';
  }
  const security = hasStoredWifiPassword(wifi) ? 'password set' : 'open network';
  const hidden = wifi.scanSsid ? ', hidden' : '';
  return `${wifi.ssid}, ${security}${hidden}`;
}

/**
 * Builds ranked Wi-Fi autocomplete suggestions from `GetWifiSuggestions` and
 * an optional host default network, keeping `hasPsk` when `psk` is omitted so
 * `WifiFormComponent` prompts for the password when selected.
 */
export function buildWifiSuggestions(
  response: GetWifiSuggestionsResponse | null | undefined,
  hostDefault: HostWifiSummary | null | undefined,
  noun: 'device' | 'host',
): WifiSuggestion[] {
  interface RankedSuggestion {
    readonly suggestion: WifiSuggestion;
    readonly preset: boolean;
    readonly count: number;
  }
  const ranked: RankedSuggestion[] = [];
  for (const candidate of response?.candidateWifis ?? []) {
    const wifi = candidate.wifi;
    if (!wifi?.ssid) continue;
    const preset = Boolean(candidate.curatedPreset);
    const count = Number(candidate.fleetInUse?.deviceCount ?? 0);
    const meta = preset
      ? 'Preset'
      : count > 0
        ? `Used on ${formatCountedNoun(count, `other ${noun}`)}`
        : '';
    ranked.push({
      suggestion: {wifi, meta},
      preset,
      count,
    });
  }
  if (
    hostDefault?.ssid &&
    !ranked.some((entry) => entry.suggestion.wifi?.ssid === hostDefault.ssid)
  ) {
    ranked.push({
      suggestion: {
        wifi: {
          ssid: hostDefault.ssid,
          psk: hostDefault.psk ?? '',
          scanSsid: Boolean(hostDefault.scanSsid),
        },
        hasPsk: hostDefault.hasPsk,
        meta: 'Default on this host',
      },
      preset: false,
      count: 0,
    });
  }
  ranked.sort((a, b) => Number(b.preset) - Number(a.preset) || b.count - a.count);
  return ranked.map((entry) => entry.suggestion);
}

/** Resolves effective reboot limits, falling back to 5 and 10,000 when unset. */
export function resolveRebootLimits(
  settings: DeviceConfig['settings'] | undefined,
): {maxConsecutiveFail: number; maxConsecutiveTest: number} {
  return {
    maxConsecutiveFail:
      settings?.maxConsecutiveFail ?? DEFAULT_MAX_CONSECUTIVE_FAIL,
    maxConsecutiveTest:
      settings?.maxConsecutiveTest ?? DEFAULT_MAX_CONSECUTIVE_TEST,
  };
}

/** Builds the two read-only Stability & reboot display rows. */
export function buildReadOnlyLimits(
  maxConsecutiveFail: number,
  maxConsecutiveTest: number,
): readonly ReadOnlyLimitRow[] {
  const failsSpec = REBOOT_LIMITS.fails;
  const testsSpec = REBOOT_LIMITS.tests;
  return [
    {
      label: failsSpec.label,
      name: failsSpec.name,
      valueText: formatCount(maxConsecutiveFail),
      description: failsSpec.describe(maxConsecutiveFail),
    },
    {
      label: testsSpec.label,
      name: testsSpec.name,
      valueText: formatCount(maxConsecutiveTest),
      description: testsSpec.describe(maxConsecutiveTest),
    },
  ];
}

/** Builds the confirmation shown before discarding unsaved section edits. */
export function buildDiscardConfirm(
  sectionLabels: readonly string[],
): SingleConfigConfirmSpec {
  return {
    title: 'Discard changes?',
    paragraphs: [`Your edits to ${formatNames(sectionLabels, 5)} are not saved.`],
    primary: 'Discard',
    secondary: 'Keep editing',
    danger: true,
  };
}

/**
 * Maps a server-side confirmation error code to a confirmation dialog and the
 * next `UpdateOptions`, or returns `null` when the error is not confirmable or
 * a confirmation was already accepted for this save (at most one per save).
 */
export function buildSaveErrorConfirmation(
  error: UpdateError | undefined,
  context: SaveConfirmationContext,
): SaveConfirmation | null {
  if (!error) return null;
  const {
    noun,
    hadPrincipals,
    afterPrincipals,
    sharedHost,
    hasExecutorsAfter,
    previousOptions,
  } = context;
  if (
    previousOptions.overrideSelfLockout ||
    previousOptions.overridePublicAccess
  ) {
    return null;
  }
  const things = noun === 'host' ? 'host admins' : 'owners';
  const leaveWithoutSpec = (): SingleConfigConfirmSpec => {
    let body =
      'Anyone at Google will be able to change its configuration, including who can run tests.';
    if (noun === 'host') {
      body =
        sharedHost && !hasExecutorsAfter
          ? 'Anyone at Google will be able to change its configuration and run tests on its devices.'
          : 'Anyone at Google will be able to change its configuration.';
    }
    return {
      title: `Leave this ${noun} without ${things}?`,
      paragraphs: [body],
      primary: `Leave without ${things}`,
      secondary: 'Go back',
      danger: true,
    };
  };
  const removeExecutorsSpec = (): SingleConfigConfirmSpec => {
    if (noun === 'device') {
      return {
        title: 'Let anyone run tests on this device?',
        paragraphs: [
          'It has no owners. Without executors, anyone at Google can run tests on it.',
        ],
        primary: 'Remove executors',
        secondary: 'Go back',
        danger: true,
      };
    }
    if (sharedHost) {
      return {
        title: 'Let anyone run tests on this host\u2019s devices?',
        paragraphs: [
          'This host has no host admins. Without executors, anyone at Google can run tests on all its devices.',
        ],
        primary: 'Remove executors',
        secondary: 'Go back',
        danger: true,
      };
    }
    return {
      title: 'Remove all default executors?',
      paragraphs: [
        'This host has no host admins. Without executors, anyone at Google may be able to run tests on new devices.',
      ],
      primary: 'Remove executors',
      secondary: 'Go back',
      danger: true,
    };
  };
  const selfLockoutSpec = (): SingleConfigConfirmSpec => ({
    title: `Remove your own access to this ${noun}?`,
    paragraphs: [
      `You won\u2019t be able to change this ${noun}. ${
        noun === 'host' ? 'A host admin' : 'An owner'
      } can add you back.`,
    ],
    primary: 'Remove my access',
    secondary: 'Go back',
    danger: true,
  });

  switch (error.code) {
    case 'SELF_LOCKOUT_DETECTED':
      return {
        spec: selfLockoutSpec(),
        options: {
          ...previousOptions,
          checkPublicAccess: true,
          overrideSelfLockout: true,
        },
      };
    case 'PUBLIC_ACCESS_DETECTED':
      return {
        spec:
          !hadPrincipals && afterPrincipals.length === 0
            ? removeExecutorsSpec()
            : leaveWithoutSpec(),
        options: {
          ...previousOptions,
          checkPublicAccess: true,
          overridePublicAccess: true,
        },
      };
    case 'CONFIRMATION_REQUIRED':
      return {
        spec: leaveWithoutSpec(),
        options: {
          ...previousOptions,
          checkPublicAccess: true,
          overrideSelfLockout: true,
          overridePublicAccess: true,
        },
      };
    default:
      return null;
  }
}

/** Formats the snackbar shown after copying from another device or host. */
export function formatCopyResultMessage(
  source: string,
  skippedWifi: boolean,
  wifiOnly: boolean,
): string {
  if (skippedWifi && wifiOnly) {
    return `Nothing was copied from ${source}, because you can\u2019t see its Wi-Fi password.`;
  }
  if (skippedWifi) {
    return `Copied from ${source}. Wi-Fi was left out, because you can\u2019t see its password.`;
  }
  return `Copied from ${source}. Save to apply.`;
}

/** Formats the snackbar shown after saving a device or host configuration. */
export function formatSaveSuccessMessage(
  targetId: string,
  changedAccess: boolean,
): string {
  return changedAccess
    ? 'Saved. Access changes can take up to 5 minutes.'
    : `Saved configuration for ${targetId}`;
}
