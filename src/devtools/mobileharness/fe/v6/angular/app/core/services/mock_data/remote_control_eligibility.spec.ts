import {
  CheckRemoteControlEligibilityResponse,
  DeviceEligibilityResult,
  DeviceProxyType,
  DeviceSummary,
  DeviceTarget,
  EligibilityStatus,
  RunAsCandidate,
  RunAsCandidateType,
} from '../../models/host_overview';

import {
  checkMockRemoteControlEligibility,
  MOCK_HOST_SCENARIOS,
  MockHostScenario,
} from './index';
import {MockRemoteControlEligibilityProfile} from './models';

type SubDevice = NonNullable<DeviceSummary['subDevices']>[number];
type Dimension = NonNullable<SubDevice['dimensions']>[number];

const HOST_ALL_VALID = 'host-rc-all-valid.example.com';
const HOST_MIXED = 'host-rc-mixed-status.example.com';
const HOST_PROXY = 'host-rc-proxy-mismatch.example.com';
const HOST_POOL = 'host-rc-pool-duration.example.com';
const HOST_PERMISSIONS = 'host-rc-permissions.example.com';

const ANDROID_PROXIES = [
  DeviceProxyType.ADB_AND_VIDEO,
  DeviceProxyType.ADB_ONLY,
  DeviceProxyType.USB_IP,
];
/** Owners that let the caller run as themselves or as one of their groups. */
const CALLER_IDENTITIES = ['user1', 'group1', 'group2'];
const DEFAULT_RUN_AS_INFOS = [user('user1'), group('group1'), group('group2')];
const NOT_IDLE = {code: 'DEVICE_NOT_IDLE', message: 'Not IDLE'} as const;
const NO_ACID_DRIVER = {
  code: 'ACID_NOT_SUPPORTED',
  message: 'No AcidRemoteDriver',
} as const;
const NO_ACID_DIMENSION = {
  code: 'ACID_NOT_SUPPORTED',
  message: 'No eligible Acid dimension',
} as const;
const TYPE_NOT_SUPPORTED = {
  code: 'DEVICE_TYPE_NOT_SUPPORTED',
  message: 'Device type not supported',
} as const;

/** Returns the Run as candidate the backend describes for the caller. */
function user(name: string): RunAsCandidate {
  return {name, tooltip: name, type: RunAsCandidateType.USER};
}

/** Returns the Run as candidate the backend describes for a group. */
function group(name: string): RunAsCandidate {
  return {
    name,
    tooltip: `${name} (MDB group)`,
    type: RunAsCandidateType.GROUP,
  };
}

/** The reason of a target that the multi-session rules skip. */
function skippedReason(message: string) {
  return {code: 'DEVICE_TYPE_NOT_SUPPORTED', message} as const;
}

function hostScenario(hostName: string): MockHostScenario {
  const wrapper = MOCK_HOST_SCENARIOS.find((s) => s.hostName === hostName);
  if (!wrapper) {
    throw new Error(`Unknown mock host ${hostName}`);
  }
  return wrapper.factory();
}

function toTargets(targets: Array<string | DeviceTarget>): DeviceTarget[] {
  return targets.map((t) => (typeof t === 'string' ? {deviceId: t} : t));
}

function check(
  hostName: string,
  ...targets: Array<string | DeviceTarget>
): CheckRemoteControlEligibilityResponse {
  return checkMockRemoteControlEligibility(
    hostScenario(hostName),
    toTargets(targets),
  );
}

/** Returns a device summary with the given types. It is IDLE by default. */
function device(
  id: string,
  types: string[],
  options: {
    subDevices?: SubDevice[];
    requiredDims?: string;
    status?: string;
  } = {},
): DeviceSummary {
  return {
    id,
    healthState: {health: 'IN_SERVICE_IDLE', title: 'Idle', tooltip: 'Idle'},
    types: types.map((type) => ({type, isAbnormal: false})),
    deviceStatus: {status: options.status ?? 'IDLE', isCritical: false},
    requiredDims: options.requiredDims ?? '',
    subDevices: options.subDevices ?? [],
  };
}

function subDevice(
  id: string,
  types: string[],
  dimensions: Dimension[] = [],
): SubDevice {
  return {
    id,
    types: types.map((type) => ({type, isAbnormal: false})),
    dimensions,
  };
}

/** Returns a mock host with the given devices and their lab data. */
function hostWith(
  devices: DeviceSummary[],
  profiles: Record<string, MockRemoteControlEligibilityProfile> = {},
): MockHostScenario {
  return {
    ...hostScenario(HOST_ALL_VALID),
    deviceSummaries: devices,
    remoteControlEligibility: profiles,
  };
}

/**
 * Returns the result of `summary`, or of one of its sub-devices, when it is
 * the only target on a mock host.
 */
function checkAlone(
  summary: DeviceSummary,
  profile: MockRemoteControlEligibilityProfile = {},
  subDeviceId?: string,
): DeviceEligibilityResult {
  const response = checkMockRemoteControlEligibility(
    hostWith([summary], {[summary.id]: profile}),
    [{deviceId: summary.id, subDeviceId}],
  );
  return response.results[0];
}

/** Returns the proxy types of an eligible device with the given dimensions. */
function proxyTypesOf(
  types: string[],
  dimensions: Record<string, string>,
  requiredDims = '',
): DeviceProxyType[] {
  const result = checkAlone(device('DEVICE', types, {requiredDims}), {
    dimensions,
  });
  expect(result.isEligible).toBeTrue();
  return result.supportedProxyTypes;
}

/** Returns the Run as candidates of an Android phone with these owners. */
function runAsCandidatesOf(
  ownersAndExecutors: string[],
  username?: string,
): RunAsCandidate[] {
  const response = checkMockRemoteControlEligibility(
    hostWith([device('DEVICE', ['AndroidRealDevice'])], {
      'DEVICE': {ownersAndExecutors},
    }),
    [{deviceId: 'DEVICE'}],
    username,
  );
  return response.results[0].runAsOptions;
}

/** Returns a testbed with one sub-device that has the given dimensions. */
function testbedWithSubDevice(subDeviceDimensions: Dimension[]): DeviceSummary {
  return device('TESTBED', ['TestbedDevice'], {
    subDevices: [subDevice('SUB', ['AndroidRealDevice'], subDeviceDimensions)],
  });
}

describe('checkMockRemoteControlEligibility', () => {
  it('returns an unspecified status with no results for no targets', () => {
    expect(check(HOST_ALL_VALID)).toEqual({
      status: EligibilityStatus.ELIGIBILITY_STATUS_UNSPECIFIED,
      results: [],
    });
  });

  it('reports an unknown device as DEVICE_NOT_FOUND', () => {
    const response = check(HOST_ALL_VALID, 'no-such-device');

    expect(response.results[0].ineligibilityReason).toEqual({
      code: 'DEVICE_NOT_FOUND',
      message: 'Device no-such-device not found in Lab Info.',
    });
  });

  it('serializes proxy types as the proto enum names', () => {
    const response = check(HOST_ALL_VALID, 'RC-VALID-1');

    expect(JSON.stringify(response.results[0].supportedProxyTypes)).toBe(
      '["ADB_AND_VIDEO","ADB_ONLY","USB_IP"]',
    );
  });

  describe('technical eligibility', () => {
    it('rejects a device that is not IDLE', () => {
      const result = checkAlone(
        device('DEVICE', ['AndroidRealDevice'], {status: 'BUSY'}),
      );

      expect(result.ineligibilityReason).toEqual(NOT_IDLE);
    });

    it('rejects a device without AcidRemoteDriver', () => {
      const result = checkAlone(device('DEVICE', ['AndroidRealDevice']), {
        drivers: ['AndroidInstrumentation'],
      });

      expect(result.ineligibilityReason).toEqual(NO_ACID_DRIVER);
    });

    it('rejects an AbnormalTestbedDevice', () => {
      const result = checkAlone(
        device('DEVICE', ['TestbedDevice', 'AbnormalTestbedDevice']),
      );

      expect(result.ineligibilityReason).toEqual(TYPE_NOT_SUPPORTED);
    });

    it('rejects a FailedDevice', () => {
      const result = checkAlone(device('DEVICE', ['FailedDevice']));

      expect(result.ineligibilityReason).toEqual(TYPE_NOT_SUPPORTED);
    });

    it('accepts a device with a communication_type dimension', () => {
      const result = checkAlone(device('DEVICE', ['AndroidRealDevice']), {
        dimensions: {'communication_type': 'ADB'},
      });

      expect(result.isEligible).toBeTrue();
    });

    it('rejects a device without a communication_type dimension', () => {
      const result = checkAlone(device('DEVICE', ['AndroidRealDevice']), {
        dimensions: {'sdk_version': '34'},
      });

      expect(result.ineligibilityReason).toEqual(NO_ACID_DIMENSION);
    });

    it('does not accept device_supports_moreto on a device', () => {
      const result = checkAlone(device('DEVICE', ['AndroidRealDevice']), {
        dimensions: {'device_supports_moreto': 'true'},
      });

      expect(result.ineligibilityReason).toEqual(NO_ACID_DIMENSION);
    });

    it('accepts a testbed with a communication_type dimension', () => {
      const result = checkAlone(testbedWithSubDevice([]), {
        dimensions: {'communication_type': 'ADB'},
      });

      expect(result.isEligible).toBeTrue();
    });

    it('accepts a testbed whose sub-device has a communication_type dimension', () => {
      const result = checkAlone(
        testbedWithSubDevice([{name: 'communication_type', value: 'ADB'}]),
        {dimensions: {}},
      );

      expect(result.isEligible).toBeTrue();
    });

    it('rejects a testbed with no communication_type on itself or a sub-device', () => {
      const result = checkAlone(
        testbedWithSubDevice([{name: 'device_supports_moreto', value: 'true'}]),
        {dimensions: {}},
      );

      expect(result.ineligibilityReason).toEqual(NO_ACID_DIMENSION);
    });

    it('accepts a sub-device with a communication_type dimension', () => {
      const result = checkAlone(
        testbedWithSubDevice([{name: 'communication_type', value: 'ADB'}]),
        {},
        'SUB',
      );

      expect(result.isEligible).toBeTrue();
    });

    it('accepts a sub-device whose device_supports_moreto is true in any case', () => {
      const result = checkAlone(
        testbedWithSubDevice([{name: 'device_supports_moreto', value: 'TRUE'}]),
        {},
        'SUB',
      );

      expect(result.isEligible).toBeTrue();
    });

    it('rejects a sub-device whose device_supports_moreto is not true', () => {
      const result = checkAlone(
        testbedWithSubDevice([
          {name: 'device_supports_moreto', value: 'false'},
        ]),
        {},
        'SUB',
      );

      expect(result.ineligibilityReason).toEqual(NO_ACID_DIMENSION);
    });

    it('rejects a sub-device with neither dimension', () => {
      const result = checkAlone(
        testbedWithSubDevice([{name: 'label', value: 'phone'}]),
        {},
        'SUB',
      );

      expect(result.ineligibilityReason).toEqual(NO_ACID_DIMENSION);
    });

    it('checks a sub-device with the status of its testbed', () => {
      const testbed = device('TESTBED', ['TestbedDevice'], {
        status: 'BUSY',
        subDevices: [
          subDevice(
            'SUB',
            ['AndroidRealDevice'],
            [{name: 'communication_type', value: 'ADB'}],
          ),
        ],
      });

      expect(checkAlone(testbed, {}, 'SUB').ineligibilityReason).toEqual(
        NOT_IDLE,
      );
    });
  });

  describe('supported proxy types', () => {
    it('adds the ADB proxy types for an ADB communication_type', () => {
      expect(
        proxyTypesOf(['MiscDevice'], {'communication_type': 'ADB'}),
      ).toEqual([DeviceProxyType.ADB_AND_VIDEO, DeviceProxyType.ADB_ONLY]);
    });

    it('adds SSH for an SSH communication_type', () => {
      expect(
        proxyTypesOf(['MiscDevice'], {'communication_type': 'SSH'}),
      ).toEqual([DeviceProxyType.SSH]);
    });

    it('reads the communication_type in any case', () => {
      expect(
        proxyTypesOf(['VideoDevice'], {'communication_type': 'usb'}),
      ).toEqual([DeviceProxyType.USB_IP, DeviceProxyType.VIDEO]);
    });

    it('joins the supported and required values of a dimension', () => {
      expect(
        proxyTypesOf(
          ['MiscDevice'],
          {'communication_type': 'SSH'},
          'communication_type:USB',
        ),
      ).toEqual([DeviceProxyType.USB_IP, DeviceProxyType.SSH]);
    });

    it('adds ADB_AND_VIDEO to an AndroidRealDevice from sdk_version 21', () => {
      expect(
        proxyTypesOf(['AndroidRealDevice'], {
          'communication_type': 'USB',
          'sdk_version': '21',
        }),
      ).toEqual(ANDROID_PROXIES);
    });

    it('does not add ADB_AND_VIDEO to an AndroidRealDevice below sdk_version 21', () => {
      expect(
        proxyTypesOf(['AndroidRealDevice'], {
          'communication_type': 'USB',
          'sdk_version': '20',
        }),
      ).toEqual([DeviceProxyType.ADB_ONLY, DeviceProxyType.USB_IP]);
    });

    it('does not add ADB_AND_VIDEO for an sdk_version that is not a number', () => {
      expect(
        proxyTypesOf(['AndroidRealDevice'], {
          'communication_type': 'USB',
          'sdk_version': 'unknown',
        }),
      ).toEqual([DeviceProxyType.ADB_ONLY, DeviceProxyType.USB_IP]);
    });

    it('does not add ADB_AND_VIDEO to an AndroidRealDevice without sdk_version', () => {
      expect(
        proxyTypesOf(['AndroidRealDevice'], {'communication_type': 'USB'}),
      ).toEqual([DeviceProxyType.ADB_ONLY, DeviceProxyType.USB_IP]);
    });

    it('applies sdk_version to an AndroidRealDevice only', () => {
      expect(
        proxyTypesOf(['UsbDevice'], {
          'communication_type': 'USB',
          'sdk_version': '36',
        }),
      ).toEqual([DeviceProxyType.USB_IP]);
    });

    it('adds ADB_AND_VIDEO for an ADB communication_type below sdk_version 21', () => {
      expect(
        proxyTypesOf(['AndroidRealDevice'], {
          'communication_type': 'ADB',
          'sdk_version': '20',
        }),
      ).toEqual(ANDROID_PROXIES);
    });

    it('returns the unspecified proxy type for a testbed with no proxy type', () => {
      expect(
        proxyTypesOf(['TestbedDevice'], {'communication_type': 'VIDEO'}),
      ).toEqual([DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED]);
    });

    it('returns the proxy types of a testbed that has some', () => {
      expect(
        proxyTypesOf(['TestbedDevice'], {'communication_type': 'SSH'}),
      ).toEqual([DeviceProxyType.SSH]);
    });

    it('returns no proxy type for a device type and communication_type that add none', () => {
      const result = check(HOST_PROXY, 'RC-NO-PROXY').results[0];

      expect(result.isEligible).toBeTrue();
      expect(result.supportedProxyTypes).toEqual([]);
    });

    it('uses the types and dimensions of the sub-device for a sub-device target', () => {
      const testbed = device('TESTBED', ['TestbedDevice'], {
        subDevices: [
          subDevice(
            'SUB',
            ['UsbDevice'],
            [{name: 'communication_type', value: 'ADB'}],
          ),
        ],
      });

      const result = checkAlone(
        testbed,
        {dimensions: {'communication_type': 'SSH'}},
        'SUB',
      );

      expect(result.supportedProxyTypes).toEqual(ANDROID_PROXIES);
    });

    it('uses the first sorted value of a repeated sub-device dimension', () => {
      const testbed = device('TESTBED', ['TestbedDevice'], {
        subDevices: [
          subDevice(
            'SUB',
            ['MiscDevice'],
            [
              {name: 'communication_type', value: 'USB'},
              {name: 'communication_type', value: 'ADB'},
            ],
          ),
        ],
      });

      expect(checkAlone(testbed, {}, 'SUB').supportedProxyTypes).toEqual([
        DeviceProxyType.ADB_AND_VIDEO,
        DeviceProxyType.ADB_ONLY,
      ]);
    });
  });

  describe('Run as candidates', () => {
    it('returns the caller for a device without owners and executors', () => {
      expect(runAsCandidatesOf([])).toEqual([user('user1')]);
    });

    it('returns the caller when the caller is an owner', () => {
      const result = check(HOST_PERMISSIONS, 'RC-VALID-USER-1').results[0];

      expect(result.runAsOptions).toEqual([user('user1')]);
    });

    it('returns the owner groups that the caller is a member of', () => {
      const result = check(HOST_PERMISSIONS, 'RC-VALID-GROUP-1').results[0];

      expect(result.runAsOptions).toEqual([group('group1'), group('group2')]);
    });

    it('keeps a device eligible with no candidates when the caller is no owner or member', () => {
      const result = check(HOST_PERMISSIONS, 'RC-NO-PERM-1').results[0];

      expect(result).toEqual({
        deviceId: 'RC-NO-PERM-1',
        isEligible: true,
        supportedProxyTypes: ANDROID_PROXIES,
        runAsOptions: [],
        subDeviceResults: [],
      });
    });

    it('describes the caller as a user whose tooltip is the name', () => {
      expect(runAsCandidatesOf(['user1'])).toEqual([
        {name: 'user1', tooltip: 'user1', type: RunAsCandidateType.USER},
      ]);
    });

    it('describes any other candidate as an MDB group', () => {
      expect(runAsCandidatesOf(['group1'])).toEqual([
        {
          name: 'group1',
          tooltip: 'group1 (MDB group)',
          type: RunAsCandidateType.GROUP,
        },
      ]);
    });

    it('puts the caller first and keeps the order of the groups without duplicates', () => {
      expect(
        runAsCandidatesOf([
          'group2',
          'user1',
          'other-user',
          'group2',
          'group1',
        ]),
      ).toEqual([user('user1'), group('group2'), group('group1')]);
    });

    it('returns the signed-in user in place of the placeholder caller', () => {
      expect(runAsCandidatesOf(CALLER_IDENTITIES, 'alice')).toEqual([
        user('alice'),
        group('group1'),
        group('group2'),
      ]);
    });

    it('returns the signed-in user when an owner has the same name', () => {
      expect(runAsCandidatesOf(['alice', 'bob'], 'alice')).toEqual([
        user('alice'),
      ]);
    });
  });

  describe('testbed', () => {
    it('returns one result per sub-device for an eligible testbed', () => {
      const expected: CheckRemoteControlEligibilityResponse = {
        status: EligibilityStatus.READY,
        results: [
          {
            deviceId: 'RC-TESTBED-VALID-1',
            isEligible: true,
            supportedProxyTypes: [
              DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED,
            ],
            runAsOptions: DEFAULT_RUN_AS_INFOS,
            subDeviceResults: [
              {deviceId: 'sub-device-tb-valid-1', isEligible: true},
              {deviceId: 'sub-device-tb-valid-2', isEligible: true},
              {
                deviceId: 'sub-device-tb-valid-3',
                isEligible: false,
                ineligibilityReason: NO_ACID_DIMENSION,
              },
              {deviceId: 'sub-device-tb-valid-4', isEligible: true},
              {
                deviceId: 'sub-device-tb-valid-5',
                isEligible: false,
                ineligibilityReason: NO_ACID_DIMENSION,
              },
            ],
          },
        ],
        sessionOptions: {
          commonProxyTypes: [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED],
          commonRunAsOptions: DEFAULT_RUN_AS_INFOS,
          maxDurationHours: 12,
        },
      };

      expect(check(HOST_ALL_VALID, 'RC-TESTBED-VALID-1')).toEqual(expected);
    });

    it('keeps a testbed eligible when none of its sub-devices is', () => {
      const proxyTypes = [
        DeviceProxyType.ADB_AND_VIDEO,
        DeviceProxyType.ADB_ONLY,
      ];
      const expected: CheckRemoteControlEligibilityResponse = {
        status: EligibilityStatus.READY,
        results: [
          {
            deviceId: 'RC-TESTBED-NO-READY-SUB',
            isEligible: true,
            supportedProxyTypes: proxyTypes,
            runAsOptions: DEFAULT_RUN_AS_INFOS,
            subDeviceResults: [
              {
                deviceId: 'sub-device-tb-no-ready-1',
                isEligible: false,
                ineligibilityReason: NO_ACID_DIMENSION,
              },
              {
                deviceId: 'sub-device-tb-no-ready-2',
                isEligible: false,
                ineligibilityReason: NO_ACID_DIMENSION,
              },
            ],
          },
        ],
        sessionOptions: {
          commonProxyTypes: proxyTypes,
          commonRunAsOptions: DEFAULT_RUN_AS_INFOS,
          maxDurationHours: 12,
        },
      };

      expect(check(HOST_MIXED, 'RC-TESTBED-NO-READY-SUB')).toEqual(expected);
    });

    it('returns no sub-device results for an ineligible testbed', () => {
      const response = check(HOST_MIXED, 'RC-TESTBED-ineligible-no-acid');

      expect(response.results[0]).toEqual({
        deviceId: 'RC-TESTBED-ineligible-no-acid',
        isEligible: false,
        ineligibilityReason: NO_ACID_DRIVER,
        supportedProxyTypes: [],
        runAsOptions: [],
        subDeviceResults: [],
      });
    });
  });

  describe('sub-device target', () => {
    it('returns the result of an eligible sub-device under its own ID', () => {
      const response = check(HOST_ALL_VALID, {
        deviceId: 'RC-TESTBED-VALID-1',
        subDeviceId: 'sub-device-tb-valid-1',
      });

      expect(response.results[0]).toEqual({
        deviceId: 'sub-device-tb-valid-1',
        isEligible: true,
        supportedProxyTypes: ANDROID_PROXIES,
        runAsOptions: DEFAULT_RUN_AS_INFOS,
        subDeviceResults: [],
      });
    });

    it('returns the reason of an ineligible sub-device under its own ID', () => {
      const response = check(HOST_ALL_VALID, {
        deviceId: 'RC-TESTBED-VALID-1',
        subDeviceId: 'sub-device-tb-valid-3',
      });

      expect(response.results[0]).toEqual({
        deviceId: 'sub-device-tb-valid-3',
        isEligible: false,
        ineligibilityReason: NO_ACID_DIMENSION,
        supportedProxyTypes: [],
        runAsOptions: [],
        subDeviceResults: [],
      });
    });

    it('reports an unknown sub-device as DEVICE_NOT_FOUND under the testbed ID', () => {
      const response = check(HOST_ALL_VALID, {
        deviceId: 'RC-TESTBED-VALID-1',
        subDeviceId: 'no-such-sub-device',
      });

      expect(response.results[0]).toEqual({
        deviceId: 'RC-TESTBED-VALID-1',
        isEligible: false,
        ineligibilityReason: {
          code: 'DEVICE_NOT_FOUND',
          message:
            'SubDevice no-such-sub-device of device RC-TESTBED-VALID-1 not found.',
        },
        supportedProxyTypes: [],
        runAsOptions: [],
        subDeviceResults: [],
      });
    });
  });

  describe('multi-session rules', () => {
    it('start an idle testbed that is selected with a busy AndroidRealDevice', () => {
      const response = check(HOST_MIXED, 'RC-TESTBED-1', 'RC-ineligible-busy');

      expect(response.status).toBe(EligibilityStatus.READY);
      expect(response.results[0]).toEqual({
        deviceId: 'RC-TESTBED-1',
        isEligible: true,
        supportedProxyTypes: [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED],
        runAsOptions: DEFAULT_RUN_AS_INFOS,
        subDeviceResults: [{deviceId: 'sub-device-1', isEligible: true}],
      });
    });

    it('keep every eligible AndroidRealDevice', () => {
      const response = check(HOST_ALL_VALID, 'RC-VALID-1', 'RC-VALID-2');

      expect(response.results.map((r) => r.isEligible)).toEqual([true, true]);
    });

    it('skip a testbed that is selected with an AndroidRealDevice', () => {
      const response = check(
        HOST_ALL_VALID,
        'RC-TESTBED-VALID-1',
        'RC-VALID-1',
      );

      expect(response.results).toEqual([
        {
          deviceId: 'RC-TESTBED-VALID-1',
          isEligible: false,
          ineligibilityReason: skippedReason('Testbed runs alone'),
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'RC-VALID-1',
          isEligible: true,
          supportedProxyTypes: ANDROID_PROXIES,
          runAsOptions: DEFAULT_RUN_AS_INFOS,
          subDeviceResults: [],
        },
      ]);
    });

    it('skip a device of another type that is selected with an AndroidRealDevice', () => {
      const response = check(
        HOST_PROXY,
        'RC-PROXY-MISMATCH-2',
        'RC-PROXY-BOTH',
      );

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        skippedReason('Not AndroidRealDevice'),
        undefined,
      ]);
    });

    it('skip every eligible device when none is an AndroidRealDevice', () => {
      const response = check(HOST_PROXY, 'RC-PROXY-MISMATCH-2', 'RC-NO-PROXY');

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        skippedReason('Not AndroidRealDevice'),
        skippedReason('Not AndroidRealDevice'),
      ]);
    });

    it('block the request when they skip every eligible target', () => {
      const response = check(HOST_PROXY, 'RC-PROXY-MISMATCH-2', 'RC-NO-PROXY');

      expect(response.status).toBe(EligibilityStatus.BLOCK_DEVICES_INELIGIBLE);
    });

    it('skip every testbed when only testbeds are eligible', () => {
      const response = check(
        HOST_ALL_VALID,
        'RC-TESTBED-ALL-READY',
        'RC-TESTBED-VALID-1',
      );

      expect(response.results).toEqual([
        {
          deviceId: 'RC-TESTBED-ALL-READY',
          isEligible: false,
          ineligibilityReason: skippedReason('Testbed runs alone'),
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
        {
          deviceId: 'RC-TESTBED-VALID-1',
          isEligible: false,
          ineligibilityReason: skippedReason('Testbed runs alone'),
          supportedProxyTypes: [],
          runAsOptions: [],
          subDeviceResults: [],
        },
      ]);
    });

    it('do not count an ineligible device when only testbeds are eligible', () => {
      const response = check(
        HOST_MIXED,
        'RC-TESTBED-1',
        'RC-TESTBED-NO-READY-SUB',
        'RC-ineligible-busy',
      );

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        skippedReason('Testbed runs alone'),
        skippedReason('Testbed runs alone'),
        NOT_IDLE,
      ]);
    });

    it('skip every testbed that is selected with an AndroidRealDevice', () => {
      const response = check(
        HOST_ALL_VALID,
        'RC-TESTBED-ALL-READY',
        'RC-TESTBED-VALID-1',
        'RC-VALID-1',
      );

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        skippedReason('Testbed runs alone'),
        skippedReason('Testbed runs alone'),
        undefined,
      ]);
    });

    it('skip a testbed and a device of another type that are selected together', () => {
      const response = check(
        HOST_PROXY,
        'RC-TESTBED-NO-PROXY',
        'RC-PROXY-MISMATCH-2',
      );

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        skippedReason('Testbed runs alone'),
        skippedReason('Not AndroidRealDevice'),
      ]);
    });

    it('skip a sub-device target and a testbed that are selected together', () => {
      const response = check(
        HOST_ALL_VALID,
        {deviceId: 'RC-TESTBED-VALID-1', subDeviceId: 'sub-device-tb-valid-1'},
        'RC-TESTBED-ALL-READY',
      );

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        skippedReason('Testbed runs alone'),
        skippedReason('Testbed runs alone'),
      ]);
    });

    it('skip a sub-device target that is selected with an AndroidRealDevice', () => {
      const response = check(
        HOST_ALL_VALID,
        {deviceId: 'RC-TESTBED-VALID-1', subDeviceId: 'sub-device-tb-valid-1'},
        'RC-VALID-1',
      );

      expect(response.results[0]).toEqual({
        deviceId: 'sub-device-tb-valid-1',
        isEligible: false,
        ineligibilityReason: skippedReason('Testbed runs alone'),
        supportedProxyTypes: [],
        runAsOptions: [],
        subDeviceResults: [],
      });
    });

    it('treat a testbed that is also an AndroidRealDevice as a testbed', () => {
      const host = hostWith([
        device('TESTBED', ['AndroidRealDevice', 'TestbedDevice']),
        device('PHONE', ['AndroidRealDevice']),
      ]);

      const response = checkMockRemoteControlEligibility(
        host,
        toTargets(['TESTBED', 'PHONE']),
      );

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        skippedReason('Testbed runs alone'),
        undefined,
      ]);
    });

    it('leave the reason of a target that is ineligible on its own', () => {
      const response = check(
        HOST_MIXED,
        'RC-IDLE-1',
        'RC--ineligible-failed',
        'RC-TESTBED-1',
      );

      expect(response.results.map((r) => r.ineligibilityReason)).toEqual([
        undefined,
        NOT_IDLE,
        skippedReason('Testbed runs alone'),
      ]);
    });
  });

  describe('aggregation', () => {
    it('blocks when every target is ineligible', () => {
      const expected: CheckRemoteControlEligibilityResponse = {
        status: EligibilityStatus.BLOCK_DEVICES_INELIGIBLE,
        results: [
          {
            deviceId: 'RC-pool-shared-ineligible-busy',
            isEligible: false,
            ineligibilityReason: NOT_IDLE,
            supportedProxyTypes: [],
            runAsOptions: [],
            subDeviceResults: [],
          },
          {
            deviceId: 'RC-dedicated-ineligible-busy',
            isEligible: false,
            ineligibilityReason: NOT_IDLE,
            supportedProxyTypes: [],
            runAsOptions: [],
            subDeviceResults: [],
          },
        ],
      };

      expect(
        check(
          HOST_POOL,
          'RC-pool-shared-ineligible-busy',
          'RC-dedicated-ineligible-busy',
        ),
      ).toEqual(expected);
    });

    it('blocks when the only eligible target has no proxy type', () => {
      const response = check(
        HOST_PROXY,
        'RC-NO-PROXY',
        'RC-PROXY-ineligible-busy',
      );

      expect(response.status).toBe(EligibilityStatus.BLOCK_NO_COMMON_PROXY);
    });

    it('returns the proxy types that every eligible device supports', () => {
      const response = check(
        HOST_PROXY,
        'RC-PROXY-MISMATCH-1',
        'RC-PROXY-BOTH',
      );

      expect(response.sessionOptions?.commonProxyTypes).toEqual([
        DeviceProxyType.ADB_ONLY,
        DeviceProxyType.USB_IP,
      ]);
    });

    it('leaves the proxy types of a skipped target out of the common ones', () => {
      const response = check(
        HOST_PROXY,
        'RC-PROXY-BOTH',
        'RC-PROXY-MISMATCH-2',
      );

      expect(response.sessionOptions?.commonProxyTypes).toEqual([
        ...ANDROID_PROXIES,
        DeviceProxyType.SSH,
      ]);
    });

    it('returns the Run as candidates of a single eligible device as the common ones', () => {
      const expected: CheckRemoteControlEligibilityResponse = {
        status: EligibilityStatus.READY,
        results: [
          {
            deviceId: 'RC-VALID-1',
            isEligible: true,
            supportedProxyTypes: ANDROID_PROXIES,
            runAsOptions: DEFAULT_RUN_AS_INFOS,
            subDeviceResults: [],
          },
        ],
        sessionOptions: {
          commonProxyTypes: ANDROID_PROXIES,
          commonRunAsOptions: DEFAULT_RUN_AS_INFOS,
          maxDurationHours: 12,
        },
      };

      expect(check(HOST_ALL_VALID, 'RC-VALID-1')).toEqual(expected);
    });

    it('leaves an ineligible device out of the common Run as candidates', () => {
      const host = hostWith(
        [
          device('BUSY', ['AndroidRealDevice'], {status: 'BUSY'}),
          device('IDLE', ['AndroidRealDevice']),
        ],
        {'IDLE': {ownersAndExecutors: ['group2', 'user1']}},
      );

      const response = checkMockRemoteControlEligibility(
        host,
        toTargets(['BUSY', 'IDLE']),
      );

      expect(response.results.map((r) => r.isEligible)).toEqual([false, true]);
      expect(response.sessionOptions?.commonRunAsOptions).toEqual([
        user('user1'),
        group('group2'),
      ]);
    });

    it('intersects Run as candidates across several eligible devices', () => {
      const response = check(HOST_PERMISSIONS, 'RC-VALID-USER-1', 'RC-VALID-1');

      expect(response.sessionOptions?.commonRunAsOptions).toEqual([
        user('user1'),
      ]);
    });

    it('keeps the common Run as candidates in the order of the first eligible device', () => {
      const host = hostWith(
        [
          device('FIRST', ['AndroidRealDevice']),
          device('SECOND', ['AndroidRealDevice']),
        ],
        {
          'FIRST': {ownersAndExecutors: ['group2', 'user1', 'group1']},
          'SECOND': {ownersAndExecutors: ['group1', 'group2', 'user1']},
        },
      );

      const response = checkMockRemoteControlEligibility(
        host,
        toTargets(['FIRST', 'SECOND']),
      );

      expect(response.sessionOptions?.commonRunAsOptions).toEqual([
        user('user1'),
        group('group2'),
        group('group1'),
      ]);
    });

    it('is ready when the eligible devices share no Run as candidate', () => {
      const response = check(
        HOST_PERMISSIONS,
        'RC-VALID-USER-1',
        'RC-VALID-GROUP-1',
      );

      expect(response.status).toBe(EligibilityStatus.READY);
      expect(response.sessionOptions?.commonRunAsOptions).toEqual([]);
    });

    it('caps the duration at 3 hours for an eligible shared-pool device', () => {
      const response = check(
        HOST_POOL,
        'RC-pool-shared-idle-1',
        'RC-dedicated-ineligible-busy',
      );

      expect(response.sessionOptions?.maxDurationHours).toBe(3);
    });

    it('does not cap the duration for an ineligible shared-pool device', () => {
      const response = check(
        HOST_POOL,
        'RC-dedicated-idle-1',
        'RC-pool-shared-ineligible-busy',
      );

      expect(response.sessionOptions?.maxDurationHours).toBe(12);
    });

    it('does not cap the duration for a shared-pool device that the multi-session rules skip', () => {
      const host = hostWith([
        device('PHONE', ['AndroidRealDevice']),
        device('TESTBED', ['TestbedDevice'], {requiredDims: 'pool:shared'}),
      ]);

      const response = checkMockRemoteControlEligibility(
        host,
        toTargets(['PHONE', 'TESTBED']),
      );

      expect(response.sessionOptions?.maxDurationHours).toBe(12);
    });
  });

  describe('lab data', () => {
    it('gives a host device without a profile the default lab data', () => {
      const host = hostWith([device('DEVICE', ['AndroidRealDevice'])]);

      const response = checkMockRemoteControlEligibility(host, [
        {deviceId: 'DEVICE'},
      ]);

      expect(response.results[0]).toEqual({
        deviceId: 'DEVICE',
        isEligible: true,
        supportedProxyTypes: ANDROID_PROXIES,
        runAsOptions: DEFAULT_RUN_AS_INFOS,
        subDeviceResults: [],
      });
    });

    it('reads a Device Detail scenario when the host is not a mock host', () => {
      const response = checkMockRemoteControlEligibility(undefined, [
        {deviceId: '43021FDAQ000UM'},
      ]);

      expect(response.results[0]).toEqual({
        deviceId: '43021FDAQ000UM',
        isEligible: true,
        supportedProxyTypes: ANDROID_PROXIES,
        runAsOptions: DEFAULT_RUN_AS_INFOS,
        subDeviceResults: [],
      });
    });

    it('reads the drivers of a Device Detail scenario from its overview', () => {
      const response = checkMockRemoteControlEligibility(undefined, [
        {deviceId: 'HOST-DEVICE-001-ineligible-no-acid'},
      ]);

      expect(response.results[0].ineligibilityReason).toEqual(NO_ACID_DRIVER);
    });

    it('reads the owners and executors of a Device Detail scenario from its overview', () => {
      const response = checkMockRemoteControlEligibility(undefined, [
        {deviceId: 'IDLE_BUT_QUARANTINED-NO-PERM'},
      ]);

      expect(response.results[0]).toEqual({
        deviceId: 'IDLE_BUT_QUARANTINED-NO-PERM',
        isEligible: true,
        supportedProxyTypes: ANDROID_PROXIES,
        runAsOptions: [],
        subDeviceResults: [],
      });
    });

    it('reads the sub-devices of a Device Detail scenario from its overview', () => {
      const response = checkMockRemoteControlEligibility(undefined, [
        {deviceId: 'TESTBED-MIXED-ELIGIBILITY'},
      ]);

      expect(response.results[0].subDeviceResults).toEqual([
        {deviceId: 'TESTBED-MIXED-ELIGIBILITY_sub_1', isEligible: true},
        {
          deviceId: 'TESTBED-MIXED-ELIGIBILITY_sub_2',
          isEligible: false,
          ineligibilityReason: NO_ACID_DIMENSION,
        },
        {
          deviceId: 'TESTBED-MIXED-ELIGIBILITY_sub_3',
          isEligible: false,
          ineligibilityReason: NO_ACID_DIMENSION,
        },
      ]);
    });

    it('checks a sub-device of a Device Detail scenario whose testbed is abnormal', () => {
      const response = checkMockRemoteControlEligibility(undefined, [
        {
          deviceId: 'eos_connectivity_36081RTJWN0DVK',
          subDeviceId: '36081RTJWN0DVK',
        },
      ]);

      expect(response.results[0]).toEqual({
        deviceId: '36081RTJWN0DVK',
        isEligible: true,
        supportedProxyTypes: ANDROID_PROXIES,
        runAsOptions: DEFAULT_RUN_AS_INFOS,
        subDeviceResults: [],
      });
    });

    it('declares eligibility profiles only for devices that exist', () => {
      for (const wrapper of MOCK_HOST_SCENARIOS) {
        const scenario = wrapper.factory();
        const deviceIds = (scenario.deviceSummaries ?? []).map((d) => d.id);
        for (const deviceId of Object.keys(
          scenario.remoteControlEligibility ?? {},
        )) {
          expect(deviceIds).withContext(scenario.hostName).toContain(deviceId);
        }
      }
    });
  });
});
