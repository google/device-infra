import {Injectable} from '@angular/core';
import {Observable, of, throwError, timer} from 'rxjs';
import {delay, switchMap} from 'rxjs/operators';
import {
  ApplyDeviceConfigTemplateRequest,
  ApplyDeviceConfigTemplateResponse,
  BatchGetDeviceDimensionConfigsRequest,
  BatchGetDeviceDimensionConfigsResponse,
  BatchGetDeviceWifiConfigsRequest,
  BatchGetDeviceWifiConfigsResponse,
  BatchGetHostWifiConfigsRequest,
  BatchGetHostWifiConfigsResponse,
  BatchUpdateDeviceDimensionConfigsRequest,
  BatchUpdateDeviceDimensionConfigsResponse,
  BatchUpdateDeviceWifiConfigsRequest,
  BatchUpdateDeviceWifiConfigsResponse,
  BatchUpdateHostWifiConfigsRequest,
  BatchUpdateHostWifiConfigsResponse,
  CandidateDimensionValue,
  CandidateHostWifi,
  CandidateWifi,
  CheckDeviceConfigPermissionResult,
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
  GetBatchConfigOptionsRequest,
  GetBatchConfigOptionsResponse,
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
  PreviewBatchHostWifiConfigUpdateRequest,
  PreviewBatchHostWifiConfigUpdateResponse,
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
  CheckHostConfigPermissionResult,
  GetHostConfigResult,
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

    if (request.section === ConfigSection.ALL) {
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

    switch (request.section) {
      case ConfigSection.PERMISSIONS:
        // input `iam-error` to test error handling for the invalid user ID.
        if ((request.config.permissions?.owners || []).includes('iam-error')) {
          return throwError(() => ({
            error: {
              message:
                'Failed to update config of device 2A131FDH200MS1, please make sure the provided user IDs in owner/executor fields are correct, or try again later.',
            },
          })).pipe(delay(1000));
        }
        if (
          !(request.config.permissions?.owners || []).includes(CURRENT_USER) &&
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
        return of<UpdateDeviceConfigResult>({
          success: false,
          error: {
            code: 'VALIDATION_ERROR',
            message: 'Unknown config section',
          },
        }).pipe(delay(1000));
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
    const dimensions: ConfigurableDimension[] = [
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

    return of({
      enabled: true,
      dimensions,
      allowCustomDimensions: true,
    }).pipe(delay(200));
  }

  override getBatchConfigDimensionKeySuggestions(
    request: GetBatchConfigDimensionKeySuggestionsRequest,
  ): Observable<GetBatchConfigDimensionKeySuggestionsResponse> {
    const suggestions: DimensionKeySuggestion[] = [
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

    const blockedDimensionNames = [
      'model',
      'sdk_version',
      'battery_level',
      'device_form',
      'cpu_architecture',
      'hardware',
      'wifi',
      'sim_state',
      'oem_unlock',
      'host_name',
      'status',
      'run_target',
      'uuid',
      'id',
      'ip',
      'port',
      'driver',
      'type',
      'subdevice_dimensions',
    ];

    return of({
      suggestions,
      blockedDimensionNames,
    }).pipe(delay(200));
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

  override batchUpdateDeviceDimensionConfigs(
    request: BatchUpdateDeviceDimensionConfigsRequest,
  ): Observable<BatchUpdateDeviceDimensionConfigsResponse> {
    const targetVals = (request.target.valueList?.values || []).map((v) =>
      v.toLowerCase(),
    );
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

    const errors: Record<string, UpdateError> = {};
    if (
      targetVals.some((v) => v.includes('partial-error')) &&
      request.devices.length > 0
    ) {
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
          message: 'Device locked by system policy on host',
        };
      } else {
        errors[request.devices[0].deviceId] = {
          code: 'PERMISSION_DENIED',
          message: 'Device locked by system policy on host',
        };
      }
    }
    for (const target of request.devices) {
      const did = target.deviceId;
      if (errors[did]) continue;
      const scenario = this.findDeviceScenario(target);
      if (scenario?.configUpdateError) {
        errors[did] = deepCopy(scenario.configUpdateError);
        continue;
      }
      if (did.includes('fail') || did.includes('error')) {
        errors[did] = {
          code: 'VALIDATION_ERROR',
          message: 'Device offline or unreachable',
        };
      }
    }
    return of({errors}).pipe(delay(800));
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
  ): MockDeviceScenario | undefined {
    if (target.hostName) {
      const exactMatch = this.mockDeviceScenarios.find(
        (s) =>
          s.id === target.deviceId &&
          s.overview?.host?.name === target.hostName,
      );
      if (exactMatch) {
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
    const results = request.applies.map(
      (apply): TemplateDimensionApplyResult => {
        const updatedDeviceIds: string[] = [];
        const errors: Record<string, UpdateError> = {};
        for (const target of apply.devices) {
          const scenario = this.findDeviceScenario(target);
          if (!scenario) {
            errors[target.deviceId] = {
              code: 'UNKNOWN',
              message: 'Device not found',
            };
            continue;
          }
          if (scenario.configUpdateError) {
            errors[target.deviceId] = deepCopy(scenario.configUpdateError);
            continue;
          }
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
          const isRequired =
            apply.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED;
          const list = (isRequired ? dims.required : dims.supported) ?? [];
          const next = [
            ...list.filter((item) => item.name !== apply.name),
            ...apply.values.map((value) => ({name: apply.name, value})),
          ];
          if (isRequired) {
            dims.required = next;
          } else {
            dims.supported = next;
          }
          updatedDeviceIds.push(target.deviceId);
        }
        return {
          name: apply.name,
          dimensionList: apply.dimensionList,
          updatedDeviceIds,
          errors,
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
    return [
      'model',
      'sdk_version',
      'battery_level',
      'device_form',
      'cpu_architecture',
      'hardware',
      'wifi',
      'sim_state',
      'oem_unlock',
      'host_name',
      'status',
      'run_target',
      'uuid',
      'id',
      'ip',
      'port',
      'driver',
      'type',
      'subdevice_dimensions',
    ];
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
    const norm = (vals: readonly string[]) =>
      Array.from(new Set(vals.map((v) => v.trim()).filter(Boolean))).sort();
    const na = norm(a);
    const nb = norm(b);
    return na.length === nb.length && na.every((v, i) => v === nb[i]);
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
