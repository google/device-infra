/**
 * @fileoverview Mock devices of a small ATS lab for the device config
 * template and the single-device dimensions. The fake ConfigService treats
 * these devices as the devices of the controller.
 *
 * The lab starts with DEVICE_CONFIG_LAB_TEMPLATE saved. Compared to it:
 *
 * | Device     | Host | Scenario                                             |
 * |------------|------|------------------------------------------------------|
 * | CFG-LAB-01 | a    | Matches the template.                                |
 * | CFG-LAB-02 | a    | Matches the template.                                |
 * | CFG-LAB-03 | a    | recovery lacks test_harness.                         |
 * | CFG-LAB-04 | a    | recovery lacks test_harness; no label.               |
 * | CFG-LAB-05 | b    | recovery lacks test_harness.                         |
 * | CFG-LAB-06 | b    | Differs in every dimension; has a value to remove.   |
 * | CFG-LAB-07 | b    | Has no configuration.                                |
 * | CFG-LAB-08 | b    | Has a configuration without dimensions.              |
 * | CFG-LAB-09 | c    | Read-only; recovery differs.                         |
 * | CFG-LAB-10 | c    | Read-only; matches the template.                     |
 * | CFG-LAB-11 | c    | recovery lacks test_harness; every update fails.     |
 * | CFG-LAB-12 | c    | Own pool; has a key that is not in the template.     |
 *
 * To make the RPCs of the fake ConfigService fail, see fake_failure_rate.ts.
 */

import {
  ConfiguredDimension,
  DeviceConfig,
  DeviceDimension,
  DimensionList,
  UpdateError,
} from '../../../models/device_config_models';
import {DeviceOverview} from '../../../models/device_overview';
import {MockDeviceScenario} from '../models';

const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

/** The template that the lab starts with. */
export const DEVICE_CONFIG_LAB_TEMPLATE: readonly ConfiguredDimension[] = [
  {
    name: 'recovery',
    dimensionList: SUPPORTED,
    values: ['wipe', 'test_harness'],
  },
  {name: 'label', dimensionList: SUPPORTED, values: ['lab_a']},
  {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
];

/** Values of dimension keys. */
type DimensionValues = Readonly<Record<string, readonly string[]>>;

interface LabDevice {
  readonly index: number;
  readonly host: 'a' | 'b' | 'c';
  readonly scenarioName: string;
  /** Configured dimensions; undefined for a device without configuration. */
  readonly dimensions?: {
    readonly supported?: DimensionValues;
    readonly required?: DimensionValues;
  };
  readonly isHostManaged?: boolean;
  readonly configUpdateError?: UpdateError;
}

const TEMPLATE_SUPPORTED: DimensionValues = {
  'recovery': ['wipe', 'test_harness'],
  'label': ['lab_a'],
};
const SHARED_POOL: DimensionValues = {'pool': ['shared']};

const LAB_DEVICES: readonly LabDevice[] = [
  {
    index: 1,
    host: 'a',
    scenarioName: 'Matches the template',
    dimensions: {supported: TEMPLATE_SUPPORTED, required: SHARED_POOL},
  },
  {
    index: 2,
    host: 'a',
    scenarioName: 'Matches the template',
    dimensions: {supported: TEMPLATE_SUPPORTED, required: SHARED_POOL},
  },
  {
    index: 3,
    host: 'a',
    scenarioName: 'recovery lacks test_harness',
    dimensions: {
      supported: {'recovery': ['wipe'], 'label': ['lab_a']},
      required: SHARED_POOL,
    },
  },
  {
    index: 4,
    host: 'a',
    scenarioName: 'recovery lacks test_harness, no label',
    dimensions: {supported: {'recovery': ['wipe']}, required: SHARED_POOL},
  },
  {
    index: 5,
    host: 'b',
    scenarioName: 'recovery lacks test_harness',
    dimensions: {
      supported: {'recovery': ['wipe'], 'label': ['lab_a']},
      required: SHARED_POOL,
    },
  },
  {
    index: 6,
    host: 'b',
    scenarioName: 'Differs in every dimension',
    dimensions: {
      supported: {'recovery': ['none', 'wipe'], 'label': ['lab_b']},
      required: {'pool': ['dedicated']},
    },
  },
  {index: 7, host: 'b', scenarioName: 'No configuration'},
  {index: 8, host: 'b', scenarioName: 'No dimensions', dimensions: {}},
  {
    index: 9,
    host: 'c',
    scenarioName: 'Read-only, recovery differs',
    dimensions: {
      supported: {'recovery': ['none'], 'label': ['lab_a']},
      required: SHARED_POOL,
    },
    isHostManaged: true,
  },
  {
    index: 10,
    host: 'c',
    scenarioName: 'Read-only, matches the template',
    dimensions: {supported: TEMPLATE_SUPPORTED, required: SHARED_POOL},
    isHostManaged: true,
  },
  {
    index: 11,
    host: 'c',
    scenarioName: 'Every update fails',
    dimensions: {
      supported: {'recovery': ['wipe'], 'label': ['lab_a']},
      required: SHARED_POOL,
    },
    configUpdateError: {
      code: 'UNKNOWN',
      message: 'Failed to write the device config (simulated).',
    },
  },
  {
    index: 12,
    host: 'c',
    scenarioName: 'Own pool and a key that is not in the template',
    dimensions: {
      supported: {...TEMPLATE_SUPPORTED, 'rack': ['r12']},
      required: {'pool': ['staging']},
    },
  },
];

function toDeviceDimensions(values: DimensionValues = {}): DeviceDimension[] {
  return Object.entries(values).flatMap(([name, dimensionValues]) =>
    dimensionValues.map((value) => ({name, value})),
  );
}

/** Returns the group of the dimensions that come from the device config. */
function toConfigGroups(
  dimensions: DeviceDimension[],
): Record<string, {dimensions: DeviceDimension[]}> {
  return dimensions.length > 0 ? {'From Device Config': {dimensions}} : {};
}

function toDeviceId(index: number): string {
  return `CFG-LAB-${String(index).padStart(2, '0')}`;
}

function createLabDeviceScenario(device: LabDevice): MockDeviceScenario {
  const id = toDeviceId(device.index);
  const supported = toDeviceDimensions(device.dimensions?.supported);
  const required = toDeviceDimensions(device.dimensions?.required);
  const overview: DeviceOverview = {
    id,
    host: {
      name: `cfg-lab-host-${device.host}.example.com`,
      ip: '192.168.30.10',
    },
    healthAndActivity: {
      title: 'In Service (Idle)',
      subtitle: 'The device is healthy and ready for new tasks.',
      state: 'IN_SERVICE_IDLE',
      deviceStatus: {status: 'IDLE', isCritical: false},
      deviceTypes: [{type: 'AndroidRealDevice', isAbnormal: false}],
      lastInServiceTime: new Date().toISOString(),
    },
    basicInfo: {
      model: 'Pixel 8',
      version: '15',
      form: 'physical',
      os: 'Android',
      batteryLevel: 88,
      network: {wifiRssi: -55, hasInternet: true},
    },
    permissions: {owners: [], executors: []},
    capabilities: {supportedDrivers: [], supportedDecorators: []},
    dimensions: {
      supported: {
        'Detected by OmniLab': {
          dimensions: [{name: 'model', value: 'pixel 8'}],
        },
        ...toConfigGroups(supported),
      },
      required: toConfigGroups(required),
    },
    properties: {},
  };
  const config: DeviceConfig | null = device.dimensions
    ? {
        permissions: {owners: [], executors: []},
        wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
        dimensions: {supported, required},
        settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 10000},
      }
    : null;
  return {
    id,
    scenarioName: `Config lab ${id}: ${device.scenarioName}`,
    overview,
    config,
    isHostManaged: device.isHostManaged,
    configUpdateError: device.configUpdateError,
    isQuarantined: false,
    actionVisibility: {
      screenshot: false,
      logcat: false,
      flash: false,
      remoteControl: false,
      quarantine: false,
    },
  };
}

/** IDs of the devices of the lab. */
export const DEVICE_CONFIG_LAB_DEVICE_IDS: ReadonlySet<string> = new Set(
  LAB_DEVICES.map((device) => toDeviceId(device.index)),
);

/** Mock device scenario factories of the lab. */
export const SCENARIOS_DEVICE_CONFIG_LAB: Array<() => MockDeviceScenario> =
  LAB_DEVICES.map((device) => () => createLabDeviceScenario(device));
