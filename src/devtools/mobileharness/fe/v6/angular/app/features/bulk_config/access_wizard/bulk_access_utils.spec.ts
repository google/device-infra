import {
  PLACEHOLDER_EXECUTOR,
  PLACEHOLDER_OWNER,
} from '../../../shared/components/config_common/principal_input/principal_input_utils';

import {
  buildAccessSuggestions,
  buildDeviceAccessChange,
  buildPrincipalChange,
  buildRemovableNamesLower,
  canProceedAccess,
  createRetryPicked,
  getAccessFieldSpec,
  getAccessInputSupport,
  getAccessNoChangeText,
  getAccessSameText,
  getAccessTargetLabel,
  getPickedForMode,
  isSamePrincipalSet,
  toAccessReviewGroups,
  withPickedForMode,
} from './bulk_access_utils';

describe('bulk_access_utils', () => {
  it('returns field specs and manages per-mode principal drafts', () => {
    const owners = getAccessFieldSpec('owners');
    const executors = getAccessFieldSpec('executors');

    expect(owners.title).toBe('Configure owners');
    expect(owners.showUnclaimed).toBeTrue();
    expect(owners.absent('bob')).toBe(
      'bob doesn\u2019t own any of these devices.',
    );
    expect(executors.title).toBe('Configure executors');
    expect(executors.showUnclaimed).toBeFalse();
    expect(executors.absent('bob')).toBe(
      'bob isn\u2019t an executor of any of these devices.',
    );

    const initial = {add: [], remove: [], replace: null};
    expect(getPickedForMode(initial, 'replace')).toEqual([]);
    const updated = withPickedForMode(initial, 'add', ['alice']);
    expect(getPickedForMode(updated, 'add')).toEqual(['alice']);
    expect(createRetryPicked('remove', ['bob'])).toEqual({
      add: [],
      remove: ['bob'],
      replace: null,
    });
  });

  it('evaluates canProceedAccess and no-change support across modes', () => {
    const owners = getAccessFieldSpec('owners');
    const executors = getAccessFieldSpec('executors');
    const usages = [
      {principal: 'alice', targetCount: 2},
      {principal: 'bob', targetCount: 1},
    ];
    const counts = new Map([
      ['alice', 2],
      ['bob', 1],
    ]);
    const removable = buildRemovableNamesLower(usages, true, 1);

    expect(removable.has(PLACEHOLDER_OWNER.toLowerCase())).toBeTrue();
    expect(
      buildRemovableNamesLower(usages, false, 1).has(
        PLACEHOLDER_OWNER.toLowerCase(),
      ),
    ).toBeFalse();

    const addNoop = canProceedAccess({
      mode: 'add',
      names: ['alice'],
      updatableCount: 2,
      hasInputProblem: false,
      usageCountByName: counts,
      removableNamesLower: removable,
      sharedList: null,
      showUnclaimed: true,
    });
    expect(addNoop).toBeFalse();
    expect(
      getAccessNoChangeText({
        spec: owners,
        mode: 'add',
        names: ['alice'],
        updatableCount: 2,
        selectedCount: 2,
        hasInputProblem: false,
        canProceed: addNoop,
      }),
    ).toBe('Already on all 2 devices. Nothing to add.');

    expect(
      canProceedAccess({
        mode: 'add',
        names: ['bob'],
        updatableCount: 2,
        hasInputProblem: false,
        usageCountByName: counts,
        removableNamesLower: removable,
        sharedList: null,
        showUnclaimed: true,
      }),
    ).toBeTrue();

    expect(
      canProceedAccess({
        mode: 'remove',
        names: ['ALICE'],
        updatableCount: 2,
        hasInputProblem: false,
        usageCountByName: counts,
        removableNamesLower: removable,
        sharedList: null,
        showUnclaimed: true,
      }),
    ).toBeTrue();

    const replaceNoop = canProceedAccess({
      mode: 'replace',
      names: ['alice'],
      updatableCount: 2,
      hasInputProblem: false,
      usageCountByName: counts,
      removableNamesLower: removable,
      sharedList: ['alice', PLACEHOLDER_EXECUTOR],
      showUnclaimed: false,
    });
    expect(replaceNoop).toBeFalse();
    expect(
      getAccessNoChangeText({
        spec: executors,
        mode: 'replace',
        names: ['alice'],
        updatableCount: 2,
        selectedCount: 2,
        hasInputProblem: false,
        canProceed: replaceNoop,
      }),
    ).toBe('All 2 devices already have exactly this executor.');

    expect(
      getAccessInputSupport(executors, 'add', ''),
    ).toEqual({
      text: 'Current executors stay. Owners can always run tests.',
    });
    expect(getAccessInputSupport(owners, 'remove', '')).toEqual({
      text: 'Everyone else stays. You can exclude devices on the next step.',
    });
    expect(getAccessInputSupport(owners, 'replace', '')).toEqual({
      text: 'Updated devices get exactly these owners.',
    });
    expect(getAccessInputSupport(owners, 'add', 'Custom')).toEqual({
      text: 'Custom',
    });
    expect(isSamePrincipalSet(['a', 'b'], ['b', 'a'])).toBeTrue();
    expect(isSamePrincipalSet(['a'], ['a', 'b'])).toBeFalse();
  });

  it('uses singular no-change copy and suggestion meta for one updatable target', () => {
    const owners = getAccessFieldSpec('owners');
    const executors = getAccessFieldSpec('executors');

    expect(
      getAccessNoChangeText({
        spec: owners,
        mode: 'add',
        names: ['alice'],
        updatableCount: 1,
        selectedCount: 1,
        hasInputProblem: false,
        canProceed: false,
      }),
    ).toBe('Already on the selected device. Nothing to add.');
    expect(
      getAccessNoChangeText({
        spec: owners,
        mode: 'add',
        names: ['alice'],
        updatableCount: 1,
        selectedCount: 3,
        hasInputProblem: false,
        canProceed: false,
      }),
    ).toBe('Already on the device that can be updated. Nothing to add.');
    expect(
      getAccessNoChangeText({
        spec: executors,
        mode: 'replace',
        names: ['alice'],
        updatableCount: 1,
        selectedCount: 1,
        hasInputProblem: false,
        canProceed: false,
      }),
    ).toBe('The selected device already has exactly this executor.');
    expect(
      getAccessNoChangeText({
        spec: owners,
        mode: 'replace',
        names: ['alice', 'bob'],
        updatableCount: 1,
        selectedCount: 2,
        hasInputProblem: false,
        canProceed: false,
      }),
    ).toBe('The device that can be updated already has exactly these owners.');

    expect(
      buildAccessSuggestions({
        mode: 'remove',
        noun: 'device',
        singular: 'owner',
        updatableCount: 1,
        realUsages: [{principal: 'alice', targetCount: 1}],
        candidatePrincipals: [{principal: 'carol', targetCount: 4}],
      }),
    ).toEqual([{name: 'alice', meta: 'Current owner'}]);
    expect(
      buildAccessSuggestions({
        mode: 'replace',
        noun: 'device',
        singular: 'executor',
        updatableCount: 1,
        realUsages: [{principal: 'alice', targetCount: 1}],
        candidatePrincipals: [{principal: 'carol', targetCount: 4}],
      }),
    ).toEqual([
      {name: 'alice', meta: 'Current executor'},
      {name: 'carol', meta: 'Used on 4 devices'},
    ]);
  });

  it('builds suggestions, Review labels, payloads, and mapped Review groups', () => {
    const owners = getAccessFieldSpec('owners');
    const realUsages = [
      {principal: 'alice', targetCount: 2},
      {principal: 'bob', targetCount: 1},
    ];
    const candidates = [
      {principal: 'alice', targetCount: 10},
      {principal: 'carol', targetCount: 3},
    ];

    expect(
      buildAccessSuggestions({
        mode: 'add',
        noun: 'device',
        singular: 'owner',
        updatableCount: 2,
        realUsages,
        candidatePrincipals: candidates,
      }),
    ).toEqual([
      {name: 'bob', meta: '1 of 2 devices'},
      {name: 'carol', meta: 'Used on 3 devices'},
    ]);
    expect(
      buildAccessSuggestions({
        mode: 'remove',
        noun: 'device',
        singular: 'owner',
        updatableCount: 2,
        realUsages,
        candidatePrincipals: candidates,
      }),
    ).toEqual([
      {name: 'alice', meta: '2 of 2 devices'},
      {name: 'bob', meta: '1 of 2 devices'},
    ]);

    expect(getAccessTargetLabel(owners, 'replace')).toBe('Replace all owners');
    expect(
      getAccessSameText({spec: owners, mode: 'add', sameCount: 1, nameCount: 1}),
    ).toBe('1 selected device already has this owner.');
    expect(
      getAccessSameText({
        spec: owners,
        mode: 'remove',
        sameCount: 2,
        nameCount: 2,
      }),
    ).toBe('2 selected devices don\u2019t have these owners.');
    expect(
      getAccessSameText({
        spec: owners,
        mode: 'replace',
        sameCount: 1,
        nameCount: 2,
      }),
    ).toBe('1 selected device already has exactly these owners.');

    expect(buildPrincipalChange('add', ['alice'])).toEqual({
      add: {principals: ['alice']},
    });
    expect(buildDeviceAccessChange('executors', 'replace', ['bob'])).toEqual({
      executors: {replaceAll: {principals: ['bob']}},
    });

    const rows = toAccessReviewGroups(
      [
        {
          devices: [{deviceId: 'd1', hostName: 'h1'}],
          keptValues: [PLACEHOLDER_EXECUTOR, 'alice'],
          removedValues: [PLACEHOLDER_OWNER],
          addedValues: ['bob'],
          removesCallerAccess: true,
        },
      ],
      'owners',
    );
    expect(rows).toEqual([
      {
        devices: [{deviceId: 'd1', hostName: 'h1'}],
        hostNames: undefined,
        hostCount: undefined,
        keptChips: ['alice'],
        removedChips: ['Unclaimed'],
        addedChips: ['bob'],
        cautions: ['You would lose access to this device.'],
      },
    ]);
  });

  it('returns host_admins metadata and maps shared-host cautions', () => {
    const spec = getAccessFieldSpec('host_admins');

    expect(spec).toEqual(
      jasmine.objectContaining({
        title: 'Configure host admins',
        one: 'host admin',
        many: 'host admins',
        noun: 'host',
        nounCap: 'Hosts',
        none: 'No host admins',
        role: 'host_admin',
        addSupport:
          'Current host admins stay. New devices start with them as owners.',
        emptyTip: 'No selected host has admins',
        showUnclaimed: true,
      }),
    );
    expect(spec.deviceField).toBeUndefined();
    expect(spec.absent('bob')).toBe(
      'bob isn\u2019t an admin of any of these hosts.',
    );
    expect(
      Array.from(buildRemovableNamesLower([], spec.showUnclaimed, 3)),
    ).toEqual([PLACEHOLDER_OWNER.toLowerCase()]);

    const rows = toAccessReviewGroups(
      [
        {
          hostNames: ['h1'],
          removedValues: ['alice'],
          publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION',
          sharedHostConfig: true,
          sharedDeviceCount: 2,
        },
      ],
      'host_admins',
    );
    expect(rows[0].cautions).toEqual([
      'No host admins left. Anyone at Google could change this host.',
      'Shares one configuration with its 2 devices, so their owners change too.',
    ]);
  });

  it('keeps host admin candidates ordered without meta and formats singular current meta', () => {
    const spec = getAccessFieldSpec('host_admins');
    const realUsages = [{principal: 'alice', targetCount: 1}];
    const candidatePrincipals = [
      {principal: 'zoe', targetCount: 12},
      {principal: 'alice', targetCount: 0},
      {principal: 'bob', targetCount: 0},
    ];

    expect(
      buildAccessSuggestions({
        mode: 'replace',
        noun: spec.noun,
        singular: spec.one,
        updatableCount: 1,
        realUsages,
        candidatePrincipals,
      }),
    ).toEqual([
      {name: 'alice', meta: 'Current host admin'},
      {name: 'zoe', meta: ''},
      {name: 'bob', meta: ''},
    ]);
    expect(
      buildAccessSuggestions({
        mode: 'add',
        noun: spec.noun,
        singular: spec.one,
        updatableCount: 1,
        realUsages,
        candidatePrincipals,
      }),
    ).toEqual([
      {name: 'zoe', meta: ''},
      {name: 'bob', meta: ''},
    ]);
  });
});
