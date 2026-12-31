import {Injectable} from '@angular/core';
import {Observable, of, throwError, timer} from 'rxjs';
import {delay, switchMap} from 'rxjs/operators';
import {
  ApplyDeviceConfigTemplateRequest,
  ApplyDeviceConfigTemplateResponse,
  BatchConfigChangeGroup,
  BatchDeviceConfigFailure,
  BatchDimensionChangeGroup,
  BatchDimensionFailure,
  BatchDimensionValueGroup,
  BatchGetDeviceDimensionConfigsRequest,
  BatchGetDeviceDimensionConfigsResponse,
  BatchGetDeviceWifiConfigsRequest,
  BatchGetDeviceWifiConfigsResponse,
  BatchGetHostWifiConfigsRequest,
  BatchGetHostWifiConfigsResponse,
  BatchPrincipalChange,
  BatchPrincipalState,
  BatchRebootLimitGroup,
  BatchUpdateDeviceConfigsRequest,
  BatchUpdateDeviceConfigsResponse,
  BatchUpdateDeviceDimensionConfigsRequest,
  BatchUpdateDeviceDimensionConfigsResponse,
  BatchUpdateDeviceWifiConfigsRequest,
  BatchUpdateDeviceWifiConfigsResponse,
  BatchUpdateHostWifiConfigsRequest,
  BatchUpdateHostWifiConfigsResponse,
  BatchWifiGroup,
  CandidateDimensionValue,
  CandidateHostWifi,
  CandidateWifi,
  CheckDeviceConfigPermissionResult,
  ConfigBlockedGroup,
  ConfigBlockedReason,
  ConfigDimensionKey,
  ConfigSection,
  ConfigurableDimension,
  ConfiguredDimension,
  DeviceConfig,
  DeviceConfigChangeStatus,
  DeviceConfigUiStatus,
  DeviceDimensionConfigEntry,
  DeviceTarget,
  DeviceWifi,
  DeviceWifiConfigEntry,
  DimensionKeySuggestion,
  DimensionList,
  GetBatchConfigDimensionKeySuggestionsRequest,
  GetBatchConfigDimensionKeySuggestionsResponse,
  GetBatchConfigDimensionStateRequest,
  GetBatchConfigDimensionStateResponse,
  GetBatchConfigOptionsRequest,
  GetBatchConfigOptionsResponse,
  GetBatchDeviceConfigStateRequest,
  GetBatchDeviceConfigStateResponse,
  GetDeviceConfigResult,
  GetDeviceConfigTemplateDriftRequest,
  GetDeviceConfigTemplateDriftResponse,
  GetDeviceConfigTemplateResponse,
  GetDeviceDimensionConfigRequest,
  GetDeviceDimensionConfigResponse,
  GetDimensionValueSuggestionsRequest,
  GetDimensionValueSuggestionsResponse,
  GetHostWifiConfigRequest,
  GetHostWifiConfigResponse,
  GetWifiSuggestionsRequest,
  GetWifiSuggestionsResponse,
  HostWifiChangeGroup,
  HostWifiGroup,
  PreviewBatchDeviceConfigUpdateRequest,
  PreviewBatchDeviceConfigUpdateResponse,
  PreviewBatchDeviceDimensionConfigUpdateRequest,
  PreviewBatchDeviceDimensionConfigUpdateResponse,
  PreviewBatchHostWifiConfigUpdateRequest,
  PreviewBatchHostWifiConfigUpdateResponse,
  PublicAccessChange,
  RecommendedWifi,
  TargetDeviceWifi,
  TargetDimensionValues,
  TemplateDimension,
  TemplateDimensionApplyResult,
  TemplateDimensionChange,
  TemplateDimensionDrift,
  TemplateDriftGroup,
  UpdateDeviceConfigRequest,
  UpdateDeviceConfigResult,
  UpdateDeviceConfigTemplateRequest,
  UpdateDeviceConfigTemplateResponse,
  UpdateDeviceDimensionConfigRequest,
  UpdateDeviceDimensionConfigResponse,
  UpdateError,
  UpdateHostWifiConfigRequest,
  UpdateHostWifiConfigResponse,
  WifiConfig,
} from '../../models/device_config_models';
import {
  ApplyHostDefaultDeviceConfigRequest,
  ApplyHostDefaultDeviceConfigResponse,
  BatchHostConfigFailure,
  BatchHostPropertyChange,
  BatchHostSummary,
  BatchUpdateHostConfigsRequest,
  BatchUpdateHostConfigsResponse,
  CheckHostConfigPermissionResult,
  GetBatchHostConfigStateRequest,
  GetBatchHostConfigStateResponse,
  GetHostConfigResult,
  GetHostDefaultDeviceConfigDriftRequest,
  GetHostDefaultDeviceConfigDriftResponse,
  HostConfig,
  HostDefaultConfigItemApplyResult,
  HostDefaultConfigItemDrift,
  HostDefaultConfigItemKey,
  PreviewBatchHostConfigUpdateRequest,
  PreviewBatchHostConfigUpdateResponse,
  SwitchHostToPerDeviceConfigRequest,
  SwitchHostToPerDeviceConfigResponse,
  UnlockHostPropertiesResponse,
  UpdateHostConfigRequest,
  UpdateHostConfigResult,
} from '../../models/host_config_models';
import {normalizeHostConfig} from '../../utils/host_config_utils';
import {Environment} from '../environment';
import {
  MOCK_DEVICE_SCENARIOS,
  MOCK_HOST_SCENARIOS,
  MOCK_RECOMMENDED_WIFIS,
} from '../mock_data';
import {
  DEVICE_CONFIG_LAB_DEVICE_IDS,
  DEVICE_CONFIG_LAB_TEMPLATE,
} from '../mock_data/devices/device_config_lab_devices';
import {shouldSimulateFailure} from '../mock_data/fake_failure_rate';
import {MockDeviceScenario, MockHostScenario} from '../mock_data/models';
import {ConfigService} from './config_service';

const CURRENT_USER = 'derekchen';
const PLACEHOLDER_OWNER = 'mobileharness-device-default-owner';
const PLACEHOLDER_EXECUTOR = 'mobileharness-device-default-executor';
const VALID_DEVICE_CONFIG_SECTIONS = new Set<ConfigSection | undefined>([
  ConfigSection.ALL,
  ConfigSection.PERMISSIONS,
  ConfigSection.WIFI,
  ConfigSection.DIMENSIONS,
  ConfigSection.STABILITY,
]);

function isPlaceholderPrincipal(name: string): boolean {
  return name === PLACEHOLDER_OWNER || name === PLACEHOLDER_EXECUTOR;
}

function hasRealPrincipal(principals: readonly string[]): boolean {
  return normalizeValues(principals).some(
    (principal) => !isPlaceholderPrincipal(principal),
  );
}

function isUnclaimedOwners(owners: readonly string[]): boolean {
  const nonBlank = normalizeValues(owners);
  return (
    nonBlank.length > 0 &&
    nonBlank.every((owner) => owner === PLACEHOLDER_OWNER)
  );
}

function isOwnerEmptyOrDefault(owners: readonly string[]): boolean {
  return normalizeValues(owners).every((owner) => owner === PLACEHOLDER_OWNER);
}

function dropDefaultExecutor(executors: readonly string[]): string[] {
  return executors.filter((principal) => principal !== PLACEHOLDER_EXECUTOR);
}

const DEFAULT_DEVICE_CONFIG_UI_STATUS: DeviceConfigUiStatus = {
  permissions: {visible: true, editability: {editable: true}},
  wifi: {visible: true, editability: {editable: true}},
  dimensions: {visible: true, editability: {editable: true}},
  settings: {visible: true, editability: {editable: true}},
};

// Helper function to deep copy an object
function deepCopy<T>(obj: T): T {
  return JSON.parse(JSON.stringify(obj)) as T;
}

/**
 * Helper that checks if a target configuration path is inside the update mask.
 * Matches both exact paths, sub-paths of the path, or parent paths.
 * Mirrors the logic in UpdateHostConfigHandler.java.
 */
function isPathInFieldMask(path: string, maskPaths: string[]): boolean {
  for (const maskPath of maskPaths) {
    if (
      maskPath === path ||
      maskPath.startsWith(path + '.') ||
      path.startsWith(maskPath + '.')
    ) {
      return true;
    }
  }
  return false;
}

/**
 * Generates a specific error message for invalid user ID scenarios in testing.
 * Mirrors the backend logic in UpdateHostConfigHandler to provide realistic test cases.
 */
function getInvalidUserErrorMessage(hostName: string, paths: string[]): string {
  let sections = '';
  // If no paths provided, it implies a full update.
  const effectivePaths =
    paths.length === 0 ? ['permissions', 'device_config'] : paths;

  const updatingHost = isPathInFieldMask('permissions', effectivePaths);
  const updatingDevice = isPathInFieldMask(
    'device_config.permissions',
    effectivePaths,
  );

  if (updatingHost && updatingDevice) {
    sections = 'Host Permissions or Device Executors';
  } else if (updatingHost) {
    sections = 'Host Permissions';
  } else if (updatingDevice) {
    sections = 'Device Executors';
  }

  if (!sections) {
    return `Failed to update config of host ${hostName}, please make sure the provided user IDs are correct, or try again later.`;
  }

  return `Failed to update config of host ${hostName}, please make sure the provided user IDs in ${sections} are correct, or try again later.`;
}

/** Mirrors BatchDeviceConfigUtil.normalizeValues, retaining display order. */
function normalizeValues(values: readonly string[]): string[] {
  return [...new Set(values.map((value) => value.trim()).filter(Boolean))];
}

/** Identifies a normalized set of dimension values regardless of their order. */
function valueSetKey(values: readonly string[]): string {
  return JSON.stringify([...values].sort());
}

interface DimensionGroup extends BatchDimensionValueGroup {
  values: string[];
  devices: DeviceTarget[];
}

/** Identifies a host Wi-Fi network; empty when no Wi-Fi is set. */
function hostWifiKey(wifi: DeviceWifi | undefined): string {
  return wifi?.ssid
    ? JSON.stringify([wifi.ssid, wifi.psk ?? '', Boolean(wifi.scanSsid)])
    : '';
}

/**
 * Tells what changes on hosts whose Wi-Fi is `current` when they get `target`
 * (no network name: their Wi-Fi is removed), the way the backend labels it.
 * The password is never shown: a change of it is "Password" or "New password".
 */
function describeHostWifiChange(
  current: DeviceWifi,
  target: DeviceWifi,
): Required<Omit<HostWifiChangeGroup, 'hostNames'>> {
  if (current.ssid !== target.ssid) {
    return {
      keptValues: [],
      removedValues: current.ssid ? [current.ssid] : [],
      addedValues: [
        ...(target.ssid ? [target.ssid] : []),
        ...(!current.ssid && target.scanSsid ? ['Hidden'] : []),
      ],
    };
  }
  const removedValues: string[] = [];
  const addedValues: string[] = [];
  const currentPsk = current.psk ?? '';
  const targetPsk = target.psk ?? '';
  if (currentPsk !== targetPsk) {
    if (!targetPsk) {
      removedValues.push('Password');
    } else {
      addedValues.push(currentPsk ? 'New password' : 'Password');
    }
  }
  if (Boolean(current.scanSsid) !== Boolean(target.scanSsid)) {
    (target.scanSsid ? addedValues : removedValues).push('Hidden');
  }
  return {keptValues: [current.ssid], removedValues, addedValues};
}

/** Applies a batch principal operation to an existing principal list. */
function applyPrincipalChange(
  current: readonly string[],
  change: BatchPrincipalChange,
): string[] {
  if (change.replaceAll) return normalizeValues(change.replaceAll.principals);
  if (change.add) {
    return normalizeValues([...current, ...change.add.principals]);
  }
  const removed = new Set(normalizeValues(change.remove?.principals ?? []));
  return normalizeValues(current).filter((item) => !removed.has(item));
}

/**
 * Applies an owner change, dropping the default owner placeholder once a real
 * owner is present and dropping the default executor placeholder when owners
 * change to include a real owner or clear from non-empty to empty.
 */
function applyOwnerChange(
  currentOwners: readonly string[],
  currentExecutors: readonly string[],
  change: BatchPrincipalChange,
): {owners: string[]; executors: string[]} {
  const baseOwners = normalizeValues(currentOwners);
  const baseExecutors = normalizeValues(currentExecutors);
  let nextOwners = applyPrincipalChange(baseOwners, change);
  if (hasRealPrincipal(nextOwners)) {
    nextOwners = nextOwners.filter((owner) => owner !== PLACEHOLDER_OWNER);
    const ownersChanged = valueSetKey(baseOwners) !== valueSetKey(nextOwners);
    return {
      owners: nextOwners,
      executors: ownersChanged
        ? dropDefaultExecutor(baseExecutors)
        : baseExecutors,
    };
  }
  const clearedOwners = nextOwners.length === 0 && baseOwners.length > 0;
  return {
    owners: nextOwners,
    executors: clearedOwners
      ? dropDefaultExecutor(baseExecutors)
      : baseExecutors,
  };
}

/**
 * Applies an executor change, dropping the default executor placeholder once a
 * real executor is present.
 */
function applyExecutorChange(
  currentExecutors: readonly string[],
  change: BatchPrincipalChange,
): string[] {
  const next = applyPrincipalChange(normalizeValues(currentExecutors), change);
  return hasRealPrincipal(next) ? dropDefaultExecutor(next) : next;
}

/** Computes how a device owner or executor transition affects open access. */
function computeDevicePublicAccessChange(
  beforeOwners: readonly string[],
  beforeExecutors: readonly string[],
  afterOwners: readonly string[],
  afterExecutors: readonly string[],
): PublicAccessChange {
  const prevOwners = normalizeValues(beforeOwners);
  const nextOwners = normalizeValues(afterOwners);
  const hadRealOwners = hasRealPrincipal(prevOwners);
  const hasRealOwners = hasRealPrincipal(nextOwners);
  const nextUnclaimed = isUnclaimedOwners(nextOwners);
  const hadRealExecutors = hasRealPrincipal(beforeExecutors);
  const hasRealExecutors = hasRealPrincipal(afterExecutors);
  if (prevOwners.length > 0 && !hasRealOwners && !nextUnclaimed) {
    return hasRealExecutors
      ? 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION'
      : 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS';
  }
  if (hadRealOwners && !hasRealOwners && nextUnclaimed) {
    return 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION';
  }
  if (prevOwners.length === 0 && nextOwners.length > 0) {
    return 'PUBLIC_ACCESS_CHANGE_CLOSES';
  }
  if (prevOwners.length === 0 && nextOwners.length === 0) {
    if (hadRealExecutors && !hasRealExecutors) {
      return 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS';
    }
    if (!hadRealExecutors && hasRealExecutors) {
      return 'PUBLIC_ACCESS_CHANGE_CLOSES';
    }
  }
  return 'PUBLIC_ACCESS_CHANGE_UNSPECIFIED';
}

/** Computes how a host admin transition affects open configuration access. */
function computeHostPublicAccessChange(
  beforeAdmins: readonly string[],
  afterAdmins: readonly string[],
): PublicAccessChange {
  const prev = normalizeValues(beforeAdmins);
  const next = normalizeValues(afterAdmins);
  const hasRealNext = hasRealPrincipal(next);
  const nextUnclaimed = isUnclaimedOwners(next);
  if (
    (prev.length > 0 && !hasRealNext && !nextUnclaimed) ||
    (hasRealPrincipal(prev) && !hasRealNext && nextUnclaimed)
  ) {
    return 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION';
  }
  if (prev.length === 0 && next.length > 0) {
    return 'PUBLIC_ACCESS_CHANGE_CLOSES';
  }
  return 'PUBLIC_ACCESS_CHANGE_UNSPECIFIED';
}

/** Summarizes principal usage counts across updatable targets. */
function buildPrincipalState(
  lists: ReadonlyArray<readonly string[]>,
  isOwners = true,
): BatchPrincipalState {
  const counts = new Map<string, number>();
  let emptyCount = 0;
  let unclaimedCount = 0;
  const comparableKeys: string[] = [];
  let firstReal: string[] = [];
  for (const list of lists) {
    const unique = normalizeValues(list);
    const real = unique.filter(
      (principal) => !isPlaceholderPrincipal(principal),
    );
    if (isOwners) {
      if (unique.length === 0) {
        emptyCount++;
      } else if (real.length === 0 && unique.includes(PLACEHOLDER_OWNER)) {
        unclaimedCount++;
      }
    } else if (real.length === 0) {
      emptyCount++;
    }
    for (const principal of real) {
      counts.set(principal, (counts.get(principal) ?? 0) + 1);
    }
    if (comparableKeys.length === 0) {
      firstReal = [...real].sort();
    }
    comparableKeys.push(valueSetKey(isOwners ? unique : real));
  }
  const usages = Array.from(counts.entries(), ([principal, targetCount]) => ({
    principal,
    targetCount,
  })).sort(
    (a, b) =>
      b.targetCount - a.targetCount || a.principal.localeCompare(b.principal),
  );
  const shared =
    comparableKeys.length > 0 &&
    comparableKeys.every((key) => key === comparableKeys[0]);
  return {
    usages,
    emptyCount,
    unclaimedCount,
    ...(shared ? {sharedList: {principals: firstReal}} : {}),
    candidatePrincipals: [],
  };
}

/** Counts distinct non-empty trimmed host names across device targets. */
function countFakeHosts(devices: readonly DeviceTarget[]): number {
  return new Set(
    devices
      .map((d) => d.hostName?.trim())
      .filter((host): host is string => Boolean(host)),
  ).size;
}

/** Maps a blocked device reason to its batch update error. */
function blockedDeviceError(reason: ConfigBlockedReason): UpdateError {
  switch (reason) {
    case 'CONFIG_BLOCKED_REASON_NO_PERMISSION':
      return {code: 'PERMISSION_DENIED', message: 'Permission denied'};
    case 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG':
      return {
        code: 'VALIDATION_ERROR',
        message: 'Device uses shared host configuration',
      };
    default:
      return {code: 'VALIDATION_ERROR', message: 'Device not found'};
  }
}

/** Returns an error when a principal diff requires an unset acknowledgment. */
function checkFakeAcknowledgments(
  diff: BatchConfigChangeGroup | undefined,
  acknowledgesAccessLoss = false,
  acknowledgesPublicAccess = false,
): UpdateError | undefined {
  if (!diff) return undefined;
  if (diff.removesCallerAccess && !acknowledgesAccessLoss) {
    return {
      code: 'SELF_LOCKOUT_DETECTED',
      message: 'This change removes your edit access. Confirm before saving.',
    };
  }
  const opensPublic =
    diff.publicAccessChange === 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION' ||
    diff.publicAccessChange === 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS' ||
    diff.publicAccessChange ===
      'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS';
  if (opensPublic && !acknowledgesPublicAccess) {
    return {
      code: 'PUBLIC_ACCESS_DETECTED',
      message: 'This change opens access to all users. Confirm before saving.',
    };
  }
  return undefined;
}

/**
 * Normalizes a stored WifiConfig for grouping and diffing. Disabled or
 * blank-SSID entries return empty fields so stale credentials and flags do not
 * leak into the unset group.
 */
function normalizeFakeWifi(
  wifi: WifiConfig | undefined,
): Required<DeviceWifi> {
  if (!wifi || wifi.type === 'none') {
    return {ssid: '', psk: '', scanSsid: false};
  }
  const ssid = wifi.ssid.trim();
  if (!ssid) {
    return {ssid: '', psk: '', scanSsid: false};
  }
  return {
    ssid,
    psk: wifi.psk ?? '',
    scanSsid: Boolean(wifi.scanSsid),
  };
}

/** Converts a parsed DeviceWifi into a stored WifiConfig. */
function toFakeWifiConfig(next: DeviceWifi): WifiConfig {
  const ssid = next.ssid.trim();
  if (!ssid) {
    return {type: 'none', ssid: '', psk: '', scanSsid: false, hasPsk: false};
  }
  const psk = next.psk ?? '';
  return {
    type: 'custom',
    ssid,
    psk,
    scanSsid: Boolean(next.scanSsid),
    hasPsk: Boolean(psk),
  };
}

/** Returns distinct, sorted, untrimmed values stored for a host property key. */
function extractHostPropertyValues(
  hostConfig: HostConfig | undefined,
  key: string,
): string[] {
  return [
    ...new Set(
      (hostConfig?.hostProperties ?? [])
        .filter((p) => p.key === key)
        .map((p) => p.value),
    ),
  ].sort();
}

/**
 * Validates and parses a batch host property change, trimming the key while
 * keeping exact untrimmed values deduplicated in first-occurrence order.
 */
function parseHostPropertyChange(
  change: BatchHostPropertyChange,
): {key: string; values: string[]} | Error {
  const key = change.key.trim();
  if (!key) {
    return new Error('Host property key must not be empty.');
  }
  if (change.clearValues && !change.valueList) {
    return {key, values: []};
  }
  if (!change.valueList || change.clearValues) {
    return new Error(
      'Host property target must be set (clearValues or valueList).',
    );
  }
  const rawValues = change.valueList.values;
  if (rawValues.length === 0) {
    return new Error(
      'valueList must contain at least one non-blank value; use clearValues to clear.',
    );
  }
  if (rawValues.some((raw) => !raw.trim())) {
    return new Error('Host property values must not be empty or blank.');
  }
  return {key, values: [...new Set(rawValues)]};
}

/**
 * A fake implementation of the ConfigService for development and testing.
 * It uses the mock data defined in the central mock_data registry and simulates
 * backend logic like permission checks and config updates.
 */
@Injectable({
  providedIn: 'root',
})
export class FakeConfigService extends ConfigService {
  private readonly mockDeviceScenarios: MockDeviceScenario[];
  private readonly mockHostScenarios: MockHostScenario[];
  /**
   * The devices of the fake ATS controller, which the device config template
   * applies to; see device_config_lab_devices.ts.
   */
  private readonly labDeviceScenarios: MockDeviceScenario[];
  /** Whether the fake serves an ATS controller instead of the 1P fleet. */
  private readonly isAts = !new Environment().isGoogleInternal();
  private mockTemplateDimensions: TemplateDimension[] = deepCopy([
    ...DEVICE_CONFIG_LAB_TEMPLATE,
  ]);

  constructor() {
    super();
    this.mockDeviceScenarios = MOCK_DEVICE_SCENARIOS.map((w) =>
      deepCopy(w.factory()),
    );
    this.mockHostScenarios = MOCK_HOST_SCENARIOS.map((w) =>
      deepCopy(w.factory()),
    );
    this.labDeviceScenarios = this.mockDeviceScenarios.filter((scenario) =>
      DEVICE_CONFIG_LAB_DEVICE_IDS.has(scenario.id),
    );
  }

  // ===== Device Config Methods =====

  /**
   * Retrieves the configuration for a specific device from fake data.
   *
   * @param deviceId The unique identifier of the device.
   * @param hostName The host name to simulate host-managed config.
   * @return An Observable emitting the fake device configuration result.
   */
  override getDeviceConfig(
    deviceId: string,
    hostName: string, // hostName is required to disambiguate devices.
  ): Observable<GetDeviceConfigResult> {
    const scenario = this.mockDeviceScenarios.find((s) => s.id === deviceId);
    if (!scenario) {
      return throwError(
        () => new Error(`Device with ID '${deviceId}' not found in mock data.`),
      ).pipe(delay(1000));
    }

    return of({
      deviceConfig: deepCopy(scenario.config),
      isHostManaged: Boolean(scenario.isHostManaged),
      hostName: scenario.overview.host.name,
      uiStatus: deepCopy(
        scenario.configUiStatus ?? DEFAULT_DEVICE_CONFIG_UI_STATUS,
      ),
    }).pipe(delay(1000));
  }

  override checkDeviceConfigPermission(
    deviceId: string,
    universe?: string,
  ): Observable<CheckDeviceConfigPermissionResult> {
    const scenario = this.mockDeviceScenarios.find((s) => s.id === deviceId);

    if (!scenario || !scenario.config) {
      // If no config exists, permission is granted to create one.
      return of({hasPermission: true, userName: CURRENT_USER}).pipe(
        delay(1000),
      );
    }

    const hasPermission = (scenario.config.permissions?.owners || []).includes(
      CURRENT_USER,
    );
    return of({hasPermission, userName: CURRENT_USER}).pipe(delay(1000));
  }

  override updateDeviceConfig(
    request: UpdateDeviceConfigRequest,
  ): Observable<UpdateDeviceConfigResult> {
    const scenarioIndex = this.mockDeviceScenarios.findIndex(
      (s) => s.id === request.id,
    );
    if (scenarioIndex === -1) {
      return of<UpdateDeviceConfigResult>({
        success: false,
        error: {code: 'UNKNOWN', message: 'Device not found'},
      }).pipe(delay(1000));
    }

    const scenario = this.mockDeviceScenarios[scenarioIndex];
    if (scenario.configUpdateError) {
      return of<UpdateDeviceConfigResult>({
        success: false,
        error: deepCopy(scenario.configUpdateError),
      }).pipe(delay(1000));
    }

    let currentConfig = scenario.config;
    if (!currentConfig) {
      // If config is null, create a new one
      currentConfig = deepCopy(request.config);
    } else {
      currentConfig = deepCopy(currentConfig);
    }

    const uiStatus = deepCopy(
      scenario.configUiStatus ?? DEFAULT_DEVICE_CONFIG_UI_STATUS,
    );

    const sections = request.sections?.length
      ? [...new Set(request.sections)]
      : [request.section];
    if (
      sections.some((section) => !VALID_DEVICE_CONFIG_SECTIONS.has(section))
    ) {
      return of<UpdateDeviceConfigResult>({
        success: false,
        error: {
          code: 'VALIDATION_ERROR',
          message: 'Unknown config section',
        },
      }).pipe(delay(1000));
    }

    if (sections.includes(ConfigSection.ALL)) {
      // Magic string 'iam-error' to simulate invalid user ID backend error during full update.
      if ((request.config.permissions?.owners || []).includes('iam-error')) {
        return throwError(() => ({
          error: {
            message:
              'Failed to update config of device ' +
              request.id +
              ', please make sure the provided user IDs in owner/executor fields are correct, or try again later.',
          },
        })).pipe(delay(1000));
      }
      const newConfig = deepCopy(request.config);
      this.mockDeviceScenarios[scenarioIndex].config = newConfig;
      return of({
        success: true,
        deviceConfig: newConfig,
        uiStatus,
      }).pipe(delay(1000));
    }

    for (const section of sections) {
      switch (section) {
        case ConfigSection.PERMISSIONS:
          // input `iam-error` to test error handling for the invalid user ID.
          if (
            (request.config.permissions?.owners || []).includes('iam-error')
          ) {
            return throwError(() => ({
              error: {
                message:
                  'Failed to update config of device 2A131FDH200MS1, please make sure the provided user IDs in owner/executor fields are correct, or try again later.',
              },
            })).pipe(delay(1000));
          }
          if (
            !(request.config.permissions?.owners || []).includes(
              CURRENT_USER,
            ) &&
            !request.options?.overrideSelfLockout
          ) {
            return of<UpdateDeviceConfigResult>({
              success: false,
              error: {code: 'SELF_LOCKOUT_DETECTED'},
            }).pipe(delay(1000));
          }
          currentConfig.permissions = deepCopy(request.config.permissions);
          break;
        case ConfigSection.WIFI:
          currentConfig.wifi = deepCopy(request.config.wifi);
          break;
        case ConfigSection.DIMENSIONS:
          currentConfig.dimensions = deepCopy(request.config.dimensions);
          break;
        case ConfigSection.STABILITY:
          currentConfig.settings = deepCopy(request.config.settings);
          break;
        default:
          break;
      }
    }

    this.mockDeviceScenarios[scenarioIndex].config = currentConfig;
    return of({
      success: true,
      deviceConfig: currentConfig,
      uiStatus,
    }).pipe(delay(1000));
  }

  override getRecommendedWifi(): Observable<RecommendedWifi[]> {
    return of(deepCopy(MOCK_RECOMMENDED_WIFIS)).pipe(delay(1000));
  }

  override getWifiSuggestions(
    request?: GetWifiSuggestionsRequest,
  ): Observable<GetWifiSuggestionsResponse> {
    const aggregated = new Map<
      string,
      {ssid: string; psk: string; scanSsid: boolean; count: number}
    >();
    for (const scenario of this.mockDeviceScenarios) {
      const wifi = scenario.config?.wifi;
      const ssid = wifi?.ssid?.trim();
      if (!ssid) continue;
      const scanSsid = Boolean(wifi?.scanSsid);
      const key = `${ssid}:${scanSsid}`;
      const existing = aggregated.get(key);
      if (existing) {
        existing.count += 1;
      } else {
        aggregated.set(key, {
          ssid,
          psk: wifi?.psk || '',
          scanSsid,
          count: 1,
        });
      }
    }

    const fleetWifis: CandidateWifi[] = Array.from(aggregated.values())
      .sort((a, b) => b.count - a.count)
      .map((item) => ({
        wifi: {
          ssid: item.ssid,
          psk: item.psk,
          scanSsid: item.scanSsid,
        },
        fleetInUse: {deviceCount: item.count},
      }));

    const curatedWifis: CandidateWifi[] = [
      ...MOCK_RECOMMENDED_WIFIS.filter(
        (w) => !aggregated.has(`${w.ssid}:false`),
      ).map((w) => ({
        wifi: {
          ssid: w.ssid,
          psk: w.psk,
          scanSsid: false,
        },
        curatedPreset: {},
      })),
      {
        wifi: {
          ssid: 'Mock-RPC-Error-WiFi',
          psk: 'test1234',
          scanSsid: false,
        },
        curatedPreset: {},
      },
      {
        wifi: {
          ssid: 'Mock-Partial-Error-WiFi',
          psk: 'test1234',
          scanSsid: false,
        },
        curatedPreset: {},
      },
    ];

    return of({candidateWifis: [...fleetWifis, ...curatedWifis]}).pipe(
      delay(500),
    );
  }

  override batchGetDeviceWifiConfigs(
    request: BatchGetDeviceWifiConfigsRequest,
  ): Observable<BatchGetDeviceWifiConfigsResponse> {
    if (
      request.target?.wifi?.ssid &&
      request.target.wifi.ssid.toLowerCase().includes('step-error')
    ) {
      return timer(500).pipe(
        switchMap(() =>
          throwError(() => ({
            error: {
              error: {
                code: 504,
                message:
                  'DEADLINE_EXCEEDED: Timed out checking device Wi-Fi status on LabServer.',
              },
            },
          })),
        ),
      );
    }
    const entries: DeviceWifiConfigEntry[] = request.devices.map((target) => {
      const deviceId = target.deviceId || '';
      const scenario = this.findDeviceScenario(target);
      const {writable, unwritableReason} = this.getDeviceWifiWritability(
        scenario,
        deviceId,
      );
      const currentWifi = scenario?.config?.wifi?.ssid
        ? {
            ssid: scenario.config.wifi.ssid,
            psk: scenario.config.wifi.psk || '',
            scanSsid: Boolean(scenario.config.wifi.scanSsid),
          }
        : undefined;

      let status =
        DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_UNSPECIFIED;
      if (!writable) {
        status = DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY;
      } else if (!request.target) {
        status = DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE;
      } else {
        const matches = this.isWifiMatchingTarget(currentWifi, request.target);
        status = matches
          ? DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES
          : DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE;
      }

      return {
        deviceId,
        ...(target.hostName ? {hostName: target.hostName} : {}),
        ...(currentWifi ? {currentWifi} : {}),
        status,
        ...(unwritableReason ? {readOnlyReason: unwritableReason} : {}),
      };
    });

    return of({entries}).pipe(delay(500));
  }

  override getBatchConfigOptions(
    _request?: GetBatchConfigOptionsRequest,
  ): Observable<GetBatchConfigOptionsResponse> {
    return of({
      enabled: true,
      dimensions: this.getBatchDimensions(),
      allowCustomDimensions: true,
    }).pipe(delay(200));
  }

  private getBatchDimensions(): ConfigurableDimension[] {
    return [
      {
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        description:
          'Recovery action between tests, such as wipe or test_harness',
      },
      {
        dimensionName: 'skip_suw_app',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        description:
          'Setup wizard packages disabled on the device during preparation',
      },
      {
        dimensionName: 'pool',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        description: 'Restricts the device to jobs that request this pool',
      },
      {
        dimensionName: 'persist_test_harness',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        description:
          'Only accepts jobs that keep persistent test harness mode off (value must be false)',
      },
      {
        dimensionName: 'sim_operator',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      },
    ];
  }

  private getLabKeySuggestions({
    devices,
    dimensionList,
  }: GetBatchConfigDimensionKeySuggestionsRequest): DimensionKeySuggestion[] {
    const selected = new Set<MockDeviceScenario>();
    for (const device of devices) {
      const scenario = this.findDeviceScenario(
        {...device, hostName: device.hostName?.trim()},
        true,
      );
      if (scenario) selected.add(scenario);
    }
    const counts = new Map<string, DimensionKeySuggestion>();
    for (const option of this.getBatchDimensions()) {
      if (option.dimensionList !== dimensionList) continue;
      counts.set(option.dimensionName, {
        dimensionName: option.dimensionName,
        description: option.description,
        selectedDeviceCount: 0,
        fleetDeviceCount: 0,
      });
    }
    // Like ATS, include selected devices outside the lab in the fleet counts.
    for (const scenario of new Set([...this.labDeviceScenarios, ...selected])) {
      const dimensions = scenario.config?.dimensions;
      const entries =
        dimensionList === DimensionList.DIMENSION_LIST_REQUIRED
          ? dimensions?.required
          : dimensions?.supported;
      const seen = new Set<string>();
      for (const {name, value} of entries ?? []) {
        if (
          !name ||
          !value?.trim() ||
          seen.has(name) ||
          !this.isValidConfigurableDimensionKey(name)
        ) {
          continue;
        }
        seen.add(name);
        const count = counts.get(name) ?? {
          dimensionName: name,
          selectedDeviceCount: 0,
          fleetDeviceCount: 0,
        };
        count.fleetDeviceCount++;
        if (selected.has(scenario)) count.selectedDeviceCount++;
        counts.set(name, count);
      }
    }
    return [...counts.values()].sort(
      (a, b) =>
        b.selectedDeviceCount - a.selectedDeviceCount ||
        b.fleetDeviceCount - a.fleetDeviceCount ||
        a.dimensionName.localeCompare(b.dimensionName),
    );
  }

  private static readonly BLOCKED_DIMENSION_NAMES: readonly string[] = [
    'model',
    'brand',
    'manufacturer',
    'sdk_version',
    'battery_level',
    'device_form',
    'cpu_architecture',
    'hardware',
    'wifi',
    'wifi_rssi',
    'wifi_ssid',
    'sim_state',
    'oem_unlock',
    'host_name',
    'status',
    'run_target',
    'uuid',
    'uuid_volatile',
    'id',
    'ip',
    'port',
    'driver',
    'type',
    'subdevice_dimensions',
  ];

  private static readonly BLOCKED_DIMENSION_SET = new Set(
    FakeConfigService.BLOCKED_DIMENSION_NAMES,
  );

  override getBatchConfigDimensionKeySuggestions(
    request: GetBatchConfigDimensionKeySuggestionsRequest,
  ): Observable<GetBatchConfigDimensionKeySuggestionsResponse> {
    const blockedDimensionNames = this.getBlockedDimensionNames();
    const suggestions = this.isAts
      ? this.getLabKeySuggestions(request)
      : this.getFleetKeySuggestions(request);
    return of({suggestions, blockedDimensionNames}).pipe(delay(200));
  }

  private getFleetKeySuggestions(
    request: GetBatchConfigDimensionKeySuggestionsRequest,
  ): DimensionKeySuggestion[] {
    return [
      {
        dimensionName: 'recovery',
        selectedDeviceCount: request.devices.length,
        fleetDeviceCount: 8420,
        description:
          'Recovery action between tests, such as wipe or test_harness',
      },
      {
        dimensionName: 'skip_suw_app',
        selectedDeviceCount: Math.floor(request.devices.length / 2),
        fleetDeviceCount: 6150,
        description:
          'Setup wizard packages disabled on the device during preparation',
      },
      {
        dimensionName: 'pool',
        selectedDeviceCount: Math.floor(request.devices.length / 3),
        fleetDeviceCount: 5280,
        description: 'Restricts the device to jobs that request this pool',
      },
      {
        dimensionName: 'persist_test_harness',
        selectedDeviceCount: 0,
        fleetDeviceCount: 3110,
        description:
          'Only accepts jobs that keep persistent test harness mode off (value must be false)',
      },
      {
        dimensionName: 'sim_operator',
        selectedDeviceCount: 0,
        fleetDeviceCount: 1940,
      },
    ];
  }

  override getDimensionValueSuggestions(
    request: GetDimensionValueSuggestionsRequest,
  ): Observable<GetDimensionValueSuggestionsResponse> {
    // ATS dialogs get the value sets that the devices of the fake controller
    // use: the device config template and the dimensions of a device.
    if (request.targetDeviceId || this.isAts) {
      return of({
        candidateValues: this.getLabValueSuggestions(request),
      }).pipe(delay(200));
    }
    let candidateValues: CandidateDimensionValue[] = [];
    if (request.dimensionName === 'recovery') {
      candidateValues = [
        {values: ['true'], deviceCount: 5420},
        {values: ['false'], deviceCount: 2100},
        {values: [], deviceCount: 900},
      ];
    } else if (request.dimensionName === 'pool') {
      candidateValues = [
        {values: ['shared_pool'], deviceCount: 3800},
        {values: ['dedicated_pool'], deviceCount: 1200},
        {values: ['staging_pool'], deviceCount: 280},
        {values: [], deviceCount: 150},
      ];
    } else {
      candidateValues = [
        {values: ['true'], deviceCount: 1500},
        {values: ['false'], deviceCount: 800},
        {values: [], deviceCount: 200},
      ];
    }

    candidateValues.push(
      {values: ['rpc-error'], deviceCount: 0},
      {values: ['partial-error'], deviceCount: 0},
    );

    // The fake does not count the target device in any value-set.
    return of({
      candidateValues: candidateValues.map((candidate) => ({
        ...candidate,
        usedOnOtherDevicesCount: candidate.deviceCount,
      })),
    }).pipe(delay(200));
  }

  override batchGetDeviceDimensionConfigs(
    request: BatchGetDeviceDimensionConfigsRequest,
  ): Observable<BatchGetDeviceDimensionConfigsResponse> {
    if (
      request.target?.valueList?.values?.some((v) =>
        v.toLowerCase().includes('step-error'),
      )
    ) {
      return timer(500).pipe(
        switchMap(() =>
          throwError(() => ({
            error: {
              error: {
                code: 503,
                message:
                  'UNAVAILABLE: Failed to query current device dimension configurations from LabServer.',
              },
            },
          })),
        ),
      );
    }
    const entries: DeviceDimensionConfigEntry[] = request.devices.map(
      (target, i) => {
        const did = target.deviceId || '';
        let values: string[] = [];
        if (request.dimensionName === 'recovery') {
          values = i % 2 === 0 ? ['true'] : ['false'];
        } else if (request.dimensionName === 'pool') {
          values =
            i % 3 === 0
              ? ['shared_pool']
              : i % 3 === 1
                ? ['dedicated_pool']
                : [];
        } else {
          values = i % 2 === 0 ? ['val-1'] : [];
        }

        let writable = true;
        let unwritableReason = '';
        if (
          !did ||
          /^0+$/.test(did) ||
          did.startsWith('Failed') ||
          did.startsWith('Disconnected') ||
          did.includes('unrecognizable') ||
          did.includes('invalid')
        ) {
          writable = false;
          unwritableReason = 'Unrecognizable or invalid device ID';
        } else if (i % 7 === 1) {
          writable = false;
          unwritableReason =
            'Managed by host shared config (update host config instead)';
        } else if (i % 7 === 2) {
          writable = false;
          unwritableReason = 'Managed by Config Pusher';
        } else if (i % 7 === 3) {
          writable = false;
          unwritableReason = 'No permission (not an authorized owner)';
        }

        let status =
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_UNSPECIFIED;
        if (!writable) {
          status =
            DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY;
        } else if (!request.target) {
          status =
            DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE;
        } else {
          const matches = this.isDimensionMatchingTarget(
            values,
            request.target,
          );
          status = matches
            ? DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES
            : DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE;
        }

        return {
          deviceId: did,
          ...(target.hostName ? {hostName: target.hostName} : {}),
          values,
          status,
          ...(unwritableReason ? {readOnlyReason: unwritableReason} : {}),
        };
      },
    );

    return of({entries}).pipe(delay(300));
  }

  private isDimensionMatchingTarget(
    currentValues: string[],
    target: TargetDimensionValues,
  ): boolean {
    if (target.clearValues) {
      return currentValues.length === 0;
    }
    const targetVals = target.valueList?.values || [];
    if (currentValues.length !== targetVals.length) {
      return false;
    }
    const sortedCurrent = Array.from(currentValues, (v) =>
      v.toLowerCase(),
    ).sort();
    const sortedTarget = Array.from(targetVals, (v) => v.toLowerCase()).sort();
    return sortedCurrent.every((v, i) => v === sortedTarget[i]);
  }

  private cleanDimensionName(dimensionName: string): string {
    const trimmed = dimensionName.trim();
    return trimmed.toLowerCase().startsWith('dim::')
      ? trimmed.slice('dim::'.length).trim()
      : trimmed;
  }

  private isValidConfigurableDimensionKey(name: string): boolean {
    return (
      Boolean(name) &&
      /^[a-z0-9_.-]+$/.test(name) &&
      !FakeConfigService.BLOCKED_DIMENSION_SET.has(name.toLowerCase())
    );
  }

  /** Aligns Fake State/Preview/Apply with BatchUpdateDeviceDimensionConfigsHandler. */
  private validateBatchDimensionRequest(
    dimensionName: string,
    dimensionList: DimensionList,
    devices: readonly DeviceTarget[],
  ): string | Error {
    const cleaned = this.cleanDimensionName(dimensionName);
    if (!this.isValidConfigurableDimensionKey(cleaned)) {
      return new Error(`Invalid dimension name: "${dimensionName}".`);
    }
    if (
      dimensionList !== DimensionList.DIMENSION_LIST_SUPPORTED &&
      dimensionList !== DimensionList.DIMENSION_LIST_REQUIRED
    ) {
      return new Error(`Invalid dimension list: ${dimensionList}.`);
    }
    const distinctKeys = new Set(
      devices.map((d) => `${(d.hostName ?? '').trim()}\0${d.deviceId}`),
    );
    if (distinctKeys.size > 1000) {
      return new Error(
        `A batch request accepts at most 1000 devices, got ${distinctKeys.size}.`,
      );
    }
    return cleaned;
  }

  /**
   * Trims host names, resolves unique empty-host aliases against mock scenarios,
   * deduplicates identical targets, and rejects ambiguous empty-host matches or
   * duplicate deviceId targets across different hostNames (matching
   * AtsConfigSupport.resolveAndValidateTargets).
   */
  private resolveBatchDeviceTargets(
    devices: readonly DeviceTarget[],
  ): DeviceTarget[] | Error {
    const resolved: DeviceTarget[] = [];
    const seenKeys = new Set<string>();
    for (const raw of devices) {
      let hostName = (raw.hostName ?? '').trim();
      if (!hostName) {
        const matches = this.mockDeviceScenarios.filter(
          (s) => s.id === raw.deviceId,
        );
        const hosts = [
          ...new Set(
            matches.map((m) => m.overview?.host?.name ?? '').filter(Boolean),
          ),
        ].sort();
        if (hosts.length > 1) {
          return new Error(
            `Ambiguous device ID ${raw.deviceId} matches multiple hosts (${hosts.join(', ')}); specify host_name.`,
          );
        }
        if (hosts.length === 1) {
          hostName = hosts[0];
        }
      }
      const key = `${hostName}\0${raw.deviceId}`;
      if (seenKeys.has(key)) continue;
      seenKeys.add(key);
      resolved.push(
        hostName ? {deviceId: raw.deviceId, hostName} : {deviceId: raw.deviceId},
      );
    }
    const hostByDeviceId = new Map<string, string>();
    for (const target of resolved) {
      const hostName = target.hostName ?? '';
      const existingHost = hostByDeviceId.get(target.deviceId);
      if (existingHost !== undefined && existingHost !== hostName) {
        return new Error(
          `Duplicate device ID ${target.deviceId} across different hosts (${existingHost}, ${hostName}) cannot be updated in the same batch.`,
        );
      }
      hostByDeviceId.set(target.deviceId, hostName);
    }
    return resolved;
  }

  /** 1P keeps distinct hosts for one UUID; only ATS resolves and checks aliases. */
  private dimensionTargets(
    devices: readonly DeviceTarget[],
  ): DeviceTarget[] | Error {
    if (this.isAts) return this.resolveBatchDeviceTargets(devices);
    const seen = new Set<string>();
    const targets: DeviceTarget[] = [];
    for (const {deviceId, hostName} of devices) {
      const host = hostName?.trim();
      const key = JSON.stringify([deviceId, host ?? '']);
      if (seen.has(key)) continue;
      seen.add(key);
      targets.push(host ? {deviceId, hostName: host} : {deviceId});
    }
    return targets;
  }

  /** Only an explicit clear can remove a dimension. */
  private parseDimensionTarget(
    target: TargetDimensionValues,
  ): string[] | Error {
    if (target?.clearValues && !target.valueList) return [];
    if (!target?.valueList || target.clearValues) {
      return new Error('Set exactly one of clearValues or valueList.');
    }
    const values = normalizeValues(target.valueList.values ?? []);
    if (!values.length) {
      return new Error(
        'Provide a non-blank value or use clearValues to clear.',
      );
    }
    if (values.some((value) => /^(regex:|exclude$)/i.test(value))) {
      return new Error(
        'Dimension values cannot be exclude or start with regex:.',
      );
    }
    return values;
  }

  override batchUpdateDeviceDimensionConfigs(
    request: BatchUpdateDeviceDimensionConfigsRequest,
  ): Observable<BatchUpdateDeviceDimensionConfigsResponse> {
    const dimensionName = this.validateBatchDimensionRequest(
      request.dimensionName,
      request.dimensionList,
      request.devices,
    );
    if (dimensionName instanceof Error) {
      return throwError(() => dimensionName);
    }
    const values = this.parseDimensionTarget(request.target);
    if (values instanceof Error) return throwError(() => values);
    const targetVals = values.map((v) => v.toLowerCase());
    if (
      targetVals.some((v) => v.includes('rpc-error')) ||
      request.dimensionName.toLowerCase().includes('rpc_error') ||
      (request.devices.length > 0 &&
        request.devices.every((d) => d.deviceId.includes('rpc-error')))
    ) {
      return timer(600).pipe(
        switchMap(() =>
          throwError(() => ({
            error: {
              error: {
                code: 503,
                message:
                  'UNAVAILABLE: Lab config backend is temporarily unreachable while updating device dimensions.',
              },
            },
          })),
        ),
      );
    }

    const targets = this.dimensionTargets(request.devices);
    if (targets instanceof Error) return throwError(() => targets);
    // Only attach hostName when a deviceId resolves to a single unique host;
    // never guess the first host when 1P targets span multiple hosts.
    const targetById = new Map<string, DeviceTarget>();
    for (const target of targets) {
      const existing = targetById.get(target.deviceId);
      if (!existing) {
        targetById.set(
          target.deviceId,
          target.hostName
            ? {deviceId: target.deviceId, hostName: target.hostName}
            : {deviceId: target.deviceId},
        );
      } else if (existing.hostName !== target.hostName) {
        targetById.set(target.deviceId, {deviceId: target.deviceId});
      }
    }
    const errors: Record<string, UpdateError> = {};
    if (
      targetVals.some((v) => v.includes('partial-error')) &&
      targets.length > 0
    ) {
      if (targets.length >= 4) {
        errors[targets[0].deviceId] = {
          code: 'UNKNOWN',
          message: 'RPC error while updating device config on LabServer',
        };
        errors[targets[1].deviceId] = {
          code: 'PERMISSION_DENIED',
          message: 'Permission denied to update device config',
        };
        errors[targets[2].deviceId] = {
          code: 'PERMISSION_DENIED',
          message: 'Device locked by system policy on host',
        };
      } else {
        errors[targets[0].deviceId] = {
          code: 'PERMISSION_DENIED',
          message: 'Device locked by system policy on host',
        };
      }
    }
    // Validate all targets by ID before mutating mock state so results never
    // depend on request ordering (matching AtsConfigSupport).
    const pendingWrites = new Map<string, MockDeviceScenario>();
    for (const target of targets) {
      const did = target.deviceId;
      if (errors[did]) {
        pendingWrites.delete(did);
        continue;
      }
      const scenario = this.findDeviceScenario(target, this.isAts);
      if (this.isAts && !scenario) {
        errors[did] = {
          code: 'VALIDATION_ERROR',
          message: `Device not found: ${did}`,
        };
        pendingWrites.delete(did);
        continue;
      }
      if (scenario?.configUpdateError) {
        errors[did] = deepCopy(scenario.configUpdateError);
        pendingWrites.delete(did);
        continue;
      }
      if (did.includes('fail') || did.includes('error')) {
        errors[did] = {
          code: 'VALIDATION_ERROR',
          message: 'Device offline or unreachable',
        };
        pendingWrites.delete(did);
        continue;
      }
      if (scenario) {
        pendingWrites.set(did, scenario);
      }
    }
    for (const scenario of pendingWrites.values()) {
      this.setScenarioDimensionValues(
        scenario,
        dimensionName,
        request.dimensionList,
        values,
      );
    }
    const failures = Object.entries(errors).map(([deviceId, error]) => ({
      device: targetById.get(deviceId) ?? {deviceId},
      error,
    }));
    const updatedCount = Math.max(0, targetById.size - failures.length);
    return of({errors, updatedCount, failures}).pipe(delay(800));
  }

  /** Group distinct targets by their current dimension values. */
  private getBatchDimensionGroups({
    devices,
    dimensionName,
    dimensionList,
  }: GetBatchConfigDimensionStateRequest):
    | {
        groupsByKey: Map<string, DimensionGroup>;
        selected: Set<MockDeviceScenario>;
      }
    | Error {
    const resolvedDevices = this.dimensionTargets(devices);
    if (resolvedDevices instanceof Error) return resolvedDevices;
    const groups = new Map<string, DimensionGroup>();
    const selected = new Set<MockDeviceScenario>();
    for (const device of resolvedDevices) {
      const scenario = this.findDeviceScenario(device, this.isAts);
      const hostName = scenario?.overview?.host?.name;
      if (this.isAts) {
        if (!scenario) {
          return Object.assign(
            new Error(`Device not found: ${device.deviceId}`),
            {code: 'NOT_FOUND'},
          );
        }
        if (selected.has(scenario)) continue;
        selected.add(scenario);
      }
      const values = scenario
        ? normalizeValues(
            this.getScenarioDimensionValues(
              scenario,
              dimensionName,
              dimensionList,
            ),
          )
        : [];
      const key = valueSetKey(values);
      const group: DimensionGroup = groups.get(key) ?? {values, devices: []};
      group.devices.push({
        deviceId: device.deviceId,
        hostName: this.isAts ? hostName : (device.hostName ?? hostName),
      });
      groups.set(key, group);
    }
    for (const group of groups.values()) {
      group.hostCount = new Set(
        group.devices.map((d) => d.hostName).filter(Boolean),
      ).size;
    }
    return {groupsByKey: groups, selected};
  }

  override getBatchConfigDimensionState(
    request: GetBatchConfigDimensionStateRequest,
  ): Observable<GetBatchConfigDimensionStateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const dimensionName = this.validateBatchDimensionRequest(
      request.dimensionName,
      request.dimensionList,
      request.devices,
    );
    if (dimensionName instanceof Error) {
      return throwError(() => dimensionName);
    }
    const {dimensionList} = request;
    const selection = this.getBatchDimensionGroups({
      ...request,
      dimensionName,
    });
    if (selection instanceof Error) return throwError(() => selection);
    const {groupsByKey} = selection;
    const template = this.isAts
      ? this.mockTemplateDimensions.find(
          (d) => d.name === dimensionName && d.dimensionList === dimensionList,
        )
      : undefined;
    const templateValues = normalizeValues(template?.values ?? []);
    const templateKey = valueSetKey(templateValues);
    for (const [key, group] of groupsByKey) {
      group.matchesTemplate = templateValues.length > 0 && key === templateKey;
    }
    // Groups with values first (the one matching the template first, then
    // larger groups first), the group without the dimension last.
    const groups = [...groupsByKey.values()].sort(
      (a, b) =>
        Number(a.values.length === 0) - Number(b.values.length === 0) ||
        Number(b.matchesTemplate) - Number(a.matchesTemplate) ||
        b.devices.length - a.devices.length,
    );

    // Value-sets of the devices outside the selection, most used first.
    const selectedIds = new Set(request.devices.map((d) => d.deviceId));
    const usageByKey = new Map<string, {values: string[]; count: number}>();
    const fleet = this.isAts
      ? this.labDeviceScenarios
      : this.mockDeviceScenarios;
    for (const scenario of fleet) {
      if (
        this.isAts
          ? selection.selected.has(scenario)
          : selectedIds.has(scenario.id)
      ) {
        continue;
      }
      const values = normalizeValues(
        this.getScenarioDimensionValues(scenario, dimensionName, dimensionList),
      );
      if (values.length === 0) continue;
      const key = valueSetKey(values);
      const usage = usageByKey.get(key) ?? {values, count: 0};
      usage.count++;
      usageByKey.set(key, usage);
    }
    const hasTemplateSuggestion =
      templateValues.length > 0 && !groupsByKey.has(templateKey);
    const otherValueSuggestions = [...usageByKey.entries()]
      .filter(([key]) => !groupsByKey.has(key) && key !== templateKey)
      .map(([, {values, count}]) => ({
        values,
        usedOnOtherDevicesCount: count,
      }))
      .sort((a, b) => b.usedOnOtherDevicesCount - a.usedOnOtherDevicesCount);

    return of<GetBatchConfigDimensionStateResponse>({
      groups,
      ...(hasTemplateSuggestion
        ? {
            templateSuggestion: {
              values: [...templateValues],
              usedOnOtherDevicesCount: usageByKey.get(templateKey)?.count ?? 0,
            },
          }
        : {}),
      otherValueSuggestions,
    }).pipe(delay(300));
  }

  override previewBatchDeviceDimensionConfigUpdate(
    request: PreviewBatchDeviceDimensionConfigUpdateRequest,
  ): Observable<PreviewBatchDeviceDimensionConfigUpdateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const dimensionName = this.validateBatchDimensionRequest(
      request.dimensionName,
      request.dimensionList,
      request.devices,
    );
    if (dimensionName instanceof Error) {
      return throwError(() => dimensionName);
    }
    const targetValues = this.parseDimensionTarget(request.target);
    if (targetValues instanceof Error) return throwError(() => targetValues);
    const selection = this.getBatchDimensionGroups({
      ...request,
      dimensionName,
    });
    if (selection instanceof Error) return throwError(() => selection);
    const {groupsByKey} = selection;
    const targetKey = valueSetKey(targetValues);
    const alreadyMatchesCount = groupsByKey.get(targetKey)?.devices.length ?? 0;
    groupsByKey.delete(targetKey);
    const groups: BatchDimensionChangeGroup[] = [...groupsByKey.values()]
      .sort((a, b) => b.devices.length - a.devices.length)
      .map(({values, devices, hostCount}) => ({
        ...this.diffValues(values, targetValues),
        devices,
        hostCount,
      }));
    return of<PreviewBatchDeviceDimensionConfigUpdateResponse>({
      groups,
      alreadyMatchesCount,
    }).pipe(delay(300));
  }

  /** Replaces the configured values of a dimension of a mock device. */
  private setScenarioDimensionValues(
    scenario: MockDeviceScenario,
    name: string,
    dimensionList: DimensionList,
    values: readonly string[],
  ): void {
    if (!scenario.config) {
      scenario.config = {
        permissions: {owners: [CURRENT_USER], executors: []},
        wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
        dimensions: {supported: [], required: []},
        settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 1000},
      };
    }
    if (!scenario.config.dimensions) {
      scenario.config.dimensions = {supported: [], required: []};
    }
    const dims = scenario.config.dimensions;
    const isRequired = dimensionList === DimensionList.DIMENSION_LIST_REQUIRED;
    const list = (isRequired ? dims.required : dims.supported) ?? [];
    const next = [
      ...list.filter((item) => item.name !== name),
      ...values.map((value) => ({name, value})),
    ];
    if (isRequired) {
      dims.required = next;
    } else {
      dims.supported = next;
    }
  }

  /** Host-level Wi-Fi by host name, kept in memory for the mock session. */
  private readonly mockHostWifi = new Map<string, DeviceWifi>();

  /** Largest groups first; retain selection order for ties. */
  private groupHostsByWifi(hostNames: readonly string[]): HostWifiGroup[] {
    const groups = new Map<string, HostWifiGroup & {hostNames: string[]}>();
    for (const hostName of hostNames) {
      const currentWifi = this.mockHostWifi.get(hostName) ?? {ssid: ''};
      const key = hostWifiKey(currentWifi);
      const group = groups.get(key) ?? {currentWifi, hostNames: []};
      group.hostNames.push(hostName);
      groups.set(key, group);
    }
    return Array.from(groups.values()).sort(
      (a, b) => b.hostNames.length - a.hostNames.length,
    );
  }

  /**
   * Networks of the mock session on hosts other than the given ones, with
   * how many of them use each, most used first.
   */
  private getOtherHostWifis(hostNames: readonly string[]): CandidateHostWifi[] {
    const excluded = new Set(hostNames);
    const others = new Map<string, CandidateHostWifi>();
    for (const [hostName, wifi] of this.mockHostWifi) {
      if (excluded.has(hostName)) continue;
      const key = hostWifiKey(wifi);
      const entry = others.get(key) ?? {wifi, usedOnOtherHostsCount: 0};
      entry.usedOnOtherHostsCount = (entry.usedOnOtherHostsCount ?? 0) + 1;
      others.set(key, entry);
    }
    return Array.from(others.values()).sort(
      (a, b) => (b.usedOnOtherHostsCount ?? 0) - (a.usedOnOtherHostsCount ?? 0),
    );
  }

  override getHostWifiConfig(
    request: GetHostWifiConfigRequest,
  ): Observable<GetHostWifiConfigResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    return of({
      hostName: request.hostName,
      currentWifi: this.mockHostWifi.get(request.hostName) ?? {
        ssid: '',
        psk: '',
        scanSsid: false,
      },
      candidateWifis: this.getOtherHostWifis([request.hostName]),
    }).pipe(delay(300));
  }

  /** Mirrors the ATS BFF: only clearWifi removes a network. */
  private parseHostWifiTarget(target: TargetDeviceWifi): DeviceWifi | Error {
    if (target?.clearWifi && !target.wifi) {
      return {ssid: '', psk: '', scanSsid: false};
    }
    if (!target?.wifi || target.clearWifi) {
      return new Error(
        'Target Wi-Fi must be set (clearWifi, or wifi with a non-blank ssid).',
      );
    }
    const ssid = target.wifi.ssid?.trim();
    if (!ssid) {
      return new Error(
        'Target Wi-Fi ssid must not be blank; use clearWifi to clear.',
      );
    }
    return {...target.wifi, ssid};
  }

  private storeHostWifi(hostName: string, wifi: DeviceWifi): void {
    if (wifi.ssid) {
      this.mockHostWifi.set(hostName, {...wifi});
    } else {
      this.mockHostWifi.delete(hostName);
    }
  }

  override updateHostWifiConfig(
    request: UpdateHostWifiConfigRequest,
  ): Observable<UpdateHostWifiConfigResponse> {
    const wifi = this.parseHostWifiTarget(request.target);
    if (wifi instanceof Error) return throwError(() => wifi);
    // To try the failure: an SSID with "rpc-error" fails the request.
    if (wifi.ssid.includes('rpc-error')) {
      return timer(500).pipe(
        switchMap(() =>
          throwError(() => new Error('Config server unavailable')),
        ),
      );
    }
    this.storeHostWifi(request.hostName, wifi);
    return of({currentWifi: wifi}).pipe(delay(500));
  }

  override batchGetHostWifiConfigs(
    request: BatchGetHostWifiConfigsRequest,
  ): Observable<BatchGetHostWifiConfigsResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    return of({
      groups: this.groupHostsByWifi(request.hostNames),
      candidateWifis: this.getOtherHostWifis(request.hostNames),
    }).pipe(delay(300));
  }

  override previewBatchHostWifiConfigUpdate(
    request: PreviewBatchHostWifiConfigUpdateRequest,
  ): Observable<PreviewBatchHostWifiConfigUpdateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const target = this.parseHostWifiTarget(request.target);
    if (target instanceof Error) return throwError(() => target);
    const targetKey = hostWifiKey(target);
    // Hosts with the same visible change share a group, as on the backend.
    const groups = new Map<
      string,
      HostWifiChangeGroup & {hostNames: string[]}
    >();
    for (const hostName of request.hostNames) {
      const currentWifi = this.mockHostWifi.get(hostName) ?? {ssid: ''};
      if (hostWifiKey(currentWifi) === targetKey) continue;
      const change = describeHostWifiChange(currentWifi, target);
      const key = JSON.stringify(change);
      const group = groups.get(key) ?? {...change, hostNames: []};
      group.hostNames.push(hostName);
      groups.set(key, group);
    }
    const changing = Array.from(groups.values()).sort(
      (a, b) => b.hostNames.length - a.hostNames.length,
    );
    const changingCount = changing.reduce(
      (sum, group) => sum + group.hostNames.length,
      0,
    );
    return of({
      groups: changing,
      alreadyMatchesCount: request.hostNames.length - changingCount,
    }).pipe(delay(300));
  }

  override batchUpdateHostWifiConfigs(
    request: BatchUpdateHostWifiConfigsRequest,
  ): Observable<BatchUpdateHostWifiConfigsResponse> {
    // To try the failures: an SSID with "rpc-error" fails the request, one
    // with "partial-error" fails the first host.
    const target = this.parseHostWifiTarget(request.target);
    if (target instanceof Error) return throwError(() => target);
    const ssid = target.ssid;
    if (ssid.includes('rpc-error')) {
      return timer(500).pipe(
        switchMap(() =>
          throwError(() => new Error('Config server unavailable')),
        ),
      );
    }
    const failedHostName = ssid.includes('partial-error')
      ? request.hostNames[0]
      : undefined;
    const updatedHostNames = request.hostNames.filter(
      (hostName) => hostName !== failedHostName,
    );
    for (const hostName of updatedHostNames) {
      this.storeHostWifi(hostName, target);
    }
    const errors: Record<string, UpdateError> = failedHostName
      ? {
          [failedHostName]: {
            code: 'UNKNOWN',
            message: 'Host config could not be written',
          },
        }
      : {};
    return of({updatedHostNames, errors}).pipe(delay(500));
  }

  override batchUpdateDeviceWifiConfigs(
    request: BatchUpdateDeviceWifiConfigsRequest,
  ): Observable<BatchUpdateDeviceWifiConfigsResponse> {
    const targetSsid = (request.target.wifi?.ssid || '').toLowerCase();
    if (
      targetSsid.includes('rpc-error') ||
      (request.devices.length > 0 &&
        request.devices.every((d) => d.deviceId.includes('rpc-error')))
    ) {
      return timer(600).pipe(
        switchMap(() =>
          throwError(() => ({
            error: {
              error: {
                code: 504,
                message:
                  'DEADLINE_EXCEEDED: Timed out waiting for LabServer response while applying Wi-Fi configuration.',
              },
            },
          })),
        ),
      );
    }

    const errors: Record<string, UpdateError> = {};
    if (targetSsid.includes('partial-error') && request.devices.length > 0) {
      if (request.devices.length >= 4) {
        errors[request.devices[0].deviceId] = {
          code: 'UNKNOWN',
          message: 'RPC error while updating device config on LabServer',
        };
        errors[request.devices[1].deviceId] = {
          code: 'PERMISSION_DENIED',
          message: 'Permission denied to update device config',
        };
        errors[request.devices[2].deviceId] = {
          code: 'PERMISSION_DENIED',
          message: 'Device locked by active test session on LabServer',
        };
      } else {
        errors[request.devices[0].deviceId] = {
          code: 'PERMISSION_DENIED',
          message: 'Device locked by active test session on LabServer',
        };
      }
    }
    for (const target of request.devices) {
      const deviceId = target.deviceId;
      if (errors[deviceId]) continue;
      const scenario = this.findDeviceScenario(target);
      if (!scenario) {
        errors[deviceId] = {
          code: 'UNKNOWN',
          message: 'Device not found',
        };
        continue;
      }
      if (scenario.configUpdateError) {
        errors[deviceId] = deepCopy(scenario.configUpdateError);
        continue;
      }
      const {writable, unwritableReason} =
        this.getDeviceWifiWritability(scenario);
      if (!writable) {
        errors[deviceId] = {
          code: 'PERMISSION_DENIED',
          message: unwritableReason || 'Device Wi-Fi config is not writable',
        };
        continue;
      }
      if (request.target.clearWifi) {
        if (scenario.config) {
          scenario.config = {
            ...scenario.config,
            wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
          };
        }
      } else if (request.target.wifi) {
        const nextWifi: WifiConfig = {
          type: 'custom',
          ssid: request.target.wifi.ssid ?? '',
          psk: request.target.wifi.psk ?? '',
          scanSsid: Boolean(request.target.wifi.scanSsid),
        };
        if (scenario.config) {
          scenario.config = {
            ...scenario.config,
            wifi: nextWifi,
          };
        } else {
          scenario.config = {
            permissions: {owners: [CURRENT_USER], executors: []},
            wifi: nextWifi,
            dimensions: {supported: [], required: []},
            settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 10000},
          };
        }
      }
    }
    return of({errors}).pipe(delay(800));
  }

  private findDeviceScenario(
    target: DeviceTarget,
    requireHostMatch = false,
  ): MockDeviceScenario | undefined {
    if (target.hostName) {
      const exactMatch = this.mockDeviceScenarios.find(
        (s) =>
          s.id === target.deviceId &&
          s.overview?.host?.name === target.hostName,
      );
      if (exactMatch || requireHostMatch) {
        return exactMatch;
      }
    }
    return this.mockDeviceScenarios.find((s) => s.id === target.deviceId);
  }

  private isWifiMatchingTarget(
    currentWifi?: DeviceWifi,
    target?: TargetDeviceWifi,
  ): boolean {
    if (!target) return false;
    if (target.clearWifi) {
      return !currentWifi || !currentWifi.ssid;
    }
    if (target.wifi) {
      if (!currentWifi || !currentWifi.ssid) return false;
      return (
        currentWifi.ssid === target.wifi.ssid &&
        (currentWifi.psk || '') === (target.wifi.psk || '') &&
        Boolean(currentWifi.scanSsid) === Boolean(target.wifi.scanSsid)
      );
    }
    return false;
  }

  private getDeviceWifiWritability(
    scenario?: MockDeviceScenario,
    deviceId?: string,
  ): {
    writable: boolean;
    unwritableReason?: string;
  } {
    const did = scenario?.id || deviceId || '';
    if (
      !did ||
      /^0+$/.test(did) ||
      did.startsWith('Failed') ||
      did.startsWith('Disconnected') ||
      did.includes('unrecognizable') ||
      did.includes('invalid')
    ) {
      return {
        writable: false,
        unwritableReason: 'Unrecognizable or invalid device ID',
      };
    }
    if (!scenario) {
      return {
        writable: false,
        unwritableReason: 'Device not found',
      };
    }
    if (scenario.isHostManaged) {
      return {
        writable: false,
        unwritableReason:
          'Managed by host shared config (update host config instead)',
      };
    }
    const wifiStatus = scenario.configUiStatus?.wifi;
    if (wifiStatus) {
      if (wifiStatus.visible === false) {
        return {
          writable: false,
          unwritableReason:
            'Wi-Fi configuration is not supported on this device',
        };
      }
      if (wifiStatus.editability && !wifiStatus.editability.editable) {
        return {
          writable: false,
          unwritableReason:
            wifiStatus.editability.reason || 'Wi-Fi configuration is read-only',
        };
      }
    }
    if (scenario.config) {
      const owners = scenario.config.permissions?.owners || [];
      if (!owners.includes(CURRENT_USER)) {
        return {
          writable: false,
          unwritableReason: 'No permission (not an authorized owner)',
        };
      }
    }
    return {writable: true};
  }

  // ===== Host Config Methods =====

  override getHostDefaultDeviceConfig(
    hostName: string,
  ): Observable<DeviceConfig | null> {
    const scenario = this.mockHostScenarios.find(
      (s) => s.hostName === hostName,
    );
    return of(scenario ? deepCopy(scenario.defaultDeviceConfig) : null).pipe(
      delay(1000),
    );
  }

  override getHostConfig(hostName: string): Observable<GetHostConfigResult> {
    const scenario = this.mockHostScenarios.find(
      (s) => s.hostName === hostName,
    );
    if (!scenario) {
      return throwError(
        () => new Error(`Host with name '${hostName}' not found in mock data.`),
      ).pipe(delay(1000));
    }
    const result = deepCopy(scenario.hostConfigResult);
    if (result.hostConfig) {
      result.hostConfig = normalizeHostConfig(result.hostConfig);
    }
    return of(result).pipe(delay(1000));
  }

  override checkHostConfigPermission(
    hostName: string,
    universe?: string,
  ): Observable<CheckHostConfigPermissionResult> {
    const scenario = this.mockHostScenarios.find(
      (s) => s.hostName === hostName,
    );

    if (scenario && hostName.includes('host-basic-editable')) {
      return of({hasPermission: false}).pipe(delay(1000));
    }
    // For fake service, always grant permission to the current user.
    return of({hasPermission: true, userName: CURRENT_USER}).pipe(delay(1000));
  }

  override updateHostConfig(
    request: UpdateHostConfigRequest,
  ): Observable<UpdateHostConfigResult> {
    const scenarioIndex = this.mockHostScenarios.findIndex(
      (s) => s.hostName === request.hostName,
    );
    if (scenarioIndex === -1) {
      return of<UpdateHostConfigResult>({
        success: false,
        error: {code: 'UNKNOWN', message: 'Host not found'},
      }).pipe(delay(1000));
    }

    const currentScenario = this.mockHostScenarios[scenarioIndex];
    let updatedConfig = currentScenario.hostConfigResult.hostConfig;

    if (!updatedConfig) {
      updatedConfig = deepCopy(request.config);
    } else {
      updatedConfig = deepCopy(updatedConfig);
    }

    const paths = request.scope?.updateMask?.paths || [];

    if (paths.length === 0) {
      // Full update
      // Magic string 'iam-error' in either Host Admins or Device Owners simulates backend error.
      if (
        (request.config.permissions?.hostAdmins || []).includes('iam-error') ||
        (request.config.deviceConfig?.permissions?.owners || []).includes(
          'iam-error',
        )
      ) {
        return throwError(() => ({
          error: {
            message: getInvalidUserErrorMessage(request.hostName, paths),
          },
        })).pipe(delay(1000));
      }
      updatedConfig = deepCopy(request.config);
    } else {
      if (isPathInFieldMask('permissions', paths)) {
        if (
          (request.config.permissions?.hostAdmins || []).includes('iam-error')
        ) {
          return throwError(() => ({
            error: {
              message: getInvalidUserErrorMessage(request.hostName, paths),
            },
          })).pipe(delay(1000));
        }
        if (
          !request.config.permissions.hostAdmins.includes(CURRENT_USER) &&
          !request.options?.overrideSelfLockout
        ) {
          return of<UpdateHostConfigResult>({
            success: false,
            error: {code: 'SELF_LOCKOUT_DETECTED'},
          }).pipe(delay(1000));
        }
        updatedConfig.permissions = deepCopy(request.config.permissions);
      }
      if (isPathInFieldMask('device_config_mode', paths)) {
        updatedConfig.deviceConfigMode = request.config.deviceConfigMode;
      }
      if (isPathInFieldMask('device_config', paths)) {
        if (isPathInFieldMask('device_config.permissions', paths)) {
          if (
            (request.config.deviceConfig?.permissions?.owners || []).includes(
              'iam-error',
            )
          ) {
            return throwError(() => ({
              error: {
                message: getInvalidUserErrorMessage(request.hostName, paths),
              },
            })).pipe(delay(1000));
          }
        }
        updatedConfig.deviceConfig = deepCopy(request.config.deviceConfig);
      }
      if (isPathInFieldMask('host_properties', paths)) {
        updatedConfig.hostProperties = deepCopy(request.config.hostProperties);
      }
      if (isPathInFieldMask('device_discovery', paths)) {
        updatedConfig.deviceDiscovery = deepCopy(
          request.config.deviceDiscovery,
        );
      }
    }

    this.mockHostScenarios[scenarioIndex].hostConfigResult.hostConfig =
      updatedConfig;
    return of({
      success: true,
      hostConfig: updatedConfig,
      uiStatus: currentScenario.hostConfigResult.uiStatus,
    }).pipe(delay(1000));
  }

  override unlockHostProperties(
    hostName: string,
  ): Observable<UnlockHostPropertiesResponse> {
    return of({success: true}).pipe(delay(1000));
  }

  // ===== 1P Batch and Host Default Config Methods (1P only) =====

  override getBatchDeviceConfigState(
    request: GetBatchDeviceConfigStateRequest,
  ): Observable<GetBatchDeviceConfigStateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const {writable, blockedGroups} = this.partitionFakeDevices(request.devices);
    const base = {updatableCount: writable.length, blockedGroups};
    const emit = (extra: Partial<GetBatchDeviceConfigStateResponse>) =>
      of({...base, ...extra}).pipe(delay(200));
    switch (request.field) {
      case 'BATCH_DEVICE_CONFIG_FIELD_OWNERS':
      case 'BATCH_DEVICE_CONFIG_FIELD_EXECUTORS': {
        const isOwners = request.field === 'BATCH_DEVICE_CONFIG_FIELD_OWNERS';
        const lists = writable.map(
          ({scenario}) =>
            (isOwners
              ? scenario.config?.permissions?.owners
              : scenario.config?.permissions?.executors) ?? [],
        );
        return emit({principals: buildPrincipalState(lists, isOwners)});
      }
      case 'BATCH_DEVICE_CONFIG_FIELD_WIFI':
        return emit({
          wifi: {
            groups: this.groupFakeWifi(
              writable.map(({target, scenario}) => ({
                wifi: scenario.config?.wifi,
                device: target,
              })),
            ),
            suggestions: MOCK_RECOMMENDED_WIFIS.map((w) => ({
              wifi: {ssid: w.ssid, psk: w.psk, scanSsid: false},
              hasPsk: Boolean(w.psk),
              curatedPreset: {},
            })),
          },
        });
      case 'BATCH_DEVICE_CONFIG_FIELD_REBOOT_LIMITS': {
        const byKey = new Map<
          string,
          BatchRebootLimitGroup & {devices: DeviceTarget[]}
        >();
        for (const {target, scenario} of writable) {
          const fail = scenario.config?.settings?.maxConsecutiveFail ?? 5;
          const test = scenario.config?.settings?.maxConsecutiveTest ?? 10000;
          const k = `${fail}:${test}`;
          const g = byKey.get(k) ?? {
            maxConsecutiveFail: fail,
            maxConsecutiveTest: test,
            devices: [],
          };
          g.devices.push(target);
          g.hostCount = countFakeHosts(g.devices);
          byKey.set(k, g);
        }
        return emit({
          rebootLimits: {
            minValue: 0,
            maxValue: 2147483647,
            defaultMaxConsecutiveFail: 5,
            defaultMaxConsecutiveTest: 10000,
            groups: [...byKey.values()],
          },
        });
      }
      default:
        return emit({});
    }
  }

  override previewBatchDeviceConfigUpdate(
    request: PreviewBatchDeviceConfigUpdateRequest,
  ): Observable<PreviewBatchDeviceConfigUpdateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const parsedWifi = request.change.wifi
      ? this.parseHostWifiTarget(request.change.wifi)
      : undefined;
    if (parsedWifi instanceof Error) return throwError(() => parsedWifi);
    const {writable, blockedGroups} = this.partitionFakeDevices(request.devices);
    const byKey = new Map<
      string,
      BatchConfigChangeGroup & {devices: DeviceTarget[]}
    >();
    let alreadyMatchesCount = 0;
    for (const {target, scenario} of writable) {
      const diff = this.computeFakeDeviceDiff(
        scenario,
        request.change,
        parsedWifi,
      );
      if (!diff) {
        alreadyMatchesCount++;
        continue;
      }
      const k = JSON.stringify(diff);
      const g = byKey.get(k) ?? {...diff, devices: []};
      g.devices.push(target);
      g.hostCount = countFakeHosts(g.devices);
      byKey.set(k, g);
    }
    return of({
      groups: [...byKey.values()],
      alreadyMatchesCount,
      blockedGroups,
    }).pipe(delay(200));
  }

  override batchUpdateDeviceConfigs(
    request: BatchUpdateDeviceConfigsRequest,
  ): Observable<BatchUpdateDeviceConfigsResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const {owners, executors, wifi, rebootLimits} = request.change;
    const parsedWifi = wifi ? this.parseHostWifiTarget(wifi) : undefined;
    if (parsedWifi instanceof Error) return throwError(() => parsedWifi);
    const {writable, blockedGroups} = this.partitionFakeDevices(request.devices);
    const failures: BatchDeviceConfigFailure[] = [];
    for (const group of blockedGroups) {
      for (const device of group.devices) {
        failures.push({
          device,
          error: blockedDeviceError(group.reason),
          retryable: false,
        });
      }
    }
    let updatedCount = 0;
    for (const {target, scenario} of writable) {
      if (scenario.configUpdateError) {
        failures.push({
          device: target,
          error: deepCopy(scenario.configUpdateError),
          retryable: false,
        });
        continue;
      }
      const cfg: DeviceConfig = scenario.config ?? {};
      if (owners) {
        const curOwners = cfg.permissions?.owners ?? [];
        const curExecutors = cfg.permissions?.executors ?? [];
        const diff = this.diffFakePrincipals(
          curOwners,
          owners,
          true,
          curExecutors,
        );
        if (!diff) {
          updatedCount++;
          continue;
        }
        const ackError = checkFakeAcknowledgments(
          diff,
          request.acknowledgesAccessLoss,
          request.acknowledgesPublicAccess,
        );
        if (ackError) {
          failures.push({device: target, error: ackError, retryable: false});
          continue;
        }
        const nextPair = applyOwnerChange(curOwners, curExecutors, owners);
        cfg.permissions = {
          ...cfg.permissions,
          owners: nextPair.owners,
          executors: nextPair.executors,
        };
      } else if (executors) {
        const curOwners = cfg.permissions?.owners ?? [];
        const curExecutors = cfg.permissions?.executors ?? [];
        const diff = this.diffFakePrincipals(
          curExecutors,
          executors,
          false,
          curOwners,
        );
        if (!diff) {
          updatedCount++;
          continue;
        }
        const ackError = checkFakeAcknowledgments(
          diff,
          request.acknowledgesAccessLoss,
          request.acknowledgesPublicAccess,
        );
        if (ackError) {
          failures.push({device: target, error: ackError, retryable: false});
          continue;
        }
        cfg.permissions = {
          ...cfg.permissions,
          executors: applyExecutorChange(curExecutors, executors),
        };
      } else if (parsedWifi) {
        cfg.wifi = toFakeWifiConfig(parsedWifi);
      } else if (rebootLimits) {
        cfg.settings = {
          maxConsecutiveFail:
            rebootLimits.maxConsecutiveFail ??
            cfg.settings?.maxConsecutiveFail ??
            5,
          maxConsecutiveTest:
            rebootLimits.maxConsecutiveTest ??
            cfg.settings?.maxConsecutiveTest ??
            10000,
        };
      }
      scenario.config = cfg;
      updatedCount++;
    }
    return of({updatedCount, failures}).pipe(delay(200));
  }

  override getBatchHostConfigState(
    request: GetBatchHostConfigStateRequest,
  ): Observable<GetBatchHostConfigStateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const {writable, blockedGroups, hostSummaries} = this.partitionFakeHosts(
      request.hostNames,
    );
    const emit = (extra: Partial<GetBatchHostConfigStateResponse>) =>
      of({
        updatableCount: writable.length,
        blockedGroups,
        hostSummaries,
        ...extra,
      }).pipe(delay(200));
    if (request.hostAdmins) {
      const lists = writable.map(
        (s) => s.hostConfigResult.hostConfig?.permissions.hostAdmins ?? [],
      );
      return emit({principals: buildPrincipalState(lists)});
    }
    if (request.defaultWifi) {
      const entries = writable.map((s) => ({
        wifi: s.hostConfigResult.hostConfig?.deviceConfig?.wifi,
        hostName: s.hostName,
      }));
      return emit({
        wifi: {groups: this.groupFakeWifi(entries), suggestions: []},
      });
    }
    if (request.hostPropertyKeys) {
      const counts = new Map<string, number>();
      for (const s of writable) {
        const props = s.hostConfigResult.hostConfig?.hostProperties ?? [];
        for (const k of new Set(props.map((p) => p.key))) {
          counts.set(k, (counts.get(k) ?? 0) + 1);
        }
      }
      const suggestions = Array.from(
        counts.entries(),
        ([key, selectedHostCount]) => ({key, selectedHostCount}),
      );
      return emit({hostPropertyKeys: {suggestions, blockedPropertyKeys: []}});
    }
    const propKey = request.hostProperty?.key.trim();
    if (!propKey) return emit({});
    const byKey = new Map<string, {values: string[]; hostNames: string[]}>();
    for (const s of writable) {
      const values = extractHostPropertyValues(
        s.hostConfigResult.hostConfig,
        propKey,
      );
      const k = valueSetKey(values);
      const g = byKey.get(k) ?? {values, hostNames: []};
      g.hostNames.push(s.hostName);
      byKey.set(k, g);
    }
    return emit({
      hostProperty: {groups: [...byKey.values()], otherValueSuggestions: []},
    });
  }

  override previewBatchHostConfigUpdate(
    request: PreviewBatchHostConfigUpdateRequest,
  ): Observable<PreviewBatchHostConfigUpdateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const {hostAdmins, defaultWifi, hostProperty} = request.change;
    const parsedWifi = defaultWifi
      ? this.parseHostWifiTarget(defaultWifi)
      : undefined;
    if (parsedWifi instanceof Error) return throwError(() => parsedWifi);
    const parsedProperty = hostProperty
      ? parseHostPropertyChange(hostProperty)
      : undefined;
    if (parsedProperty instanceof Error) {
      return throwError(() => parsedProperty);
    }
    const {writable, blockedGroups, hostSummaries} = this.partitionFakeHosts(
      request.hostNames,
    );
    const byKey = new Map<
      string,
      BatchConfigChangeGroup & {hostNames: string[]; sharedDeviceCount: number}
    >();
    let alreadyMatchesCount = 0;
    for (const s of writable) {
      const hc = s.hostConfigResult.hostConfig;
      let diff: BatchConfigChangeGroup | undefined;
      if (hostAdmins) {
        diff = this.diffFakeHostAdmins(
          hc?.permissions.hostAdmins ?? [],
          hc?.deviceConfig?.permissions?.executors ?? [],
          hostAdmins,
          hc?.deviceConfigMode === 'SHARED',
        ).diff;
      } else if (parsedWifi) {
        diff = this.diffFakeWifi(hc?.deviceConfig?.wifi, parsedWifi);
      } else if (parsedProperty) {
        const cur = extractHostPropertyValues(hc, parsedProperty.key);
        if (valueSetKey(cur) !== valueSetKey(parsedProperty.values)) {
          diff = this.diffValues(cur, [...parsedProperty.values].sort());
        }
      }
      if (!diff) {
        alreadyMatchesCount++;
        continue;
      }
      const entry = {
        ...diff,
        sharedHostConfig: hc?.deviceConfigMode === 'SHARED',
      };
      const k = JSON.stringify(entry);
      const g = byKey.get(k) ?? {
        ...entry,
        hostNames: [],
        sharedDeviceCount: 0,
      };
      g.hostNames.push(s.hostName);
      if (entry.sharedHostConfig) {
        g.sharedDeviceCount += this.getHostDevices(s.hostName).length;
      }
      byKey.set(k, g);
    }
    return of({
      groups: [...byKey.values()],
      alreadyMatchesCount,
      blockedGroups,
      hostSummaries,
    }).pipe(delay(200));
  }

  override batchUpdateHostConfigs(
    request: BatchUpdateHostConfigsRequest,
  ): Observable<BatchUpdateHostConfigsResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const {hostAdmins, defaultWifi, hostProperty} = request.change;
    const parsedWifi = defaultWifi
      ? this.parseHostWifiTarget(defaultWifi)
      : undefined;
    if (parsedWifi instanceof Error) return throwError(() => parsedWifi);
    const parsedProperty = hostProperty
      ? parseHostPropertyChange(hostProperty)
      : undefined;
    if (parsedProperty instanceof Error) {
      return throwError(() => parsedProperty);
    }
    const {writable, blockedGroups} = this.partitionFakeHosts(
      request.hostNames,
    );
    const failures: BatchHostConfigFailure[] = [];
    for (const group of blockedGroups) {
      for (const hostName of group.hostNames ?? []) {
        failures.push({
          hostName,
          error: {code: 'UNKNOWN', message: 'Host not found'},
          retryable: false,
        });
      }
    }
    const targets: DeviceTarget[] = [];
    let updatedCount = 0;
    for (const scenario of writable) {
      const hostName = scenario.hostName;
      const hc =
        scenario.hostConfigResult.hostConfig ?? normalizeHostConfig(null);
      if (hostAdmins) {
        const {diff, nextOwners} = this.diffFakeHostAdmins(
          hc.permissions.hostAdmins,
          hc.deviceConfig?.permissions?.executors ?? [],
          hostAdmins,
          hc.deviceConfigMode === 'SHARED',
        );
        if (!diff) {
          updatedCount++;
          continue;
        }
        const ackError = checkFakeAcknowledgments(
          diff,
          request.acknowledgesAccessLoss,
          request.acknowledgesPublicAccess,
        );
        if (ackError) {
          failures.push({hostName, error: ackError, retryable: false});
          continue;
        }
        hc.permissions.hostAdmins = nextOwners;
        // Both fields represent default_device_config.owner on the backend.
        hc.deviceConfig = {
          ...hc.deviceConfig,
          permissions: {
            ...hc.deviceConfig?.permissions,
            owners: [...nextOwners],
          },
        };
      } else if (parsedWifi) {
        if (!this.diffFakeWifi(hc.deviceConfig?.wifi, parsedWifi)) {
          updatedCount++;
          continue;
        }
        hc.deviceConfig = {
          ...hc.deviceConfig,
          wifi: toFakeWifiConfig(parsedWifi),
        };
        if (hc.deviceConfigMode === 'PER_DEVICE') {
          targets.push(
            ...this.getHostDevices(hostName).map((d) => ({
              deviceId: d.id,
              hostName,
            })),
          );
        }
      } else if (parsedProperty) {
        const {key, values} = parsedProperty;
        const cur = extractHostPropertyValues(hc, key);
        if (valueSetKey(cur) === valueSetKey(values)) {
          updatedCount++;
          continue;
        }
        hc.hostProperties = [
          ...hc.hostProperties.filter((p) => p.key !== key),
          ...values.map((value) => ({key, value})),
        ];
      }
      scenario.hostConfigResult.hostConfig = hc;
      updatedCount++;
    }
    return of({
      updatedCount,
      failures,
      perDeviceWifiTargets: targets.slice(0, 1000),
      perDeviceWifiDeviceCount: targets.length,
    }).pipe(delay(200));
  }

  override getHostDefaultDeviceConfigDrift(
    request: GetHostDefaultDeviceConfigDriftRequest,
  ): Observable<GetHostDefaultDeviceConfigDriftResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const scenario = this.mockHostScenarios.find(
      (s) => s.hostName === request.hostName,
    );
    if (!scenario) return this.missingHost(request.hostName);
    const deviceCount = this.getHostDevices(request.hostName).length;
    const cfg = scenario.hostConfigResult.hostConfig?.deviceConfig;
    const keys: HostDefaultConfigItemKey[] = request.items?.length
      ? request.items
      : [
          {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_FAIL'},
          {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_TEST'},
        ];
    const items: HostDefaultConfigItemDrift[] = keys.map((item) => ({
      item,
      defaultValues: this.readDefaultItemValues(cfg, item),
      differingDeviceCount: 0,
      alreadyMatchesCount: deviceCount,
      ...(request.includeGroups ? {groups: [], blockedGroups: []} : {}),
    }));
    return of({
      deviceCount,
      volatileIdDeviceCount: 0,
      differingDeviceCount: 0,
      items,
    }).pipe(delay(200));
  }

  override applyHostDefaultDeviceConfig(
    request: ApplyHostDefaultDeviceConfigRequest,
  ): Observable<ApplyHostDefaultDeviceConfigResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const hostScenario = this.mockHostScenarios.find(
      (s) => s.hostName === request.hostName,
    );
    if (!hostScenario) {
      return this.missingHost(request.hostName);
    }
    const hostConfig = hostScenario.hostConfigResult.hostConfig;
    const defaultConfig = hostConfig?.deviceConfig;
    const isSharedHost = hostConfig?.deviceConfigMode === 'SHARED';
    const itemCounts = request.applies.map(() => 0);
    const applyIndicesByDevice = new Map<string, number[]>();
    for (const [i, apply] of request.applies.entries()) {
      for (const deviceId of new Set(apply.deviceIds)) {
        const indices = applyIndicesByDevice.get(deviceId) ?? [];
        indices.push(i);
        applyIndicesByDevice.set(deviceId, indices);
      }
    }
    const allTargets: DeviceTarget[] = Array.from(
      applyIndicesByDevice.keys(),
      (deviceId) => ({deviceId, hostName: request.hostName}),
    );
    // Partition once up front so host-managed mock devices on PER_DEVICE hosts
    // stay updatable and an acknowledged OWNERS update does not block later
    // items for the same device in the same request.
    const {writable, blockedGroups} = this.partitionFakeDevices(
      allTargets,
      /* ignoreHostManaged= */ true,
      /* requireHostMatch= */ true,
    );
    const failures: BatchDeviceConfigFailure[] = [];
    for (const group of blockedGroups) {
      const reason: ConfigBlockedReason =
        isSharedHost && group.reason === 'CONFIG_BLOCKED_REASON_NO_PERMISSION'
          ? 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG'
          : group.reason;
      for (const device of group.devices) {
        failures.push({
          device,
          error: blockedDeviceError(reason),
          retryable: false,
        });
      }
    }
    let updatedCount = 0;
    for (const {target, scenario} of writable) {
      if (isSharedHost) {
        failures.push({
          device: target,
          error: blockedDeviceError('CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG'),
          retryable: false,
        });
        continue;
      }
      if (scenario.configUpdateError) {
        failures.push({
          device: target,
          error: deepCopy(scenario.configUpdateError),
          retryable: false,
        });
        continue;
      }
      const draftScenario: MockDeviceScenario = scenario.config
        ? {...scenario, config: deepCopy(scenario.config)}
        : scenario;
      const eligibleIndices: number[] = [];
      let partialError: UpdateError | undefined;
      let aborted = false;
      for (const index of applyIndicesByDevice.get(target.deviceId) ?? []) {
        const error = this.applyDefaultItemToScenario(
          draftScenario,
          defaultConfig,
          request.applies[index].item,
          request.acknowledgesAccessLoss,
          request.acknowledgesPublicAccess,
        );
        if (
          error?.code === 'SELF_LOCKOUT_DETECTED' ||
          error?.code === 'PUBLIC_ACCESS_DETECTED'
        ) {
          failures.push({device: target, error, retryable: false});
          aborted = true;
          break;
        }
        if (error) {
          partialError ??= error;
        } else {
          eligibleIndices.push(index);
        }
      }
      if (aborted) continue;
      if (eligibleIndices.length > 0) {
        if (scenario.config) {
          scenario.config = draftScenario.config;
        }
        updatedCount++;
        for (const index of eligibleIndices) {
          itemCounts[index]++;
        }
      }
      if (partialError) {
        failures.push({device: target, error: partialError, retryable: false});
      }
    }
    const itemResults: HostDefaultConfigItemApplyResult[] = request.applies.map(
      (apply, i) => ({item: apply.item, updatedCount: itemCounts[i]}),
    );
    return of({updatedCount, itemResults, failures}).pipe(delay(200));
  }

  override switchHostToPerDeviceConfig(
    request: SwitchHostToPerDeviceConfigRequest,
  ): Observable<SwitchHostToPerDeviceConfigResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const hostIndex = this.mockHostScenarios.findIndex(
      (s) => s.hostName === request.hostName,
    );
    if (hostIndex === -1) return this.missingHost(request.hostName);
    const scenario = this.mockHostScenarios[hostIndex];
    const hostConfig = scenario.hostConfigResult.hostConfig;
    if (!hostConfig || hostConfig.deviceConfigMode !== 'SHARED') {
      return of({
        switched: !request.validateOnly,
        deviceCount: 0,
        volatileIdDeviceCount: 0,
        copyTargetCount: 0,
        copiedDeviceCount: 0,
        ownedByOthersGroups: [],
        failures: [],
        hostUpdateFailed: false,
      }).pipe(delay(200));
    }
    const devices = this.getHostDevices(request.hostName);
    const {writable, blockedGroups} = this.partitionFakeDevices(
      devices.map((d) => ({deviceId: d.id, hostName: request.hostName})),
      true,
    );
    if (!request.validateOnly) {
      const copied = hostConfig.deviceConfig ?? null;
      const writableSet = new Set(writable.map((entry) => entry.scenario));
      for (const device of devices) {
        const idx = this.mockDeviceScenarios.indexOf(device);
        if (idx !== -1) {
          this.mockDeviceScenarios[idx] = {
            ...device,
            ...(writableSet.has(device) ? {config: deepCopy(copied)} : {}),
            isHostManaged: false,
          };
        }
      }
      hostConfig.deviceConfigMode = 'PER_DEVICE';
      this.mockHostScenarios[hostIndex] = {
        ...scenario,
        defaultDeviceConfig: deepCopy(copied),
      };
    }
    return of({
      switched: !request.validateOnly,
      deviceCount: devices.length,
      volatileIdDeviceCount: 0,
      copyTargetCount: writable.length,
      copiedDeviceCount: request.validateOnly ? 0 : writable.length,
      ownedByOthersGroups: blockedGroups.filter(
        (g) => g.reason === 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
      ),
      failures: [],
      hostUpdateFailed: false,
    }).pipe(delay(200));
  }

  private missingHost(hostName: string): Observable<never> {
    return throwError(
      () => new Error(`Host '${hostName}' not found in mock data.`),
    );
  }

  private getHostDevices(hostName: string): MockDeviceScenario[] {
    return this.mockDeviceScenarios.filter(
      (s) => s.overview?.host?.name === hostName,
    );
  }

  private groupFakeWifi(
    entries: ReadonlyArray<{
      wifi?: WifiConfig;
      device?: DeviceTarget;
      hostName?: string;
    }>,
  ): BatchWifiGroup[] {
    const byKey = new Map<string, BatchWifiGroup>();
    for (const {wifi, device, hostName} of entries) {
      const {ssid, psk, scanSsid} = normalizeFakeWifi(wifi);
      const k = hostWifiKey({ssid, psk, scanSsid});
      const g = byKey.get(k) ?? {ssid, scanSsid, hasPsk: Boolean(psk), psk};
      if (device) {
        g.devices = [...(g.devices ?? []), device];
        g.hostCount = countFakeHosts(g.devices);
      }
      if (hostName) g.hostNames = [...(g.hostNames ?? []), hostName];
      byKey.set(k, g);
    }
    const size = (g: BatchWifiGroup) =>
      (g.devices?.length ?? 0) + (g.hostNames?.length ?? 0);
    return [...byKey.values()].sort(
      (a, b) => Number(!a.ssid) - Number(!b.ssid) || size(b) - size(a),
    );
  }

  private partitionFakeDevices(
    targets: readonly DeviceTarget[],
    ignoreHostManaged = false,
    requireHostMatch = false,
  ) {
    const writable: Array<{
      target: DeviceTarget;
      scenario: MockDeviceScenario;
    }> = [];
    const blocked = new Map<
      string,
      ConfigBlockedGroup & {devices: DeviceTarget[]}
    >();
    const addBlocked = (group: ConfigBlockedGroup, target: DeviceTarget) => {
      const k = JSON.stringify(group);
      const g = blocked.get(k) ?? {...group, devices: []};
      g.devices.push(target);
      blocked.set(k, g);
    };
    const seen = new Set<string>();
    for (const target of targets) {
      const host = target.hostName?.trim();
      const targetKey = JSON.stringify([target.deviceId, host ?? '']);
      if (seen.has(targetKey)) continue;
      seen.add(targetKey);
      const normalizedTarget: DeviceTarget = host
        ? {deviceId: target.deviceId, hostName: host}
        : {deviceId: target.deviceId};
      const scenario = this.findDeviceScenario(
        normalizedTarget,
        requireHostMatch,
      );
      const realOwners = normalizeValues(
        scenario?.config?.permissions?.owners ?? [],
      ).filter((owner) => owner !== PLACEHOLDER_OWNER);
      if (!scenario) {
        addBlocked(
          {reason: 'CONFIG_BLOCKED_REASON_NOT_REPORTED'},
          normalizedTarget,
        );
      } else if (!ignoreHostManaged && scenario.isHostManaged) {
        addBlocked(
          {
            reason: 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
            managingHostName: scenario.overview?.host?.name,
          },
          normalizedTarget,
        );
      } else if (realOwners.length > 0 && !realOwners.includes(CURRENT_USER)) {
        addBlocked(
          {
            reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
            contacts: [...realOwners].sort(),
          },
          normalizedTarget,
        );
      } else {
        writable.push({target: normalizedTarget, scenario});
      }
    }
    return {writable, blockedGroups: [...blocked.values()]};
  }

  private partitionFakeHosts(hostNames: readonly string[]) {
    const writable: MockHostScenario[] = [];
    const missing: string[] = [];
    const hostSummaries: BatchHostSummary[] = [];
    const seen = new Set<string>();
    for (const rawHostName of hostNames) {
      const hostName = rawHostName.trim();
      if (seen.has(hostName)) continue;
      seen.add(hostName);
      const s = this.mockHostScenarios.find((h) => h.hostName === hostName);
      if (!s) {
        missing.push(hostName);
        continue;
      }
      writable.push(s);
      hostSummaries.push({
        hostName,
        sharedDeviceConfig:
          s.hostConfigResult.hostConfig?.deviceConfigMode === 'SHARED',
        deviceCount: this.getHostDevices(hostName).length,
      });
    }
    const blockedGroups: ConfigBlockedGroup[] = missing.length
      ? [{reason: 'CONFIG_BLOCKED_REASON_NOT_REPORTED', hostNames: missing}]
      : [];
    return {writable, blockedGroups, hostSummaries};
  }

  private diffFakeHostAdmins(
    beforeOwners: readonly string[],
    beforeExecutors: readonly string[],
    change: BatchPrincipalChange,
    sharedDeviceConfig: boolean,
  ): {diff?: BatchConfigChangeGroup; nextOwners: string[]} {
    const pair = applyOwnerChange(beforeOwners, beforeExecutors, change);
    const diff = this.diffFakePrincipals(
      beforeOwners,
      change,
      true,
      beforeExecutors,
    );
    if (!diff) return {nextOwners: pair.owners};
    // Only default_device_config.owner is in the host update mask, so existing
    // default executors remain stored and drive shared-mode access checks.
    const publicAccessChange = sharedDeviceConfig
      ? computeDevicePublicAccessChange(
          beforeOwners,
          beforeExecutors,
          pair.owners,
          beforeExecutors,
        )
      : computeHostPublicAccessChange(beforeOwners, pair.owners);
    return {diff: {...diff, publicAccessChange}, nextOwners: pair.owners};
  }

  private diffFakePrincipals(
    current: readonly string[],
    change: BatchPrincipalChange,
    controlsAccess: boolean,
    companion: readonly string[],
  ): BatchConfigChangeGroup | undefined {
    const prev = normalizeValues(current);
    const nextPair = controlsAccess
      ? applyOwnerChange(prev, companion, change)
      : undefined;
    const next = nextPair
      ? nextPair.owners
      : applyExecutorChange(prev, change);
    // Omit the default executor placeholder while keeping the default owner
    // placeholder so unclaimed owners format distinctly in diffs.
    const beforeDiff = dropDefaultExecutor(prev);
    const afterDiff = dropDefaultExecutor(next);
    if (this.sameValueSet(beforeDiff, afterDiff)) return undefined;
    const publicAccessChange = nextPair
      ? computeDevicePublicAccessChange(
          prev,
          companion,
          nextPair.owners,
          nextPair.executors,
        )
      : computeDevicePublicAccessChange(companion, prev, companion, next);
    return {
      ...this.diffValues(beforeDiff, afterDiff),
      removesCallerAccess:
        controlsAccess &&
        hasRealPrincipal(next) &&
        (isOwnerEmptyOrDefault(prev) || prev.includes(CURRENT_USER)) &&
        !next.includes(CURRENT_USER),
      publicAccessChange,
    };
  }

  private diffFakeWifi(
    current: WifiConfig | undefined,
    next: DeviceWifi,
  ): BatchConfigChangeGroup | undefined {
    const cur = normalizeFakeWifi(current);
    return hostWifiKey(cur) === hostWifiKey(next)
      ? undefined
      : describeHostWifiChange(cur, next);
  }

  private computeFakeDeviceDiff(
    scenario: MockDeviceScenario,
    change: PreviewBatchDeviceConfigUpdateRequest['change'],
    parsedWifi?: DeviceWifi,
  ): BatchConfigChangeGroup | undefined {
    if (change.owners) {
      return this.diffFakePrincipals(
        scenario.config?.permissions?.owners ?? [],
        change.owners,
        true,
        scenario.config?.permissions?.executors ?? [],
      );
    }
    if (change.executors) {
      return this.diffFakePrincipals(
        scenario.config?.permissions?.executors ?? [],
        change.executors,
        false,
        scenario.config?.permissions?.owners ?? [],
      );
    }
    if (parsedWifi) {
      return this.diffFakeWifi(scenario.config?.wifi, parsedWifi);
    }
    if (!change.rebootLimits) return undefined;
    const curFail = scenario.config?.settings?.maxConsecutiveFail ?? 5;
    const curTest = scenario.config?.settings?.maxConsecutiveTest ?? 10000;
    const nextFail = change.rebootLimits.maxConsecutiveFail ?? curFail;
    const nextTest = change.rebootLimits.maxConsecutiveTest ?? curTest;
    if (curFail === nextFail && curTest === nextTest) return undefined;
    return {
      keptValues: [],
      removedValues: [`${curFail}`, `${curTest}`],
      addedValues: [`${nextFail}`, `${nextTest}`],
    };
  }

  private readDefaultItemValues(
    config: DeviceConfig | undefined,
    item: HostDefaultConfigItemKey,
  ): string[] {
    switch (item.kind) {
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS':
        return [...(config?.permissions?.owners ?? [])];
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS':
        return [...(config?.permissions?.executors ?? [])];
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_WIFI': {
        const ssid = normalizeFakeWifi(config?.wifi).ssid;
        return ssid ? [ssid] : [];
      }
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_FAIL':
        return [String(config?.settings?.maxConsecutiveFail ?? 5)];
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_TEST':
        return [String(config?.settings?.maxConsecutiveTest ?? 10000)];
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_DIMENSION': {
        const list =
          item.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED
            ? (config?.dimensions?.required ?? [])
            : (config?.dimensions?.supported ?? []);
        return list
          .filter((d) => d.name === item.dimensionName)
          .map((d) => d.value);
      }
      default:
        return [];
    }
  }

  /**
   * Applies one default device config item to a device scenario. Unstored
   * devices (`scenario.config` is null) already follow the host's default
   * device config, so writes are skipped while eligible items still succeed and
   * count toward updated totals.
   */
  private applyDefaultItemToScenario(
    scenario: MockDeviceScenario,
    defaultConfig: DeviceConfig | undefined,
    item: HostDefaultConfigItemKey,
    acknowledgesAccessLoss = false,
    acknowledgesPublicAccess = false,
  ): UpdateError | undefined {
    switch (item.kind) {
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS': {
        const owners = normalizeValues(
          defaultConfig?.permissions?.owners ?? [],
        ).filter((principal) => !isPlaceholderPrincipal(principal));
        if (owners.length === 0) {
          return {
            code: 'VALIDATION_ERROR',
            message: 'This host has no saved default value for owners.',
          };
        }
        if (scenario.config) {
          const curOwners = scenario.config.permissions?.owners ?? [];
          const curExecutors = scenario.config.permissions?.executors ?? [];
          const change: BatchPrincipalChange = {
            replaceAll: {principals: owners},
          };
          const diff = this.diffFakePrincipals(
            curOwners,
            change,
            true,
            curExecutors,
          );
          if (diff) {
            const ackError = checkFakeAcknowledgments(
              diff,
              acknowledgesAccessLoss,
              acknowledgesPublicAccess,
            );
            if (ackError) return ackError;
            const nextPair = applyOwnerChange(curOwners, curExecutors, change);
            scenario.config.permissions = {
              ...scenario.config.permissions,
              owners: nextPair.owners,
              executors: nextPair.executors,
            };
          }
        }
        return undefined;
      }
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS': {
        const executors = normalizeValues(
          defaultConfig?.permissions?.executors ?? [],
        ).filter((principal) => !isPlaceholderPrincipal(principal));
        if (executors.length === 0) {
          return {
            code: 'VALIDATION_ERROR',
            message: 'This host has no saved default value for executors.',
          };
        }
        if (scenario.config) {
          scenario.config.permissions = {
            ...scenario.config.permissions,
            executors,
          };
        }
        return undefined;
      }
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_WIFI': {
        const wifi = defaultConfig?.wifi;
        if (!wifi || wifi.type === 'none' || !wifi.ssid.trim()) {
          return {
            code: 'VALIDATION_ERROR',
            message: 'This host has no saved default value for Wi-Fi.',
          };
        }
        if (scenario.config) {
          scenario.config.wifi = deepCopy(wifi);
        }
        return undefined;
      }
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_FAIL':
        if (scenario.config) {
          scenario.config.settings = {
            ...scenario.config.settings,
            maxConsecutiveFail:
              defaultConfig?.settings?.maxConsecutiveFail ?? 5,
          };
        }
        return undefined;
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_TEST':
        if (scenario.config) {
          scenario.config.settings = {
            ...scenario.config.settings,
            maxConsecutiveTest:
              defaultConfig?.settings?.maxConsecutiveTest ?? 10000,
          };
        }
        return undefined;
      case 'HOST_DEFAULT_CONFIG_ITEM_KIND_DIMENSION': {
        const name = item.dimensionName?.trim() ?? '';
        const list = item.dimensionList;
        if (
          !name ||
          (list !== DimensionList.DIMENSION_LIST_SUPPORTED &&
            list !== DimensionList.DIMENSION_LIST_REQUIRED)
        ) {
          return {
            code: 'VALIDATION_ERROR',
            message: 'Dimension name and list are required.',
          };
        }
        if (scenario.config) {
          this.setScenarioDimensionValues(
            scenario,
            name,
            list,
            this.readDefaultItemValues(defaultConfig, {
              ...item,
              dimensionName: name,
            }),
          );
        }
        return undefined;
      }
      default:
        return {
          code: 'VALIDATION_ERROR',
          message: 'Unsupported default config item kind.',
        };
    }
  }

  // ===== Device Config Template Methods (ATS only) =====

  override getDeviceConfigTemplate(): Observable<GetDeviceConfigTemplateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const dimensions = this.buildTemplateDimensionsWithCounts(
      this.mockTemplateDimensions,
    );
    return of<GetDeviceConfigTemplateResponse>({
      deviceConfigTemplate: {dimensions},
      curatedDimensions: this.getCuratedDimensions(),
      candidateKeys: this.collectCandidateDimensionKeys(),
      blockedDimensionNames: this.getBlockedDimensionNames(),
      deviceCount: this.labDeviceScenarios.length,
    }).pipe(delay(200));
  }

  override updateDeviceConfigTemplate(
    request: UpdateDeviceConfigTemplateRequest,
  ): Observable<UpdateDeviceConfigTemplateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const nextRaw = request.dimensions
      .filter((d) => d.name && d.values.length > 0)
      .map((d) => ({
        name: d.name,
        dimensionList: d.dimensionList,
        values: [...d.values],
      }));

    const changes = this.diffTemplateDimensions(
      this.mockTemplateDimensions,
      nextRaw,
    );
    this.mockTemplateDimensions = nextRaw;

    const dimensions = this.buildTemplateDimensionsWithCounts(
      this.mockTemplateDimensions,
    );
    const changeDifferingDeviceCount = this.countDevicesDifferingOnChanges(
      changes.map(
        ({name, dimensionList, keptValues = [], addedValues = []}) => ({
          name,
          dimensionList,
          values: [...keptValues, ...addedValues],
        }),
      ),
    );

    return of<UpdateDeviceConfigTemplateResponse>({
      deviceConfigTemplate: {dimensions},
      changes,
      changeDifferingDeviceCount,
    }).pipe(delay(200));
  }

  override getDeviceConfigTemplateDrift(
    request: GetDeviceConfigTemplateDriftRequest,
  ): Observable<GetDeviceConfigTemplateDriftResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    return of<GetDeviceConfigTemplateDriftResponse>({
      drifts: request.dimensions.map(({name, dimensionList}) =>
        this.getTemplateDimensionDrift(name, dimensionList),
      ),
    }).pipe(delay(200));
  }

  /** Returns the lab devices that differ from one template dimension. */
  private getTemplateDimensionDrift(
    name: string,
    dimensionList: DimensionList,
  ): TemplateDimensionDrift {
    const templateValues =
      this.mockTemplateDimensions.find(
        (d) => d.name === name && d.dimensionList === dimensionList,
      )?.values ?? [];

    const groupsByKey = new Map<string, TemplateDriftGroup>();
    let alreadyMatchesCount = 0;

    for (const scenario of this.labDeviceScenarios) {
      const hostName = scenario.overview.host.name;
      const currentValues = this.getScenarioDimensionValues(
        scenario,
        name,
        dimensionList,
      );
      if (this.sameValueSet(currentValues, templateValues)) {
        alreadyMatchesCount++;
        continue;
      }
      const groupKey = [...new Set(currentValues)].sort().join('\u0000');
      const group = groupsByKey.get(groupKey) ?? {
        ...this.diffValues(currentValues, templateValues),
        hostCount: 0,
        devices: [],
      };
      group.devices = [
        ...(group.devices ?? []),
        {deviceId: scenario.id, hostName},
      ];
      group.hostCount = new Set(group.devices.map((d) => d.hostName)).size;
      groupsByKey.set(groupKey, group);
    }

    return {
      name,
      dimensionList,
      templateValues: [...templateValues],
      groups: [...groupsByKey.values()].sort(
        (a, b) => (b.devices?.length ?? 0) - (a.devices?.length ?? 0),
      ),
      alreadyMatchesCount,
    };
  }

  /**
   * Splits values into the ones the next values keep, remove and add. Values
   * are compared case-sensitively, like the backend does.
   */
  private diffValues(
    previous: readonly string[],
    next: readonly string[],
  ): {keptValues: string[]; removedValues: string[]; addedValues: string[]} {
    return {
      keptValues: previous.filter((value) => next.includes(value)),
      removedValues: previous.filter((value) => !next.includes(value)),
      addedValues: next.filter((value) => !previous.includes(value)),
    };
  }

  override applyDeviceConfigTemplate(
    request: ApplyDeviceConfigTemplateRequest,
  ): Observable<ApplyDeviceConfigTemplateResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const resolvedAll = this.resolveBatchDeviceTargets(
      request.applies.flatMap((apply) => apply.devices),
    );
    if (resolvedAll instanceof Error) return throwError(() => resolvedAll);
    const resolvedById = new Map(
      resolvedAll.map((target) => [target.deviceId, target]),
    );

    const results = request.applies.map(
      (apply): TemplateDimensionApplyResult => {
        const updatedDeviceIds: string[] = [];
        const errors: Record<string, UpdateError> = {};
        const failures: BatchDimensionFailure[] = [];
        const seenIds = new Set<string>();
        for (const target of apply.devices) {
          if (seenIds.has(target.deviceId)) continue;
          seenIds.add(target.deviceId);
          const canonical = resolvedById.get(target.deviceId)!;
          const scenario = this.findDeviceScenario(canonical, true);
          if (!scenario) {
            const error: UpdateError = {
              code: 'VALIDATION_ERROR',
              message: `Device not found: ${canonical.deviceId}`,
            };
            errors[canonical.deviceId] = error;
            failures.push({device: canonical, error});
            continue;
          }
          if (scenario.configUpdateError) {
            const error = deepCopy(scenario.configUpdateError);
            errors[canonical.deviceId] = error;
            failures.push({device: canonical, error});
            continue;
          }
          this.setScenarioDimensionValues(
            scenario,
            apply.name,
            apply.dimensionList,
            apply.values,
          );
          updatedDeviceIds.push(canonical.deviceId);
        }
        return {
          name: apply.name,
          dimensionList: apply.dimensionList,
          updatedDeviceIds,
          errors,
          updatedCount: updatedDeviceIds.length,
          failures,
        };
      },
    );

    return of<ApplyDeviceConfigTemplateResponse>({results}).pipe(delay(200));
  }

  /** Fails a fake RPC; see fake_failure_rate.ts for how to make RPCs fail. */
  private failRpc(): Observable<never> {
    return timer(200).pipe(
      switchMap(() =>
        throwError(() => new Error('Simulated failure of the fake backend.')),
      ),
    );
  }

  // ===== Single Device Dimensions Methods (ATS only) =====

  override getDeviceDimensionConfig(
    request: GetDeviceDimensionConfigRequest,
  ): Observable<GetDeviceDimensionConfigResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const scenario = this.findDeviceScenario(request);
    if (!scenario) {
      return timer(200).pipe(
        switchMap(() =>
          throwError(() => new Error(`Device ${request.deviceId} not found.`)),
        ),
      );
    }
    return of<GetDeviceDimensionConfigResponse>({
      deviceId: scenario.id,
      hostName: scenario.overview?.host?.name,
      dimensions: this.getConfiguredDimensions(scenario),
      curatedDimensions: this.getCuratedDimensions(),
      candidateKeys: this.collectCandidateDimensionKeys(),
      blockedDimensionNames: this.getBlockedDimensionNames(),
    }).pipe(delay(200));
  }

  override updateDeviceDimensionConfig(
    request: UpdateDeviceDimensionConfigRequest,
  ): Observable<UpdateDeviceDimensionConfigResponse> {
    if (shouldSimulateFailure()) return this.failRpc();
    const scenario = this.findDeviceScenario(request);
    if (!scenario) {
      return timer(200).pipe(
        switchMap(() =>
          throwError(() => new Error(`Device ${request.deviceId} not found.`)),
        ),
      );
    }
    const updateError = scenario.configUpdateError;
    if (updateError) {
      return timer(400).pipe(
        switchMap(() => throwError(() => new Error(updateError.message))),
      );
    }
    const toPairs = (dimensionList: DimensionList) =>
      request.dimensions
        .filter((dimension) => dimension.dimensionList === dimensionList)
        .flatMap(({name, values}) => values.map((value) => ({name, value})));
    scenario.config = {
      ...(scenario.config ?? {}),
      dimensions: {
        supported: toPairs(DimensionList.DIMENSION_LIST_SUPPORTED),
        required: toPairs(DimensionList.DIMENSION_LIST_REQUIRED),
      },
    } as DeviceConfig;
    return of<UpdateDeviceDimensionConfigResponse>({
      dimensions: this.getConfiguredDimensions(scenario),
    }).pipe(delay(400));
  }

  /**
   * Returns the value-sets that the devices of the config lab other than the
   * target device use for a dimension, most used first.
   */
  private getLabValueSuggestions({
    dimensionName,
    dimensionList,
    targetDeviceId,
  }: GetDimensionValueSuggestionsRequest): CandidateDimensionValue[] {
    const candidates = new Map<string, CandidateDimensionValue>();
    for (const scenario of this.labDeviceScenarios) {
      const values = this.getScenarioDimensionValues(
        scenario,
        dimensionName,
        dimensionList,
      );
      if (values.length === 0) continue;
      const key = [...values].sort().join('\u0000');
      const candidate = candidates.get(key) ?? {
        values,
        deviceCount: 0,
        usedOnOtherDevicesCount: 0,
      };
      candidates.set(key, {
        ...candidate,
        deviceCount: candidate.deviceCount + 1,
        usedOnOtherDevicesCount:
          (candidate.usedOnOtherDevicesCount ?? 0) +
          (scenario.id === targetDeviceId ? 0 : 1),
      });
    }
    return [...candidates.values()]
      .filter((candidate) => candidate.usedOnOtherDevicesCount)
      .sort(
        (first, second) =>
          (second.usedOnOtherDevicesCount ?? 0) -
          (first.usedOnOtherDevicesCount ?? 0),
      );
  }

  /** Returns the configured dimensions of a device, grouped by key. */
  private getConfiguredDimensions(
    scenario: MockDeviceScenario,
  ): ConfiguredDimension[] {
    const lists: Array<
      [DimensionList, ReadonlyArray<{name: string; value: string}>]
    > = [
      [
        DimensionList.DIMENSION_LIST_SUPPORTED,
        scenario.config?.dimensions?.supported ?? [],
      ],
      [
        DimensionList.DIMENSION_LIST_REQUIRED,
        scenario.config?.dimensions?.required ?? [],
      ],
    ];
    return lists.flatMap(([dimensionList, pairs]) =>
      Array.from(new Set(pairs.map((pair) => pair.name)), (name) => ({
        name,
        dimensionList,
        values: pairs
          .filter((pair) => pair.name === name)
          .map((pair) => pair.value),
      })),
    );
  }

  private getCuratedDimensions(): ConfigurableDimension[] {
    return [
      {
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        description:
          'Recovery action between tests, such as wipe or test_harness',
      },
      {
        dimensionName: 'skip_suw_app',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        description:
          'Setup wizard packages disabled on the device during preparation',
      },
      {
        dimensionName: 'pool',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        description: 'Restricts the device to jobs that request this pool',
      },
      {
        dimensionName: 'persist_test_harness',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        description:
          'Only accepts jobs that keep persistent test harness mode off (value must be false)',
      },
    ];
  }

  private getBlockedDimensionNames(): string[] {
    return [...FakeConfigService.BLOCKED_DIMENSION_NAMES];
  }

  private getScenarioDimensionValues(
    scenario: MockDeviceScenario,
    name: string,
    dimensionList: DimensionList,
  ): string[] {
    const list =
      dimensionList === DimensionList.DIMENSION_LIST_REQUIRED
        ? (scenario.config?.dimensions?.required ?? [])
        : (scenario.config?.dimensions?.supported ?? []);
    return list.filter((d) => d.name === name).map((d) => d.value);
  }

  private sameValueSet(a: readonly string[], b: readonly string[]): boolean {
    return valueSetKey(normalizeValues(a)) === valueSetKey(normalizeValues(b));
  }

  private buildTemplateDimensionsWithCounts(
    dims: readonly TemplateDimension[],
  ): TemplateDimension[] {
    return dims.map((d) => {
      let differingDeviceCount = 0;
      for (const scenario of this.labDeviceScenarios) {
        const cur = this.getScenarioDimensionValues(
          scenario,
          d.name,
          d.dimensionList,
        );
        if (!this.sameValueSet(cur, d.values)) {
          differingDeviceCount++;
        }
      }
      return {
        name: d.name,
        dimensionList: d.dimensionList,
        values: [...d.values],
        differingDeviceCount,
      };
    });
  }

  /**
   * Counts the lab devices whose values differ from the given template values
   * on at least one of the dimensions.
   */
  private countDevicesDifferingOnChanges(
    changes: ReadonlyArray<
      Pick<TemplateDimension, 'name' | 'dimensionList' | 'values'>
    >,
  ): number {
    if (changes.length === 0) return 0;
    let count = 0;
    for (const scenario of this.labDeviceScenarios) {
      const differs = changes.some(
        (ch) =>
          !this.sameValueSet(
            this.getScenarioDimensionValues(
              scenario,
              ch.name,
              ch.dimensionList,
            ),
            ch.values,
          ),
      );
      if (differs) count++;
    }
    return count;
  }

  private diffTemplateDimensions(
    prev: readonly TemplateDimension[],
    next: readonly TemplateDimension[],
  ): TemplateDimensionChange[] {
    const changes: TemplateDimensionChange[] = [];
    const seen = new Set<string>();
    for (const d of next) {
      const key = `${d.dimensionList}::${d.name}`;
      seen.add(key);
      const old = prev.find(
        (p) => p.name === d.name && p.dimensionList === d.dimensionList,
      );
      if (!old || !this.sameValueSet(old.values, d.values)) {
        changes.push({
          name: d.name,
          dimensionList: d.dimensionList,
          ...this.diffValues(old?.values ?? [], d.values),
          differingDeviceCount: this.countDevicesDifferingOnChanges([d]),
        });
      }
    }
    for (const old of prev) {
      const key = `${old.dimensionList}::${old.name}`;
      if (seen.has(key)) continue;
      changes.push({
        name: old.name,
        dimensionList: old.dimensionList,
        ...this.diffValues(old.values, []),
        differingDeviceCount: this.countDevicesDifferingOnChanges([
          {name: old.name, dimensionList: old.dimensionList, values: []},
        ]),
      });
    }
    return changes;
  }

  private collectCandidateDimensionKeys(): ConfigDimensionKey[] {
    const counts = new Map<string, ConfigDimensionKey>();
    for (const scenario of this.labDeviceScenarios) {
      const pairs: Array<[DimensionList, ReadonlyArray<{name: string}>]> = [
        [
          DimensionList.DIMENSION_LIST_SUPPORTED,
          scenario.config?.dimensions?.supported ?? [],
        ],
        [
          DimensionList.DIMENSION_LIST_REQUIRED,
          scenario.config?.dimensions?.required ?? [],
        ],
      ];
      for (const [list, items] of pairs) {
        const namesOnDevice = new Set(items.map((item) => item.name));
        for (const name of namesOnDevice) {
          const mapKey = `${list}::${name}`;
          const existing = counts.get(mapKey);
          if (existing) {
            existing.deviceCount = (existing.deviceCount ?? 0) + 1;
          } else {
            counts.set(mapKey, {
              dimensionName: name,
              dimensionList: list,
              deviceCount: 1,
            });
          }
        }
      }
    }
    return Array.from(counts.values()).sort(
      (a, b) => (b.deviceCount ?? 0) - (a.deviceCount ?? 0),
    );
  }
}
