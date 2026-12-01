import {DeviceConfigChangeStatus} from '../../../core/models/device_config_models';
import {
  analyzeSelectedDimensionValues,
  buildDimensionReviewGroups,
  buildDimensionSuggestionRows,
  buildOtherDimensionValueOptions,
  buildSelectedDimensionValueGroups,
  canonicalizeValueSet,
  computeDimensionValueDiff,
  extractDeviceTarget,
  extractDimensionTokens,
  filterCandidateDimensionKeys,
  filterCandidateWifiOptions,
  formatCurrentSelectionBadge,
  formatDeviceCount,
  formatHostCount,
  formatNothingToUpdateMessage,
  formatOtherDeviceCount,
  formatSelectedDeviceCount,
  formatSuccessSupportText,
  formatWizardHeadline,
  formatWizardSupportText,
  getDeviceTargetKey,
  hasClosedQuotes,
  validateCustomDimensionKey,
  validateDimensionValue,
} from './bulk_config_utils';

describe('bulk_config_utils', () => {
  describe('extractDeviceTarget and getDeviceTargetKey', () => {
    it('formats composite key with hostName when present and plain deviceId when absent', () => {
      expect(
        getDeviceTargetKey({deviceId: '000000000000', hostName: 'host-1'}),
      ).toBe('000000000000@@host-1');
      expect(getDeviceTargetKey({deviceId: 'dev-1'})).toBe('dev-1');
    });

    it('extracts DeviceTarget and distinguishes duplicate deviceIds across different hosts', () => {
      const errorRowHost1 = {
        id: '000000000000',
        cells: [
          {
            link: {
              text: '000000000000',
              target: {device: {id: '000000000000', hostName: 'host-1.corp'}},
            },
          },
        ],
      };
      const errorRowHost2 = {
        id: '000000000000',
        cells: [
          {
            link: {
              text: '000000000000',
              target: {device: {id: '000000000000', hostName: 'host-2.corp'}},
            },
          },
        ],
      };

      expect(extractDeviceTarget(errorRowHost1)).toEqual({
        deviceId: '000000000000',
        hostName: 'host-1.corp',
      });
      expect(getDeviceTargetKey(errorRowHost1)).toBe(
        '000000000000@@host-1.corp',
      );
      expect(getDeviceTargetKey(errorRowHost2)).toBe(
        '000000000000@@host-2.corp',
      );
    });

    it('distinguishes duplicate deviceIds on the same hostName across different universes', () => {
      const emulatorCtrl1 = {
        id: 'emulator-5554',
        cells: [
          {
            link: {
              text: 'emulator-5554',
              target: {
                device: {
                  id: 'emulator-5554',
                  hostName: 'localhost',
                  universe: 'ctrl-1',
                },
              },
            },
          },
        ],
      };
      const emulatorCtrl2 = {
        id: 'emulator-5554',
        cells: [
          {
            link: {
              text: 'emulator-5554',
              target: {
                device: {
                  id: 'emulator-5554',
                  hostName: 'localhost',
                  universe: 'ctrl-2',
                },
              },
            },
          },
        ],
      };

      expect(extractDeviceTarget(emulatorCtrl1)).toEqual({
        deviceId: 'emulator-5554',
        hostName: 'localhost',
      });
      expect(getDeviceTargetKey(emulatorCtrl1)).toBe(
        'emulator-5554@@localhost@@ctrl-1',
      );
      expect(getDeviceTargetKey(emulatorCtrl2)).toBe(
        'emulator-5554@@localhost@@ctrl-2',
      );
    });

    it('normalizes empty or undefined row.id and distinguishes empty-UUID rows across hosts', () => {
      const emptyIdRow = {
        id: '',
        cells: [
          {text: {value: '—'}},
          {
            link: {
              text: 'host-empty-uuid.example.com',
              target: {
                host: {
                  hostName: 'host-empty-uuid.example.com',
                },
              },
            },
          },
        ],
      };

      expect(extractDeviceTarget(emptyIdRow)).toEqual({
        deviceId: '',
        hostName: 'host-empty-uuid.example.com',
      });
      expect(getDeviceTargetKey(emptyIdRow)).toBe(
        '@@host-empty-uuid.example.com',
      );
      expect(
        getDeviceTargetKey({
          deviceId: undefined as unknown as string,
          hostName: 'host-empty-uuid.example.com',
        }),
      ).toBe('@@host-empty-uuid.example.com');
    });
  });

  describe('formatDeviceCount, formatSelectedDeviceCount, and formatHostCount', () => {
    it('formats singular and plural device, selected device, and host counts', () => {
      expect(formatDeviceCount(1)).toBe('1 device');
      expect(formatDeviceCount(0)).toBe('0 devices');
      expect(formatDeviceCount(1200)).toBe('1,200 devices');
      expect(formatSelectedDeviceCount(1)).toBe('1 selected device');
      expect(formatSelectedDeviceCount(4)).toBe('4 selected devices');
      expect(formatHostCount(1)).toBe('1 host');
      expect(formatHostCount(10)).toBe('10 hosts');
    });
  });

  describe('formatCurrentSelectionBadge', () => {
    it('returns null when count is undefined, 0, or negative', () => {
      expect(formatCurrentSelectionBadge(undefined, 3)).toBeNull();
      expect(formatCurrentSelectionBadge(0, 3)).toBeNull();
      expect(formatCurrentSelectionBadge(-1, 3)).toBeNull();
    });

    it('formats badge when a subset of selected devices match', () => {
      expect(formatCurrentSelectionBadge(1, 3)).toBe('On 1 selected');
      expect(formatCurrentSelectionBadge(2, 3)).toBe('On 2 selected');
    });

    it('formats badge when all selected devices match', () => {
      expect(formatCurrentSelectionBadge(3, 3)).toBe('On all 3 selected');
      expect(formatCurrentSelectionBadge(1, 1)).toBe('On 1 selected');
    });
  });

  describe('formatNothingToUpdateMessage', () => {
    const wifiMatchPhrase = {
      singular: 'already uses this Wi-Fi configuration',
      plural: 'already use this Wi-Fi configuration',
    };

    it('formats all-match, mixed match+read-only, and all-read-only messages', () => {
      expect(
        formatNothingToUpdateMessage(
          {alreadyMatchCount: 3, readOnlyCount: 0},
          wifiMatchPhrase,
          'Wi-Fi configuration',
        ),
      ).toBe(
        'All 3 devices already use this Wi-Fi configuration. No update is needed.',
      );

      expect(
        formatNothingToUpdateMessage(
          {alreadyMatchCount: 2, readOnlyCount: 3},
          wifiMatchPhrase,
          'Wi-Fi configuration',
        ),
      ).toBe(
        '2 devices already match this Wi-Fi configuration and 3 devices are read-only. No devices can be updated.',
      );

      expect(
        formatNothingToUpdateMessage(
          {alreadyMatchCount: 0, readOnlyCount: 3},
          wifiMatchPhrase,
          'Wi-Fi configuration',
        ),
      ).toBe('All 3 devices are read-only and cannot be updated.');
    });

    it('uses singular wording for a single device', () => {
      expect(
        formatNothingToUpdateMessage(
          {alreadyMatchCount: 1, readOnlyCount: 0},
          wifiMatchPhrase,
          'Wi-Fi configuration',
        ),
      ).toBe(
        'The selected device already uses this Wi-Fi configuration. No update is needed.',
      );

      expect(
        formatNothingToUpdateMessage(
          {alreadyMatchCount: 0, readOnlyCount: 1},
          wifiMatchPhrase,
          'Wi-Fi configuration',
        ),
      ).toBe('The selected device is read-only and cannot be updated.');

      expect(
        formatNothingToUpdateMessage(
          {alreadyMatchCount: 1, readOnlyCount: 2},
          wifiMatchPhrase,
          'Wi-Fi configuration',
        ),
      ).toBe(
        '1 device already matches this Wi-Fi configuration and 2 devices are read-only. No devices can be updated.',
      );

      expect(
        formatNothingToUpdateMessage(
          {alreadyMatchCount: 2, readOnlyCount: 1},
          wifiMatchPhrase,
          'Wi-Fi configuration',
        ),
      ).toBe(
        '2 devices already match this Wi-Fi configuration and 1 device is read-only. No devices can be updated.',
      );
    });
  });

  describe('formatSuccessSupportText', () => {
    it('formats extra notes when devices were skipped or excluded and returns empty string when all updated', () => {
      expect(
        formatSuccessSupportText({alreadyMatchCount: 1, readOnlyCount: 2}),
      ).toBe('1 device already matched; 2 devices read-only.');

      expect(
        formatSuccessSupportText({alreadyMatchCount: 1, readOnlyCount: 2}, 1),
      ).toBe(
        '1 device already matched; 1 device excluded; 2 devices read-only.',
      );

      expect(
        formatSuccessSupportText({alreadyMatchCount: 0, readOnlyCount: 0}),
      ).toBe('');
    });
  });

  describe('formatWizardHeadline and formatWizardSupportText', () => {
    it('formats headline and support text across wizard view modes', () => {
      expect(
        formatWizardHeadline('step', 'Wi-Fi', 'Select Wi-Fi network'),
      ).toBe('Select Wi-Fi network');
      expect(
        formatWizardHeadline('applying', 'Wi-Fi', 'Review Wi-Fi changes'),
      ).toBe('Applying Wi-Fi');
      expect(
        formatWizardHeadline('success', 'Wi-Fi', 'Review Wi-Fi changes'),
      ).toBe('Wi-Fi updated');
      expect(
        formatWizardHeadline('errors', 'Wi-Fi', 'Review Wi-Fi changes'),
      ).toBe('Configure Wi-Fi');

      expect(formatWizardSupportText('step', 'Step 1 of 3')).toBe(
        'Step 1 of 3',
      );
      expect(formatWizardSupportText('applying', 'Step 3 of 3')).toBe('');
      expect(formatWizardSupportText('success', 'Step 3 of 3')).toBe('');
      expect(formatWizardSupportText('errors', 'Step 3 of 3')).toBe(
        'Apply completed with errors',
      );
    });
  });

  describe('extractDimensionTokens, hasClosedQuotes, and canonicalizeValueSet', () => {
    it('extracts unquoted, single-quoted, and double-quoted dimension tokens', () => {
      expect(extractDimensionTokens('')).toEqual([]);
      expect(extractDimensionTokens(' , ; \n "" \'\' ')).toEqual([]);
      expect(extractDimensionTokens('valA, valB; valC\nvalD')).toEqual([
        'valA',
        'valB',
        'valC',
        'valD',
      ]);
      expect(extractDimensionTokens('"a, b", \'c; d\', plain')).toEqual([
        'a, b',
        'c; d',
        'plain',
      ]);
    });

    it('detects whether single and double quotes are closed', () => {
      expect(hasClosedQuotes('plain text')).toBeTrue();
      expect(hasClosedQuotes('"closed, quote"')).toBeTrue();
      expect(hasClosedQuotes("'closed; quote'")).toBeTrue();
      expect(hasClosedQuotes('"unclosed quote')).toBeFalse();
      expect(hasClosedQuotes("'unclosed quote")).toBeFalse();
    });

    it('canonicalizes normalized value sets with case-sensitive sorting', () => {
      expect(canonicalizeValueSet(['b', 'a'])).toBe('a::b');
      expect(canonicalizeValueSet(['pixel', 'Pixel'])).toBe('Pixel::pixel');
      expect(canonicalizeValueSet([' b ', 'a', 'b', ''])).toBe('a::b');
    });
  });

  describe('validateCustomDimensionKey and validateDimensionValue', () => {
    it('blocks system dimensions, subdevice_dimensions, and invalid characters', () => {
      const sys = new Set(['model', 'sdk_version']);
      expect(validateCustomDimensionKey('model', sys)).toContain(
        'automatically detected',
      );
      expect(validateCustomDimensionKey('subdevice_dimensions', sys)).toContain(
        'automatically detected',
      );
      expect(validateCustomDimensionKey('bad key', sys)).toContain(
        'lowercase letters',
      );
      expect(validateCustomDimensionKey('custom_pool.1', sys)).toBe('');
    });

    it('rejects exclude and regex: prefixes as dimension values', () => {
      expect(validateDimensionValue('exclude')).toContain('reserved');
      expect(validateDimensionValue('EXCLUDE')).toContain('reserved');
      expect(validateDimensionValue('regex:foo.*')).toContain('reserved');
      expect(validateDimensionValue('REGEX:bar')).toContain('reserved');
      expect(validateDimensionValue('shared')).toBe('');
    });
  });

  describe('computeDimensionValueDiff and buildDimensionReviewGroups', () => {
    it('orders diff chips kept, then removed, then added', () => {
      expect(computeDimensionValueDiff(['a', 'b', 'c'], ['b', 'd'])).toEqual([
        {value: 'b', kind: 'kept'},
        {value: 'a', kind: 'removed'},
        {value: 'c', kind: 'removed'},
        {value: 'd', kind: 'added'},
      ]);
    });

    it('groups WILL_UPDATE entries by canonical current value-set, largest first', () => {
      const groups = buildDimensionReviewGroups(
        [
          {
            deviceId: 'd1',
            hostName: 'h1',
            values: ['a', 'b'],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
          },
          {
            deviceId: 'd2',
            hostName: 'h2',
            values: ['b', 'a'],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
          },
          {
            deviceId: 'd3',
            hostName: 'h1',
            values: [],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
          },
          {
            deviceId: 'd4',
            hostName: 'h3',
            values: ['b', 'c'],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES,
          },
        ],
        ['b', 'c'],
      );

      expect(groups.length).toBe(2);
      expect(groups[0].devices.map((d) => d.deviceId)).toEqual(['d1', 'd2']);
      expect(groups[0].hostCount).toBe(2);
      expect(groups[0].diffChips).toEqual([
        {value: 'b', kind: 'kept'},
        {value: 'a', kind: 'removed'},
        {value: 'c', kind: 'added'},
      ]);
      expect(groups[1].devices.map((d) => d.deviceId)).toEqual(['d3']);
      expect(groups[1].diffChips).toEqual([
        {value: 'b', kind: 'added'},
        {value: 'c', kind: 'added'},
      ]);
    });
  });

  describe('analyzeSelectedDimensionValues and suggestion formatters', () => {
    it('detects shared non-empty set, mixed sets, and all-unset selections', () => {
      const shared = analyzeSelectedDimensionValues(
        [
          {
            deviceId: 'd1',
            values: ['a', 'b'],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
          },
          {
            deviceId: 'd2',
            values: ['b', 'a'],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
          },
        ],
        2,
      );
      expect(shared.sharedValues).toEqual(['a', 'b']);
      expect(shared.allUnset).toBeFalse();
      expect(shared.countByCanon.get('a::b')).toBe(2);

      const allUnset = analyzeSelectedDimensionValues(
        [
          {
            deviceId: 'd1',
            values: [],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
          },
        ],
        1,
      );
      expect(allUnset.sharedValues).toBeNull();
      expect(allUnset.allUnset).toBeTrue();

      const mixed = analyzeSelectedDimensionValues(
        [
          {
            deviceId: 'd1',
            values: ['a'],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
          },
          {
            deviceId: 'd2',
            values: [],
            status:
              DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
          },
        ],
        2,
      );
      expect(mixed.sharedValues).toBeNull();
      expect(mixed.allUnset).toBeFalse();
      expect(mixed.distinctSetCount).toBe(2);
    });

    it('uses device usage copy without in-fleet phrasing across key, dimension, and Wi-Fi suggestions', () => {
      const keys = filterCandidateDimensionKeys(
        [
          {
            dimensionName: 'pool',
            selectedDeviceCount: 2,
            fleetDeviceCount: 42,
          },
        ],
        '',
        2,
      );
      expect(keys[0].usageText).toBe('Used on 42 devices');
      expect(keys[0].badge).toBe('On all 2 selected');

      const suggestions = buildDimensionSuggestionRows(
        [{values: ['shared', 'fast'], deviceCount: 98}],
        false,
        ['fast', 'shared'],
        new Map([['fast::shared', 2]]),
        2,
      );
      expect(suggestions[0].displayText).toBe('shared, fast');
      expect(suggestions[0].usageText).toBe('Used on 98 devices');
      expect(suggestions[0].selectionBadge).toBe('On all 2 selected');
      expect(suggestions[0].isActive).toBeTrue();

      const wifis = filterCandidateWifiOptions(
        [
          {
            wifi: {ssid: 'lab-wifi'},
            fleetInUse: {deviceCount: 12},
          },
        ],
        '',
        false,
        {ssid: '', psk: '', scanSsid: false},
      );
      expect(wifis[0].subtitle).toBe('Used on 12 devices');
      expect(formatOtherDeviceCount(1)).toBe('1 other device');
      expect(formatOtherDeviceCount(14)).toBe('14 other devices');
    });

    it('groups selected Step 1 entries largest first with Not set last, and builds disjoint other-device autocomplete options', () => {
      const groups = buildSelectedDimensionValueGroups([
        {
          deviceId: 'd1',
          hostName: 'h1',
          values: ['shared'],
          status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        },
        {
          deviceId: 'd2',
          hostName: 'h2',
          values: ['shared'],
          status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        },
        {
          deviceId: 'd3',
          hostName: 'h1',
          values: [],
          status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        },
        {
          deviceId: 'd4',
          hostName: 'h1',
          values: ['special'],
          status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        },
      ]);
      expect(groups.map((g) => g.displayText)).toEqual([
        'shared',
        'special',
        '',
      ]);
      expect(groups[0].devices.length).toBe(2);
      expect(groups[0].hostCount).toBe(2);
      expect(groups[2].isEmpty).toBeTrue();

      const selectedByCanon = new Map([
        ['shared', 2],
        ['special', 1],
      ]);
      const others = buildOtherDimensionValueOptions(
        [
          {values: ['shared'], deviceCount: 30},
          {values: ['cts_smoke'], deviceCount: 9},
          {values: ['nightly'], deviceCount: 1},
        ],
        selectedByCanon,
        false,
        ['cts_smoke'],
        '',
      );
      expect(others.map((o) => o.displayText)).toEqual([
        'cts_smoke',
        'nightly',
      ]);
      expect(others[0].usageText).toBe('Used on 9 other devices');
      expect(others[0].isActive).toBeTrue();
      expect(others[1].usageText).toBe('Used on 1 other device');

      const filtered = buildOtherDimensionValueOptions(
        [
          {values: ['cts_smoke'], deviceCount: 9},
          {values: ['nightly'], deviceCount: 1},
        ],
        selectedByCanon,
        false,
        [],
        'nigh',
      );
      expect(filtered.map((o) => o.displayText)).toEqual(['nightly']);
    });
  });
});
