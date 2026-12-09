/**
 * @fileoverview Mock of the BFF's checkRemoteControlEligibility.
 *
 * It applies the rules of CheckRemoteControlEligibilityHandler.java,
 * RemoteControlEligibilityChecker.java and
 * DeviceAccessResolver.calculateRunAsCandidates to the lab data of the mock
 * scenarios, and returns the response HttpHostService returns for the real
 * backend. A scenario states lab data only. Every result is computed here.
 *
 * Run as candidates are returned as the backend describes them for display,
 * in `runAsOptions` and `commonRunAsOptions`.
 *
 * Lab data of a device on a mock host: status, types, required dimensions and
 * sub-devices come from its device summary. Drivers, supported dimensions,
 * owners and executors come from the host's `remoteControlEligibility` profile
 * of the device, and from DEFAULT_MOCK_REMOTE_CONTROL_LAB_DATA for a field the
 * profile leaves out.
 *
 * Lab data of a Device Detail scenario: all of it comes from the device
 * overview.
 *
 * Not mirrored, because the mock has no such data:
 * - Group membership is not looked up. The caller is a member of
 *   MOCK_CALLER_GROUPS and of no other group.
 * - Sub-devices are not decoded from the testbed's dimensions. They are the
 *   sub-devices of the scenario.
 * - A device that is not in the host's device list is looked up in the Device
 *   Detail scenarios, whose hosts are not all mock hosts. The backend reports
 *   such a device as not found.
 * - A request without a caller is not blocked. The mock always has a caller:
 *   the signed-in user, or MOCK_CALLER when nobody is signed in. The backend
 *   answers such a request with BLOCK_ALL_PERMISSION_DENIED.
 */

import {DeviceDimension, SubDeviceInfo} from '../../models/device_overview';
import {
  CheckRemoteControlEligibilityResponse,
  DeviceEligibilityResult,
  DeviceProxyType,
  DeviceSummary,
  DeviceTarget,
  EligibilityStatus,
  RunAsCandidate,
  RunAsCandidateType,
  SubDeviceEligibilityResult,
} from '../../models/host_overview';

import {MOCK_DEVICE_SCENARIOS} from './devices';
import {
  DEFAULT_MOCK_REMOTE_CONTROL_LAB_DATA,
  MOCK_CALLER,
  MOCK_CALLER_GROUPS,
  MockDeviceScenario,
  MockHostScenario,
  MockRemoteControlEligibilityProfile,
} from './models';

/** Mirrors Java EnumSet iteration order for DeviceProxyType in the mock. */
const PROXY_TYPE_ORDER: readonly DeviceProxyType[] =
  Object.values(DeviceProxyType);

type IneligibilityReason = NonNullable<
  DeviceEligibilityResult['ineligibilityReason']
>;

const TYPE_ANDROID_REAL_DEVICE = 'AndroidRealDevice';
const TYPE_TESTBED_DEVICE = 'TestbedDevice';
const TYPE_ABNORMAL_TESTBED_DEVICE = 'AbnormalTestbedDevice';
const TYPE_FAILED_DEVICE = 'FailedDevice';

const DRIVER_ACID_REMOTE_DRIVER = 'AcidRemoteDriver';

const DIMENSION_POOL = 'pool';
const DIMENSION_COMMUNICATION_TYPE = 'communication_type';
const DIMENSION_SDK_VERSION = 'sdk_version';
const DIMENSION_DEVICE_SUPPORTS_MORETO = 'device_supports_moreto';

const ACID_MIN_SDK_VERSION = 21;
const JAVA_INTEGER_MAX_VALUE = 2 ** 31 - 1;

const SHARED_POOL_KEYWORD = 'shared';
const SHARED_POOL_MAX_DURATION_HOURS = 3;
const DEFAULT_MAX_DURATION_HOURS = 12;

const REASON_NOT_ANDROID_REAL_DEVICE = 'Not AndroidRealDevice';
const REASON_TESTBED_ALONE = 'Testbed runs alone';

/** Mirrors TYPE_TO_PROXIES in RemoteControlEligibilityChecker.java. */
const TYPE_TO_PROXIES = new Map<string, readonly DeviceProxyType[]>([
  ['NestFctDevice', [DeviceProxyType.ADB_ONLY, DeviceProxyType.USB_IP]],
  ['UsbDevice', [DeviceProxyType.USB_IP]],
  ['AndroidFastbootDevice', [DeviceProxyType.USB_IP]],
  ['EmbeddedLinuxDevice', [DeviceProxyType.SSH]],
  [
    TYPE_ANDROID_REAL_DEVICE,
    [DeviceProxyType.ADB_ONLY, DeviceProxyType.USB_IP],
  ],
  [
    'AndroidLocalEmulator',
    [DeviceProxyType.ADB_AND_VIDEO, DeviceProxyType.ADB_ONLY],
  ],
  ['VideoDevice', [DeviceProxyType.VIDEO]],
]);

/** What the BFF reads about one device from lab info. */
interface MockLabDevice {
  readonly id: string;
  readonly status: string;
  readonly types: readonly string[];
  readonly drivers: readonly string[];
  /** The supported and required dimensions by name. */
  readonly dimensions: ReadonlyMap<string, string>;
  /** The owners, then the executors. */
  readonly ownersAndExecutors: readonly string[];
  readonly subDevices: readonly SubDeviceInfo[];
}

/** Mirrors RemoteControlEligibilityContext. */
interface EligibilityContext {
  readonly isSubDevice: boolean;
  readonly hasCommSubDevice: boolean;
  readonly deviceStatus: string;
  readonly drivers: readonly string[];
  readonly types: readonly string[];
  readonly dimensions: ReadonlyMap<string, string>;
  readonly username: string;
  readonly ownersAndExecutors: readonly string[];
}

/** Mirrors RemoteControlEligibilityResult. */
interface CheckerResult {
  readonly isEligible: boolean;
  readonly reason?: IneligibilityReason;
  readonly supportedProxyTypes: readonly DeviceProxyType[];
  readonly runAsCandidates: readonly RunAsCandidate[];
}

/** Mirrors Java's String.split(","), which drops trailing empty strings. */
function splitValues(value: string): string[] {
  if (value === '') {
    return [''];
  }
  const values = value.split(',');
  while (values[values.length - 1] === '') {
    values.pop();
  }
  return values;
}

/**
 * Mirrors DeviceInfoUtil.getDimensions: the values of a repeated dimension are
 * joined with commas, without duplicates.
 */
function mergeDimensions(
  dimensions: readonly DeviceDimension[],
): Map<string, string> {
  const merged = new Map<string, string>();
  for (const {name = '', value = ''} of dimensions) {
    const existing = merged.get(name);
    if (existing === undefined) {
      merged.set(name, value);
    } else if (!splitValues(existing).includes(value)) {
      merged.set(name, `${existing},${value}`);
    }
  }
  return merged;
}

/**
 * Mirrors the handler's flattenSubDimensions, which keeps the first value of a
 * repeated dimension. The BFF lists a sub-device's dimensions sorted by name
 * and value, so the first value is the smallest one. Mock sub-devices list
 * them in any order.
 */
function flattenSubDimensions(subDevice: SubDeviceInfo): Map<string, string> {
  const flattened = new Map<string, string>();
  for (const {name = '', value = ''} of subDevice.dimensions ?? []) {
    const existing = flattened.get(name);
    if (existing === undefined || value < existing) {
      flattened.set(name, value);
    }
  }
  return flattened;
}

/**
 * Parses the required dimensions of a device summary, which the BFF writes as
 * "name:value" pairs joined with ", ".
 */
function parseRequiredDims(requiredDims: string): DeviceDimension[] {
  return requiredDims
    .split(', ')
    .filter((dim) => dim.includes(':'))
    .map((dim) => {
      const separator = dim.indexOf(':');
      return {name: dim.slice(0, separator), value: dim.slice(separator + 1)};
    });
}

function fromDeviceSummary(
  summary: DeviceSummary,
  profile: MockRemoteControlEligibilityProfile = {},
): MockLabDevice {
  const defaults = DEFAULT_MOCK_REMOTE_CONTROL_LAB_DATA;
  const supportedDimensions = Object.entries(
    profile.dimensions ?? defaults.dimensions,
  ).map(([name, value]) => ({name, value}));
  return {
    id: summary.id,
    status: summary.deviceStatus.status,
    types: (summary.types ?? []).map((t) => t.type),
    drivers: profile.drivers ?? defaults.drivers,
    dimensions: mergeDimensions([
      ...supportedDimensions,
      ...parseRequiredDims(summary.requiredDims ?? ''),
    ]),
    ownersAndExecutors:
      profile.ownersAndExecutors ?? defaults.ownersAndExecutors,
    subDevices: summary.subDevices ?? [],
  };
}

function fromDeviceScenario(scenario: MockDeviceScenario): MockLabDevice {
  const {overview} = scenario;
  return {
    id: scenario.id,
    status: overview.healthAndActivity.deviceStatus.status,
    types: overview.healthAndActivity.deviceTypes.map((t) => t.type),
    drivers: overview.capabilities.supportedDrivers ?? [],
    dimensions: mergeDimensions(
      [
        ...Object.values(overview.dimensions?.supported ?? {}),
        ...Object.values(overview.dimensions?.required ?? {}),
      ].flatMap((group) => group.dimensions ?? []),
    ),
    ownersAndExecutors: [
      ...(overview.permissions?.owners ?? []),
      ...(overview.permissions?.executors ?? []),
    ],
    subDevices: overview.subDevices ?? [],
  };
}

/**
 * Looks the device up in the host's device list, then in the Device Detail
 * mock scenarios.
 */
function findLabData(
  hostScenario: MockHostScenario | undefined,
  deviceId: string,
): MockLabDevice | undefined {
  const summary = hostScenario?.deviceSummaries?.find((d) => d.id === deviceId);
  if (summary) {
    return fromDeviceSummary(
      summary,
      hostScenario?.remoteControlEligibility?.[deviceId],
    );
  }
  const deviceScenario = MOCK_DEVICE_SCENARIOS.find(
    (s) => s.id === deviceId,
  )?.factory();
  return deviceScenario ? fromDeviceScenario(deviceScenario) : undefined;
}

/**
 * Returns the lab data of the device as the caller sees it: `MOCK_CALLER` in
 * its owners and executors becomes `username`.
 */
function findDevice(
  hostScenario: MockHostScenario | undefined,
  deviceId: string,
  username: string,
): MockLabDevice | undefined {
  const device = findLabData(hostScenario, deviceId);
  return (
    device && {
      ...device,
      ownersAndExecutors: device.ownersAndExecutors.map((identity) =>
        identity === MOCK_CALLER ? username : identity,
      ),
    }
  );
}

/** Mirrors RemoteControlEligibilityChecker.hasEligibleAcidDimension. */
function hasEligibleAcidDimension(context: EligibilityContext): boolean {
  const {dimensions} = context;
  if (context.isSubDevice) {
    return (
      dimensions.has(DIMENSION_COMMUNICATION_TYPE) ||
      (
        dimensions.get(DIMENSION_DEVICE_SUPPORTS_MORETO) ?? 'false'
      ).toLowerCase() === 'true'
    );
  }
  if (context.types.includes(TYPE_TESTBED_DEVICE)) {
    return (
      dimensions.has(DIMENSION_COMMUNICATION_TYPE) || context.hasCommSubDevice
    );
  }
  return dimensions.has(DIMENSION_COMMUNICATION_TYPE);
}

/** Mirrors RemoteControlEligibilityChecker.checkTechnicalEligibility. */
function checkTechnicalEligibility(
  context: EligibilityContext,
): IneligibilityReason | undefined {
  if (context.deviceStatus !== 'IDLE') {
    return {code: 'DEVICE_NOT_IDLE', message: 'Not IDLE'};
  }
  if (!context.drivers.includes(DRIVER_ACID_REMOTE_DRIVER)) {
    return {code: 'ACID_NOT_SUPPORTED', message: 'No AcidRemoteDriver'};
  }
  if (
    context.types.includes(TYPE_ABNORMAL_TESTBED_DEVICE) ||
    context.types.includes(TYPE_FAILED_DEVICE)
  ) {
    return {
      code: 'DEVICE_TYPE_NOT_SUPPORTED',
      message: 'Device type not supported',
    };
  }
  if (!hasEligibleAcidDimension(context)) {
    return {code: 'ACID_NOT_SUPPORTED', message: 'No eligible Acid dimension'};
  }
  return undefined;
}

/**
 * Mirrors RemoteControlEligibilityChecker.isSdkVersionSupported. A device
 * without sdk_version is not supported.
 */
function isSdkVersionSupported(
  dimensions: ReadonlyMap<string, string>,
): boolean {
  const sdkVersion = dimensions.get(DIMENSION_SDK_VERSION);
  // The checker uses Integer.parseInt, which accepts only a Java int.
  return (
    sdkVersion !== undefined &&
    /^[+-]?\d+$/.test(sdkVersion) &&
    Number(sdkVersion) >= ACID_MIN_SDK_VERSION &&
    Number(sdkVersion) <= JAVA_INTEGER_MAX_VALUE
  );
}

/** Mirrors RemoteControlEligibilityChecker.calculateSupportedProxies. */
function calculateSupportedProxies(
  types: readonly string[],
  dimensions: ReadonlyMap<string, string>,
): DeviceProxyType[] {
  const proxies = new Set(types.flatMap((t) => TYPE_TO_PROXIES.get(t) ?? []));

  if (
    isSdkVersionSupported(dimensions) &&
    types.includes(TYPE_ANDROID_REAL_DEVICE)
  ) {
    proxies.add(DeviceProxyType.ADB_AND_VIDEO);
  }

  const communicationType = (
    dimensions.get(DIMENSION_COMMUNICATION_TYPE) ?? ''
  ).toUpperCase();
  if (communicationType.includes('ADB')) {
    proxies.add(DeviceProxyType.ADB_AND_VIDEO);
    proxies.add(DeviceProxyType.ADB_ONLY);
  }
  if (communicationType.includes('USB')) {
    proxies.add(DeviceProxyType.USB_IP);
  }
  if (communicationType.includes('SSH')) {
    proxies.add(DeviceProxyType.SSH);
  }

  if (proxies.size === 0 && types.includes(TYPE_TESTBED_DEVICE)) {
    return [DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED];
  }
  // The checker collects them in an EnumSet, which keeps the proto order.
  return PROXY_TYPE_ORDER.filter((p) => proxies.has(p));
}

/**
 * Mirrors DeviceAccessResolver.calculateRunAsCandidates. Group membership is
 * not looked up: the caller is a member of MOCK_CALLER_GROUPS.
 */
function calculateRunAsCandidateNames(
  username: string,
  ownersAndExecutors: readonly string[],
): string[] {
  if (ownersAndExecutors.length === 0) {
    return [username];
  }
  return [...new Set(ownersAndExecutors)].filter(
    (candidate) =>
      candidate === username || MOCK_CALLER_GROUPS.includes(candidate),
  );
}

/**
 * Mirrors how the backend describes the Run as candidates for display. The
 * caller is a USER and comes first. Every other candidate is a GROUP, in the
 * order the device lists them.
 */
function calculateRunAsCandidates(
  username: string,
  ownersAndExecutors: readonly string[],
): RunAsCandidate[] {
  const names = calculateRunAsCandidateNames(username, ownersAndExecutors);
  const caller = names
    .filter((name) => name === username)
    .map((name) => ({name, tooltip: name, type: RunAsCandidateType.USER}));
  const groups = names
    .filter((name) => name !== username)
    .map((name) => ({
      name,
      tooltip: `${name} (MDB group)`,
      type: RunAsCandidateType.GROUP,
    }));
  return [...caller, ...groups];
}

/** Mirrors RemoteControlEligibilityChecker.checkEligibility. */
function checkEligibility(context: EligibilityContext): CheckerResult {
  const reason = checkTechnicalEligibility(context);
  if (reason) {
    return {
      isEligible: false,
      reason,
      supportedProxyTypes: [],
      runAsCandidates: [],
    };
  }
  return {
    isEligible: true,
    supportedProxyTypes: calculateSupportedProxies(
      context.types,
      context.dimensions,
    ),
    runAsCandidates: calculateRunAsCandidates(
      context.username,
      context.ownersAndExecutors,
    ),
  };
}

function ineligibleResult(
  deviceId: string,
  ineligibilityReason: IneligibilityReason,
): DeviceEligibilityResult {
  return {
    deviceId,
    isEligible: false,
    ineligibilityReason,
    supportedProxyTypes: [],
    runAsOptions: [],
    subDeviceResults: [],
  };
}

/** Mirrors the handler's mapToDeviceProto. */
function mapToDeviceProto(
  deviceId: string,
  result: CheckerResult,
): DeviceEligibilityResult {
  return {
    deviceId,
    isEligible: result.isEligible,
    ...(result.reason ? {ineligibilityReason: result.reason} : {}),
    supportedProxyTypes: [...result.supportedProxyTypes],
    runAsOptions: [...result.runAsCandidates],
    subDeviceResults: [],
  };
}

/** Mirrors the handler's mapToSubDeviceProto. */
function mapToSubDeviceProto(
  deviceId: string,
  result: CheckerResult,
): SubDeviceEligibilityResult {
  return {
    deviceId,
    isEligible: result.isEligible,
    ...(result.reason ? {ineligibilityReason: result.reason} : {}),
  };
}

/**
 * Mirrors the handler's buildSubDeviceContext: a sub-device is checked with
 * the status, drivers, owners and executors of its parent, and with its own
 * types and dimensions.
 */
function buildSubDeviceContext(
  device: MockLabDevice,
  subDevice: SubDeviceInfo,
  username: string,
): EligibilityContext {
  return {
    isSubDevice: true,
    hasCommSubDevice: false,
    deviceStatus: device.status,
    drivers: device.drivers,
    types: subDevice.types.map((t) => t.type),
    dimensions: flattenSubDimensions(subDevice),
    username,
    ownersAndExecutors: device.ownersAndExecutors,
  };
}

/** Mirrors the handler's resolveSubDeviceTarget. */
function resolveSubDeviceTarget(
  device: MockLabDevice,
  subDeviceId: string,
  username: string,
): DeviceEligibilityResult {
  const subDevice = device.subDevices.find((s) => s.id === subDeviceId);
  if (!subDevice) {
    return ineligibleResult(device.id, {
      code: 'DEVICE_NOT_FOUND',
      message: `SubDevice ${subDeviceId} of device ${device.id} not found.`,
    });
  }
  return mapToDeviceProto(
    subDeviceId,
    checkEligibility(buildSubDeviceContext(device, subDevice, username)),
  );
}

/** Mirrors the handler's resolveDeviceTarget. */
function resolveDeviceTarget(
  device: MockLabDevice,
  username: string,
): DeviceEligibilityResult {
  const isTestbed = device.types.includes(TYPE_TESTBED_DEVICE);
  const hasCommSubDevice =
    isTestbed &&
    device.subDevices.some((subDevice) =>
      (subDevice.dimensions ?? []).some(
        (d) => d.name === DIMENSION_COMMUNICATION_TYPE,
      ),
    );
  const checkerResult = checkEligibility({
    isSubDevice: false,
    hasCommSubDevice,
    deviceStatus: device.status,
    drivers: device.drivers,
    types: device.types,
    dimensions: device.dimensions,
    username,
    ownersAndExecutors: device.ownersAndExecutors,
  });
  const result = mapToDeviceProto(device.id, checkerResult);
  if (!checkerResult.isEligible || !isTestbed) {
    return result;
  }
  // An eligible testbed carries one result per sub-device.
  return {
    ...result,
    subDeviceResults: device.subDevices.map((subDevice) =>
      mapToSubDeviceProto(
        subDevice.id,
        checkEligibility(buildSubDeviceContext(device, subDevice, username)),
      ),
    ),
  };
}

/** Mirrors the handler's resolveTarget. */
function resolveTarget(
  target: DeviceTarget,
  device: MockLabDevice | undefined,
  username: string,
): DeviceEligibilityResult {
  if (!device) {
    return ineligibleResult(target.deviceId, {
      code: 'DEVICE_NOT_FOUND',
      message: `Device ${target.deviceId} not found in Lab Info.`,
    });
  }
  return target.subDeviceId
    ? resolveSubDeviceTarget(device, target.subDeviceId, username)
    : resolveDeviceTarget(device, username);
}

/** Mirrors the handler's isMultiDeviceCapable. */
function isMultiDeviceCapable(
  target: DeviceTarget,
  device: MockLabDevice | undefined,
): boolean {
  const types = device?.types ?? [];
  return (
    !target.subDeviceId &&
    types.includes(TYPE_ANDROID_REAL_DEVICE) &&
    !types.includes(TYPE_TESTBED_DEVICE)
  );
}

/** Mirrors the handler's isTestbed. */
function isTestbed(device: MockLabDevice | undefined): boolean {
  return (device?.types ?? []).includes(TYPE_TESTBED_DEVICE);
}

/**
 * Mirrors the handler's applyMultiSessionRules, which decides which of the
 * targets that are eligible on their own can start together.
 *
 * With two or more eligible targets, only the multi-device capable ones stay
 * eligible. When none is, nothing starts.
 *
 * `results` and `devices` are in the same order as `targets`.
 */
function applyMultiSessionRules(
  targets: readonly DeviceTarget[],
  results: readonly DeviceEligibilityResult[],
  devices: ReadonlyArray<MockLabDevice | undefined>,
): DeviceEligibilityResult[] {
  const eligibleCount = results.filter((r) => r.isEligible).length;
  if (eligibleCount <= 1) {
    return [...results];
  }

  return results.map((result, i) => {
    if (!result.isEligible || isMultiDeviceCapable(targets[i], devices[i])) {
      return result;
    }
    return ineligibleResult(result.deviceId, {
      code: 'DEVICE_TYPE_NOT_SUPPORTED',
      message: isTestbed(devices[i])
        ? REASON_TESTBED_ALONE
        : REASON_NOT_ANDROID_REAL_DEVICE,
    });
  });
}

/** Mirrors the handler's isInSharedPool. */
function isInSharedPool(device: MockLabDevice): boolean {
  return (device.dimensions.get(DIMENSION_POOL) ?? '').includes(
    SHARED_POOL_KEYWORD,
  );
}

/**
 * Mirrors the handler's calculateMaxDurationHours. A skipped shared-pool
 * device does not shorten the duration of the eligible ones.
 */
function calculateMaxDurationHours(
  results: readonly DeviceEligibilityResult[],
  devices: ReadonlyArray<MockLabDevice | undefined>,
): number {
  const anyEligibleTargetInSharedPool = results.some((result, i) => {
    const device = devices[i];
    return result.isEligible && device !== undefined && isInSharedPool(device);
  });
  return anyEligibleTargetInSharedPool
    ? SHARED_POOL_MAX_DURATION_HOURS
    : DEFAULT_MAX_DURATION_HOURS;
}

/** Returns the items that every list contains, in the order of the first. */
function intersectAll<T>(lists: ReadonlyArray<readonly T[]>): T[] {
  return [...new Set(lists[0] ?? [])].filter((item) =>
    lists.every((list) => list.includes(item)),
  );
}

/** Mirrors the handler's aggregateResults. `results` is never empty. */
function aggregateResults(
  results: DeviceEligibilityResult[],
  maxDurationHours: number,
): CheckRemoteControlEligibilityResponse {
  // Partial eligibility proceeds: block only when nothing is eligible.
  const eligibleResults = results.filter((r) => r.isEligible);
  if (eligibleResults.length === 0) {
    return {status: EligibilityStatus.BLOCK_DEVICES_INELIGIBLE, results};
  }

  const commonProxyTypes = intersectAll(
    eligibleResults.map((r) => r.supportedProxyTypes),
  );
  if (commonProxyTypes.length === 0) {
    return {status: EligibilityStatus.BLOCK_NO_COMMON_PROXY, results};
  }

  // The common Run as candidates are matched by name and keep the order of the
  // first eligible device. With one eligible device, they are its own
  // candidates.
  const commonNames = intersectAll(
    eligibleResults.map((r) => r.runAsOptions.map((c) => c.name)),
  );
  const commonRunAsOptions = eligibleResults[0].runAsOptions.filter(
    (candidate) => commonNames.includes(candidate.name),
  );

  return {
    status: EligibilityStatus.READY,
    results,
    sessionOptions: {
      commonProxyTypes,
      commonRunAsOptions,
      maxDurationHours,
    },
  };
}

/**
 * Returns the mock checkRemoteControlEligibility response for the targets on
 * the given host scenario.
 *
 * Mirrors CheckRemoteControlEligibilityHandler.checkRemoteControlEligibility:
 * every target is checked on its own, then the multi-session rules decide
 * which eligible targets can start together, then the results are aggregated.
 *
 * `username` is the caller's LDAP.
 */
export function checkMockRemoteControlEligibility(
  hostScenario: MockHostScenario | undefined,
  targets: readonly DeviceTarget[],
  username: string = MOCK_CALLER,
): CheckRemoteControlEligibilityResponse {
  // The handler returns an empty response for a request without targets.
  if (targets.length === 0) {
    return {
      status: EligibilityStatus.ELIGIBILITY_STATUS_UNSPECIFIED,
      results: [],
    };
  }

  const devices = targets.map((target) =>
    findDevice(hostScenario, target.deviceId, username),
  );
  const singleTargetResults = targets.map((target, i) =>
    resolveTarget(target, devices[i], username),
  );
  const results = applyMultiSessionRules(targets, singleTargetResults, devices);
  return aggregateResults(results, calculateMaxDurationHours(results, devices));
}
