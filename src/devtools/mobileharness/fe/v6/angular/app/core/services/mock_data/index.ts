/**
 * @fileoverview Main registry for all mock data scenarios.
 * This file serves as the single source of truth for importing and exporting
 * mock data arrays used by fake services throughout the application.
 */

export {MOCK_DEVICE_SCENARIOS, MOCK_RECOMMENDED_WIFIS} from './devices';
export * from './home';
export {MOCK_HOST_SCENARIOS} from './hosts';
export {MOCK_JOB_SCENARIOS} from './jobs';
export {checkMockRemoteControlEligibility} from './remote_control_eligibility';
export * from './search';
export {MOCK_SESSION_SCENARIOS} from './sessions';
export {MOCK_TEST_SCENARIOS} from './tests';

export type {
  MockDeviceScenario,
  MockHostScenario,
  MockJobScenario,
  MockSessionScenario,
  MockTestScenario,
} from './models';
