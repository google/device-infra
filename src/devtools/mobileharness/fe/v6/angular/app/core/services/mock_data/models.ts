/**
 * @fileoverview Defines the interfaces for mock scenarios.
 */

import {DeviceError} from '../../models/common_models';
import {
  DeviceConfig,
  DeviceConfigUiStatus,
  UpdateError,
} from '../../models/device_config_models';
import {DeviceOverview, TestbedConfig} from '../../models/device_overview';
import {
  HealthinessStats,
  RecoveryTaskStats,
  TestResultStats,
} from '../../models/device_stats';
import {
  HostActions,
  ListTroubleshootScriptsResponse,
  PreflightLabServerReleaseResponse,
} from '../../models/host_action';
import {GetHostConfigResult} from '../../models/host_config_models';
import {DeviceSummary, HostOverview} from '../../models/host_overview';
import {JobActions, JobOverviewData} from '../../models/job_overview';
import {SessionDetail} from '../../models/session_overview';
import {
  TestActions,
  TestOverviewData,
  TimeBreakdown,
} from '../../models/test_overview';

/**
 * Common base interface for all mock scenarios.
 */
export interface BaseMockScenario {
  readonly scenarioName: string;
}

/**
 * Stands for the signed-in user in mock owners and executors. The mock
 * eligibility check replaces it with the caller's LDAP.
 */
export const MOCK_CALLER = 'user1';

/** Groups the mock caller is a member of. */
export const MOCK_CALLER_GROUPS: readonly string[] = ['group1', 'group2'];

/**
 * Owners or executors that let the caller run as themselves or as one of
 * their groups.
 */
export const MOCK_CALLER_IDENTITIES: readonly string[] = [
  MOCK_CALLER,
  ...MOCK_CALLER_GROUPS,
];

/**
 * Lab data the BFF reads to check remote control eligibility that a host's
 * device summary does not carry. A field left out takes its value from
 * `DEFAULT_MOCK_REMOTE_CONTROL_LAB_DATA`.
 *
 * Status, types, required dimensions and sub-devices come from the device
 * summary. A Device Detail scenario has no profile: its overview carries all
 * of this.
 */
export interface MockRemoteControlEligibilityProfile {
  /** Drivers of the device. Remote control needs `AcidRemoteDriver`. */
  readonly drivers?: readonly string[];
  /**
   * Supported dimensions of the device by name, such as `communication_type`
   * and `sdk_version`. Several values of one dimension are comma separated,
   * such as `USB,ADB`.
   */
  readonly dimensions?: Readonly<Record<string, string>>;
  /**
   * Owners of the device, then its executors. Use `MOCK_CALLER` for the
   * signed-in user. Empty means the device has neither.
   */
  readonly ownersAndExecutors?: readonly string[];
}

/**
 * Lab data of a mock host device that states none: an Android phone on ADB
 * that the caller may use as themselves or as one of their groups.
 */
export const DEFAULT_MOCK_REMOTE_CONTROL_LAB_DATA: Required<MockRemoteControlEligibilityProfile> =
  {
    drivers: ['AcidRemoteDriver'],
    dimensions: {'communication_type': 'ADB', 'sdk_version': '34'},
    ownersAndExecutors: MOCK_CALLER_IDENTITIES,
  };

/**
 * Defines the complete data set for a single mock device scenario.
 * This includes its overview data (for the device detail page) and its
 * configuration data (for the configuration modal).
 */
export interface MockDeviceScenario extends BaseMockScenario {
  readonly id: string;
  readonly overview: DeviceOverview;
  config: DeviceConfig | null;
  readonly isHostManaged?: boolean;
  readonly configUiStatus?: Partial<DeviceConfigUiStatus>;
  readonly configUpdateError?: UpdateError;
  readonly isQuarantined: boolean;
  readonly quarantineExpiry?: string;
  readonly healthinessStats?: HealthinessStats;
  readonly testResultStats?: TestResultStats;
  readonly recoveryTaskStats?: RecoveryTaskStats;
  readonly actionVisibility?: {
    readonly screenshot?: boolean;
    readonly logcat?: boolean;
    readonly flash?: boolean;
    readonly remoteControl?: boolean;
    readonly quarantine?: boolean;
    readonly prepare?: boolean;
  };
  readonly allActionsNotReady?: boolean;
  readonly testbedConfig?: TestbedConfig;
  readonly deviceErrors?: DeviceError[];
}

/**
 * Defines the data set for a mock host scenario.
 * This includes the host's name and its default device configuration.
 */
export interface MockHostScenario extends BaseMockScenario {
  readonly hostName: string;
  readonly hostConfigResult: GetHostConfigResult;
  readonly defaultDeviceConfig: DeviceConfig | null;
  readonly overview?: HostOverview;
  deviceSummaries?: DeviceSummary[];
  readonly actions: HostActions;
  readonly releaseResponse?: PreflightLabServerReleaseResponse;
  readonly troubleshootScriptsResponse?: ListTroubleshootScriptsResponse;
  readonly remoteControlEligibility?: Readonly<
    Record<string, MockRemoteControlEligibilityProfile>
  >;
}

/**
 * Wrapper for mock host scenario to allow functional simulation.
 */
export interface MockHostScenarioWrapper {
  readonly hostName: string;
  readonly scenarioName: string;
  readonly factory: (callCount?: number) => MockHostScenario;
}

/**
 * Wrapper for mock device scenario to allow functional simulation.
 */
export interface MockDeviceScenarioWrapper {
  readonly id: string;
  readonly scenarioName: string;
  readonly factory: (callCount?: number) => MockDeviceScenario;
}

/**
 * Scripted streaming log chunk for simulating live 5-second log polling,
 * partial-line growth, and `reset: true` events in `?fake_data=true` mode.
 */
export interface MockLogChunk {
  readonly content: string;
  readonly logReset?: boolean;
  readonly isDone?: boolean;
}

/**
 * Defines the data set for a mock test scenario.
 */
export interface MockTestScenario extends BaseMockScenario {
  readonly id: string;
  readonly overview: TestOverviewData & {
    readonly timingBreakdown?: TimeBreakdown;
  };
  readonly log?: string;
  readonly logChunks?: readonly MockLogChunk[];
  readonly cloudLogLink?: string;
  actions?: TestActions;
}

/**
 * Defines the data set for a mock job scenario.
 */
export interface MockJobScenario extends BaseMockScenario {
  readonly id: string;
  readonly overview: JobOverviewData & {
    readonly timingBreakdown?: TimeBreakdown;
  };
  readonly log?: string;
  readonly logChunks?: readonly MockLogChunk[];
  readonly cloudLogLink?: string;
  readonly actions?: JobActions;
}

/**
 * Defines the data set for a mock session scenario.
 */
export interface MockSessionScenario extends BaseMockScenario {
  readonly id: string;
  readonly overview: SessionDetail;
  readonly log?: string;
  readonly cloudLogLink?: string;
}
