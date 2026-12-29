import {DimensionList} from '../../../../../core/models/device_config_models';
import {buildDefaultConfigItems} from '../../../../../shared/components/config_common/default_config_table/default_config_table';
import {PLACEHOLDER_OWNER} from '../../../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  buildApplyAccessConfirm,
  buildApplyGroupCautions,
  buildApplyItemPart,
  buildApplySummaryDiff,
  buildHostDefaultChanges,
  buildPostSaveOfferConfirm,
  buildSwitchFailureView,
  buildSwitchSummary,
  collectApplyAccessStats,
  computeCurrentDefaultItems,
  filterOfferableChanges,
  getWifiPasswordDiff,
  toDefaultConfigDriftState,
  toHostDefaultConfigItemKey,
  toItemKeyString,
} from './host_defaults_flow_utils';

describe('host_defaults_flow_utils', () => {
  const savedItems = buildDefaultConfigItems({
    owners: ['alice'],
    executors: ['ci'],
    wifi: {ssid: 'corp', scanSsid: false},
    dimensions: [
      {
        name: 'a',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        values: ['1'],
      },
      {
        name: 'b',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        values: ['2'],
      },
    ],
    maxConsecutiveFail: 5,
    maxConsecutiveTest: 10000,
  });

  it('keeps emptied and removed dimensions in place and marks invalid limits', () => {
    const items = computeCurrentDefaultItems(
      savedItems,
      {
        owners: ['ALICE'],
        executors: ['ci'],
        wifi: {ssid: 'corp', scanSsid: false},
        dimensions: [
          {
            name: 'a',
            dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
            values: [],
          },
        ],
        maxConsecutiveFail: null,
        maxConsecutiveTest: 10000,
      },
      {wifiDirty: true},
    );
    expect(items.find((i) => i.key === 'owners')?.changed).toBeFalse();
    expect(items.find((i) => i.key === 'wifi')?.changed).toBeTrue();
    expect(items.find((i) => i.key === 'dimensions')).toBeUndefined();
    const rowA = items.find((i) => i.key === 'supported:a')!;
    const rowB = items.find((i) => i.key === 'required:b')!;
    expect(rowA.none).toBe('No values');
    expect(rowB.none).toBe('Removed');
    expect(items.indexOf(rowA)).toBeLessThan(items.indexOf(rowB));
    expect(items.find((i) => i.key === 'fails')?.none).toBe(
      'Not a valid number',
    );
  });

  it('round-trips item keys and builds drift state', () => {
    for (const item of savedItems) {
      const wire = toHostDefaultConfigItemKey(item)!;
      expect(toItemKeyString(wire)).toBe(item.key);
    }
    const drift = toDefaultConfigDriftState({
      deviceCount: 4,
      volatileIdDeviceCount: 1,
      differingDeviceCount: 2,
      items: [
        {
          item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'},
          differingDeviceCount: 2,
          alreadyMatchesCount: 2,
        },
      ],
    });
    expect(drift.state).toBe('ready');
    if (drift.state === 'ready') {
      expect(drift.deviceCount).toBe(4);
      expect(drift.differing.get('owners')).toBe(2);
    }
  });

  it('filters offerable changes and formats Wi-Fi password diffs and offers', () => {
    expect(
      getWifiPasswordDiff(
        {ssid: 'corp', psk: '', scanSsid: false},
        false,
        {ssid: 'corp', psk: 'p1', scanSsid: false},
      ),
    ).toBe('added');
    expect(
      getWifiPasswordDiff(
        {ssid: 'corp', psk: 'p1', scanSsid: false},
        true,
        {ssid: 'corp', psk: 'p2', scanSsid: false},
      ),
    ).toBe('changed');
    expect(
      getWifiPasswordDiff(
        {ssid: 'corp', psk: 'p1', scanSsid: false},
        true,
        {ssid: 'corp', psk: '', scanSsid: false},
      ),
    ).toBe('removed');

    const cleared = computeCurrentDefaultItems(
      savedItems,
      {
        owners: [],
        executors: [],
        wifi: {ssid: '', scanSsid: false},
        dimensions: [],
        maxConsecutiveFail: 3,
        maxConsecutiveTest: 10000,
      },
      {wifiDirty: true},
    );
    const offered = filterOfferableChanges(
      buildHostDefaultChanges(savedItems, cleared),
    );
    expect(offered.map((c) => c.item.key)).toEqual([
      'supported:a',
      'required:b',
      'fails',
    ]);
    expect(buildPostSaveOfferConfirm(2, offered).paragraphs[0]).toBe(
      'Your changes are saved. 2 devices on this host still have other values for a, b and reboot limits, until you update them.',
    );

    const wifiItem = savedItems.find((i) => i.key === 'wifi')!;
    expect(
      buildApplySummaryDiff({
        item: wifiItem,
        before: ['corp'],
        wifiPasswordDiff: 'changed',
      }),
    ).toEqual({
      keptValues: ['corp'],
      removedValues: [],
      addedValues: ['New password'],
    });
    expect(
      buildApplySummaryDiff({
        item: wifiItem,
        before: ['corp'],
        wifiPasswordDiff: 'removed',
      })?.removedValues,
    ).toEqual(['Password']);
  });

  it('builds apply parts, skips owners hint, and formats cautions and confirms', () => {
    const ownersItem = savedItems[0];
    const execItem = savedItems[1];
    const part = buildApplyItemPart(
      {item: ownersItem},
      {
        item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'},
        differingDeviceCount: 1,
        alreadyMatchesCount: 0,
        groups: [
          {
            devices: [{deviceId: 'd1', hostName: 'host-1'}],
            removedValues: [PLACEHOLDER_OWNER],
            addedValues: ['alice'],
            removesCallerAccess: true,
          },
        ],
      },
    )!;
    expect(part.itemHint).toBe('');
    expect(part.keptWord).toBe('owner');
    expect(part.step.drift.groups?.[0].devices).toEqual([{deviceId: 'd1'}]);
    expect(part.step.drift.groups?.[0].removedValues).toEqual(['Unclaimed']);
    expect(part.step.drift.groups?.[0].cautions).toEqual([
      'You would lose access to this device.',
    ]);
    expect(
      buildApplyGroupCautions(execItem, {
        devices: [{deviceId: 'd2'}],
        removesCallerAccess: true,
        publicAccessChange: 'PUBLIC_ACCESS_CHANGE_CLOSES',
      }),
    ).toEqual([
      'This device gets its host\u2019s default owners. You would lose access to it.',
      'Open to everyone now. Only executors can run tests afterwards.',
    ]);

    const ownerConfirm = buildApplyAccessConfirm(
      collectApplyAccessStats([{part, deviceIds: ['d1']}]),
    )!;
    expect(ownerConfirm.spec.title).toBe('Apply these owner changes?');
    expect(ownerConfirm.acknowledgesAccessLoss).toBeTrue();
    expect(ownerConfirm.acknowledgesPublicAccess).toBeFalse();

    const combinedExec = buildApplyAccessConfirm({
      ownerAccessLossCount: 0,
      otherAccessLossCount: 1,
      opensConfigCount: 0,
      opensConfigAndTestsCount: 0,
      opensTestsCount: 2,
    })!;
    expect(combinedExec.spec.title).toBe('Apply these executor changes?');
    expect(combinedExec.spec.listItems?.[1]).toBe(
      'You will lose access to 1 other device, because it gets its host\u2019s default owners.',
    );

    const otherLoss = buildApplyAccessConfirm({
      ownerAccessLossCount: 0,
      otherAccessLossCount: 1,
      opensConfigCount: 0,
      opensConfigAndTestsCount: 0,
      opensTestsCount: 0,
    })!;
    expect(otherLoss.spec.title).toBe('Lose access to 1 device?');
  });

  it('builds switch summary and failure views with 6-row cap and host failure', () => {
    const summary = buildSwitchSummary({
      switched: false,
      deviceCount: 9,
      volatileIdDeviceCount: 1,
      copyTargetCount: 7,
      copiedDeviceCount: 0,
      ownedByOthersGroups: [
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['bob'],
          devices: [{deviceId: 'd9'}],
        },
      ],
    });
    expect(summary.busyText).toBe('Copying the config\u2026');
    expect(summary.paragraphs[1]).toContain(
      '8 of 9 devices keep the values they use now.',
    );
    expect(summary.othersText).toContain('1 device has a saved config');

    expect(
      buildSwitchSummary({
        switched: false,
        deviceCount: 0,
        volatileIdDeviceCount: 0,
        copyTargetCount: 0,
        copiedDeviceCount: 0,
      }).busyText,
    ).toBe('Switching\u2026');

    const makeFail = (n: number) =>
      buildSwitchFailureView({
        switched: false,
        deviceCount: n,
        volatileIdDeviceCount: 0,
        copyTargetCount: n,
        copiedDeviceCount: 0,
        failures: Array.from({length: n}, (unused, i) => ({
          device: {deviceId: `d${i}`},
          error: {code: 'UNKNOWN', message: 'boom'},
        })),
      });
    expect(makeFail(6).visibleRows.length).toBe(6);
    expect(makeFail(6).moreText).toBe('');
    expect(makeFail(7).visibleRows.length).toBe(5);
    expect(makeFail(7).moreText).toBe('And 2 more.');

    const hostFail = buildSwitchFailureView({
      switched: false,
      deviceCount: 2,
      volatileIdDeviceCount: 0,
      copyTargetCount: 2,
      copiedDeviceCount: 2,
      hostUpdateFailed: true,
    });
    expect(hostFail.message).toBe(
      'Every device has its copy, but the last step failed. All devices still use the shared config, so nothing changed.',
    );
    expect(buildSwitchFailureView(null).title).toBe(
      'Couldn\u2019t confirm the switch',
    );
  });
});
