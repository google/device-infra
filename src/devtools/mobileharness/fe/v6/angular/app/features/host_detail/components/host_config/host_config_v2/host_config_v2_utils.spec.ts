import {WifiConfig} from '../../../../../core/models/device_config_models';
import {
  GetHostConfigResult,
  HostConfigUiStatus,
} from '../../../../../core/models/host_config_models';
import {PLACEHOLDER_EXECUTOR} from '../../../../../shared/components/config_common/principal_input/principal_input_utils';
import {parseOpenConfigSection} from './host_config_v2_models';
import {
  buildDefaultsIntroText,
  buildHostCopyParts,
  buildStandardPusherRequest,
  buildStopPusherConfirm,
  buildUpdateHostConfigRequest,
  deriveHostConfigView,
  filterEditableHostProperties,
  getHostAdminsSupport,
  getHostExecutorsSupport,
  isHostConfigLoadFailed,
} from './host_config_v2_utils';

const EMPTY_UI_STATUS: HostConfigUiStatus = {
  hostAdmins: {},
  deviceConfigMode: {},
  deviceConfig: {sectionStatus: {}, subSections: {}},
  hostProperties: {sectionStatus: {}},
  deviceDiscovery: {},
};

function makeResult(
  overrides: Partial<GetHostConfigResult> = {},
): GetHostConfigResult {
  return {
    uiStatus: EMPTY_UI_STATUS,
    editAccess: {editable: true},
    ...overrides,
  };
}

describe('host_config_v2_utils', () => {
  it('parses open_config query values', () => {
    expect(parseOpenConfigSection('shared')).toBe('defaults');
    expect(parseOpenConfigSection('defaults')).toBe('defaults');
    expect(parseOpenConfigSection('auto')).toBe('admins');
    expect(parseOpenConfigSection('other')).toBeNull();
    expect(parseOpenConfigSection(undefined)).toBeNull();
  });

  it('treats missing hostConfig as unstored and LOAD_FAILED as error', () => {
    expect(isHostConfigLoadFailed(null)).toBeTrue();
    expect(isHostConfigLoadFailed(makeResult())).toBeFalse();
    expect(
      isHostConfigLoadFailed(
        makeResult({
          editAccess: {
            editable: false,
            reason: 'CONFIG_BLOCKED_REASON_LOAD_FAILED',
          },
        }),
      ),
    ).toBeTrue();

    const view = deriveHostConfigView(makeResult(), 'host-1');
    expect(view.shared).toBeFalse();
    expect(view.saved.maxConsecutiveFail).toBe(5);
    expect(view.saved.maxConsecutiveTest).toBe(10000);
    expect(
      view.saved.defaultItems.find((i) => i.key === 'fails')?.values,
    ).toEqual(['5']);
    expect(
      view.saved.defaultItems.find((i) => i.key === 'tests')?.values,
    ).toEqual(['10,000']);
    expect(view.saved.wifi.ssid).toBe('');
  });

  it('filters reserved, detected, and blocked properties case-insensitively', () => {
    expect(
      filterEditableHostProperties(
        [
          {key: 'device_config_mode', value: 'host'},
          {key: 'HOST_IP', value: '1.2.3.4'},
          {key: 'Internal_Key', value: 'x'},
          {key: 'rack', value: 'r1'},
        ],
        ['internal_key'],
      ),
    ).toEqual([{key: 'rack', value: 'r1'}]);
  });

  it('derives read-only notes, all 4 Config Pusher scopes, and shared notes', () => {
    const noPerm = deriveHostConfigView(
      makeResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['alice'],
        },
      }),
      'host-1',
    );
    expect(noPerm.topNote?.text).toBe(
      'Only host admins can change this configuration. Its host admin is alice.',
    );

    const otherReason = deriveHostConfigView(
      makeResult({
        editAccess: {
          editable: false,
          reason: 'CONFIG_BLOCKED_REASON_NOT_REPORTED',
        },
      }),
      'host-1',
    );
    expect(otherReason.topNote?.text).toBe(
      'This configuration can\u2019t be changed here.',
    );

    const def = deriveHostConfigView(
      makeResult({
        configPusherScope: 'CONFIG_PUSHER_SCOPE_DEFAULT',
        configSourceUrl: 'https://cs.example.com/lab',
      }),
      'host-1',
    );
    expect(def.lockAll).toBeTrue();
    expect(def.lockProps).toBeTrue();
    expect(def.compare).toBeFalse();
    expect(def.topNote).toBeNull();
    expect(def.sectionNotes.get('admins')?.actions).toEqual(['stop_pusher']);
    expect(def.sectionNotes.get('discovery')).toBeUndefined();

    const sshProp = deriveHostConfigView(
      makeResult({
        configPusherScope: 'CONFIG_PUSHER_SCOPE_SSH_AND_HOST_PROPERTY',
      }),
      'host-1',
    );
    expect(sshProp.lockAll).toBeFalse();
    expect(sshProp.lockProps).toBeTrue();
    expect(sshProp.compare).toBeTrue();
    expect(sshProp.sectionNotes.get('properties')?.text).toContain(
      'SSH access to this host',
    );

    const sshOnly = deriveHostConfigView(
      makeResult({configPusherScope: 'CONFIG_PUSHER_SCOPE_SSH_ONLY'}),
      'host-1',
    );
    expect(sshOnly.lockProps).toBeFalse();
    expect(sshOnly.topNote?.actions).toEqual(['stop_pusher']);

    const invalid = deriveHostConfigView(
      makeResult({configPusherScope: 'CONFIG_PUSHER_SCOPE_INVALID_MODE'}),
      'host-1',
    );
    expect(invalid.lockProps).toBeFalse();
    expect(invalid.topNote?.actions).toEqual([
      'use_standard_pusher',
      'stop_pusher',
    ]);

    const shared = deriveHostConfigView(
      makeResult({
        hostConfig: {
          permissions: {hostAdmins: ['alice']},
          deviceConfigMode: 'SHARED',
          deviceConfig: {
            permissions: {executors: [PLACEHOLDER_EXECUTOR, 'ci']},
            wifi: {
              ssid: 'corp',
              psk: '',
              hasPsk: true,
              scanSsid: false,
            } as WifiConfig,
          },
          hostProperties: [],
          deviceDiscovery: {
            monitoredDeviceUuids: [],
            testbedUuids: [],
            miscDeviceUuids: [],
            overTcpIps: [],
            overSshDevices: [],
            manekiSpecs: [],
          },
        },
        deviceCountInfo: {shown: {deviceCount: 1, volatileIdDeviceCount: 0}},
      }),
      'host-1',
      null,
      true,
    );
    expect(shared.setTitle).toBe('Shared device config');
    expect(shared.compare).toBeFalse();
    expect(shared.saved.executors).toEqual(['ci']);
    expect(shared.saved.wifi.ssid).toBe('corp');
    expect(shared.saved.wifiPasswordOmitted).toBeTrue();
    expect(shared.sectionNotes.get('defaults')).toEqual({
      text: 'The device on this host uses this config.',
      actions: ['switch_to_per_device'],
    });
  });

  it('formats intro text, support lines, stop-pusher confirm, and copy parts', () => {
    expect(buildDefaultsIntroText(0)).not.toContain('stable ID');
    expect(buildDefaultsIntroText(1)).toContain(
      '1 device without a stable ID always uses this config.',
    );
    expect(buildDefaultsIntroText(3)).toContain(
      '3 devices without a stable ID always use this config.',
    );
    expect(getHostAdminsSupport([], false).tone).toBe('warn');
    expect(getHostAdminsSupport(['a'], true).text).toContain(
      'own all its devices',
    );
    expect(getHostExecutorsSupport([], true).text).toBe(
      'None. Only owners can run tests on these devices.',
    );

    const sections = [
      {id: 'admins', label: 'Host admins', icon: 'a', locked: false},
      {id: 'defaults', label: 'Default device config', icon: 'b', locked: false},
      {id: 'discovery', label: 'Device discovery', icon: 'c', locked: false},
      {id: 'properties', label: 'Host properties', icon: 'd', locked: true},
    ];
    expect(buildHostCopyParts(sections)).toEqual([
      {key: 'admins', label: 'Host admins', checked: false},
      {key: 'defaults', label: 'Default device config', checked: true},
    ]);
    const confirm = buildStopPusherConfirm(sections);
    expect(confirm.listItems).toEqual(['Host properties']);
    expect(confirm.trailingParagraphs?.[0]).toContain(
      'Host admins, Default device config and Host properties.',
    );
  });

  it('builds minimal update and standard-pusher requests', () => {
    const view = deriveHostConfigView(makeResult(), 'host-1');
    const req = buildUpdateHostConfigRequest({
      hostName: 'host-1',
      deviceConfigMode: 'PER_DEVICE',
      dirty: {
        admins: false,
        executors: true,
        wifi: true,
        dimensions: false,
        settings: false,
        discovery: false,
        properties: false,
      },
      admins: ['alice'],
      executors: ['ci'],
      wifi: {ssid: '', psk: '', scanSsid: false},
      dimensions: [],
      maxConsecutiveFail: 5,
      maxConsecutiveTest: 10000,
      discovery: view.saved.discovery,
      properties: [{key: 'rack', value: 'r1'}],
      options: {},
    });
    expect(req.scope?.updateMask?.paths).toEqual([
      'device_config.permissions.executors',
      'device_config.wifi',
    ]);
    expect(req.config.deviceConfig?.permissions).toEqual({
      owners: ['alice'],
      executors: ['ci'],
    });
    expect(req.config.deviceConfig?.wifi).toBeUndefined();
    expect(req.config.hostProperties).toEqual([]);
    expect(req.options).toEqual({checkPublicAccess: true});

    const std = buildStandardPusherRequest('host-1', {
      ...view.saved,
      properties: [{key: 'rack', value: 'r1'}],
    });
    expect(std.scope?.updateMask?.paths).toEqual(['host_properties']);
    expect(std.config.hostProperties).toEqual([
      {key: 'rack', value: 'r1'},
      {key: 'host_config_mode', value: 'config_pusher'},
      {key: 'config_pusher_mode', value: 'DEFAULT'},
    ]);
  });
});
