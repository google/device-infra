import {
  allGroupsMatchWifiTarget,
  getWifiContextNote,
  getWifiEmptyReviewText,
  getWifiFollowUpCopy,
  getWifiInitialDraft,
  getWifiRemoveSharedNote,
  getWifiSameText,
  getWifiSuccessFallback,
  isPasswordOmittedGroup,
  toCurrentWifiRows,
  toTargetDeviceWifi,
  toWifiReviewGroups,
  toWifiSuggestion,
} from './bulk_v2_wifi_utils';

describe('bulk_v2_wifi_utils', () => {
  it('computes initial drafts and keeps omitted-password groups unmatched', () => {
    const omitted = {ssid: 'CorpLab', hasPsk: true, scanSsid: true};
    const open = {ssid: 'OpenLab', hasPsk: false, scanSsid: false};

    expect(isPasswordOmittedGroup(omitted)).toBeTrue();
    expect(isPasswordOmittedGroup({...omitted, psk: 'example-pass'})).toBeFalse();
    expect(getWifiInitialDraft([omitted])).toEqual({
      wifi: {ssid: 'CorpLab', psk: '', scanSsid: true},
      passwordRequired: true,
    });
    expect(
      getWifiInitialDraft([omitted], {ssid: 'Preset', psk: 'pw', scanSsid: false}),
    ).toEqual({
      wifi: {ssid: 'Preset', psk: 'pw', scanSsid: false},
      passwordRequired: false,
    });
    expect(getWifiInitialDraft([omitted, open])).toEqual({
      wifi: {ssid: '', psk: '', scanSsid: false},
      passwordRequired: false,
    });

    expect(
      allGroupsMatchWifiTarget([omitted], {
        ssid: 'CorpLab',
        psk: '',
        scanSsid: true,
      }),
    ).toBeFalse();
    expect(
      allGroupsMatchWifiTarget([open], {
        ssid: ' OpenLab ',
        psk: '',
        scanSsid: false,
      }),
    ).toBeTrue();

    const rows = toCurrentWifiRows(
      [omitted, open, {ssid: ''}],
      {ssid: 'CorpLab', psk: '', scanSsid: true},
      'set',
    );
    expect(rows[0].isActive).toBeFalse();
    expect(rows[0].requiresPassword).toBeTrue();
    expect(rows[0].securityText).toBe('Password protected, hidden');
    expect(rows[2].isUnset).toBeTrue();
    expect(rows[2].label).toBe('No Wi-Fi');
  });

  it('formats suggestion metadata across host defaults, fleet usage, and presets', () => {
    expect(
      toWifiSuggestion({
        wifi: {ssid: 'A'},
        hasPsk: true,
        hostDefault: {hostCount: 1},
      }),
    ).toEqual({
      wifi: {ssid: 'A', psk: '', scanSsid: false},
      hasPsk: true,
      meta: 'Default on 1 host',
    });
    expect(
      toWifiSuggestion({wifi: {ssid: 'B'}, hostDefault: {hostCount: 3}}).meta,
    ).toBe('Default on 3 hosts');
    expect(
      toWifiSuggestion({wifi: {ssid: 'C'}, fleetInUse: {deviceCount: 4}}).meta,
    ).toBe('Used on 4 other devices');
    expect(
      toWifiSuggestion({wifi: {ssid: 'C1'}, fleetInUse: {deviceCount: 1}}).meta,
    ).toBe('Used on 1 other device');
    expect(
      toWifiSuggestion({wifi: {ssid: 'D'}, curatedPreset: {}}).meta,
    ).toBe('Preset network');
  });

  it('formats Step 1 notes, Review lines, success fallbacks, payloads, and rows', () => {
    const open = [{ssid: 'OpenLab', hasPsk: false, scanSsid: false}];
    expect(
      getWifiContextNote({
        groups: open,
        target: {ssid: 'OpenLab', psk: '', scanSsid: false},
        updatableCount: 2,
        selectedCount: 3,
        noun: 'device',
        hasSuggestions: true,
      }),
    ).toBe(
      'All 2 devices that can be updated currently use OpenLab. Edit fields or select another network.',
    );
    expect(
      getWifiContextNote({
        groups: [{ssid: ''}],
        target: {ssid: '', psk: '', scanSsid: false},
        updatableCount: 1,
        selectedCount: 1,
        noun: 'device',
        hasSuggestions: false,
      }),
    ).toBe('No Wi-Fi is currently set on the selected device.');
    expect(
      getWifiContextNote({
        groups: [{ssid: ''}],
        target: {ssid: '', psk: '', scanSsid: false},
        updatableCount: 1,
        selectedCount: 2,
        noun: 'host',
        hasSuggestions: false,
      }),
    ).toBe('No Wi-Fi is currently set on the host that can be updated.');
    expect(
      getWifiRemoveSharedNote({
        groups: open,
        updatableCount: 2,
        selectedCount: 2,
        noun: 'device',
      }),
    ).toBe('All 2 selected devices currently use OpenLab.');

    expect(
      getWifiSameText({sameCount: 1, noun: 'device', isRemove: false}),
    ).toBe('1 selected device already uses this Wi-Fi network.');
    expect(
      getWifiSameText({sameCount: 2, noun: 'host', isRemove: true}),
    ).toBe('2 selected hosts already have Wi-Fi unset.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 1,
        selectedCount: 1,
        noun: 'device',
        isRemove: false,
      }),
    ).toBe('The selected device already uses this Wi-Fi network.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 1,
        selectedCount: 1,
        noun: 'host',
        isRemove: true,
      }),
    ).toBe('The selected host already has Wi-Fi unset.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 2,
        selectedCount: 2,
        noun: 'device',
        isRemove: false,
      }),
    ).toBe('All 2 selected devices already use this Wi-Fi network.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 1,
        selectedCount: 2,
        noun: 'device',
        isRemove: true,
      }),
    ).toBe('The device that can be updated already has Wi-Fi unset.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 1,
        selectedCount: 2,
        noun: 'host',
        isRemove: false,
      }),
    ).toBe('The host that can be updated already uses this Wi-Fi network.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 2,
        selectedCount: 3,
        noun: 'device',
        isRemove: false,
      }),
    ).toBe('All 2 devices that can be updated already use this Wi-Fi network.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 2,
        selectedCount: 3,
        noun: 'host',
        isRemove: true,
      }),
    ).toBe('All 2 hosts that can be updated already have Wi-Fi unset.');
    expect(
      getWifiEmptyReviewText({
        sameCount: 0,
        selectedCount: 2,
        noun: 'device',
        isRemove: true,
      }),
    ).toBe('No selected devices can be updated.');

    expect(
      getWifiSuccessFallback({noun: 'device', isRemove: true, ssid: ''}),
    ).toBe('Removed default Wi-Fi from every updated device.');
    expect(
      getWifiSuccessFallback({noun: 'host', isRemove: true, ssid: ''}),
    ).toBe('Removed the default Wi-Fi from every updated host.');
    expect(
      getWifiSuccessFallback({noun: 'device', isRemove: false, ssid: 'Lab'}),
    ).toBe('Every updated device now uses Lab.');

    expect(toTargetDeviceWifi('remove', {ssid: 'Lab'})).toEqual({
      clearWifi: {},
    });
    expect(
      toTargetDeviceWifi('set', {ssid: ' Lab ', psk: 'pw', scanSsid: true}),
    ).toEqual({wifi: {ssid: 'Lab', psk: 'pw', scanSsid: true}});

    expect(
      toWifiReviewGroups(
        [{devices: [{deviceId: 'd1'}], addedValues: ['Lab'], removesCallerAccess: true}],
        'device_other',
      )[0].cautions,
    ).toEqual([
      'This device gets its host\u2019s default owners. You would lose access to it.',
    ]);
  });

  it('formats host default Wi-Fi follow-up copy up to and above 1,000 devices', () => {
    expect(
      getWifiFollowUpCopy({
        totalDeviceCount: 0,
        targetCount: 0,
        updatedHostCount: 1,
      }),
    ).toBeNull();
    expect(
      getWifiFollowUpCopy({
        totalDeviceCount: 5,
        targetCount: 0,
        updatedHostCount: 1,
      }),
    ).toBeNull();
    expect(
      getWifiFollowUpCopy({
        totalDeviceCount: 1,
        targetCount: 1,
        updatedHostCount: 1,
      }),
    ).toEqual({
      line: '1 device on this host keeps its own Wi-Fi setting.',
      buttonLabel: 'Configure Wi-Fi on 1 device',
    });
    expect(
      getWifiFollowUpCopy({
        totalDeviceCount: 5,
        targetCount: 5,
        updatedHostCount: 2,
      }),
    ).toEqual({
      line: '5 devices on these hosts keep their own Wi-Fi setting.',
      buttonLabel: 'Configure Wi-Fi on 5 devices',
    });
    expect(
      getWifiFollowUpCopy({
        totalDeviceCount: 1200,
        targetCount: 1000,
        updatedHostCount: 2,
      }),
    ).toEqual({
      line: '1,200 devices on these hosts keep their own Wi-Fi setting. You can configure 1,000 at a time.',
      buttonLabel: 'Configure Wi-Fi on 1,000 devices',
    });
  });
});
