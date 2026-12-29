import {
  ConfigSection,
  DimensionList,
  GetDeviceConfigResult,
} from '../../../../../core/models/device_config_models';
import {
  PLACEHOLDER_EXECUTOR,
  PLACEHOLDER_OWNER,
} from '../../../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  buildDeviceWifiContext,
  buildUpdateDeviceConfigRequest,
  deriveDeviceConfigView,
  formatReadOnlyExecutors,
  formatReadOnlyOwners,
  getDeviceExecutorsSupport,
  getDeviceOwnersSupport,
  isDeviceConfigLoadFailed,
  isKeepingStoredHostWifiPassword,
  resolveSectionsToSave,
} from './device_config_v2_utils';

const PARAMS = {'force_ready': '1p_config_v2'};

function baseResult(
  overrides: Partial<GetDeviceConfigResult> = {},
): GetDeviceConfigResult {
  return {
    deviceConfig: {
      permissions: {owners: ['alice'], executors: [PLACEHOLDER_EXECUTOR, 'ci']},
      wifi: {type: 'none', ssid: 'GoogleGuest', psk: '', scanSsid: false},
      dimensions: {supported: [], required: []},
      settings: {},
    },
    isHostManaged: false,
    hostName: 'host-1',
    editAccess: {editable: true},
    origin: 'DEVICE_CONFIG_ORIGIN_STORED',
    ...overrides,
  };
}

describe('device_config_v2_utils', () => {
  it('detects load-failed responses including LOAD_FAILED editAccess', () => {
    expect(isDeviceConfigLoadFailed(null)).toBeTrue();
    expect(
      isDeviceConfigLoadFailed(
        baseResult({
          editAccess: {
            editable: false,
            reason: 'CONFIG_BLOCKED_REASON_LOAD_FAILED',
          },
        }),
      ),
    ).toBeTrue();
    expect(
      isDeviceConfigLoadFailed(baseResult({deviceConfig: null})),
    ).toBeTrue();
    expect(
      isDeviceConfigLoadFailed(
        baseResult({
          deviceConfig: null,
          origin: 'DEVICE_CONFIG_ORIGIN_NOT_STORED',
        }),
      ),
    ).toBeFalse();
    expect(isDeviceConfigLoadFailed(baseResult())).toBeFalse();
  });

  it('distinguishes follows_host, new_device, unclaimed, and stored states', () => {
    const follows = deriveDeviceConfigView(
      baseResult({
        origin: 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT',
        hasVolatileId: true,
      }),
      '',
      PARAMS,
    );
    expect(follows.mode).toBe('follows_host');
    expect(follows.readOnly).toBeFalse();
    expect(follows.startsDirty).toBeFalse();
    expect(follows.notes[0].text).toContain('because its ID can change.');
    expect(follows.notes[0].link?.href).toBe(
      '/hosts/host-1?force_ready=1p_config_v2&open_config=defaults',
    );

    const newDevice = deriveDeviceConfigView(
      baseResult({
        origin: 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT',
        hasVolatileId: false,
      }),
      '',
      PARAMS,
    );
    expect(newDevice.mode).toBe('new_device');
    expect(newDevice.startsDirty).toBeTrue();
    expect(newDevice.notes[0].text).toBe(
      'This device has no configuration yet. Saving creates one from its host\u2019s default device config.',
    );

    const unclaimed = deriveDeviceConfigView(
      baseResult({
        deviceConfig: {permissions: {owners: [], executors: []}},
        origin: 'DEVICE_CONFIG_ORIGIN_NOT_STORED',
        hasVolatileId: false,
      }),
      'fallback-host',
      PARAMS,
    );
    expect(unclaimed.mode).toBe('unclaimed');
    expect(unclaimed.startsDirty).toBeFalse();
    expect(unclaimed.saved.owners).toEqual([PLACEHOLDER_OWNER]);
    expect(unclaimed.notes[0].text).toBe(
      'This device has no configuration yet. Saving creates one.',
    );

    const unclaimedDefault = deriveDeviceConfigView(
      baseResult({
        deviceConfig: {permissions: {owners: [PLACEHOLDER_OWNER]}},
        origin: 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT',
      }),
      '',
      PARAMS,
    );
    expect(unclaimedDefault.mode).toBe('unclaimed');
    expect(unclaimedDefault.startsDirty).toBeFalse();

    const stored = deriveDeviceConfigView(
      baseResult({
        generatedSourcePath: 'configs/lab/pixel.gcl',
        hostConfigPusherScope: 'CONFIG_PUSHER_SCOPE_DEFAULT',
        hostConfigSourceUrl: 'https://example.com/files/host-1',
      }),
      '',
      PARAMS,
    );
    expect(stored.mode).toBe('normal');
    expect(stored.saved.executors).toEqual(['ci']);
    expect(stored.saved.maxConsecutiveFail).toBe(5);
    expect(stored.saved.maxConsecutiveTest).toBe(10000);
    expect(stored.notes.length).toBe(2);
    expect(stored.notes[0].text).toBe(
      'This configuration is generated from configs/lab/pixel.gcl. The next update of that file replaces changes made here.',
    );
    expect(stored.notes[1].text).toBe(
      'Config Pusher manages this host. If this device is listed in its files, the next push replaces changes made here.',
    );
    expect(stored.notes[1].link?.href).toBe('https://example.com/files/host-1');
  });

  it('builds shared-host and singular read-only notes', () => {
    const shared = deriveDeviceConfigView(
      baseResult({
        isHostManaged: true,
        origin: 'DEVICE_CONFIG_ORIGIN_HOST_SHARED',
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
          managingHostName: 'mgr-host',
        },
      }),
      '',
      PARAMS,
    );
    expect(shared.readOnly).toBeTrue();
    expect(shared.mode).toBe('host_managed');
    expect(shared.notes[0].text).toBe(
      'All devices on this host share one configuration. Change it on the host.',
    );
    expect(shared.notes[0].link?.href).toBe(
      '/hosts/mgr-host?force_ready=1p_config_v2&open_config=shared',
    );

    const noPerm = deriveDeviceConfigView(
      baseResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['team-a', 'bob'],
        },
      }),
      '',
      PARAMS,
    );
    expect(noPerm.notes[0].text).toBe(
      'Only owners can change this configuration. Its owners are team-a and bob.',
    );

    const sameId = deriveDeviceConfigView(
      baseResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST',
          managingHostName: 'other-host',
        },
      }),
      '',
      PARAMS,
    );
    expect(sameId.notes[0].text).toBe(
      'Another host reports this device ID too and controls its configuration.',
    );
    expect(sameId.notes[0].link?.href).toBe(
      '/hosts/other-host?force_ready=1p_config_v2&open_config=auto',
    );
    const sameIdNoHost = deriveDeviceConfigView(
      baseResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST',
        },
      }),
      '',
      PARAMS,
    );
    expect(sameIdNoHost.notes[0].link).toBeUndefined();

    const notReported = deriveDeviceConfigView(
      baseResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_NOT_REPORTED',
        },
      }),
      '',
      PARAMS,
    );
    expect(notReported.notes[0].text).toBe(
      'No host reports this device. Check that it is connected, then try again.',
    );

    const badId = deriveDeviceConfigView(
      baseResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_UNSUPPORTED_DEVICE_ID',
        },
      }),
      '',
      PARAMS,
    );
    expect(badId.notes[0].text).toBe(
      'This device ID has characters that the configuration service doesn\u2019t accept.',
    );

    const other = deriveDeviceConfigView(
      baseResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
        },
      }),
      '',
      PARAMS,
    );
    expect(other.notes[0].text).toBe(
      'This configuration can\u2019t be changed here.',
    );
  });

  it('computes permissions support lines and combined 100-principal limit', () => {
    expect(getDeviceOwnersSupport([PLACEHOLDER_OWNER], [])).toEqual({
      text: 'Nobody owns this device yet. Anyone at Google can change this configuration.',
    });
    expect(getDeviceOwnersSupport(['alice'], [])).toEqual({
      text: 'Owners can change this configuration and run tests.',
    });
    expect(getDeviceOwnersSupport([], [])).toEqual({
      text: 'No owners. Anyone at Google can change this configuration.',
      tone: 'warn',
    });

    expect(getDeviceExecutorsSupport(['alice'], ['ci'])).toEqual({
      text: 'Executors can run tests.',
    });
    expect(getDeviceExecutorsSupport([], ['ci'])).toEqual({
      text: 'Only executors can run tests.',
    });
    expect(getDeviceExecutorsSupport(['alice'], [])).toEqual({
      text: 'None. Only owners can run tests.',
    });
    expect(getDeviceExecutorsSupport([PLACEHOLDER_OWNER], [])).toEqual({
      text: 'None. Nobody can run tests until the device has an owner or an executor.',
    });
    expect(getDeviceExecutorsSupport([], [])).toEqual({
      text: 'None. Anyone at Google can run tests.',
      tone: 'warn',
    });

    const sixty = Array.from({length: 60}, (unused, i) => `u${i}`);
    const fortyOne = Array.from({length: 41}, (unused, i) => `e${i}`);
    expect(getDeviceOwnersSupport(sixty, fortyOne)).toEqual({
      text: '101 owners and executors. The limit is 100.',
      tone: 'error',
    });
    expect(getDeviceExecutorsSupport(sixty, fortyOne).tone).toBe('error');

    expect(formatReadOnlyOwners([PLACEHOLDER_OWNER])).toBe('Unclaimed');
    expect(formatReadOnlyOwners([])).toBe(
      'None. Anyone at Google can change this configuration.',
    );
    expect(formatReadOnlyExecutors([])).toBe(
      'None. Only owners can run tests.',
    );
  });

  it('builds Wi-Fi override notes, context lines, and stored-password checks', () => {
    const overridden = deriveDeviceConfigView(
      baseResult({
        hostDefaultWifi: {ssid: 'lab-override', overridesDevice: true},
      }),
      '',
      PARAMS,
    );
    expect(overridden.wifiOverrideNote).toBe(
      'This host sets one network for all its devices, lab-override. The network below isn\u2019t used.',
    );
    expect(
      buildDeviceWifiContext({ssid: ''}, overridden.hostDefaultWifi),
    ).toEqual({text: '', actionLabel: ''});

    expect(
      buildDeviceWifiContext(
        {ssid: ''},
        {ssid: 'host-net', hasPsk: true, psk: ''},
      ),
    ).toEqual({
      text: 'No network set. The host\u2019s default, host-net, is only for new devices.',
      actionLabel: 'Use host-net',
    });
    expect(buildDeviceWifiContext({ssid: ''}, null)).toEqual({
      text: 'No network set.',
      actionLabel: '',
    });
    expect(
      buildDeviceWifiContext({ssid: 'dev-net'}, {ssid: 'host-net'}),
    ).toEqual({text: '', actionLabel: ''});

    const omitted = deriveDeviceConfigView(
      baseResult({
        origin: 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT',
        deviceConfig: {
          permissions: {owners: ['alice']},
          wifi: {
            type: 'custom',
            ssid: 'host-net',
            psk: '',
            hasPsk: true,
            scanSsid: false,
          },
        },
      }),
      '',
      PARAMS,
    );
    expect(
      isKeepingStoredHostWifiPassword(
        omitted.saved,
        {ssid: 'host-net', psk: '', scanSsid: false},
        false,
      ),
    ).toBeTrue();
    expect(
      isKeepingStoredHostWifiPassword(
        omitted.saved,
        {ssid: 'host-net', psk: '', scanSsid: true},
        false,
      ),
    ).toBeFalse();
    expect(
      isKeepingStoredHostWifiPassword(
        omitted.saved,
        {ssid: 'host-net', psk: '', scanSsid: false},
        true,
      ),
    ).toBeFalse();
  });

  it('resolves sections to save and builds UpdateDeviceConfigRequest', () => {
    expect(resolveSectionsToSave([], true, true)).toEqual([
      'permissions',
      'dimensions',
      'stability',
    ]);
    expect(resolveSectionsToSave([], true, false)).toEqual([
      'permissions',
      'wifi',
      'dimensions',
      'stability',
    ]);
    expect(resolveSectionsToSave(['wifi'], false, false)).toEqual(['wifi']);

    const req = buildUpdateDeviceConfigRequest({
      deviceId: 'dev-1',
      hostName: 'host-1',
      sections: ['wifi', 'dimensions', 'stability'],
      owners: ['alice'],
      executors: [],
      wifi: {ssid: 'host-net', psk: 'pw', scanSsid: true},
      copyHostDefaultWifi: true,
      dimensions: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          values: ['shared'],
        },
      ],
      maxConsecutiveFail: 3,
      maxConsecutiveTest: 500,
      options: {},
    });
    expect(req).toEqual({
      id: 'dev-1',
      hostName: 'host-1',
      sections: [
        ConfigSection.WIFI,
        ConfigSection.DIMENSIONS,
        ConfigSection.STABILITY,
      ],
      config: {
        wifi: {type: 'custom', ssid: 'host-net', psk: 'pw', scanSsid: true},
        dimensions: {supported: [], required: [{name: 'pool', value: 'shared'}]},
        settings: {maxConsecutiveFail: 3, maxConsecutiveTest: 500},
      },
      copyHostDefaultWifi: true,
      options: {checkPublicAccess: true},
    });
  });

  it('latches hasDimFilter strictly above 10 grouped dimensions', () => {
    const makeDims = (count: number) =>
      Array.from({length: count}, (unused, i) => ({
        name: `k${i}`,
        value: 'v',
      }));
    expect(
      deriveDeviceConfigView(
        baseResult({deviceConfig: {dimensions: {supported: makeDims(10)}}}),
        '',
        PARAMS,
      ).hasDimFilter,
    ).toBeFalse();
    expect(
      deriveDeviceConfigView(
        baseResult({deviceConfig: {dimensions: {supported: makeDims(11)}}}),
        '',
        PARAMS,
      ).hasDimFilter,
    ).toBeTrue();
  });
});
