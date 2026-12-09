/**
 * @fileoverview Mock host scenarios for Multi-Remote Control validation.
 *
 * A device states the lab data that matters for its scenario in the host's
 * `remoteControlEligibility`. A device without an entry is an Android phone on
 * ADB that the caller may use (DEFAULT_MOCK_REMOTE_CONTROL_LAB_DATA). A
 * sub-device states its dimensions itself.
 */

import {
  DeviceSummary,
  HostConnectivityState,
  HostOverview,
} from '../../../models/host_overview';
import {MockHostScenario, MockRemoteControlEligibilityProfile} from '../models';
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

/**
 * Lab data of a testbed that has no communication_type of its own. It is
 * eligible through a sub-device that has one, and it reports no proxy type.
 */
const TESTBED_LAB_DATA: MockRemoteControlEligibilityProfile = {dimensions: {}};

// 1. All Valid (All devices support RC and are IDLE)
const DEVICES_ALL_VALID: DeviceSummary[] = [
  {
    id: 'RC-VALID-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Valid Device 1',
    requiredDims: '',
    model: 'Pixel 8',
    version: '14',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-VALID-2',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Valid Device 2',
    requiredDims: '',
    model: 'Pixel 8 Pro',
    version: '14',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-TESTBED-ALL-READY',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'TestbedDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Testbed All Sub-devices Ready',
    requiredDims: '',
    model: 'Testbed',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
    subDevices: [
      {
        id: 'sub-device-tb-ready-1',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'valid-device'},
          {name: 'battery_level', value: '95'},
          {name: 'wifi_rssi', value: '-50'},
          {name: 'communication_type', value: 'ADB'},
        ],
        model: 'Pixel 9',
        version: '15',
        batteryLevel: 95,
        network: {wifiRssi: -50, hasInternet: true},
        remoteControl: {isSupported: true},
      },
      {
        id: 'sub-device-tb-ready-2',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'valid-device'},
          {name: 'battery_level', value: '82'},
          {name: 'wifi_rssi', value: '-62'},
          {name: 'communication_type', value: 'ADB'},
        ],
        model: 'Pixel 8',
        version: '14',
        batteryLevel: 82,
        network: {wifiRssi: -62, hasInternet: true},
        remoteControl: {isSupported: true},
      },
      {
        id: 'sub-device-tb-ready-3',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'valid-device'},
          {name: 'battery_level', value: '76'},
          {name: 'wifi_rssi', value: '-68'},
          {name: 'communication_type', value: 'ADB'},
        ],
        model: 'Pixel 7',
        version: '13',
        batteryLevel: 76,
        network: {wifiRssi: -68, hasInternet: true},
        remoteControl: {isSupported: true},
      },
    ],
  },
  {
    id: 'RC-TESTBED-VALID-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'TestbedDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Testbed Valid Device 1',
    requiredDims: '',
    model: 'Testbed',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
    subDevices: [
      {
        id: 'sub-device-tb-valid-1',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'valid-device'},
          {name: 'battery_level', value: '100'},
          {name: 'wifi_rssi', value: '-55'},
          {name: 'communication_type', value: 'ADB'},
        ],
        model: 'Pixel 8',
        version: '14',
        batteryLevel: 100,
        network: {wifiRssi: -55, hasInternet: true},
        remoteControl: {isSupported: true},
      },
      {
        id: 'sub-device-tb-valid-2',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'valid-device'},
          {name: 'battery_level', value: '88'},
          {name: 'wifi_rssi', value: '-70'},
          {name: 'communication_type', value: 'ADB'},
        ],
        model: 'Pixel 7',
        version: '13',
        batteryLevel: 88,
        network: {wifiRssi: -70, hasInternet: false},
        remoteControl: {isSupported: true},
      },
      {
        id: 'sub-device-tb-valid-3',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'valid-device'},
          {name: 'battery_level', value: '5'},
          {name: 'wifi_rssi', value: '-80'},
        ],
        model: 'Pixel 6',
        version: '12',
        batteryLevel: 5,
        network: {wifiRssi: -80, hasInternet: true},
        remoteControl: {
          isSupported: false,
          unsupportedReason: 'No eligible Acid dimension',
        },
      },
      {
        id: 'sub-device-tb-valid-4',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'valid-device'},
          {name: 'battery_level', value: '0'},
          {name: 'wifi_rssi', value: '-90'},
          {name: 'device_supports_moreto', value: 'true'},
          {name: 'sdk_version', value: '30'},
        ],
        model: 'Pixel 5',
        version: '11',
        batteryLevel: 0,
        network: {wifiRssi: -90, hasInternet: false},
        remoteControl: {isSupported: true},
      },
      {
        id: 'sub-device-tb-valid-5',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [],
        model: 'Pixel 4',
        version: '10',
        batteryLevel: null,
        network: {wifiRssi: undefined, hasInternet: undefined},
        remoteControl: {
          isSupported: false,
          unsupportedReason: 'No eligible Acid dimension',
        },
      },
    ],
  },
];

/** Scenario where all devices are eligible for remote control. */
const SCENARIO_RC_ALL_VALID_DATA: MockHostScenario = {
  hostName: 'host-rc-all-valid.example.com',
  scenarioName: 'RC: All Devices Valid',
  overview: createHostOverview('host-rc-all-valid.example.com'),
  deviceSummaries: DEVICES_ALL_VALID,
  hostConfigResult: {hostConfig: undefined, uiStatus: createDefaultUiStatus()},
  defaultDeviceConfig: null,
  actions: createHostActions(),
  remoteControlEligibility: {
    'RC-TESTBED-ALL-READY': TESTBED_LAB_DATA,
    // Sub-devices 3 and 5 have no eligible ACID dimension.
    'RC-TESTBED-VALID-1': TESTBED_LAB_DATA,
  },
};

// 2. Mixed Status & Capabilities (Some IDLE, some BUSY, some ERROR, some RC-unsupported)
const DEVICES_MIXED_ALL: DeviceSummary[] = [
  {
    id: 'RC-IDLE-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Idle Device',
    requiredDims: '',
    model: 'Pixel 7',
    version: '13',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-ineligible-busy',
    healthState: {health: 'IN_SERVICE_BUSY', title: 'Busy', tooltip: 'Busy'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'BUSY'},
    label: 'Busy Device',
    requiredDims: '',
    model: 'Pixel 7',
    version: '13',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC--ineligible-failed',
    healthState: {
      health: 'OUT_OF_SERVICE_NEEDS_FIXING',
      title: 'Error',
      tooltip: 'Error',
    },
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: true, status: 'FAILED'},
    label: 'Error Device',
    requiredDims: '',
    model: 'Pixel 6',
    version: '12',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-ineligible-no-acid',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'LinuxDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'No RC Support',
    requiredDims: '',
    model: 'Linux PC',
    version: 'Ubuntu',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-TESTBED-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'TestbedDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Testbed Device',
    requiredDims: '',
    model: 'Testbed',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
    subDevices: [
      {
        id: 'sub-device-1',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'host_name', value: 'host-rc-mixed-status.example.com'},
          {name: 'host_ip', value: '192.168.1.1'},
          {name: 'host_os', value: 'gLinux'},
          {name: 'host_os_version', value: '22.04'},
          {name: 'communication_type', value: 'ADB'},
          {name: 'host_ip', value: '192.168.1.1'},
          {name: 'host_name', value: 'host-rc-mixed-status.example.com'},
        ],
        model: 'Pixel 8',
        version: '14',
      },
    ],
  },
  {
    id: 'RC-TESTBED-ONE-READY-SUB',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'TestbedDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Testbed (1 of 3 Sub-devices Ready)',
    requiredDims: '',
    model: 'Testbed',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
    subDevices: [
      {
        id: 'sub-device-one-ready-1',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [{name: 'communication_type', value: 'ADB'}],
        model: 'Pixel 8',
        version: '14',
        remoteControl: {isSupported: true},
      },
      {
        id: 'sub-device-one-ready-2',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [{name: 'label', value: 'no-acid'}],
        model: 'Pixel 6',
        version: '12',
        remoteControl: {
          isSupported: false,
          unsupportedReason: 'No eligible Acid dimension',
        },
      },
      {
        id: 'sub-device-one-ready-3',
        types: [{type: 'MiscDevice', isAbnormal: false}],
        dimensions: [],
        model: 'Unknown',
        version: 'N/A',
        remoteControl: {
          isSupported: false,
          unsupportedReason: 'No eligible Acid dimension',
        },
      },
    ],
  },
  {
    id: 'RC-TESTBED-ineligible-no-acid',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'TestbedDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Testbed No ACID',
    requiredDims: '',
    model: 'Testbed',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
    subDevices: [
      {
        id: 'sub-device-2',
        types: [{type: 'SomeOtherDevice', isAbnormal: false}],
        dimensions: [{name: 'label', value: 'no-acid'}],
        model: 'Pixel 8',
        version: '14',
      },
    ],
  },
];

/** Scenario with a mix of eligible and ineligible devices. */
const SCENARIO_RC_MIXED_ALL_DATA: MockHostScenario = {
  hostName: 'host-rc-mixed-status.example.com',
  scenarioName: 'RC: Mixed Status & Capabilities',
  overview: createHostOverview('host-rc-mixed-status.example.com'),
  deviceSummaries: DEVICES_MIXED_ALL,
  hostConfigResult: {hostConfig: undefined, uiStatus: createDefaultUiStatus()},
  defaultDeviceConfig: null,
  actions: createHostActions(),
  remoteControlEligibility: {
    'RC-ineligible-no-acid': {drivers: ['HostBin', 'NoOpDriver']},
    'RC-TESTBED-1': TESTBED_LAB_DATA,
    'RC-TESTBED-ONE-READY-SUB': TESTBED_LAB_DATA,
    'RC-TESTBED-ineligible-no-acid': {drivers: ['MoblyTest'], dimensions: {}},
  },
};

// 4. Proxy types (devices that support different sets of proxy types)
const DEVICES_PROXY_MISMATCH: DeviceSummary[] = [
  {
    id: 'RC-PROXY-MISMATCH-1',
    healthState: {
      health: 'IN_SERVICE_IDLE',
      title: 'Idle',
      tooltip: 'Idle',
    },
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Android below SDK 21 (no ADB & Video)',
    requiredDims: '',
    model: 'Nexus 5',
    version: '4.4',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-PROXY-MISMATCH-2',
    healthState: {
      health: 'IN_SERVICE_IDLE',
      title: 'Idle',
      tooltip: 'Idle',
    },
    types: [{type: 'EmbeddedLinuxDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Embedded Linux (SSH only)',
    requiredDims: '',
    model: 'Embedded Linux Board',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-NO-PROXY',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'MiscDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'No Proxy',
    requiredDims: '',
    model: 'Video Capture Box',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-TESTBED-NO-PROXY',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'TestbedDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Testbed (no proxy type)',
    requiredDims: '',
    model: 'Testbed',
    version: 'N/A',
    actions: createDeviceActions('ALL_PERMISSIONS'),
    subDevices: [
      {
        id: 'sub-device-tb-no-proxy',
        types: [{type: 'SomeDevice', isAbnormal: false}],
        dimensions: [
          {name: 'label', value: 'no-proxy'},
          {name: 'communication_type', value: 'VIDEO'},
        ],
        model: 'Pixel 8 Pro',
        version: '21',
      },
    ],
  },
  {
    id: 'RC-PROXY-ineligible-busy',
    healthState: {health: 'IN_SERVICE_BUSY', title: 'Busy', tooltip: 'Busy'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'BUSY'},
    label: 'Busy / Skipped Device',
    requiredDims: '',
    model: 'Pixel 7',
    version: '13',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-PROXY-BOTH',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Android with SSH (all Android proxies & SSH)',
    requiredDims: '',
    model: 'Pixel 9',
    version: '15',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
];

/** Scenario where the devices support different sets of proxy types. */
const SCENARIO_RC_PROXY_MISMATCH_DATA: MockHostScenario = {
  hostName: 'host-rc-proxy-mismatch.example.com',
  scenarioName: 'RC: Proxy Mismatch',
  overview: createHostOverview('host-rc-proxy-mismatch.example.com'), // Running host
  deviceSummaries: DEVICES_PROXY_MISMATCH,
  hostConfigResult: {hostConfig: undefined, uiStatus: createDefaultUiStatus()},
  defaultDeviceConfig: null,
  actions: createHostActions(),
  remoteControlEligibility: {
    // An Android phone below SDK 21 that is not on ADB: ADB Console and
    // USB-over-IP, without ADB & Video.
    'RC-PROXY-MISMATCH-1': {
      dimensions: {'communication_type': 'USB', 'sdk_version': '19'},
    },
    // An EmbeddedLinuxDevice on SSH: SSH only.
    'RC-PROXY-MISMATCH-2': {dimensions: {'communication_type': 'SSH'}},
    // A device type without proxy types whose communication_type adds none:
    // eligible, with no proxy type.
    'RC-NO-PROXY': {dimensions: {'communication_type': 'VIDEO'}},
    // A testbed without proxy types reports DEVICE_PROXY_TYPE_UNSPECIFIED.
    'RC-TESTBED-NO-PROXY': TESTBED_LAB_DATA,
    // An Android phone that also lists SSH: every Android proxy type and SSH.
    'RC-PROXY-BOTH': {
      dimensions: {'communication_type': 'USB,ADB,SSH', 'sdk_version': '35'},
    },
  },
};

// 5. Pool Duration & Skipped Isolation (Verify skipped shared-pool devices do not cap eligible dedicated devices at 3h)
const DEVICES_POOL_DURATION: DeviceSummary[] = [
  {
    id: 'RC-dedicated-idle-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Dedicated Pool (12h max)',
    requiredDims: 'pool:dedicated',
    model: 'Pixel 9',
    version: '15',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-pool-shared-ineligible-busy',
    healthState: {health: 'IN_SERVICE_BUSY', title: 'Busy', tooltip: 'Busy'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'BUSY'},
    label: 'Shared Pool (Busy / Skipped)',
    requiredDims: 'pool:shared',
    model: 'Pixel 8',
    version: '14',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-pool-shared-idle-1',
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'IDLE'},
    label: 'Shared Pool (3h max)',
    requiredDims: 'pool:shared',
    model: 'Pixel 8 Pro',
    version: '14',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
  {
    id: 'RC-dedicated-ineligible-busy',
    healthState: {health: 'IN_SERVICE_BUSY', title: 'Busy', tooltip: 'Busy'},
    types: [{type: 'AndroidRealDevice', isAbnormal: false}],
    deviceStatus: {isCritical: false, status: 'BUSY'},
    label: 'Dedicated Pool (Busy / Skipped)',
    requiredDims: 'pool:dedicated',
    model: 'Pixel 7',
    version: '13',
    actions: createDeviceActions('ALL_PERMISSIONS'),
  },
];

/**
 * Scenario verifying shared-pool 3h cap is computed strictly over eligible
 * devices. Status and pool come from each device's summary, and the rest is
 * the default lab data, so no eligibility profile is needed.
 */
const SCENARIO_RC_POOL_DURATION_DATA: MockHostScenario = {
  hostName: 'host-rc-pool-duration.example.com',
  scenarioName: 'RC: Pool Duration & Skipped Isolation',
  overview: createHostOverview('host-rc-pool-duration.example.com'),
  deviceSummaries: DEVICES_POOL_DURATION,
  hostConfigResult: {hostConfig: undefined, uiStatus: createDefaultUiStatus()},
  defaultDeviceConfig: null,
  actions: createHostActions(),
};

/**
 * Returns the mock scenario for rc all valid.
 */
export function SCENARIO_RC_ALL_VALID(callCount?: number): MockHostScenario {
  return SCENARIO_RC_ALL_VALID_DATA;
}

/**
 * Returns the mock scenario for rc mixed all.
 */
export function SCENARIO_RC_MIXED_ALL(callCount?: number): MockHostScenario {
  return SCENARIO_RC_MIXED_ALL_DATA;
}

/**
 * Returns the mock scenario for rc proxy mismatch.
 */
export function SCENARIO_RC_PROXY_MISMATCH(
  callCount?: number,
): MockHostScenario {
  return SCENARIO_RC_PROXY_MISMATCH_DATA;
}

/**
 * Returns the mock scenario for rc pool duration & skipped isolation.
 */
export function scenarioRcPoolDuration(
  callCount?: number,
): MockHostScenario {
  return SCENARIO_RC_POOL_DURATION_DATA;
}
