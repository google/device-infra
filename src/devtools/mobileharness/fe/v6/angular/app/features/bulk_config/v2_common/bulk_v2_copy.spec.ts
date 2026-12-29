import {
  BatchConfigChangeGroup,
  DeviceTarget,
} from '../../../core/models/device_config_models';
import {
  PLACEHOLDER_EXECUTOR,
  PLACEHOLDER_OWNER,
} from '../../../shared/components/config_common/principal_input/principal_input_utils';
import {getDeviceKey} from '../../../shared/utils/device_target_utils';

import {getAllGroupTargetKeys} from './bulk_v2_apply';
import {
  buildAccessConfirmPlan,
  buildFailureBanner,
  buildGroupCautions,
  buildSuccessFacts,
  formatApplyProgress,
  formatApplyWidestLabel,
  formatCurrentHeading,
  formatPrincipalChips,
  formatSelectionLine,
  PRINCIPAL_CHIP_TOOLTIPS,
} from './bulk_v2_copy';

const DEV_1: DeviceTarget = {deviceId: 'd1', hostName: 'h1'};
const DEV_2: DeviceTarget = {deviceId: 'd2', hostName: 'h1'};
const DEV_3: DeviceTarget = {deviceId: 'd3', hostName: 'h3'};

describe('bulk_v2_copy', () => {
  it('formats headings, selection lines, progress, facts, banners, and principals', () => {
    expect(
      formatCurrentHeading({
        what: 'owners',
        noun: 'device',
        updatableCount: 28,
        selectedCount: 40,
      }),
    ).toBe('Current owners on 28 of 40 selected devices');
    expect(
      formatCurrentHeading({
        what: 'owners',
        noun: 'device',
        updatableCount: 4,
        selectedCount: 4,
      }),
    ).toBe('Current owners on selected devices');
    expect(
      formatSelectionLine({
        selectedCount: 2,
        totalCount: 1000,
        noun: 'device',
        keepText: 'owners',
      }),
    ).toBe('2 of 1,000 devices selected.');
    expect(
      formatSelectionLine({
        selectedCount: 0,
        totalCount: 3,
        noun: 'host',
        keepText: 'host admins',
      }),
    ).toBe(
      'No hosts are selected, so existing hosts keep their current host admins.',
    );
    expect(formatApplyWidestLabel(1, 'device')).toBe('Apply to 2 devices');
    expect(formatApplyProgress(0, 100)).toBe(
      'This usually takes a few seconds.',
    );
    expect(formatApplyProgress(100, 250)).toBe('100 of 250 done');
    expect(
      buildSuccessFacts({sameCount: 2, excludedCount: 1, blockedCount: 3}),
    ).toBe('2 already matched. 1 was excluded. 3 can\u2019t be updated.');
    expect(
      buildSuccessFacts({
        sameCount: 1,
        excludedCount: 2,
        blockedCount: 1,
        noun: 'host',
      }),
    ).toBe(
      '1 host already matched. 2 hosts were excluded. 1 host can\u2019t be updated.',
    );
    expect(
      buildFailureBanner({
        failureCount: 2,
        unsureCount: 1,
        updatedCount: 3,
        noun: 'device',
      }),
    ).toEqual({
      title: '2 devices could not be updated',
      detail: 'Updated 3 devices. Couldn\u2019t confirm 1 more.',
    });
    expect(
      buildFailureBanner({
        failureCount: 0,
        unsureCount: 2,
        updatedCount: 0,
        noun: 'host',
      }),
    ).toEqual({
      title: 'Couldn\u2019t confirm the update for 2 hosts',
      detail: 'They may have been updated. Check them again to see.',
    });
    expect(
      formatPrincipalChips([PLACEHOLDER_OWNER, PLACEHOLDER_EXECUTOR, 'alice']),
    ).toEqual(['Unclaimed', 'alice']);
    expect(PRINCIPAL_CHIP_TOOLTIPS.get('Unclaimed')).toBe(PLACEHOLDER_OWNER);
  });

  it('builds singular and plural group cautions across wizard kinds', () => {
    expect(
      buildGroupCautions(
        {devices: [DEV_1], removesCallerAccess: true},
        'owners',
      ),
    ).toEqual(['You would lose access to this device.']);
    expect(
      buildGroupCautions(
        {devices: [DEV_1], removesCallerAccess: true},
        'device_other',
      ),
    ).toEqual([
      'This device gets its host\u2019s default owners. You would lose access to it.',
    ]);
    expect(
      buildGroupCautions(
        {devices: [DEV_1, DEV_2], removesCallerAccess: true},
        'executors',
      ),
    ).toEqual([
      'These devices get their host\u2019s default owners. You would lose access to them.',
    ]);
    expect(
      buildGroupCautions(
        {
          devices: [DEV_1],
          removesCallerAccess: true,
          publicAccessChange:
            'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS',
        },
        'owners',
      ),
    ).toEqual([
      'No owners left. Anyone at Google could change this device and run tests on it.',
    ]);
    expect(
      buildGroupCautions(
        {
          devices: [],
          hostNames: ['h1', 'h2'],
          sharedHostConfig: true,
          sharedDeviceCount: 5,
          publicAccessChange: 'PUBLIC_ACCESS_CHANGE_CLOSES',
        },
        'host_admins',
      ),
    ).toEqual([
      'Open to everyone now. Only host admins can change these hosts afterwards.',
      'These hosts share one configuration with their 5 devices, so their owners change too.',
    ]);
    expect(
      buildGroupCautions(
        {
          devices: [],
          hostNames: ['h1'],
          sharedHostConfig: true,
          sharedDeviceCount: 1,
        },
        'host_default_wifi',
      ),
    ).toEqual([
      'Shares one configuration with its 1 device, so its Wi-Fi changes too.',
    ]);
  });

  it('builds owner, host admin, combined executor, and non-owner confirm plans', () => {
    const ownerGroups: BatchConfigChangeGroup[] = [
      {
        devices: [DEV_1],
        publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS',
      },
      {devices: [DEV_2], removesCallerAccess: true},
    ];
    expect(
      buildAccessConfirmPlan(
        ownerGroups,
        getAllGroupTargetKeys(ownerGroups),
        'owners',
      ),
    ).toEqual({
      acknowledgesAccessLoss: true,
      acknowledgesPublicAccess: true,
      confirm: {
        title: 'Apply these owner changes?',
        items: [
          '1 device will have no owners, so anyone at Google can change it, and run tests on it.',
          'You will lose access to 1 other device.',
        ],
        primaryLabel: 'Apply',
        danger: true,
      },
    });

    const execGroups: BatchConfigChangeGroup[] = [
      {
        devices: [DEV_1],
        publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS',
      },
      {devices: [DEV_2, DEV_3], removesCallerAccess: true},
    ];
    expect(
      buildAccessConfirmPlan(
        execGroups,
        getAllGroupTargetKeys(execGroups),
        'executors',
      ),
    ).toEqual({
      acknowledgesAccessLoss: true,
      acknowledgesPublicAccess: true,
      confirm: {
        title: 'Apply these executor changes?',
        items: [
          '1 device will have no owners or executors, so anyone at Google can run tests on it.',
          'You will lose access to 2 other devices, because they get their host\u2019s default owners.',
        ],
        primaryLabel: 'Apply',
        danger: true,
      },
    });
    expect(
      buildAccessConfirmPlan(
        [
          {
            devices: [DEV_1, DEV_2],
            publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS',
          },
          {devices: [DEV_3], removesCallerAccess: true},
        ],
        new Set([
          getDeviceKey(DEV_1),
          getDeviceKey(DEV_2),
          getDeviceKey(DEV_3),
        ]),
        'executors',
      ).confirm?.items,
    ).toEqual([
      '2 devices will have no owners or executors, so anyone at Google can run tests on them.',
      'You will lose access to 1 other device, because it gets its host\u2019s default owners.',
    ]);

    expect(
      buildAccessConfirmPlan(
        [{devices: [DEV_1], removesCallerAccess: true}],
        new Set([getDeviceKey(DEV_1)]),
        'device_other',
      ).confirm,
    ).toEqual({
      title: 'Lose access to 1 device?',
      message:
        'This device has no saved config yet. Applying gives it one with its host\u2019s default owners, and you aren\u2019t one of them. An owner can add you.',
      primaryLabel: 'Apply',
      danger: true,
    });
    expect(
      buildAccessConfirmPlan(
        [{devices: [DEV_1, DEV_2], removesCallerAccess: true}],
        new Set([getDeviceKey(DEV_1), getDeviceKey(DEV_2)]),
        'device_other',
      ).confirm,
    ).toEqual({
      title: 'Lose access to 2 devices?',
      message:
        'These devices have no saved config yet. Applying gives them one with their host\u2019s default owners, and you aren\u2019t one of them. An owner can add you.',
      primaryLabel: 'Apply',
      danger: true,
    });

    // Clearing all host admins suppresses the lockout prompt while keeping
    // acknowledgesAccessLoss set when the backend flagged it.
    expect(
      buildAccessConfirmPlan(
        [
          {
            hostNames: ['h1'],
            removesCallerAccess: true,
            publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION',
          },
        ],
        new Set(['h1']),
        'host_admins',
      ),
    ).toEqual({
      acknowledgesAccessLoss: true,
      acknowledgesPublicAccess: true,
      confirm: {
        title: 'Leave 1 host without host admins?',
        message: 'Anyone at Google will be able to change its configuration.',
        primaryLabel: 'Leave without host admins',
        danger: true,
      },
    });
    expect(
      buildAccessConfirmPlan(
        [{hostNames: ['h1'], removesCallerAccess: true}],
        new Set(['h1']),
        'host_admins',
      ).confirm,
    ).toEqual({
      title: 'Remove your own access to 1 host?',
      message:
        'You won\u2019t be able to change this host. A host admin can add you back.',
      primaryLabel: 'Remove my access',
      danger: true,
    });
    expect(buildAccessConfirmPlan(ownerGroups, new Set(), 'owners')).toEqual({
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
      confirm: null,
    });
  });

  it('omits shared-host cautions when sharedDeviceCount is zero or omitted', () => {
    expect(
      buildGroupCautions(
        {hostNames: ['h1'], sharedHostConfig: true, sharedDeviceCount: 0},
        'host_admins',
      ),
    ).toEqual([]);
    expect(
      buildGroupCautions(
        {hostNames: ['h1', 'h2'], sharedHostConfig: true},
        'host_default_wifi',
      ),
    ).toEqual([]);
  });

  it('formats host cautions and confirm plans when clearing admins opens tests', () => {
    const oneOpen: BatchConfigChangeGroup = {
      hostNames: ['h1'],
      publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS',
    };
    const twoOpen: BatchConfigChangeGroup = {
      hostNames: ['h1', 'h2'],
      publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS',
    };
    const configOnly: BatchConfigChangeGroup = {
      hostNames: ['h3'],
      publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION',
    };
    const selfLoss: BatchConfigChangeGroup = {
      hostNames: ['h4'],
      removesCallerAccess: true,
    };

    expect(buildGroupCautions(oneOpen, 'host_admins')).toEqual([
      'No host admins left. Anyone at Google could change this host and run tests on its devices.',
    ]);
    expect(buildGroupCautions(twoOpen, 'host_admins')).toEqual([
      'No host admins left. Anyone at Google could change these hosts and run tests on their devices.',
    ]);

    expect(
      buildAccessConfirmPlan([oneOpen], new Set(['h1']), 'host_admins').confirm,
    ).toEqual({
      title: 'Leave 1 host without host admins?',
      message:
        'Anyone at Google will be able to change its configuration, and run tests on its devices.',
      primaryLabel: 'Leave without host admins',
      danger: true,
    });
    expect(
      buildAccessConfirmPlan([twoOpen], new Set(['h1', 'h2']), 'host_admins')
        .confirm,
    ).toEqual({
      title: 'Leave 2 hosts without host admins?',
      message:
        'Anyone at Google will be able to change their configuration, and run tests on their devices.',
      primaryLabel: 'Leave without host admins',
      danger: true,
    });
    expect(
      buildAccessConfirmPlan(
        [twoOpen, configOnly],
        new Set(['h1', 'h2', 'h3']),
        'host_admins',
      ).confirm,
    ).toEqual({
      title: 'Leave 3 hosts without host admins?',
      message:
        'Anyone at Google will be able to change their configuration, and run tests on the devices of 2 of them.',
      primaryLabel: 'Leave without host admins',
      danger: true,
    });

    expect(
      buildAccessConfirmPlan(
        [oneOpen, selfLoss],
        new Set(['h1', 'h4']),
        'host_admins',
      ).confirm?.items,
    ).toEqual([
      '1 host will have no host admins, so anyone at Google can change it, and run tests on its devices.',
      'You will lose access to 1 other host.',
    ]);
    expect(
      buildAccessConfirmPlan(
        [twoOpen, selfLoss],
        new Set(['h1', 'h2', 'h4']),
        'host_admins',
      ).confirm?.items,
    ).toEqual([
      '2 hosts will have no host admins, so anyone at Google can change them, and run tests on their devices.',
      'You will lose access to 1 other host.',
    ]);
    expect(
      buildAccessConfirmPlan(
        [twoOpen, configOnly, selfLoss],
        new Set(['h1', 'h2', 'h3', 'h4']),
        'host_admins',
      ).confirm?.items,
    ).toEqual([
      '3 hosts will have no host admins, so anyone at Google can change them, and run tests on the devices of 2 of them.',
      'You will lose access to 1 other host.',
    ]);
  });
});
