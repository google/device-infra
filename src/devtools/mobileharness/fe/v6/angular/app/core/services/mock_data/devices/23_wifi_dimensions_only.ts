/**
 * @fileoverview Mock data for a device scenario where only Wifi and Dimensions are visible.
 */

import {DeviceConfig} from '../../../models/device_config_models';
import {DeviceOverview} from '../../../models/device_overview';
import {MOCK_CALLER_IDENTITIES, MockDeviceScenario} from '../models';

const DEVICE_ID = 'WIFI_DIMENSIONS_ONLY_DEVICE';

const OVERVIEW: DeviceOverview = {
  id: DEVICE_ID,
  host: {name: 'host-restricted.prod.example.com', ip: '192.168.1.102'},
  healthAndActivity: {
    title: 'In Service (Idle)',
    subtitle: 'The device is healthy and ready for new tasks.',
    state: 'IN_SERVICE_IDLE',
    deviceStatus: {status: 'IDLE', isCritical: false},
    deviceTypes: [{type: 'AndroidRealDevice', isAbnormal: false}],
    lastInServiceTime: new Date().toISOString(),
  },
  basicInfo: {
    model: 'Pixel 9',
    version: '14',
    form: 'physical',
    os: 'Android',
    batteryLevel: 100,
    network: {wifiRssi: -50, hasInternet: true},
    hardware: 'Pixel 9',
    build: 'AP1A.240405.008',
  },
  permissions: {
    owners: ['admin'],
    executors: ['admin', ...MOCK_CALLER_IDENTITIES],
  },
  capabilities: {
    supportedDrivers: ['AcidRemoteDriver', 'AndroidInstrumentation'],
    supportedDecorators: ['AndroidScreenshotDecorator'],
  },
  dimensions: {
    supported: {
      'From Device Config': {
        dimensions: [{name: 'pool', value: 'restricted-pool'}],
      },
      'Detected by OmniLab': {
        dimensions: [
          {name: 'communication_type', value: 'USB'},
          {name: 'communication_type', value: 'ADB'},
          {name: 'sdk_version', value: '34'},
        ],
      },
    },
    required: {
      'From Device Config': {
        dimensions: [{name: 'type', value: 'restricted'}],
      },
    },
  },
  properties: {},
};

const CONFIG: DeviceConfig = {
  permissions: {
    owners: ['admin'],
    executors: ['admin', ...MOCK_CALLER_IDENTITIES],
  },
  wifi: {
    type: 'pre-configured',
    ssid: 'RestrictedWiFi',
    psk: '',
    scanSsid: true,
  },
  dimensions: {
    supported: [{name: 'pool', value: 'restricted-pool'}],
    required: [{name: 'type', value: 'restricted'}],
  },
  settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 10000},
};

/**
 * A mock device scenario where only Wifi and Dimensions configuration sections are visible.
 */
const SCENARIO_WIFI_DIMENSIONS_ONLY_DATA: MockDeviceScenario = {
  id: DEVICE_ID,
  scenarioName: 'WiFi & Dimensions Only',
  overview: OVERVIEW,
  config: CONFIG,
  configUiStatus: {
    permissions: {visible: false},
    wifi: {visible: true, editability: {editable: true}},
    dimensions: {visible: true, editability: {editable: true}},
    settings: {visible: false},
  },
  isQuarantined: false,
  actionVisibility: {
    screenshot: true,
    logcat: true,
    flash: true,
    remoteControl: true,
    quarantine: true,
  },
};

/**
 * Returns the mock scenario for wifi dimensions only.
 */
export function scenarioWifiDimensionsOnly(
  callCount?: number,
): MockDeviceScenario {
  return SCENARIO_WIFI_DIMENSIONS_ONLY_DATA;
}
