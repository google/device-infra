import {DimensionList} from '../../../../../core/models/device_config_models';
import {
  buildDiscardConfirm,
  buildOpenFilesLink,
  buildOpenHostLink,
  buildReadOnlyLimits,
  buildSaveErrorConfirmation,
  buildWifiSuggestions,
  formatCopyResultMessage,
  formatReadOnlyWifi,
  formatSaveSuccessMessage,
  hasSamePrincipalSet,
  isWifiPasswordOmitted,
  resolveRebootLimits,
  toConfiguredDimensions,
  toDeviceDimensions,
  toEditableWifi,
  toWifiConfig,
} from './single_config_utils';

describe('single_config_utils', () => {
  it('builds Open host and Open files links safely', () => {
    expect(
      buildOpenHostLink('lab/host-1', 'shared', {
        'force_ready': '1p_config_v2',
      }),
    ).toEqual({
      label: 'Open host',
      href: '/hosts/lab%2Fhost-1?force_ready=1p_config_v2&open_config=shared',
      ariaLabel: 'Open host lab/host-1',
    });
    expect(buildOpenHostLink('  ', 'auto', {})).toBeNull();

    expect(
      buildOpenFilesLink('host-1', 'https://example.com/configs/host-1'),
    ).toEqual({
      label: 'Open files',
      href: 'https://example.com/configs/host-1',
      ariaLabel: 'Open Config Pusher files for host-1',
    });
    expect(buildOpenFilesLink('host-1', 'javascript:alert(1)')).toBeNull();
    expect(buildOpenFilesLink('host-1', undefined)).toBeNull();
  });

  it('compares principal sets ignoring case, order, and duplicates', () => {
    expect(hasSamePrincipalSet(['Alice', 'bob'], ['BOB', 'alice', 'bob'])).toBe(
      true,
    );
    expect(hasSamePrincipalSet(['alice'], ['alice', 'carol'])).toBe(false);
  });

  it('round-trips flat device dimensions and deduplicates values per key', () => {
    const grouped = toConfiguredDimensions({
      supported: [
        {name: 'label', value: 'a'},
        {name: 'label', value: 'b'},
        {name: 'label', value: 'a'},
        {name: '', value: 'ignored'},
        {name: 'empty', value: ''},
      ],
      required: [{name: 'pool', value: 'shared'}],
    });
    expect(grouped).toEqual([
      {
        name: 'label',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        values: ['a', 'b'],
      },
      {
        name: 'pool',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        values: ['shared'],
      },
    ]);
    expect(
      toDeviceDimensions([
        ...grouped,
        {
          name: 'blank',
          dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
          values: [],
        },
      ]),
    ).toEqual({
      supported: [
        {name: 'label', value: 'a'},
        {name: 'label', value: 'b'},
      ],
      required: [{name: 'pool', value: 'shared'}],
    });
  });

  it('treats type=none Wi-Fi as empty even when a default SSID is present', () => {
    expect(
      toEditableWifi({
        type: 'none',
        ssid: 'GoogleGuest',
        psk: '',
        scanSsid: false,
      }),
    ).toEqual({ssid: '', psk: '', scanSsid: false});
    expect(
      toEditableWifi({
        type: 'custom',
        ssid: 'lab-5g',
        psk: 'secret',
        scanSsid: true,
      }),
    ).toEqual({ssid: 'lab-5g', psk: 'secret', scanSsid: true});
    expect(toWifiConfig({ssid: '   ', psk: '', scanSsid: false})).toBeUndefined();
    expect(toWifiConfig({ssid: ' lab-5g ', psk: 'pw', scanSsid: true})).toEqual({
      type: 'custom',
      ssid: 'lab-5g',
      psk: 'pw',
      scanSsid: true,
    });
  });

  it('formats read-only Wi-Fi and detects omitted passwords', () => {
    expect(
      formatReadOnlyWifi({
        type: 'none',
        ssid: 'GoogleGuest',
        psk: '',
        scanSsid: false,
      }),
    ).toBe('No network set.');
    expect(
      formatReadOnlyWifi({
        type: 'custom',
        ssid: 'lab-5g',
        psk: '',
        hasPsk: true,
        scanSsid: true,
      }),
    ).toBe('lab-5g, password set, hidden');
    expect(
      formatReadOnlyWifi({
        type: 'custom',
        ssid: 'open-net',
        psk: '',
        hasPsk: false,
        scanSsid: false,
      }),
    ).toBe('open-net, open network');

    expect(
      isWifiPasswordOmitted({ssid: 'lab-5g', hasPsk: true, psk: ''}),
    ).toBe(true);
    expect(
      isWifiPasswordOmitted({ssid: 'lab-5g', hasPsk: true, psk: 'pw'}),
    ).toBe(false);
    expect(
      isWifiPasswordOmitted({
        type: 'none',
        ssid: 'GoogleGuest',
        hasPsk: true,
        psk: '',
        scanSsid: false,
      }),
    ).toBe(false);
  });

  it('ranks Wi-Fi suggestions and keeps host default with hasPsk when psk is absent', () => {
    const response = {
      candidateWifis: [
        {wifi: {ssid: 'fleet-1'}, fleetInUse: {deviceCount: 4}},
        {wifi: {ssid: 'preset-1', psk: 'p'}, curatedPreset: {}},
      ],
    };
    const withHiddenHost = buildWifiSuggestions(
      response,
      {ssid: 'host-net', hasPsk: true, psk: ''},
      'device',
    );
    expect(withHiddenHost.map((item) => item.wifi?.ssid)).toEqual([
      'preset-1',
      'fleet-1',
      'host-net',
    ]);
    expect(withHiddenHost.map((item) => item.meta)).toEqual([
      'Preset',
      'Used on 4 other devices',
      'Default on this host',
    ]);
    expect(withHiddenHost[2]).toEqual({
      wifi: {ssid: 'host-net', psk: '', scanSsid: false},
      hasPsk: true,
      meta: 'Default on this host',
    });

    const withReadableHost = buildWifiSuggestions(
      response,
      {ssid: 'host-net', hasPsk: true, psk: 'pw', scanSsid: true},
      'device',
    );
    expect(withReadableHost[2]).toEqual({
      wifi: {ssid: 'host-net', psk: 'pw', scanSsid: true},
      hasPsk: true,
      meta: 'Default on this host',
    });
  });

  it('resolves reboot limit defaults and formats read-only rows', () => {
    expect(resolveRebootLimits(undefined)).toEqual({
      maxConsecutiveFail: 5,
      maxConsecutiveTest: 10000,
    });
    expect(
      resolveRebootLimits({maxConsecutiveFail: 0, maxConsecutiveTest: 1}),
    ).toEqual({maxConsecutiveFail: 0, maxConsecutiveTest: 1});

    const rows = buildReadOnlyLimits(5, 10000);
    expect(rows).toEqual([
      {
        label: 'Failed tests in a row',
        name: 'max_consecutive_fail',
        valueText: '5',
        description: 'Default. Reboots after 5 failed tests in a row.',
      },
      {
        label: 'Tests between reboots',
        name: 'max_consecutive_test',
        valueText: '10,000',
        description: 'Default. Reboots every 10,000 tests.',
      },
    ]);
  });

  it('builds discard, save-confirmation, and save-success copy', () => {
    expect(buildDiscardConfirm(['Permissions', 'Wi-Fi'])).toEqual({
      title: 'Discard changes?',
      paragraphs: ['Your edits to Permissions and Wi-Fi are not saved.'],
      primary: 'Discard',
      secondary: 'Keep editing',
      danger: true,
    });

    const lockout = buildSaveErrorConfirmation(
      {code: 'SELF_LOCKOUT_DETECTED'},
      {
        noun: 'device',
        hadPrincipals: true,
        afterPrincipals: ['other'],
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(lockout?.spec.title).toBe('Remove your own access to this device?');
    expect(lockout?.spec.primary).toBe('Remove my access');
    expect(lockout?.options).toEqual({
      checkPublicAccess: true,
      overrideSelfLockout: true,
    });
    expect(
      buildSaveErrorConfirmation(
        {code: 'SELF_LOCKOUT_DETECTED'},
        {
          noun: 'device',
          hadPrincipals: true,
          afterPrincipals: ['other'],
          previousOptions: {checkPublicAccess: true, overrideSelfLockout: true},
        },
      ),
    ).toBeNull();

    const publicHost = buildSaveErrorConfirmation(
      {code: 'PUBLIC_ACCESS_DETECTED'},
      {
        noun: 'host',
        hadPrincipals: true,
        afterPrincipals: [],
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(publicHost?.spec.title).toBe('Leave this host without host admins?');
    expect(publicHost?.spec.paragraphs).toEqual([
      'Anyone at Google will be able to change its configuration.',
    ]);
    expect(publicHost?.options.overridePublicAccess).toBe(true);

    const publicTests = buildSaveErrorConfirmation(
      {code: 'PUBLIC_ACCESS_DETECTED'},
      {
        noun: 'device',
        hadPrincipals: false,
        afterPrincipals: [],
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(publicTests?.spec.title).toBe(
      'Let anyone run tests on this device?',
    );
    expect(publicTests?.spec.paragraphs).toEqual([
      'It has no owners. Without executors, anyone at Google can run tests on it.',
    ]);
    expect(publicTests?.spec.primary).toBe('Remove executors');

    const sharedHostExecutors = buildSaveErrorConfirmation(
      {code: 'PUBLIC_ACCESS_DETECTED'},
      {
        noun: 'host',
        hadPrincipals: false,
        afterPrincipals: [],
        sharedHost: true,
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(sharedHostExecutors?.spec.title).toBe(
      'Let anyone run tests on this host\u2019s devices?',
    );
    expect(sharedHostExecutors?.spec.paragraphs).toEqual([
      'This host has no host admins. Without executors, anyone at Google can run tests on all its devices.',
    ]);
    expect(sharedHostExecutors?.spec.primary).toBe('Remove executors');

    const defaultHostExecutors = buildSaveErrorConfirmation(
      {code: 'PUBLIC_ACCESS_DETECTED'},
      {
        noun: 'host',
        hadPrincipals: false,
        afterPrincipals: [],
        sharedHost: false,
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(defaultHostExecutors?.spec.title).toBe(
      'Remove all default executors?',
    );
    expect(defaultHostExecutors?.spec.paragraphs).toEqual([
      'This host has no host admins. Without executors, anyone at Google may be able to run tests on new devices.',
    ]);
    expect(defaultHostExecutors?.spec.primary).toBe('Remove executors');

    const combinedClear = buildSaveErrorConfirmation(
      {code: 'CONFIRMATION_REQUIRED', message: 'Confirm both.'},
      {
        noun: 'device',
        hadPrincipals: true,
        afterPrincipals: [],
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(combinedClear?.spec.title).toBe('Leave this device without owners?');
    expect(combinedClear?.options).toEqual({
      checkPublicAccess: true,
      overrideSelfLockout: true,
      overridePublicAccess: true,
    });

    const sharedHostNoExecutors = buildSaveErrorConfirmation(
      {code: 'CONFIRMATION_REQUIRED'},
      {
        noun: 'host',
        hadPrincipals: true,
        afterPrincipals: [],
        sharedHost: true,
        hasExecutorsAfter: false,
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(sharedHostNoExecutors?.spec.title).toBe(
      'Leave this host without host admins?',
    );
    expect(sharedHostNoExecutors?.spec.paragraphs).toEqual([
      'Anyone at Google will be able to change its configuration and run tests on its devices.',
    ]);

    const sharedHostWithExecutors = buildSaveErrorConfirmation(
      {code: 'CONFIRMATION_REQUIRED'},
      {
        noun: 'host',
        hadPrincipals: true,
        afterPrincipals: [],
        sharedHost: true,
        hasExecutorsAfter: true,
        previousOptions: {checkPublicAccess: true},
      },
    );
    expect(sharedHostWithExecutors?.spec.paragraphs).toEqual([
      'Anyone at Google will be able to change its configuration.',
    ]);

    // At most one confirmation per save.
    expect(
      buildSaveErrorConfirmation(
        {code: 'PUBLIC_ACCESS_DETECTED'},
        {
          noun: 'device',
          hadPrincipals: true,
          afterPrincipals: [],
          previousOptions: {checkPublicAccess: true, overrideSelfLockout: true},
        },
      ),
    ).toBeNull();

    expect(
      buildSaveErrorConfirmation(
        {code: 'VALIDATION_ERROR', message: 'Bad'},
        {
          noun: 'device',
          hadPrincipals: true,
          afterPrincipals: ['alice'],
          previousOptions: {checkPublicAccess: true},
        },
      ),
    ).toBeNull();

    expect(formatSaveSuccessMessage('dev-1', true)).toBe(
      'Saved. Access changes can take up to 5 minutes.',
    );
    expect(formatSaveSuccessMessage('dev-1', false)).toBe(
      'Saved configuration for dev-1',
    );
    expect(formatCopyResultMessage('dev-2', false, false)).toBe(
      'Copied from dev-2. Save to apply.',
    );
    expect(formatCopyResultMessage('dev-2', true, false)).toBe(
      'Copied from dev-2. Wi-Fi was left out, because you can\u2019t see its password.',
    );
    expect(formatCopyResultMessage('dev-2', true, true)).toBe(
      'Nothing was copied from dev-2, because you can\u2019t see its Wi-Fi password.',
    );
  });
});
