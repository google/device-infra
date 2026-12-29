import {
  allGroupsMatchHostPropertyValue,
  buildHostPropertyKeyRows,
  buildHostPropertyValueOptions,
  formatHostPropertyCount,
  formatHostPropertyKeyMeta,
  getEmptyHostPropertyKeysText,
  getHostPropertyEmptyReviewText,
  getHostPropertyRemoveSharedNote,
  getHostPropertySameText,
  getHostPropertySuccessFallback,
  getHostPropertyValueContextNote,
  getInitialHostPropertyValue,
  HOST_PROPERTY_KEY_HINT,
  normalizeHostPropertyKey,
  toCurrentHostPropertyRows,
  toHostPropertyChange,
  validateHostPropertyKey,
} from './bulk_host_property_utils';

describe('bulk_host_property_utils', () => {
  it('preserves key case and rejects detected, control, and extra blocked keys', () => {
    expect(HOST_PROPERTY_KEY_HINT).toBe('Keys are case-sensitive.');
    expect(normalizeHostPropertyKey('  LabTier  ')).toBe('LabTier');
    expect(validateHostPropertyKey('  ', [])).toBe('');
    expect(validateHostPropertyKey(' LabTier ', [])).toBe('');
    expect(validateHostPropertyKey('bad key!', [])).toBe('');
    expect(validateHostPropertyKey('host_ip', [])).toBe(
      'host_ip is detected automatically and can\u2019t be set here.',
    );
    expect(validateHostPropertyKey('device_config_mode', [])).toContain(
      'device_config_mode decides how devices are configured.',
    );
    expect(validateHostPropertyKey('host_config_mode', [])).toBe(
      'host_config_mode is set by Config Pusher. It can\u2019t be set here.',
    );
    expect(validateHostPropertyKey('CONFIG_PUSHER_MODE', [])).toBe(
      'config_pusher_mode is set by Config Pusher. It can\u2019t be set here.',
    );
    expect(validateHostPropertyKey('custom_locked', ['CUSTOM_LOCKED'])).toBe(
      'custom_locked can\u2019t be set here.',
    );
  });

  it('formats Step 1 key rows, counts, and empty states', () => {
    expect(formatHostPropertyKeyMeta(1, 1, 1)).toBe('On selected host');
    expect(formatHostPropertyKeyMeta(1, 1, 3)).toBe('On 1 host');
    expect(formatHostPropertyKeyMeta(4, 4, 4)).toBe('On all 4 hosts');
    expect(formatHostPropertyKeyMeta(2, 4, 4)).toBe('On 2 of 4 hosts');
    expect(formatHostPropertyCount(5)).toBe('');
    expect(formatHostPropertyCount(6)).toBe('6 properties');
    expect(getEmptyHostPropertyKeysText(1, 2)).toBe(
      'No host properties are currently set on the host that can be updated.',
    );
    expect(getEmptyHostPropertyKeysText(3, 3)).toBe(
      'None of the 3 selected hosts have host properties configured.',
    );

    const suggestions = [
      {key: 'labtier', selectedHostCount: 1},
      {key: 'LabTier', selectedHostCount: 2},
      {key: 'other', selectedHostCount: 0},
    ];
    expect(
      buildHostPropertyKeyRows({
        suggestions,
        activeKey: ' LabTier ',
        updatableCount: 2,
        totalSelectedCount: 2,
      }),
    ).toEqual([
      {
        key: 'LabTier',
        selectedHostCount: 2,
        meta: 'On all 2 hosts',
        isSelected: true,
      },
      {
        key: 'labtier',
        selectedHostCount: 1,
        meta: 'On 1 of 2 hosts',
        isSelected: false,
      },
    ]);
    expect(
      buildHostPropertyKeyRows({
        suggestions,
        activeKey: 'labtier',
        updatableCount: 2,
        totalSelectedCount: 2,
      }).map((row) => row.isSelected),
    ).toEqual([false, true]);
  });

  it('caps value options at 50, preserves literal commas, and formats notes', () => {
    const many = Array.from({length: 60}, (_, i) => ({
      values: [`v-${i}`],
      hostCount: i + 1,
    }));
    const options = buildHostPropertyValueOptions(many, '');
    expect(options.length).toBe(50);
    expect(options[0]).toEqual({value: 'v-0', meta: 'Used on 1 other host'});
    expect(buildHostPropertyValueOptions(many, 'v-59')).toEqual([
      {value: 'v-59', meta: 'Used on 60 other hosts'},
    ]);
    expect(
      buildHostPropertyValueOptions(
        [
          {values: ['   '], hostCount: 4},
          {values: ['a', 'b'], hostCount: 2},
          {values: ['ok'], hostCount: 1},
        ],
        '',
      ),
    ).toEqual([{value: 'ok', meta: 'Used on 1 other host'}]);

    const shared = [{values: ['a, b'], hostNames: ['h1', 'h2']}];
    expect(getInitialHostPropertyValue(shared)).toBe('a, b');
    expect(allGroupsMatchHostPropertyValue(shared, 'a, b')).toBeTrue();
    expect(toHostPropertyChange('rack', 'set', '  a, b  ')).toEqual({
      key: 'rack',
      valueList: {values: ['a, b']},
    });
    expect(toHostPropertyChange('rack', 'remove', 'a')).toEqual({
      key: 'rack',
      clearValues: {},
    });

    expect(
      getHostPropertyValueContextNote({
        groups: shared,
        trimmedValue: 'a, b',
        updatableCount: 2,
        selectedCount: 2,
        hasSuggestions: true,
      }),
    ).toBe('All 2 selected hosts currently have a, b. Edit or select another value.');
    expect(
      getHostPropertyValueContextNote({
        groups: [{values: [], hostNames: ['h1']}],
        trimmedValue: '',
        updatableCount: 1,
        selectedCount: 1,
        hasSuggestions: false,
      }),
    ).toBe('Not currently set on the selected host.');
    expect(
      getHostPropertyValueContextNote({
        groups: [{values: [], hostNames: ['h1']}],
        trimmedValue: '',
        updatableCount: 1,
        selectedCount: 2,
        hasSuggestions: false,
      }),
    ).toBe('Not currently set on the host that can be updated.');
    expect(getHostPropertyRemoveSharedNote(shared, 2, 3)).toBe(
      'All 2 hosts that can be updated currently have a, b.',
    );

    const rows = toCurrentHostPropertyRows(
      [
        {values: ['a, b'], hostNames: ['h1']},
        {values: ['a', 'b'], hostNames: ['h2']},
        {values: [], hostNames: ['h3']},
      ],
      'a, b',
      'set',
    );
    expect(rows[0]).toEqual(
      jasmine.objectContaining({
        label: 'a, b',
        singleValue: 'a, b',
        hideUse: false,
        isActive: true,
      }),
    );
    expect(rows[1]).toEqual(
      jasmine.objectContaining({
        label: 'a, b',
        singleValue: '',
        hideUse: true,
        isActive: false,
      }),
    );
    expect(rows[2].isUnset).toBeTrue();
    expect(rows[2].hideUse).toBeFalse();

    expect(
      getHostPropertySameText({key: 'rack', sameCount: 1, isRemove: true}),
    ).toBe('1 selected host already has rack unset.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 1,
        selectedCount: 1,
        isRemove: true,
      }),
    ).toBe('The selected host already has rack unset.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 1,
        selectedCount: 1,
        isRemove: false,
      }),
    ).toBe('The selected host already has this rack value.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 2,
        selectedCount: 2,
        isRemove: false,
      }),
    ).toBe('All 2 selected hosts already have this rack value.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 1,
        selectedCount: 3,
        isRemove: false,
      }),
    ).toBe('The host that can be updated already has this rack value.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 1,
        selectedCount: 3,
        isRemove: true,
      }),
    ).toBe('The host that can be updated already has rack unset.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 2,
        selectedCount: 3,
        isRemove: false,
      }),
    ).toBe('All 2 hosts that can be updated already have this rack value.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 2,
        selectedCount: 3,
        isRemove: true,
      }),
    ).toBe('All 2 hosts that can be updated already have rack unset.');
    expect(
      getHostPropertyEmptyReviewText({
        key: 'rack',
        sameCount: 0,
        selectedCount: 2,
        isRemove: false,
      }),
    ).toBe('No selected hosts can be updated.');
    expect(getHostPropertySuccessFallback('rack', true)).toBe(
      'Removed rack from every updated host.',
    );
    expect(getHostPropertySuccessFallback('rack', false)).toBe(
      'Every updated host now has the new rack value.',
    );
  });
});
