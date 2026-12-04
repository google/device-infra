/** @fileoverview Mock host scenarios for Remote Control Permission validation. */

import {
  DeviceSummary,
  HostConnectivityState,
  HostOverview,
} from '../../../models/host_overview';
import {
  MOCK_CALLER,
  MOCK_CALLER_GROUPS,
  MOCK_CALLER_IDENTITIES,
  MockHostScenario,
} from '../models';
import {
  createDefaultUiStatus,
  createDeviceActions,
  createHostActions,
} from './ui_status_utils';

// Helper to create a basic HostOverview
function createHostOverview(
  name: string,
  connectivityState: HostConnectivityState = 'RUNNING',
): HostOverview {
  return {
    hostName: name,
    ip: '192.168.1.1',
    os: 'gLinux',
    canUpgrade: false,

    uiLabTypes: ['SATELLITE'],
    showPassThroughFlags: true,
    labServer: {
      connectivity: {
        state: connectivityState,
        title: connectivityState,
        tooltip: 'Connectivity status',
      },

      version: 'R123.45.6',
      passThroughFlags: '',
    },
    daemonServer: {
      status: {
        state: 'RUNNING',
        title: 'Running',
        tooltip: 'Daemon running',
      },
      version: '24.08.01',
      labServerReleaseStatus: {
        state: 'LAB_SERVER_RELEASE_STATE_RUNNING' as const,
        title: 'Running',
        tooltip: 'Activity status',
      },
    },
    properties: {},
  };
}

/** An owner and an executor group that the mock caller is not part of. */
const OTHER_PEOPLE: readonly string[] = ['other-user', 'other-team'];

// Single scenario containing devices with various permission states
const DEVICES_PERMISSIONS_ALL: DeviceSummary[] = [
  // 1. Devices with NO permissions
  {
    id: 'RC-NO-PERM-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'No Permission 1',
    requiredDims: '',
    model: 'Pixel 8',
    version: '14',
    actions: createDeviceActions('NO_PERMISSION'),
  },
  {
    id: 'RC-NO-PERM-2',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'No Permission 2',
    requiredDims: '',
    model: 'Pixel 8 Pro',
    version: '14',
    actions: createDeviceActions('NO_PERMISSION'),
  },

  // 2. Device with USER permission only
  {
    id: 'RC-VALID-USER-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'User Permission Only',
    requiredDims: '',
    model: 'Pixel 7',
    version: '13',
    actions: createDeviceActions('USER_PERMISSION'),
  },

  // 3. Device with GROUP permission only
  {
    id: 'RC-VALID-GROUP-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Group Permission Only',
    requiredDims: '',
    model: 'Pixel 7 Pro',
    version: '13',
    actions: createDeviceActions('GROUP_PERMISSION'),
  },

  // 4. Device with BOTH/ALL permissions
  {
    id: 'RC-VALID-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'All Permissions',
    requiredDims: '',
    model: 'Pixel 6',
    version: '12',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-INVALID-ineligible-busy',
    healthState: {
      health: 'IN_SERVICE_BUSY',
      title: 'In Service (Busy)',
      tooltip: 'The device is healthy and currently running a task.',
    },
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: true, status: 'BUSY'},
    label: 'All Permissions 2',
    requiredDims: '',
    model: 'Pixel 6 Pro',
    version: '12',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
];

/** Scenario covering various permission states for remote control. */
const SCENARIO_RC_PERMISSIONS_ALL_DATA: MockHostScenario = {
  hostName: 'host-rc-permissions.example.com',
  scenarioName: 'RC: Permissions Validation (All Cases)',
  overview: createHostOverview('host-rc-permissions.example.com'),
  deviceSummaries: DEVICES_PERMISSIONS_ALL,
  hostConfigResult: {hostConfig: undefined, uiStatus: createDefaultUiStatus()},
  defaultDeviceConfig: null,
  actions: createHostActions(),
  // Owners and executors decide the Run as candidates. The backend does not
  // reject a device for lack of permission: a caller who is neither an owner
  // nor an executor gets an eligible device with no Run as candidates.
  remoteControlEligibility: {
    'RC-NO-PERM-1': {ownersAndExecutors: OTHER_PEOPLE},
    'RC-NO-PERM-2': {ownersAndExecutors: OTHER_PEOPLE},
    'RC-VALID-USER-1': {ownersAndExecutors: [MOCK_CALLER]},
    'RC-VALID-GROUP-1': {ownersAndExecutors: MOCK_CALLER_GROUPS},
    'RC-VALID-1': {ownersAndExecutors: MOCK_CALLER_IDENTITIES},
    'RC-INVALID-ineligible-busy': {ownersAndExecutors: MOCK_CALLER_IDENTITIES},
  },
};

/**
 * Returns the mock scenario for rc permissions all.
 */
export function SCENARIO_RC_PERMISSIONS_ALL(
  callCount?: number,
): MockHostScenario {
  return SCENARIO_RC_PERMISSIONS_ALL_DATA;
}
