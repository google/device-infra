import {
  DeployableVersion,
  HostReleasePreflightItem,
} from '../../core/models/host_action';
import {Row} from '../../core/models/search';

import {
  appendSentence,
  buildReviewBuckets,
  buildSkippedGroups,
  buildSkippedRows,
  buildVersionRows,
  classifyHostForTarget,
  compareSemver,
  extractHostName,
  extractUniqueHostNames,
  formatAllIneligibleSentence,
  formatNothingToDeployMessage,
  getVersionRoleInfo,
  isFailedPreconditionError,
  isIntegrationVersion,
  isLatestVersion,
  normalizeHostNames,
  normalizeVersion,
  toSafeHttpUrl,
} from './batch_release_utils';

function makeVersion(
  overrides: Partial<DeployableVersion> = {},
): DeployableVersion {
  return {
    name: '[RELEASE] 4.395.0 mobileharness_lab_server',
    version: '4.395.0',
    status: 'LATEST',
    buildTime: '',
    releaseName: 'mobileharness_lab_server',
    ...overrides,
  };
}

function makeHost(
  overrides: Partial<HostReleasePreflightItem> = {},
): HostReleasePreflightItem {
  return {
    hostName: 'host-1.example.com',
    labType: 'Satellite',
    currentVersion: '4.394.0',
    labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_RUNNING',
    eligibilityStatus: 'HOST_RELEASE_ELIGIBILITY_STATUS_ELIGIBLE',
    ...overrides,
  };
}

describe('batch_release_utils', () => {
  it('normalizes and deduplicates host names in first-seen order', () => {
    expect(
      normalizeHostNames([' host-b ', '', 'host-a', 'host-b', '   ']),
    ).toEqual(['host-b', 'host-a']);
  });

  it('extracts host name from a host link target before falling back to row.id', () => {
    const linkedRow: Row = {
      id: 'row-id-1',
      cells: [
        {text: {value: 'ignored'}},
        {
          link: {
            text: 'host-1.example.com',
            target: {host: {hostName: ' host-1.example.com '}},
          },
        },
      ],
    };
    const fallbackRow: Row = {id: ' host-2.example.com '};
    const omittedHostNameRow: Row = {
      id: 'host-3.example.com',
      cells: [
        {
          link: {
            text: 'host-3.example.com',
            target: {host: {} as {hostName: string}},
          },
        },
      ],
    };

    expect(extractHostName(linkedRow)).toBe('host-1.example.com');
    expect(extractHostName(fallbackRow)).toBe('host-2.example.com');
    expect(extractHostName(omittedHostNameRow)).toBe('host-3.example.com');
    expect(extractUniqueHostNames([linkedRow, fallbackRow, linkedRow])).toEqual(
      ['host-1.example.com', 'host-2.example.com'],
    );
  });

  it('normalizes and compares semantic versions', () => {
    expect(normalizeVersion(' v4.395.0 ')).toBe('4.395.0');
    expect(normalizeVersion('V4.395.0')).toBe('4.395.0');
    expect(normalizeVersion('vendor-build')).toBe('vendor-build');
    expect(compareSemver('4.395.0', 'v4.394.9')).toBe(1);
    expect(compareSemver('4.393.0', '4.394.0')).toBe(-1);
    expect(compareSemver('4.395.0', 'v4.395.0')).toBe(0);
    expect(compareSemver('4.395.0', 'custom-build')).toBe(0);
    expect(compareSemver('4.99999999999999999999.0', '4.1.0')).toBe(0);
    expect(compareSemver('4.395.0', '')).toBe(0);
  });

  it('assigns version role labels and tones by backup rank regardless of integration position', () => {
    const integration = makeVersion({
      name: '[INTEGRATION] 9.99.9 mobileharness_lab_server',
      version: '9.99.9',
      status: 'VERSION_STATUS_UNSPECIFIED',
    });
    const latest = makeVersion({status: 'LATEST'});
    const backup = makeVersion({
      version: '4.394.0',
      status: 'VERSION_STATUS_UNSPECIFIED',
    });
    const secondary = makeVersion({
      version: '4.393.0',
      status: 'VERSION_STATUS_UNSPECIFIED',
    });
    const configs = [integration, latest, backup, secondary];

    expect(
      configs.map((cfg, i) => getVersionRoleInfo(cfg, i, configs)),
    ).toEqual([
      {label: 'Integration', tone: 'integration'},
      {label: 'Latest stable', tone: 'latest'},
      {label: 'Backup', tone: 'backup'},
      {label: 'Secondary backup', tone: 'backup'},
    ]);
    expect(isLatestVersion(latest)).toBeTrue();
    expect(isIntegrationVersion(integration)).toBeTrue();
    expect(isIntegrationVersion(backup)).toBeFalse();
  });

  it('builds version card view models with aligned count labels and role tones', () => {
    const configs = [
      makeVersion({version: '4.395.0'}),
      makeVersion({version: '4.394.0', status: 'VERSION_STATUS_UNSPECIFIED'}),
      makeVersion({version: '4.393.0', status: 'VERSION_STATUS_UNSPECIFIED'}),
    ];
    const eligible = [
      makeHost({hostName: 'h1', currentVersion: 'v4.395.0'}),
      makeHost({
        hostName: 'h2',
        currentVersion: '4.395.0',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_ERROR',
      }),
      makeHost({hostName: 'h3', currentVersion: '4.394.0'}),
    ];

    const rows = buildVersionRows(configs, eligible, 1);

    expect(rows[0]).toEqual(
      jasmine.objectContaining({
        roleLabel: 'Latest stable',
        roleTone: 'latest',
        deployCount: 2,
        deployCountNumber: '2',
        deployCountSuffix: 'hosts to deploy',
        runningCount: 1,
        runningCountNumber: '1',
        runningCountSuffix: 'host already running',
        isSelected: false,
      }),
    );
    expect(rows[1]).toEqual(
      jasmine.objectContaining({
        roleLabel: 'Backup',
        roleTone: 'backup',
        deployCount: 2,
        deployCountNumber: '2',
        deployCountSuffix: 'hosts to deploy',
        runningCount: 1,
        runningCountNumber: '1',
        runningCountSuffix: 'host already running',
        isSelected: true,
      }),
    );
    expect(rows[2]).toEqual(
      jasmine.objectContaining({
        roleLabel: 'Secondary backup',
        roleTone: 'backup',
        deployCount: 3,
        deployCountNumber: '3',
        deployCountSuffix: 'hosts to deploy',
        runningCount: 0,
        runningCountNumber: '0',
        runningCountSuffix: 'hosts already running',
        isSelected: false,
      }),
    );
  });

  it('classifies hosts across upgrade, downgrade, deploy, redeploy, and already running', () => {
    const target = makeVersion({version: '4.395.0'});
    const integration = makeVersion({
      name: '[INTEGRATION] 9.99.9 mobileharness_lab_server',
      version: '9.99.9',
      status: 'VERSION_STATUS_UNSPECIFIED',
    });

    expect(
      classifyHostForTarget(makeHost({currentVersion: '4.394.0'}), target),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        currentVersionLabel: '4.394.0',
        currentVersionMuted: false,
        releaseStatusLabel: 'Running',
        releaseStatusDot: 'running',
        releaseStatusTooltip:
          'Daemon Server reports Lab Server is running on this host.',
        changeKind: 'upgrade',
        changeLabel: 'Upgrade',
        changeIcon: 'arrow_upward',
      }),
    );
    expect(
      classifyHostForTarget(makeHost({currentVersion: '4.396.0'}), target),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        changeKind: 'downgrade',
        changeLabel: 'Downgrade',
        changeIcon: 'arrow_downward',
      }),
    );
    expect(
      classifyHostForTarget(makeHost({currentVersion: '4.394.0'}), integration),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        changeKind: 'deploy',
        changeLabel: 'Deploy',
        changeIcon: 'download',
      }),
    );
    expect(
      classifyHostForTarget(makeHost({currentVersion: 'v9.99.9'}), target),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        changeKind: 'deploy',
        changeLabel: 'Deploy',
        changeIcon: 'download',
      }),
    );
    expect(
      classifyHostForTarget(
        makeHost({
          currentVersion: '',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_UNKNOWN',
        }),
        target,
      ),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        currentVersionLabel: 'Unknown',
        currentVersionMuted: true,
        releaseStatusLabel: 'Unknown',
        releaseStatusDot: 'unknown',
        releaseStatusTooltip:
          'Lab Server release status reported by Daemon Server is unknown.',
        changeKind: 'deploy',
      }),
    );
    expect(
      classifyHostForTarget(
        makeHost({
          currentVersion: 'custom-build',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_UNKNOWN',
        }),
        target,
      ),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        currentVersionLabel: 'custom-build',
        currentVersionMuted: false,
        releaseStatusLabel: 'Unknown',
        releaseStatusDot: 'unknown',
        changeKind: 'deploy',
      }),
    );
    expect(
      classifyHostForTarget(makeHost({currentVersion: 'v4.395.0'}), target),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'already_running',
        currentVersionLabel: 'v4.395.0',
        currentVersionMuted: false,
      }),
    );
    expect(
      classifyHostForTarget(
        makeHost({
          currentVersion: '4.395.0',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_ERROR',
        }),
        target,
      ),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        releaseStatusLabel: 'Error',
        releaseStatusDot: 'error',
        releaseStatusTooltip:
          'Daemon Server reported a Lab Server release error (process exited, or start, drain, or stop failed).',
        changeKind: 'redeploy',
        changeLabel: 'Redeploy',
        changeIcon: 'refresh',
      }),
    );
    expect(
      classifyHostForTarget(
        makeHost({
          currentVersion: '4.395.0',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_STOPPED',
        }),
        target,
      ),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        releaseStatusLabel: 'Stopped',
        releaseStatusDot: 'stopped',
        releaseStatusTooltip:
          'Daemon Server reports Lab Server is stopped on this host.',
        changeKind: 'redeploy',
        changeLabel: 'Redeploy',
      }),
    );
    expect(
      classifyHostForTarget(
        makeHost({
          currentVersion: '9.99.9',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_ERROR',
        }),
        integration,
      ),
    ).toEqual(
      jasmine.objectContaining({
        bucket: 'will_deploy',
        changeKind: 'redeploy',
      }),
    );
  });

  it('groups skipped rows with actionable reasons first and leaves active-rollout meta empty without a transition state', () => {
    const hosts = [
      makeHost({
        hostName: 'other-1',
        eligibilityStatus: 'HOST_RELEASE_ELIGIBILITY_STATUS_UNSPECIFIED',
        ineligibilityReason: 'Custom restriction',
      }),
      makeHost({
        hostName: 'other-empty',
        eligibilityStatus: 'HOST_RELEASE_ELIGIBILITY_STATUS_UNSPECIFIED',
        ineligibilityReason: '   ',
      }),
      makeHost({
        hostName: 'fusion-1',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_FUSION_LAB',
      }),
      makeHost({
        hostName: 'core-10',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
      }),
      makeHost({
        hostName: 'core-2',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
      }),
      makeHost({
        hostName: 'glinux-1',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_UNSUPPORTED_HOST_TYPE',
      }),
      makeHost({
        hostName: 'missing-1',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_NOT_FOUND',
      }),
      makeHost({
        hostName: 'active-1',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_RUNNING',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS',
        ineligibilityReason:
          'Host is already included in an active Lab Server rollout.',
      }),
      makeHost({
        hostName: 'prep-1',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_STARTING',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS',
        ineligibilityReason: 'Rollout active (Preparing).',
      }),
      makeHost({
        hostName: 'drain-1',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_DRAINING',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS',
      }),
      makeHost({
        hostName: 'daemon-1',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_DAEMON_NOT_RUNNING',
      }),
      makeHost({
        hostName: 'denied-1',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED',
        ineligibilityReason: 'Missing IAM permission.',
      }),
    ];

    const groups = buildSkippedGroups(buildSkippedRows(hosts));

    expect(
      groups.map((group) => ({
        icon: group.icon,
        title: group.title,
        countText: group.countText,
        guidance: group.guidance,
        items: group.rows.map((row) => [row.host.hostName, row.meta]),
      })),
    ).toEqual([
      {
        icon: 'lock',
        title: 'Missing release permission',
        countText: '1',
        guidance:
          'Request the mobileharness.labdefaultdevice.config permission to release this host.',
        items: [['denied-1', '']],
      },
      {
        icon: 'power_off',
        title: "Daemon Server isn't running",
        countText: '1',
        guidance: '',
        items: [['daemon-1', '']],
      },
      {
        icon: 'sync',
        title: 'Another rollout is in progress',
        countText: '3',
        guidance: 'Wait for the current rollout to finish, then try again.',
        items: [
          ['active-1', ''],
          ['drain-1', 'Draining'],
          ['prep-1', 'Preparing'],
        ],
      },
      {
        icon: 'search_off',
        title: 'Host not found',
        countText: '1',
        guidance: '',
        items: [['missing-1', '']],
      },
      {
        icon: 'block',
        title: "Lab Server release isn't supported on this host type",
        countText: '1',
        guidance: '',
        items: [['glinux-1', '']],
      },
      {
        icon: 'domain',
        title: 'Core Lab hosts are managed centrally',
        countText: '2',
        guidance: '',
        items: [
          ['core-2', ''],
          ['core-10', ''],
        ],
      },
      {
        icon: 'hub',
        title: "Fusion Lab hosts don't run MobileHarness Lab Server",
        countText: '1',
        guidance: '',
        items: [['fusion-1', '']],
      },
      {
        icon: 'info',
        title: "Can't be released",
        countText: '1',
        guidance: '',
        items: [['other-empty', '']],
      },
      {
        icon: 'info',
        title: 'Custom restriction',
        countText: '1',
        guidance: '',
        items: [['other-1', '']],
      },
    ]);
    expect(groups[0].rows[0].tooltip).toBe('Missing IAM permission.');
    expect(groups[2].rows[0].tooltip).toBe(
      'Host is already included in an active Lab Server rollout.',
    );

    const pluralPermissionGroups = buildSkippedGroups(
      buildSkippedRows([
        makeHost({
          hostName: 'denied-1',
          eligibilityStatus:
            'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED',
        }),
        makeHost({
          hostName: 'denied-2',
          eligibilityStatus:
            'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED',
        }),
      ]),
    );
    expect(pluralPermissionGroups[0].guidance).toBe(
      'Request the mobileharness.labdefaultdevice.config permission to release these hosts.',
    );
  });

  it('sorts deploy rows by release state, then change priority, then numeric host name without mutating input', () => {
    const hosts = [
      makeHost({hostName: 'up-10', currentVersion: '4.394.0'}),
      makeHost({hostName: 'up-2', currentVersion: '4.394.0'}),
      makeHost({hostName: 'dep-1', currentVersion: '9.99.9'}),
      makeHost({hostName: 'down-1', currentVersion: '4.396.0'}),
      makeHost({
        hostName: 'unk-1',
        currentVersion: '',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_UNKNOWN',
      }),
      makeHost({
        hostName: 'stop-redep-1',
        currentVersion: '4.395.0',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_STOPPED',
      }),
      makeHost({
        hostName: 'err-up-1',
        currentVersion: '4.394.0',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_ERROR',
      }),
      makeHost({
        hostName: 'err-redep-1',
        currentVersion: '4.395.0',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_ERROR',
      }),
      makeHost({hostName: 'same-10', currentVersion: '4.395.0'}),
      makeHost({hostName: 'same-2', currentVersion: '4.395.0'}),
    ];

    const buckets = buildReviewBuckets(
      hosts,
      makeVersion({version: '4.395.0'}),
    );

    expect(buckets.willDeploy.map((row) => row.host.hostName)).toEqual([
      'err-redep-1',
      'err-up-1',
      'stop-redep-1',
      'unk-1',
      'down-1',
      'dep-1',
      'up-2',
      'up-10',
    ]);
    expect(buckets.alreadyRunning.map((row) => row.host.hostName)).toEqual([
      'same-2',
      'same-10',
    ]);
    expect(hosts[0].hostName).toBe('up-10');
  });

  it('formats zero-eligible sentences, nothing-to-deploy messages, and appended sentences', () => {
    expect(formatAllIneligibleSentence(0)).toBe('No hosts were selected.');
    expect(formatAllIneligibleSentence(1)).toBe(
      "The selected host can't be released.",
    );
    expect(formatAllIneligibleSentence(2)).toBe(
      'Neither selected host can be released.',
    );
    expect(formatAllIneligibleSentence(6)).toBe(
      'None of the 6 selected hosts can be released.',
    );
    expect(formatNothingToDeployMessage(1, 0, '4.395.0')).toBe(
      'The selected host already runs 4.395.0. Nothing will be deployed.',
    );
    expect(formatNothingToDeployMessage(2, 0, '4.395.0')).toBe(
      'Both selected hosts already run 4.395.0. Nothing will be deployed.',
    );
    expect(formatNothingToDeployMessage(3, 0, '4.395.0')).toBe(
      'All 3 selected hosts already run 4.395.0. Nothing will be deployed.',
    );
    expect(formatNothingToDeployMessage(1, 1, '4.395.0')).toBe(
      "1 selected host already runs 4.395.0, and 1 can't be released. Nothing will be deployed.",
    );
    expect(formatNothingToDeployMessage(2, 6, '4.395.0')).toBe(
      "2 selected hosts already run 4.395.0, and 6 can't be released. Nothing will be deployed.",
    );
    expect(appendSentence('', 'Try again.')).toBe('Try again.');
    expect(appendSentence('Host changed', 'Try again.')).toBe(
      'Host changed. Try again.',
    );
    expect(appendSentence('Host changed. ', 'Try again.')).toBe(
      'Host changed. Try again.',
    );
  });

  it('detects FAILED_PRECONDITION across ESF, Envoy, HTTP 400, and wrapped errors', () => {
    expect(
      isFailedPreconditionError({
        status: 400,
        error: {error: {status: 'FAILED_PRECONDITION', message: 'Stale host'}},
      }),
    ).toBeTrue();
    expect(
      isFailedPreconditionError({
        error: {status: 'FAILED_PRECONDITION', message: 'Stale host'},
      }),
    ).toBeTrue();
    expect(
      isFailedPreconditionError({
        status: 400,
        error: {code: 9, message: 'Stale host'},
      }),
    ).toBeTrue();
    expect(
      isFailedPreconditionError({
        status: 400,
        message: 'FAILED_PRECONDITION: host is draining',
      }),
    ).toBeTrue();
    expect(
      isFailedPreconditionError({
        cause: {error: {error: {status: 'FAILED_PRECONDITION'}}},
      }),
    ).toBeTrue();
    expect(
      isFailedPreconditionError({
        status: 400,
        error: {error: {status: 'INVALID_ARGUMENT', message: 'Bad version'}},
      }),
    ).toBeFalse();
    expect(
      isFailedPreconditionError({
        status: 500,
        error: {error: {status: 'INTERNAL', message: 'Downstream error'}},
      }),
    ).toBeFalse();
    expect(isFailedPreconditionError(null)).toBeFalse();
    expect(isFailedPreconditionError('FAILED_PRECONDITION')).toBeFalse();
  });

  it('accepts only absolute http and https URLs in toSafeHttpUrl', () => {
    const encoded =
      'https://rollouts.corp.example.com/rollouts/prodchange-rollout/op%252F1%252Frrui';
    expect(toSafeHttpUrl(` ${encoded} `)).toBe(encoded);
    expect(toSafeHttpUrl('http://localhost:8080/rollout')).toBe(
      'http://localhost:8080/rollout',
    );
    expect(toSafeHttpUrl('javascript:alert(1)')).toBe('');
    expect(toSafeHttpUrl('data:text/html,hi')).toBe('');
    expect(toSafeHttpUrl('/relative/path')).toBe('');
    expect(toSafeHttpUrl('http://[invalid')).toBe('');
    expect(toSafeHttpUrl('')).toBe('');
  });
});
