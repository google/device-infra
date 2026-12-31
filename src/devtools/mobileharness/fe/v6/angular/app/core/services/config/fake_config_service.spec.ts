import {TestBed} from '@angular/core/testing';
import {firstValueFrom} from 'rxjs';
import {
  ConfigSection,
  DeviceConfig,
  DeviceConfigChangeStatus,
  DeviceConfigUiStatus,
  DimensionList,
  UpdateDeviceConfigRequest,
  UpdateDeviceConfigResult,
} from '../../models/device_config_models';
import {
  HostConfig,
  HostConfigUiStatus,
  UpdateHostConfigRequest,
  UpdateHostConfigResult,
} from '../../models/host_config_models';
import {Environment} from '../environment';
import {FAKE_FAILURE_RATE_STORAGE_KEY} from '../mock_data/fake_failure_rate';
import {CONFIG_SERVICE} from './config_service';
import {FakeConfigService} from './fake_config_service';

interface FakeUpdateDeviceConfigResult extends UpdateDeviceConfigResult {
  deviceConfig?: DeviceConfig;
  uiStatus?: Partial<DeviceConfigUiStatus>;
}

interface FakeUpdateHostConfigResult extends UpdateHostConfigResult {
  hostConfig?: HostConfig;
  uiStatus?: HostConfigUiStatus;
}

/** A mock device that has Supported dimensions in its configuration. */
const DEVICE_WITH_DIMENSIONS = 'LNX-STABLE-A4B1C2';

describe('FakeConfigService', () => {
  let service: FakeConfigService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        {
          provide: CONFIG_SERVICE,
          useClass: FakeConfigService,
        },
      ],
    });
    service = TestBed.inject(CONFIG_SERVICE) as FakeConfigService;
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('should update device config with ConfigSection.ALL and return uiStatus', (done) => {
    const request: UpdateDeviceConfigRequest = {
      id: '43021FDAQ000UM',
      section: ConfigSection.ALL,
      config: {
        permissions: {owners: ['derekchen'], executors: []},
        wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
        dimensions: {supported: [], required: []},
        settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 1000},
      },
    };

    service
      .updateDeviceConfig(request)
      .subscribe((res: FakeUpdateDeviceConfigResult) => {
        expect(res).toBeDefined();
        expect(res.success).toBeTrue();
        expect(res.deviceConfig).toBeDefined();
        expect(res.uiStatus).toBeDefined();
        done();
      });
  });

  it('should update device config with ConfigSection.WIFI and return uiStatus', (done) => {
    const request: UpdateDeviceConfigRequest = {
      id: '43021FDAQ000UM',
      section: ConfigSection.WIFI,
      config: {
        permissions: {owners: ['derekchen'], executors: []},
        wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
        dimensions: {supported: [], required: []},
        settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 1000},
      },
    };

    service
      .updateDeviceConfig(request)
      .subscribe((res: FakeUpdateDeviceConfigResult) => {
        expect(res).toBeDefined();
        expect(res.success).toBeTrue();
        expect(res.deviceConfig).toBeDefined();
        expect(res.uiStatus).toBeDefined();
        done();
      });
  });

  it('should update device config for WIFI_DIMENSIONS_ONLY_DEVICE and return specific uiStatus', (done) => {
    const request: UpdateDeviceConfigRequest = {
      id: 'WIFI_DIMENSIONS_ONLY_DEVICE',
      section: ConfigSection.ALL,
      config: {
        permissions: {owners: ['derekchen'], executors: []},
        wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
        dimensions: {supported: [], required: []},
        settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 1000},
      },
    };

    service
      .updateDeviceConfig(request)
      .subscribe((res: FakeUpdateDeviceConfigResult) => {
        expect(res).toBeDefined();
        expect(res.success).toBeTrue();
        expect(res.uiStatus!.permissions!.visible).toBeFalse();
        expect(res.uiStatus!.wifi!.visible).toBeTrue();
        done();
      });
  });

  it('should update host config and return hostConfig and uiStatus', (done) => {
    const request: UpdateHostConfigRequest = {
      hostName: 'host-basic-editable.example.com',
      config: {
        permissions: {hostAdmins: ['derekchen']},
        deviceConfigMode: 'PER_DEVICE',
        deviceConfig: {
          permissions: {owners: ['derekchen'], executors: []},
          wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
          dimensions: {supported: [], required: []},
          settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 1000},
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
    };

    service
      .updateHostConfig(request)
      .subscribe((res: FakeUpdateHostConfigResult) => {
        expect(res).toBeDefined();
        expect(res.success).toBeTrue();
        expect(res.hostConfig).toBeDefined();
        expect(res.uiStatus).toBeDefined();
        done();
      });
  });

  it('should unlock host properties', (done) => {
    service
      .unlockHostProperties('host-basic-editable.example.com')
      .subscribe((res) => {
        expect(res).toBeDefined();
        expect(res.success).toBeTrue();
        done();
      });
  });

  it('should retrieve wifi suggestions', (done) => {
    service.getWifiSuggestions().subscribe((res) => {
      expect(res).toBeDefined();
      expect(res.candidateWifis).toBeDefined();
      expect(res.candidateWifis!.length).toBeGreaterThan(0);
      expect(res.candidateWifis![0].wifi.ssid).toBe('GoogleGuest');
      done();
    });
  });

  it('should batch get device wifi configs from scenarios', (done) => {
    service
      .batchGetDeviceWifiConfigs({
        devices: [
          {deviceId: '43021FDAQ000UM', hostName: 'host-1'},
          {deviceId: 'HOST-DEVICE-001-ineligible-no-acid'},
        ],
      })
      .subscribe((res) => {
        expect(res).toBeDefined();
        expect(res.entries).toBeDefined();
        expect(res.entries!.length).toBe(2);
        expect(res.entries![0].deviceId).toBe('43021FDAQ000UM');
        expect(res.entries![0].hostName).toBe('host-1');
        expect(res.entries![0].currentWifi?.ssid).toBe('GoogleGuest');
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        );
        expect(res.entries![1].deviceId).toBe(
          'HOST-DEVICE-001-ineligible-no-acid',
        );
        expect(res.entries![1].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        );
        expect(res.entries![1].readOnlyReason).toContain(
          'Managed by host shared config',
        );
        done();
      });
  });

  it('should retrieve recommended wifi list', (done) => {
    service.getRecommendedWifi().subscribe((res) => {
      expect(res).toBeDefined();
      expect(Array.isArray(res)).toBeTrue();
      expect(res.length).toBeGreaterThan(0);
      done();
    });
  });

  it('should evaluate target matching when target is specified in batchGetDeviceWifiConfigs', (done) => {
    service
      .batchGetDeviceWifiConfigs({
        devices: [
          {deviceId: '43021FDAQ000UM'},
          {deviceId: 'non-existent-device-id'},
        ],
        target: {
          wifi: {
            ssid: 'GoogleGuest',
            psk: 'some-secure-password',
            scanSsid: true,
          },
        },
      })
      .subscribe((res) => {
        expect(res.entries).toBeDefined();
        expect(res.entries!.length).toBe(2);
        // 43021FDAQ000UM has GoogleGuest with some-secure-password and scanSsid true
        expect(res.entries![0].deviceId).toBe('43021FDAQ000UM');
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES,
        );
        // Unknown device
        expect(res.entries![1].deviceId).toBe('non-existent-device-id');
        expect(res.entries![1].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        );
        expect(res.entries![1].readOnlyReason).toBe('Device not found');
        done();
      });
  });

  it('should evaluate clearWifi target in batchGetDeviceWifiConfigs', (done) => {
    service
      .batchGetDeviceWifiConfigs({
        devices: [
          {deviceId: '43021FDAQ000UM'},
          {deviceId: 'mtt-host.example.com:NoOpDevice-4'},
        ],
        target: {clearWifi: {}},
      })
      .subscribe((res) => {
        expect(res.entries).toBeDefined();
        // 43021FDAQ000UM has wifi -> will update to clear
        expect(res.entries![0].deviceId).toBe('43021FDAQ000UM');
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
        );
        // NoOpDevice-4 is owned by tianch only -> not owner
        expect(res.entries![1].deviceId).toBe(
          'mtt-host.example.com:NoOpDevice-4',
        );
        expect(res.entries![1].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        );
        expect(res.entries![1].readOnlyReason).toContain('No permission');
        done();
      });
  });

  it('should batch update device wifi configs and return scenario errors', (done) => {
    service
      .batchUpdateDeviceWifiConfigs({
        devices: [
          {deviceId: '43021FDAQ000UM'},
          {deviceId: 'android-logical-error-01'},
          {deviceId: 'unknown-device'},
          {deviceId: 'HOST-DEVICE-001-ineligible-no-acid'},
        ],
        target: {wifi: {ssid: 'new-wifi', psk: 'pass', scanSsid: false}},
      })
      .subscribe((res) => {
        expect(res.errors).toBeDefined();
        expect(res.errors!['43021FDAQ000UM']).toBeUndefined();
        expect(res.errors!['android-logical-error-01']).toEqual({
          code: 'VALIDATION_ERROR',
          message: 'Device offline or unreachable',
        });
        expect(res.errors!['unknown-device']).toEqual({
          code: 'UNKNOWN',
          message: 'Device not found',
        });
        expect(res.errors!['HOST-DEVICE-001-ineligible-no-acid']).toEqual({
          code: 'PERMISSION_DENIED',
          message: 'Managed by host shared config (update host config instead)',
        });
        done();
      });
  });

  it('should batch update device wifi configs with clearWifi', (done) => {
    service
      .batchUpdateDeviceWifiConfigs({
        devices: [{deviceId: '43021FDAQ000UM'}],
        target: {clearWifi: {}},
      })
      .subscribe((res) => {
        expect(res.errors).toEqual({});
        done();
      });
  });

  it('should mark device read-only when wifiStatus visible is false', (done) => {
    (
      service as unknown as {mockDeviceScenarios: unknown[]}
    ).mockDeviceScenarios.push({
      id: 'unsupported-wifi-device',
      configUiStatus: {wifi: {visible: false}},
    });
    service
      .batchGetDeviceWifiConfigs({
        devices: [{deviceId: 'unsupported-wifi-device'}],
      })
      .subscribe((res) => {
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        );
        expect(res.entries![0].readOnlyReason).toBe(
          'Wi-Fi configuration is not supported on this device',
        );
        done();
      });
  });

  it('should mark device read-only when wifiStatus editability is false', (done) => {
    (
      service as unknown as {mockDeviceScenarios: unknown[]}
    ).mockDeviceScenarios.push({
      id: 'uneditable-wifi-device',
      configUiStatus: {
        wifi: {
          visible: true,
          editability: {editable: false, reason: 'Device locked by admin'},
        },
      },
    });
    service
      .batchGetDeviceWifiConfigs({
        devices: [{deviceId: 'uneditable-wifi-device'}],
      })
      .subscribe((res) => {
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        );
        expect(res.entries![0].readOnlyReason).toBe('Device locked by admin');
        done();
      });
  });

  it('should use fallback reason when wifiStatus editability reason is empty', (done) => {
    (
      service as unknown as {mockDeviceScenarios: unknown[]}
    ).mockDeviceScenarios.push({
      id: 'uneditable-no-reason-device',
      configUiStatus: {
        wifi: {
          visible: true,
          editability: {editable: false},
        },
      },
    });
    service
      .batchGetDeviceWifiConfigs({
        devices: [{deviceId: 'uneditable-no-reason-device'}],
      })
      .subscribe((res) => {
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        );
        expect(res.entries![0].readOnlyReason).toBe(
          'Wi-Fi configuration is read-only',
        );
        done();
      });
  });

  it('should initialize scenario config when updating device without existing config', (done) => {
    (
      service as unknown as {mockDeviceScenarios: unknown[]}
    ).mockDeviceScenarios.push({
      id: 'device-without-config',
      config: undefined,
    });
    service
      .batchUpdateDeviceWifiConfigs({
        devices: [{deviceId: 'device-without-config'}],
        target: {wifi: {ssid: 'fresh-network', psk: 'secret', scanSsid: true}},
      })
      .subscribe((res) => {
        expect(res.errors).toEqual({});
        const updated = (
          service as unknown as {
            mockDeviceScenarios: Array<{id: string; config?: DeviceConfig}>;
          }
        ).mockDeviceScenarios.find((s) => s.id === 'device-without-config');
        expect(updated?.config).toBeDefined();
        expect(updated?.config?.wifi?.ssid).toBe('fresh-network');
        expect(updated?.config?.wifi?.scanSsid).toBeTrue();
        done();
      });
  });

  it('should detect when SSID matches but PSK or scanSsid differs in target matching', (done) => {
    service
      .batchGetDeviceWifiConfigs({
        devices: [{deviceId: '43021FDAQ000UM'}],
        target: {
          wifi: {
            ssid: 'GoogleGuest',
            psk: 'different-psk',
            scanSsid: true,
          },
        },
      })
      .subscribe((res) => {
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
        );
        done();
      });
  });

  it('should detect when device has no wifi and clearWifi target is specified', (done) => {
    (
      service as unknown as {mockDeviceScenarios: unknown[]}
    ).mockDeviceScenarios.push({
      id: 'device-with-no-wifi',
      config: {
        permissions: {owners: ['derekchen']},
        wifi: {type: 'none', ssid: '', psk: '', scanSsid: false},
      },
    });
    service
      .batchGetDeviceWifiConfigs({
        devices: [{deviceId: 'device-with-no-wifi'}],
        target: {clearWifi: {}},
      })
      .subscribe((res) => {
        expect(res.entries![0].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES,
        );
        done();
      });
  });

  it('should return curated presets and fleet wifis sorted in getWifiSuggestions', (done) => {
    service.getWifiSuggestions().subscribe((res) => {
      const candidates = res.candidateWifis || [];
      expect(candidates.length).toBeGreaterThan(1);
      const curated = candidates.filter((c) => c.curatedPreset != null);
      const fleet = candidates.filter((c) => c.fleetInUse != null);
      expect(curated.length).toBeGreaterThan(0);
      expect(fleet.length).toBeGreaterThan(0);
      for (let i = 1; i < fleet.length; i++) {
        expect(fleet[i - 1].fleetInUse!.deviceCount!).toBeGreaterThanOrEqual(
          fleet[i].fleetInUse!.deviceCount!,
        );
      }
      done();
    });
  });

  it('should retrieve batch config options', (done) => {
    service.getBatchConfigOptions().subscribe((res) => {
      expect(res).toBeDefined();
      expect(res.dimensions.length).toBeGreaterThan(0);
      expect(res.dimensions[0].dimensionName).toBe('recovery');
      expect(res.dimensions[0].dimensionList).toBe(
        DimensionList.DIMENSION_LIST_SUPPORTED,
      );
      expect(res.dimensions[0].description).toBeTruthy();
      expect(res.allowCustomDimensions).toBeTrue();
      done();
    });
  });

  it('should retrieve batch config dimension key suggestions and blocked names', (done) => {
    service
      .getBatchConfigDimensionKeySuggestions({
        devices: [{deviceId: 'dev-1'}, {deviceId: 'dev-2'}],
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      })
      .subscribe((res) => {
        expect(res).toBeDefined();
        expect(res.suggestions!.length).toBeGreaterThan(0);
        expect(res.suggestions![0].description).toBeTruthy();
        expect(res.blockedDimensionNames).toContain('model');
        expect(res.blockedDimensionNames).toContain('subdevice_dimensions');
        done();
      });
  });

  it('should retrieve dimension value suggestions', (done) => {
    // The fake of the Google-internal fleet; the ATS one is covered below.
    spyOn(Environment.prototype, 'isGoogleInternal').and.returnValue(true);

    new FakeConfigService()
      .getDimensionValueSuggestions({
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      })
      .subscribe((res) => {
        expect(res).toBeDefined();
        expect(res.candidateValues!.length).toBeGreaterThan(0);
        expect(res.candidateValues![0].values).toEqual(['true']);
        done();
      });
  });

  it('should retrieve device dimension configs and update them in batch', (done) => {
    service
      .batchGetDeviceDimensionConfigs({
        devices: [
          {deviceId: 'dev-1', hostName: 'host-1'},
          {deviceId: 'FailedDevice-0', hostName: 'host-2'},
        ],
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        target: {valueList: {values: ['true']}},
      })
      .subscribe((res) => {
        expect(res).toBeDefined();
        expect(res.entries!.length).toBe(2);
        expect(res.entries![0].hostName).toBe('host-1');
        expect(res.entries![1].status).toBe(
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        );
        expect(res.entries![1].readOnlyReason).toContain(
          'Unrecognizable or invalid device ID',
        );

        service
          .batchUpdateDeviceDimensionConfigs({
            devices: [{deviceId: 'dev-1'}, {deviceId: 'fail-device-2'}],
            dimensionName: 'recovery',
            dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
            target: {valueList: {values: ['true']}},
          })
          .subscribe((updateRes) => {
            expect(updateRes.errors).toBeDefined();
            expect(updateRes.errors!['fail-device-2']).toBeDefined();
            done();
          });
      });
  });

  describe('host Wi-Fi of the mock session', () => {
    const setWifi = async (
      hostName: string,
      wifi: {
        ssid: string;
        psk?: string;
        scanSsid?: boolean;
      },
    ) => {
      await firstValueFrom(
        service.updateHostWifiConfig({hostName, target: {wifi}}),
      );
    };

    it('orders groups by size then by selection order', async () => {
      await setWifi('host-z', {ssid: 'z'});
      await setWifi('host-a', {ssid: 'a'});
      const {groups} = await firstValueFrom(
        service.batchGetHostWifiConfigs({
          hostNames: ['host-z', 'host-a', 'host-b', 'host-c'],
        }),
      );
      expect(groups?.map((group) => group.hostNames)).toEqual([
        ['host-b', 'host-c'],
        ['host-z'],
        ['host-a'],
      ]);
    });

    it('rejects invalid targets instead of removing a network', async () => {
      const hostName = 'host-a';
      const wifi = {ssid: 'lab-a', psk: ' pw ', scanSsid: true};
      const saved = await firstValueFrom(
        service.updateHostWifiConfig({
          hostName,
          target: {wifi: {...wifi, ssid: ' lab-a '}},
        }),
      );
      expect(saved.currentWifi).toEqual(wifi);
      for (const target of [{}, {wifi: {ssid: '  '}}, {wifi, clearWifi: {}}]) {
        const batch = {hostNames: [hostName], target};
        await expectAsync(
          firstValueFrom(service.updateHostWifiConfig({hostName, target})),
        ).toBeRejectedWithError(/Target Wi-Fi/);
        await expectAsync(
          firstValueFrom(service.previewBatchHostWifiConfigUpdate(batch)),
        ).toBeRejectedWithError(/Target Wi-Fi/);
        await expectAsync(
          firstValueFrom(service.batchUpdateHostWifiConfigs(batch)),
        ).toBeRejectedWithError(/Target Wi-Fi/);
      }
      const read = await firstValueFrom(service.getHostWifiConfig({hostName}));
      expect(read.currentWifi).toEqual(wifi);
    });

    it('previews what changes per group, without passwords', async () => {
      await setWifi('host-a', {ssid: 'lab-a', psk: 'old', scanSsid: true});
      await setWifi('host-b', {ssid: 'lab-b'});
      await setWifi('host-c', {ssid: 'lab-b', psk: 'pw'});
      await setWifi('host-d', {ssid: 'lab-a', psk: 'new'});

      const preview = await firstValueFrom(
        service.previewBatchHostWifiConfigUpdate({
          hostNames: ['host-a', 'host-b', 'host-c', 'host-d', 'host-e'],
          target: {wifi: {ssid: 'lab-a', psk: 'new'}},
        }),
      );

      // host-b and host-c differ only by a password, which is not shown.
      expect(preview.groups).toEqual([
        {
          keptValues: [],
          removedValues: ['lab-b'],
          addedValues: ['lab-a'],
          hostNames: ['host-b', 'host-c'],
        },
        {
          keptValues: ['lab-a'],
          removedValues: ['Hidden'],
          addedValues: ['New password'],
          hostNames: ['host-a'],
        },
        {
          keptValues: [],
          removedValues: [],
          addedValues: ['lab-a'],
          hostNames: ['host-e'],
        },
      ]);
      expect(preview.alreadyMatchesCount).toBe(1);
      expect(JSON.stringify(preview)).not.toContain('old');
    });

    it('previews a removal', async () => {
      await setWifi('host-a', {ssid: 'lab-a', psk: 'pw'});

      const preview = await firstValueFrom(
        service.previewBatchHostWifiConfigUpdate({
          hostNames: ['host-a', 'host-b'],
          target: {clearWifi: {}},
        }),
      );

      expect(preview).toEqual({
        groups: [
          {
            keptValues: [],
            removedValues: ['lab-a'],
            addedValues: [],
            hostNames: ['host-a'],
          },
        ],
        alreadyMatchesCount: 1,
      });
    });

    it('fails to read and to preview when the fake failure rate says so', async () => {
      localStorage.setItem(FAKE_FAILURE_RATE_STORAGE_KEY, '100');
      const hostNames = ['host-a'];

      const read = firstValueFrom(service.batchGetHostWifiConfigs({hostNames}));
      const preview = firstValueFrom(
        service.previewBatchHostWifiConfigUpdate({
          hostNames,
          target: {clearWifi: {}},
        }),
      );

      await expectAsync(read).toBeRejectedWithError(
        'Simulated failure of the fake backend.',
      );
      await expectAsync(preview).toBeRejectedWithError(
        'Simulated failure of the fake backend.',
      );
      localStorage.removeItem(FAKE_FAILURE_RATE_STORAGE_KEY);
    });

    it('trims the name of the network that a batch sets, as the backend does', async () => {
      const target = {wifi: {ssid: ' lab-a ', psk: '', scanSsid: false}};

      await firstValueFrom(
        service.batchUpdateHostWifiConfigs({hostNames: ['host-a'], target}),
      );
      const preview = await firstValueFrom(
        service.previewBatchHostWifiConfigUpdate({
          hostNames: ['host-a', 'host-b'],
          target,
        }),
      );

      expect(preview).toEqual({
        groups: [
          {
            keptValues: [],
            removedValues: [],
            addedValues: ['lab-a'],
            hostNames: ['host-b'],
          },
        ],
        alreadyMatchesCount: 1,
      });
    });
  });

  describe('device config template of the config lab', () => {
    const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
    const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

    it('starts with a saved template that devices differ from', (done) => {
      service.getDeviceConfigTemplate().subscribe((res) => {
        expect(res.deviceConfigTemplate?.dimensions).toEqual([
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            values: ['wipe', 'test_harness'],
            differingDeviceCount: 8,
          },
          {
            name: 'label',
            dimensionList: SUPPORTED,
            values: ['lab_a'],
            differingDeviceCount: 4,
          },
          {
            name: 'pool',
            dimensionList: REQUIRED,
            values: ['shared'],
            differingDeviceCount: 4,
          },
        ]);
        expect(res.deviceCount).toBe(12);
        expect(res.blockedDimensionNames).toContain('model');
        done();
      });
    });

    it('groups the devices that differ from a dimension', (done) => {
      service
        .getDeviceConfigTemplateDrift({
          dimensions: [{name: 'recovery', dimensionList: SUPPORTED}],
        })
        .subscribe(({drifts = []}) => {
          expect(drifts.length).toBe(1);
          const [drift] = drifts;
          expect(drift.name).toBe('recovery');
          expect(drift.dimensionList).toBe(SUPPORTED);
          expect(drift.templateValues).toEqual(['wipe', 'test_harness']);
          expect(
            (drift.groups ?? []).map((group) => ({
              ...group,
              devices: group.devices?.map((device) => device.deviceId),
            })),
          ).toEqual([
            {
              keptValues: ['wipe'],
              removedValues: [],
              addedValues: ['test_harness'],
              hostCount: 3,
              devices: ['CFG-LAB-03', 'CFG-LAB-04', 'CFG-LAB-05', 'CFG-LAB-11'],
            },
            {
              keptValues: [],
              removedValues: [],
              addedValues: ['wipe', 'test_harness'],
              hostCount: 1,
              devices: ['CFG-LAB-07', 'CFG-LAB-08'],
            },
            {
              keptValues: ['wipe'],
              removedValues: ['none'],
              addedValues: ['test_harness'],
              hostCount: 1,
              devices: ['CFG-LAB-06'],
            },
            {
              keptValues: [],
              removedValues: ['none'],
              addedValues: ['wipe', 'test_harness'],
              hostCount: 1,
              devices: ['CFG-LAB-09'],
            },
          ]);
          expect(drift.alreadyMatchesCount).toBe(4);
          done();
        });
    });

    it('returns the changes of an update with how many devices differ', (done) => {
      service
        .updateDeviceConfigTemplate({
          dimensions: [
            {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
            {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
          ],
        })
        .subscribe((res) => {
          expect(res.changes).toEqual([
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              keptValues: ['wipe'],
              removedValues: ['test_harness'],
              addedValues: [],
              differingDeviceCount: 8,
            },
            {
              name: 'label',
              dimensionList: SUPPORTED,
              keptValues: [],
              removedValues: ['lab_a'],
              addedValues: [],
              differingDeviceCount: 9,
            },
          ]);
          expect(res.changeDifferingDeviceCount).toBe(11);
          done();
        });
    });

    it('applies a dimension to the selected devices and reports failures', (done) => {
      service
        .applyDeviceConfigTemplate({
          applies: [
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              values: ['wipe', 'test_harness'],
              devices: [{deviceId: 'CFG-LAB-03'}, {deviceId: 'CFG-LAB-11'}],
            },
          ],
        })
        .subscribe((res) => {
          expect(res.results).toEqual([
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              updatedDeviceIds: ['CFG-LAB-03'],
              updatedCount: 1,
              errors: {
                'CFG-LAB-11': {
                  code: 'UNKNOWN',
                  message: 'Failed to write the device config (simulated).',
                },
              },
              failures: [
                {
                  device: {
                    deviceId: 'CFG-LAB-11',
                    hostName: 'cfg-lab-host-c.example.com',
                  },
                  error: {
                    code: 'UNKNOWN',
                    message: 'Failed to write the device config (simulated).',
                  },
                },
              ],
            },
          ]);
          // The template then counts one device less that differs.
          service.getDeviceConfigTemplate().subscribe((template) => {
            expect(template.deviceConfigTemplate?.dimensions?.[0]).toEqual(
              jasmine.objectContaining({
                name: 'recovery',
                differingDeviceCount: 7,
              }),
            );
            done();
          });
        });
    });

    it('deduplicates an empty-host alias and updates a shared device across dimensions', async () => {
      const hostA = 'cfg-lab-host-a.example.com';
      const aliasRes = await firstValueFrom(
        service.applyDeviceConfigTemplate({
          applies: [
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              values: ['wipe'],
              devices: [
                {deviceId: 'CFG-LAB-03'},
                {deviceId: 'CFG-LAB-03', hostName: hostA},
              ],
            },
            {
              name: 'pool',
              dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
              values: ['shared_pool'],
              devices: [{deviceId: 'CFG-LAB-03', hostName: hostA}],
            },
          ],
        }),
      );
      expect(aliasRes.results?.map((r) => r.updatedCount)).toEqual([1, 1]);
      expect(aliasRes.results?.map((r) => r.updatedDeviceIds)).toEqual([
        ['CFG-LAB-03'],
        ['CFG-LAB-03'],
      ]);
      const updated = await firstValueFrom(
        service.getDeviceDimensionConfig({
          deviceId: 'CFG-LAB-03',
          hostName: hostA,
        }),
      );
      expect(updated.dimensions).toContain(
        jasmine.objectContaining({name: 'recovery', values: ['wipe']}),
      );
      expect(updated.dimensions).toContain(
        jasmine.objectContaining({name: 'pool', values: ['shared_pool']}),
      );
    });

    it('rejects conflicting hosts across dimensions before writing any device', async () => {
      const hostA = 'cfg-lab-host-a.example.com';
      const before01 = await firstValueFrom(
        service.getDeviceDimensionConfig({
          deviceId: 'CFG-LAB-01',
          hostName: hostA,
        }),
      );

      await expectAsync(
        firstValueFrom(
          service.applyDeviceConfigTemplate({
            applies: [
              {
                name: 'recovery',
                dimensionList: SUPPORTED,
                values: ['other'],
                devices: [
                  {deviceId: 'CFG-LAB-03', hostName: hostA},
                  {deviceId: 'CFG-LAB-01', hostName: hostA},
                ],
              },
              {
                name: 'pool',
                dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
                values: ['other_pool'],
                devices: [
                  {
                    deviceId: 'CFG-LAB-03',
                    hostName: 'cfg-lab-host-b.example.com',
                  },
                ],
              },
            ],
          }),
        ),
      ).toBeRejectedWithError(/Duplicate device ID CFG-LAB-03/);

      const after01 = await firstValueFrom(
        service.getDeviceDimensionConfig({
          deviceId: 'CFG-LAB-01',
          hostName: hostA,
        }),
      );
      expect(after01.dimensions).toEqual(before01.dimensions);
    });

    it('reports VALIDATION_ERROR without modifying a device when host is incorrect', async () => {
      const hostA = 'cfg-lab-host-a.example.com';
      const before03 = await firstValueFrom(
        service.getDeviceDimensionConfig({
          deviceId: 'CFG-LAB-03',
          hostName: hostA,
        }),
      );
      const wrongHostRes = await firstValueFrom(
        service.applyDeviceConfigTemplate({
          applies: [
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              values: ['wrong_host_value'],
              devices: [{deviceId: 'CFG-LAB-03', hostName: 'wrong-host'}],
            },
          ],
        }),
      );
      expect(wrongHostRes.results?.[0].updatedCount).toBe(0);
      expect(wrongHostRes.results?.[0].failures).toEqual([
        {
          device: {deviceId: 'CFG-LAB-03', hostName: 'wrong-host'},
          error: {
            code: 'VALIDATION_ERROR',
            message: 'Device not found: CFG-LAB-03',
          },
        },
      ]);
      const after03 = await firstValueFrom(
        service.getDeviceDimensionConfig({
          deviceId: 'CFG-LAB-03',
          hostName: hostA,
        }),
      );
      expect(after03.dimensions).toEqual(before03.dimensions);
    });

    it('fails when the fake failure rate says so', (done) => {
      localStorage.setItem(FAKE_FAILURE_RATE_STORAGE_KEY, '100');

      service.getDeviceConfigTemplate().subscribe({
        error: (err: Error) => {
          localStorage.removeItem(FAKE_FAILURE_RATE_STORAGE_KEY);
          expect(err.message).toBe('Simulated failure of the fake backend.');
          done();
        },
      });
    });
  });

  it('returns the configured dimensions of a device grouped by key', (done) => {
    service
      .getDeviceDimensionConfig({deviceId: DEVICE_WITH_DIMENSIONS})
      .subscribe((res) => {
        expect(res.deviceId).toBe(DEVICE_WITH_DIMENSIONS);
        expect(res.dimensions).toEqual([
          {
            name: 'cpu-arch',
            dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
            values: ['x86_64'],
          },
          {
            name: 'container-support',
            dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
            values: ['docker'],
          },
        ]);
        expect(res.curatedDimensions?.length).toBeGreaterThan(0);
        expect(res.blockedDimensionNames).toContain('model');
        done();
      });
  });

  it('replaces the configured dimensions of a device', (done) => {
    const dimensions = [
      {
        name: 'pool',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        values: ['shared', 'lab-a'],
      },
    ];
    const deviceId = DEVICE_WITH_DIMENSIONS;
    service.getDeviceDimensionConfig({deviceId}).subscribe((before) => {
      service
        .updateDeviceDimensionConfig({deviceId, dimensions})
        .subscribe((updateRes) => {
          expect(updateRes.dimensions).toEqual(dimensions);
          service.getDeviceDimensionConfig({deviceId}).subscribe((after) => {
            expect(after.dimensions).toEqual(dimensions);
            // The mock devices are shared by all tests.
            service
              .updateDeviceDimensionConfig({
                deviceId,
                dimensions: before.dimensions ?? [],
              })
              .subscribe(() => {
                done();
              });
          });
        });
    });
  });

  it('fails to update a device whose updates fail', (done) => {
    service
      .updateDeviceDimensionConfig({deviceId: 'CFG-LAB-11', dimensions: []})
      .subscribe({
        error: (err: Error) => {
          expect(err.message).toBe(
            'Failed to write the device config (simulated).',
          );
          done();
        },
      });
  });

  it('suggests the value sets that other devices of the config lab use', (done) => {
    service
      .getDimensionValueSuggestions({
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        targetDeviceId: 'CFG-LAB-06',
      })
      .subscribe((res) => {
        // CFG-LAB-06 alone has [none, wipe], which is not suggested.
        expect(res.candidateValues).toEqual([
          {
            values: ['wipe', 'test_harness'],
            deviceCount: 4,
            usedOnOtherDevicesCount: 4,
          },
          {values: ['wipe'], deviceCount: 4, usedOnOtherDevicesCount: 4},
          {values: ['none'], deviceCount: 1, usedOnOtherDevicesCount: 1},
        ]);
        done();
      });
  });

  it('suggests the value sets that the devices of the config lab use on ATS', (done) => {
    spyOn(Environment.prototype, 'isGoogleInternal').and.returnValue(false);

    new FakeConfigService()
      .getDimensionValueSuggestions({
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      })
      .subscribe((res) => {
        expect(
          res.candidateValues?.map((candidate) => candidate.values),
        ).toContain(['wipe', 'test_harness']);
        expect(
          res.candidateValues?.some((candidate) =>
            candidate.values.includes('rpc-error'),
          ),
        ).toBeFalse();
        done();
      });
  });

  describe('batch dimensions on the 1P fleet', () => {
    const request = {
      devices: [{deviceId: DEVICE_WITH_DIMENSIONS}],
      dimensionName: 'custom_key',
      dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
    };
    let internal: FakeConfigService;

    beforeEach(() => {
      spyOn(Environment.prototype, 'isGoogleInternal').and.returnValue(true);
      internal = new FakeConfigService();
    });

    it('rejects invalid targets without changing values until an explicit clear', async () => {
      await firstValueFrom(
        internal.batchUpdateDeviceDimensionConfigs({
          ...request,
          target: {valueList: {values: ['original']}},
        }),
      );
      for (const target of [
        {},
        {valueList: {values: []}},
        {valueList: {values: [' ', '\t']}},
        {valueList: {values: ['exclude']}},
        {valueList: {values: ['regex:foo']}},
        {clearValues: {}, valueList: {values: ['other']}},
      ]) {
        const invalid = {...request, target};
        await expectAsync(
          firstValueFrom(internal.previewBatchDeviceDimensionConfigUpdate(invalid)),
        ).toBeRejectedWithError();
        await expectAsync(
          firstValueFrom(internal.batchUpdateDeviceDimensionConfigs(invalid)),
        ).toBeRejectedWithError();
      }
      const clear = {...request, target: {clearValues: {}}};
      const preview = await firstValueFrom(
        internal.previewBatchDeviceDimensionConfigUpdate(clear),
      );
      expect(preview.groups?.[0].removedValues).toEqual(['original']);
      await firstValueFrom(internal.batchUpdateDeviceDimensionConfigs(clear));
      const state = await firstValueFrom(
        internal.getBatchConfigDimensionState(request),
      );
      expect(state.groups?.[0].values).toEqual([]);
    });

    it('counts each trimmed host and device pair once, even for a shared UUID', async () => {
      const deviceId = DEVICE_WITH_DIMENSIONS;
      const a = {deviceId, hostName: 'host-a'};
      const b = {deviceId, hostName: 'host-b'};
      const batch = {
        ...request,
        devices: [{deviceId, hostName: ' host-a '}, a, b, b],
      };
      const state = await firstValueFrom(
        internal.getBatchConfigDimensionState(batch),
      );
      expect(state.groups?.[0].devices).toEqual([a, b]);
      expect(state.groups?.[0].hostCount).toBe(2);
      const update = {...batch, target: {valueList: {values: ['new-value']}}};
      const preview = await firstValueFrom(
        internal.previewBatchDeviceDimensionConfigUpdate(update),
      );
      expect(preview.groups?.[0].devices).toEqual([a, b]);
      expect(preview.groups?.[0].hostCount).toBe(2);
      const result = await firstValueFrom(
        internal.batchUpdateDeviceDimensionConfigs(update),
      );
      expect(result.updatedCount).toBe(1);
      const after = await firstValueFrom(
        internal.previewBatchDeviceDimensionConfigUpdate(update),
      );
      expect(after.alreadyMatchesCount).toBe(2);
      expect(after.groups).toEqual([]);
    });

    it('rejects invalid dimension names, lists, and oversized batches in 1P', async () => {
      const oversized = Array.from({length: 1001}, (_, i) => ({
        deviceId: `dev-${i}`,
      }));
      for (const req of [
        {...request, dimensionName: 'INVALID_UPPER'},
        {
          ...request,
          dimensionList: DimensionList.DIMENSION_LIST_UNSPECIFIED,
        },
        {...request, devices: oversized},
      ]) {
        await expectAsync(
          firstValueFrom(internal.getBatchConfigDimensionState(req)),
        ).toBeRejectedWithError();
        await expectAsync(
          firstValueFrom(
            internal.previewBatchDeviceDimensionConfigUpdate({
              ...req,
              target: {valueList: {values: ['v']}},
            }),
          ),
        ).toBeRejectedWithError();
        await expectAsync(
          firstValueFrom(
            internal.batchUpdateDeviceDimensionConfigs({
              ...req,
              target: {valueList: {values: ['v']}},
            }),
          ),
        ).toBeRejectedWithError();
      }
    });

    it('omits hostName on failure when a shared 1P deviceId spans multiple hosts', async () => {
      const result = await firstValueFrom(
        internal.batchUpdateDeviceDimensionConfigs({
          ...request,
          devices: [
            {deviceId: 'fail-shared', hostName: 'host-a'},
            {deviceId: 'fail-shared', hostName: 'host-b'},
          ],
          target: {valueList: {values: ['v']}},
        }),
      );
      expect(result.updatedCount).toBe(0);
      expect(result.failures).toEqual([
        {
          device: {deviceId: 'fail-shared'},
          error: {
            code: 'VALIDATION_ERROR',
            message: 'Device offline or unreachable',
          },
        },
      ]);
    });
  });

  describe('batch dimension wizard on ATS', () => {
    const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
    const devices = [
      'CFG-LAB-01',
      'CFG-LAB-03',
      'CFG-LAB-04',
      'CFG-LAB-07',
    ].map((deviceId) => ({deviceId}));
    let ats: FakeConfigService;

    beforeEach(() => {
      spyOn(Environment.prototype, 'isGoogleInternal').and.returnValue(false);
      ats = new FakeConfigService();
    });

    it('counts each configured key once per device and list after set and clear', async () => {
      const request = {
        devices: [devices[0], devices[1]],
        dimensionList: SUPPORTED,
        dimensionName: 'custom_key',
      };
      const suggestions = async (dimensionList: DimensionList) => {
        const result = await firstValueFrom(
          ats.getBatchConfigDimensionKeySuggestions({
            devices: [devices[0], devices[0]],
            dimensionList,
          }),
        );
        return result.suggestions ?? [];
      };
      await firstValueFrom(
        ats.batchUpdateDeviceDimensionConfigs({
          ...request,
          target: {valueList: {values: ['one', 'two']}},
        }),
      );
      const supported = await suggestions(SUPPORTED);
      expect(supported).toContain({
        dimensionName: 'custom_key',
        selectedDeviceCount: 1,
        fleetDeviceCount: 2,
      });
      expect(supported.find((s) => s.dimensionName === 'recovery')).toEqual(
        jasmine.objectContaining({
          selectedDeviceCount: 1,
          fleetDeviceCount: 10,
        }),
      );
      const required = await suggestions(DimensionList.DIMENSION_LIST_REQUIRED);
      expect(required.map((s) => s.dimensionName)).toContain('pool');
      expect(required.map((s) => s.dimensionName)).not.toContain('custom_key');
      await firstValueFrom(
        ats.batchUpdateDeviceDimensionConfigs({
          ...request,
          target: {clearValues: {}},
        }),
      );
      expect(
        (await suggestions(SUPPORTED)).map((s) => s.dimensionName),
      ).not.toContain('custom_key');
    });

    it('counts a selected device whose host name is padded', async () => {
      const result = await firstValueFrom(
        ats.getBatchConfigDimensionKeySuggestions({
          devices: [
            {deviceId: 'CFG-LAB-01', hostName: ' cfg-lab-host-a.example.com '},
          ],
          dimensionList: SUPPORTED,
        }),
      );
      expect(
        result.suggestions?.find((s) => s.dimensionName === 'recovery')
          ?.selectedDeviceCount,
      ).toBe(1);
    });

    it('reports invalid apply targets without skipping valid devices', async () => {
      const {errors, updatedCount, failures} = await firstValueFrom(
        ats.batchUpdateDeviceDimensionConfigs({
          devices: [
            devices[0],
            {...devices[1], hostName: 'wrong-host'},
            {deviceId: 'missing'},
          ],
          dimensionName: 'custom_key',
          dimensionList: SUPPORTED,
          target: {valueList: {values: [' One ', 'One', '', ' two ']}},
        }),
      );
      const invalid = jasmine.objectContaining({code: 'VALIDATION_ERROR'});
      expect(errors).toEqual({'CFG-LAB-03': invalid, 'missing': invalid});
      expect(updatedCount).toBe(1);
      expect(failures).toEqual([
        {device: {deviceId: 'CFG-LAB-03', hostName: 'wrong-host'}, error: invalid},
        {device: {deviceId: 'missing'}, error: invalid},
      ]);
      const updated = await firstValueFrom(
        ats.getDeviceDimensionConfig(devices[0]),
      );
      expect(updated.dimensions).toContain({
        name: 'custom_key',
        dimensionList: SUPPORTED,
        values: ['One', 'two'],
      });
      const unchanged = await firstValueFrom(
        ats.getDeviceDimensionConfig(devices[1]),
      );
      expect(unchanged.dimensions?.map((d) => d.name)).not.toContain(
        'custom_key',
      );
    });

    it('rejects malformed targets in preview and apply instead of clearing', async () => {
      const request = {
        devices: [devices[1]],
        dimensionName: 'recovery',
        dimensionList: SUPPORTED,
      };
      for (const target of [
        {},
        {valueList: {values: []}},
        {valueList: {values: [' ']}},
        {valueList: {values: [' Exclude ']}},
        {valueList: {values: ['ok', 'REGEX:x']}},
        {clearValues: {}, valueList: {values: ['set']}},
      ]) {
        const batch = {...request, target};
        await expectAsync(
          firstValueFrom(ats.previewBatchDeviceDimensionConfigUpdate(batch)),
        ).toBeRejectedWithError();
        await expectAsync(
          firstValueFrom(ats.batchUpdateDeviceDimensionConfigs(batch)),
        ).toBeRejectedWithError();
      }
      const state = await firstValueFrom(
        ats.getBatchConfigDimensionState(request),
      );
      expect(state.groups?.[0].values).toEqual(['wipe']);
    });

    it('rejects unknown devices and mismatched hosts in state and preview', async () => {
      for (const invalid of [
        {deviceId: 'no-such-device'},
        {deviceId: 'CFG-LAB-03', hostName: 'wrong-host'},
      ]) {
        const request = {
          devices: [devices[0], invalid],
          dimensionName: 'recovery',
          dimensionList: SUPPORTED,
        };
        const notFound = jasmine.objectContaining({code: 'NOT_FOUND'});
        await expectAsync(
          firstValueFrom(ats.getBatchConfigDimensionState(request)),
        ).toBeRejectedWith(notFound);
        await expectAsync(
          firstValueFrom(
            ats.previewBatchDeviceDimensionConfigUpdate({
              ...request,
              target: {clearValues: {}},
            }),
          ),
        ).toBeRejectedWith(notFound);
      }
    });

    it('rejects blocked system keys and uppercase dimension names across state, preview, and apply', async () => {
      for (const badName of [
        'brand',
        'manufacturer',
        'uuid_volatile',
        'wifi_rssi',
        'wifi_ssid',
        'battery_level',
        'Pool',
        'subdevice_dimensions',
      ]) {
        const base = {
          devices: [devices[0]],
          dimensionName: badName,
          dimensionList: SUPPORTED,
        };
        await expectAsync(
          firstValueFrom(ats.getBatchConfigDimensionState(base)),
        ).toBeRejectedWithError();
        await expectAsync(
          firstValueFrom(
            ats.previewBatchDeviceDimensionConfigUpdate({
              ...base,
              target: {valueList: {values: ['v']}},
            }),
          ),
        ).toBeRejectedWithError();
        await expectAsync(
          firstValueFrom(
            ats.batchUpdateDeviceDimensionConfigs({
              ...base,
              target: {valueList: {values: ['v']}},
            }),
          ),
        ).toBeRejectedWithError();
      }
      const trimmed = await firstValueFrom(
        ats.previewBatchDeviceDimensionConfigUpdate({
          devices: [devices[0]],
          dimensionName: 'dim:: custom_ok ',
          dimensionList: SUPPORTED,
          target: {valueList: {values: ['v']}},
        }),
      );
      expect(trimmed.groups?.length).toBe(1);
    });

    it('counts resolved devices and nonempty hosts once per group', async () => {
      const request = {
        devices: [
          {deviceId: 'CFG-LAB-03'},
          {deviceId: 'CFG-LAB-03', hostName: 'cfg-lab-host-a.example.com'},
          {deviceId: 'CFG-LAB-04'},
          {deviceId: 'CFG-LAB-05'},
        ],
        dimensionName: 'recovery',
        dimensionList: SUPPORTED,
      };
      const state = await firstValueFrom(
        ats.getBatchConfigDimensionState(request),
      );
      expect(state.groups?.[0].devices?.length).toBe(3);
      expect(state.groups?.[0].hostCount).toBe(2);
      const preview = await firstValueFrom(
        ats.previewBatchDeviceDimensionConfigUpdate({
          ...request,
          target: {valueList: {values: [' wipe ', '', 'wipe']}},
        }),
      );
      expect(preview).toEqual({groups: [], alreadyMatchesCount: 3});
    });

    it('allows non-lab selections but excludes them from lab suggestions', async () => {
      const request = {
        devices: [{deviceId: DEVICE_WITH_DIMENSIONS}],
        dimensionName: 'custom_key',
        dimensionList: SUPPORTED,
      };
      await firstValueFrom(
        ats.batchUpdateDeviceDimensionConfigs({
          ...request,
          target: {valueList: {values: ['outside']}},
        }),
      );
      const outside = await firstValueFrom(
        ats.getBatchConfigDimensionState(request),
      );
      expect(outside.groups?.[0].values).toEqual(['outside']);
      const lab = await firstValueFrom(
        ats.getBatchConfigDimensionState({...request, devices}),
      );
      expect(lab.otherValueSuggestions).toEqual([]);
    });

    it('normalizes current values and targets before grouping and diffing', async () => {
      const request = {
        devices: [{deviceId: 'CFG-LAB-03'}, {deviceId: 'CFG-LAB-05'}],
        dimensionName: 'recovery',
        dimensionList: SUPPORTED,
      };
      await firstValueFrom(
        ats.batchUpdateDeviceDimensionConfigs({
          ...request,
          devices: [request.devices[0]],
          target: {valueList: {values: [' wipe ', 'wipe', ' ']}},
        }),
      );
      const state = await firstValueFrom(
        ats.getBatchConfigDimensionState(request),
      );
      expect(state.groups?.map((group) => group.values)).toEqual([['wipe']]);
      const preview = await firstValueFrom(
        ats.previewBatchDeviceDimensionConfigUpdate({
          ...request,
          target: {valueList: {values: [' wipe', ' new ', 'new', '']}},
        }),
      );
      expect(preview.groups?.length).toBe(1);
      expect(preview.groups?.[0].hostCount).toBe(2);
      expect(preview.groups?.[0].keptValues).toEqual(['wipe']);
      expect(preview.groups?.[0].addedValues).toEqual(['new']);
      expect(preview.groups?.[0].removedValues).toEqual([]);
    });

    it('groups the selected devices by their values, the template group first and the unset one last', async () => {
      const state = await firstValueFrom(
        ats.getBatchConfigDimensionState({
          devices,
          dimensionName: 'recovery',
          dimensionList: SUPPORTED,
        }),
      );

      expect(
        (state.groups ?? []).map((group) => ({
          values: group.values,
          matchesTemplate: group.matchesTemplate,
          devices: group.devices?.map((device) => device.deviceId),
        })),
      ).toEqual([
        {
          values: ['wipe', 'test_harness'],
          matchesTemplate: true,
          devices: ['CFG-LAB-01'],
        },
        {
          values: ['wipe'],
          matchesTemplate: false,
          devices: ['CFG-LAB-03', 'CFG-LAB-04'],
        },
        {values: [], matchesTemplate: false, devices: ['CFG-LAB-07']},
      ]);
      // A group already has the template values: they are not suggested again.
      expect(state.templateSuggestion).toBeUndefined();
      const suggested = (state.otherValueSuggestions ?? []).map(
        (suggestion) => suggestion.values,
      );
      expect(suggested).not.toContain(['wipe']);
      expect(suggested).not.toContain(['wipe', 'test_harness']);
    });

    it('suggests the template values when no selected device has them', async () => {
      const state = await firstValueFrom(
        ats.getBatchConfigDimensionState({
          devices: [{deviceId: 'CFG-LAB-07'}],
          dimensionName: 'recovery',
          dimensionList: SUPPORTED,
        }),
      );

      expect(state.templateSuggestion?.values).toEqual([
        'wipe',
        'test_harness',
      ]);
      expect(state.templateSuggestion?.usedOnOtherDevicesCount).toBeGreaterThan(
        0,
      );
      expect(
        (state.otherValueSuggestions ?? []).map(
          (suggestion) => suggestion.values,
        ),
      ).toContain(['wipe']);
    });

    it('previews the change per group and keeps what the update sets', async () => {
      const request = {
        devices,
        dimensionName: 'recovery',
        dimensionList: SUPPORTED,
        target: {valueList: {values: ['wipe']}},
      };

      const preview = await firstValueFrom(
        ats.previewBatchDeviceDimensionConfigUpdate(request),
      );

      expect(
        (preview.groups ?? []).map((group) => ({
          ...group,
          devices: group.devices?.map((device) => device.deviceId),
        })),
      ).toEqual([
        {
          keptValues: ['wipe'],
          removedValues: ['test_harness'],
          addedValues: [],
          hostCount: 1,
          devices: ['CFG-LAB-01'],
        },
        {
          keptValues: [],
          removedValues: [],
          addedValues: ['wipe'],
          hostCount: 1,
          devices: ['CFG-LAB-07'],
        },
      ]);
      expect(preview.alreadyMatchesCount).toBe(2);

      await firstValueFrom(ats.batchUpdateDeviceDimensionConfigs(request));
      const after = await firstValueFrom(
        ats.previewBatchDeviceDimensionConfigUpdate(request),
      );

      expect(after).toEqual({groups: [], alreadyMatchesCount: 4});
    });

    it('previews a removal', async () => {
      const preview = await firstValueFrom(
        ats.previewBatchDeviceDimensionConfigUpdate({
          devices,
          dimensionName: 'recovery',
          dimensionList: SUPPORTED,
          target: {clearValues: {}},
        }),
      );

      expect(
        (preview.groups ?? []).map((group) => group.removedValues),
      ).toEqual([['wipe'], ['wipe', 'test_harness']]);
      expect(preview.alreadyMatchesCount).toBe(1);
    });
  });

  it('fails to load the dimensions of an unknown device', (done) => {
    service.getDeviceDimensionConfig({deviceId: 'no-such-device'}).subscribe({
      error: (err: Error) => {
        expect(err.message).toContain('no-such-device');
        done();
      },
    });
  });

  describe('1P batch device config', () => {
    it('reads, previews, and updates batch device configs in memory', async () => {
      const devices = [
        {deviceId: '43021FDAQ000UM'},
        {deviceId: 'missing-device'},
      ];

      const state = await firstValueFrom(
        service.getBatchDeviceConfigState({
          devices,
          field: 'BATCH_DEVICE_CONFIG_FIELD_REBOOT_LIMITS',
        }),
      );
      const preview = await firstValueFrom(
        service.previewBatchDeviceConfigUpdate({
          devices,
          change: {owners: {add: {principals: ['alice']}}},
        }),
      );
      const updated = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices,
          change: {rebootLimits: {maxConsecutiveFail: 9}},
        }),
      );
      const after = await firstValueFrom(
        service.getBatchDeviceConfigState({
          devices: [devices[0]],
          field: 'BATCH_DEVICE_CONFIG_FIELD_REBOOT_LIMITS',
        }),
      );

      expect(state.updatableCount).toBe(1);
      expect(state.blockedGroups).toEqual([
        {
          reason: 'CONFIG_BLOCKED_REASON_NOT_REPORTED',
          devices: [{deviceId: 'missing-device'}],
        },
      ]);
      expect(state.rebootLimits?.groups?.[0]?.hostCount).toBe(0);
      expect(preview.groups?.[0]?.addedValues).toEqual(['alice']);
      expect(preview.groups?.[0]?.hostCount).toBe(0);
      expect(updated.updatedCount).toBe(1);
      expect(updated.failures).toEqual([
        {
          device: {deviceId: 'missing-device'},
          error: {code: 'VALIDATION_ERROR', message: 'Device not found'},
          retryable: false,
        },
      ]);
      expect(after.rebootLimits?.groups?.[0]?.maxConsecutiveFail).toBe(9);
      expect(after.rebootLimits?.groups?.[0]?.maxConsecutiveTest).toBe(10000);
    });

    it('updates multiple sections in updateDeviceConfig and rejects unknown ones', async () => {
      const updated = (await firstValueFrom(
        service.updateDeviceConfig({
          id: '43021FDAQ000UM',
          section: ConfigSection.PERMISSIONS,
          sections: [
            ConfigSection.WIFI,
            ConfigSection.STABILITY,
            ConfigSection.WIFI,
          ],
          config: {
            permissions: {owners: ['only-alice'], executors: []},
            wifi: {type: 'custom', ssid: 'LabNet', psk: '', scanSsid: false},
            settings: {maxConsecutiveFail: 7, maxConsecutiveTest: 500},
          },
        }),
      )) as FakeUpdateDeviceConfigResult;
      const rejected = await firstValueFrom(
        service.updateDeviceConfig({
          id: '43021FDAQ000UM',
          sections: [
            ConfigSection.STABILITY,
            ConfigSection.DEVICE_CONFIG_SECTION_UNKNOWN,
          ],
          config: {
            settings: {maxConsecutiveFail: 99, maxConsecutiveTest: 500},
          },
        }),
      );
      const after = await firstValueFrom(
        service.getDeviceConfig('43021FDAQ000UM', ''),
      );

      expect(updated.success).toBeTrue();
      expect(updated.deviceConfig?.permissions?.owners).toContain('derekchen');
      expect(updated.deviceConfig?.wifi?.ssid).toBe('LabNet');
      expect(rejected.success).toBeFalse();
      expect(rejected.error?.code).toBe('VALIDATION_ERROR');
      expect(after.deviceConfig?.settings?.maxConsecutiveFail).toBe(7);
    });

    it('deduplicates and normalizes targets, trims hostCount, and blocks ineligible devices on update', async () => {
      const devices = [
        {deviceId: '43021FDAQ000UM', hostName: ' host-a '},
        {deviceId: '43021FDAQ000UM', hostName: 'host-a'},
        {deviceId: 'ANDROID-INIT-XYZ', hostName: '   '},
        {
          deviceId: 'HOST-DEVICE-001-ineligible-no-acid',
          hostName: ' host-x.example.com ',
        },
        {deviceId: 'LNX-STABLE-A4B1C2', hostName: '   '},
        {deviceId: 'missing-device', hostName: ' host-missing '},
        {deviceId: 'android-permission-denied-01', hostName: ' host-err '},
      ];

      const [wifiState, preview] = await Promise.all([
        firstValueFrom(
          service.getBatchDeviceConfigState({
            devices,
            field: 'BATCH_DEVICE_CONFIG_FIELD_WIFI',
          }),
        ),
        firstValueFrom(
          service.previewBatchDeviceConfigUpdate({
            devices,
            change: {rebootLimits: {maxConsecutiveFail: 11}},
          }),
        ),
      ]);
      const updated = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices,
          change: {rebootLimits: {maxConsecutiveFail: 11}},
        }),
      );
      const unowned = await firstValueFrom(
        service.getDeviceConfig('LNX-STABLE-A4B1C2', ''),
      );

      expect(wifiState.updatableCount).toBe(3);
      expect(wifiState.wifi?.groups?.map((g) => g.hostCount)).toEqual([
        1, 1, 0,
      ]);
      expect(wifiState.wifi?.groups?.map((g) => g.devices)).toEqual([
        [{deviceId: '43021FDAQ000UM', hostName: 'host-a'}],
        [{deviceId: 'android-permission-denied-01', hostName: 'host-err'}],
        [{deviceId: 'ANDROID-INIT-XYZ'}],
      ]);
      expect(Object.keys(wifiState.wifi!.groups![2].devices![0])).toEqual([
        'deviceId',
      ]);
      expect(wifiState.blockedGroups?.map((g) => g.devices)).toEqual([
        [
          {
            deviceId: 'HOST-DEVICE-001-ineligible-no-acid',
            hostName: 'host-x.example.com',
          },
        ],
        [{deviceId: 'LNX-STABLE-A4B1C2'}],
        [{deviceId: 'missing-device', hostName: 'host-missing'}],
      ]);
      expect(Object.keys(wifiState.blockedGroups![1].devices![0])).toEqual([
        'deviceId',
      ]);
      expect(preview.groups?.[0]?.devices).toEqual([
        {deviceId: '43021FDAQ000UM', hostName: 'host-a'},
        {deviceId: 'ANDROID-INIT-XYZ'},
        {deviceId: 'android-permission-denied-01', hostName: 'host-err'},
      ]);
      expect(updated.updatedCount).toBe(2);
      expect(updated.failures?.map((f) => [f.device, f.error?.code])).toEqual([
        [
          {
            deviceId: 'HOST-DEVICE-001-ineligible-no-acid',
            hostName: 'host-x.example.com',
          },
          'VALIDATION_ERROR',
        ],
        [{deviceId: 'LNX-STABLE-A4B1C2'}, 'PERMISSION_DENIED'],
        [
          {deviceId: 'missing-device', hostName: 'host-missing'},
          'VALIDATION_ERROR',
        ],
        [
          {deviceId: 'android-permission-denied-01', hostName: 'host-err'},
          'PERMISSION_DENIED',
        ],
      ]);
      expect(Object.keys(updated.failures![1].device!)).toEqual(['deviceId']);
      expect(unowned.deviceConfig?.settings?.maxConsecutiveFail).not.toBe(11);
    });

    it('detects lockout and public-access transitions and enforces acknowledgments', async () => {
      const openDevice = [{deviceId: 'ANDROID-INIT-XYZ'}];

      const closePreview = await firstValueFrom(
        service.previewBatchDeviceConfigUpdate({
          devices: openDevice,
          change: {owners: {replaceAll: {principals: ['alice']}}},
        }),
      );
      const lockoutFailure = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: openDevice,
          change: {owners: {replaceAll: {principals: ['alice']}}},
        }),
      );
      const ownedDevice = [{deviceId: '43021FDAQ000UM'}];
      const openFailure = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: ownedDevice,
          change: {owners: {replaceAll: {principals: []}}},
        }),
      );
      const acknowledgedOpen = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: ownedDevice,
          change: {owners: {replaceAll: {principals: []}}},
          acknowledgesPublicAccess: true,
        }),
      );
      const acknowledgedLockout = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: openDevice,
          change: {owners: {replaceAll: {principals: ['alice']}}},
          acknowledgesAccessLoss: true,
        }),
      );

      expect(closePreview.groups?.[0]?.removesCallerAccess).toBeTrue();
      expect(closePreview.groups?.[0]?.publicAccessChange).toBe(
        'PUBLIC_ACCESS_CHANGE_CLOSES',
      );
      expect(lockoutFailure.updatedCount).toBe(0);
      expect(lockoutFailure.failures?.[0]?.error?.code).toBe(
        'SELF_LOCKOUT_DETECTED',
      );
      expect(openFailure.updatedCount).toBe(0);
      expect(openFailure.failures?.[0]?.error?.code).toBe(
        'PUBLIC_ACCESS_DETECTED',
      );
      expect(acknowledgedOpen.updatedCount).toBe(1);
      expect(acknowledgedLockout.updatedCount).toBe(1);
    });

    it('normalizes current principals when diffing and excludes default executor placeholders', async () => {
      await firstValueFrom(
        service.updateDeviceConfig({
          id: '43021FDAQ000UM',
          section: ConfigSection.PERMISSIONS,
          config: {
            permissions: {
              owners: ['derekchen', ' derekchen ', 'bob'],
              executors: ['mobileharness-device-default-executor'],
            },
          },
        }),
      );
      const devices = [{deviceId: '43021FDAQ000UM'}];

      const preview = await firstValueFrom(
        service.previewBatchDeviceConfigUpdate({
          devices,
          change: {owners: {add: {principals: ['alice']}}},
        }),
      );
      const execState = await firstValueFrom(
        service.getBatchDeviceConfigState({
          devices,
          field: 'BATCH_DEVICE_CONFIG_FIELD_EXECUTORS',
        }),
      );

      expect(preview.groups?.[0]?.keptValues).toEqual(['derekchen', 'bob']);
      expect(preview.groups?.[0]?.removedValues).toEqual([]);
      expect(execState.principals?.usages).toEqual([]);
      expect(execState.principals?.emptyCount).toBe(1);
    });

    it('treats unclaimed placeholder-owner devices as writable and keeps the placeholder in diffs', async () => {
      const placeholderOwner = 'mobileharness-device-default-owner';
      const placeholderExecutor = 'mobileharness-device-default-executor';
      await Promise.all([
        firstValueFrom(
          service.updateDeviceConfig({
            id: '43021FDAQ000UM',
            section: ConfigSection.ALL,
            config: {
              permissions: {
                owners: [placeholderOwner],
                executors: [placeholderExecutor],
              },
            },
          }),
        ),
        firstValueFrom(
          service.updateDeviceConfig({
            id: 'ANDROID-INIT-XYZ',
            section: ConfigSection.ALL,
            config: {
              permissions: {
                owners: [placeholderOwner, 'bob'],
                executors: [],
              },
            },
          }),
        ),
      ]);
      const unclaimed = [{deviceId: '43021FDAQ000UM'}];

      const [state, preview] = await Promise.all([
        firstValueFrom(
          service.getBatchDeviceConfigState({
            devices: [...unclaimed, {deviceId: 'ANDROID-INIT-XYZ'}],
            field: 'BATCH_DEVICE_CONFIG_FIELD_OWNERS',
          }),
        ),
        firstValueFrom(
          service.previewBatchDeviceConfigUpdate({
            devices: unclaimed,
            change: {owners: {add: {principals: ['alice']}}},
          }),
        ),
      ]);
      const rejected = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: unclaimed,
          change: {owners: {add: {principals: ['alice']}}},
        }),
      );
      const updated = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: unclaimed,
          change: {owners: {add: {principals: ['alice']}}},
          acknowledgesAccessLoss: true,
        }),
      );
      const after = await firstValueFrom(
        service.getDeviceConfig('43021FDAQ000UM', ''),
      );

      expect(state.updatableCount).toBe(1);
      expect(state.principals?.unclaimedCount).toBe(1);
      expect(state.principals?.emptyCount).toBe(0);
      expect(state.principals?.usages).toEqual([]);
      expect(state.blockedGroups).toEqual([
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['bob'],
          devices: [{deviceId: 'ANDROID-INIT-XYZ'}],
        },
      ]);
      expect(preview.groups?.[0]).toEqual({
        keptValues: [],
        removedValues: [placeholderOwner],
        addedValues: ['alice'],
        removesCallerAccess: true,
        publicAccessChange: 'PUBLIC_ACCESS_CHANGE_UNSPECIFIED',
        devices: unclaimed,
        hostCount: 0,
      });
      expect(rejected.updatedCount).toBe(0);
      expect(rejected.failures?.[0]?.error?.code).toBe('SELF_LOCKOUT_DETECTED');
      expect(updated.updatedCount).toBe(1);
      expect(after.deviceConfig?.permissions).toEqual({
        owners: ['alice'],
        executors: [],
      });
    });

    it('clears placeholder owner on remove and reports public-access transitions', async () => {
      const placeholderOwner = 'mobileharness-device-default-owner';
      const placeholderExecutor = 'mobileharness-device-default-executor';
      await Promise.all([
        firstValueFrom(
          service.updateDeviceConfig({
            id: '43021FDAQ000UM',
            section: ConfigSection.ALL,
            config: {
              permissions: {
                owners: [placeholderOwner],
                executors: [placeholderExecutor],
              },
            },
          }),
        ),
        firstValueFrom(
          service.updateDeviceConfig({
            id: 'ANDROID-INIT-XYZ',
            section: ConfigSection.ALL,
            config: {
              permissions: {
                owners: [placeholderOwner],
                executors: ['runner'],
              },
            },
          }),
        ),
      ]);
      const removePlaceholder = {
        owners: {remove: {principals: [placeholderOwner]}},
      };

      const [openBothPreview, openConfigPreview] = await Promise.all([
        firstValueFrom(
          service.previewBatchDeviceConfigUpdate({
            devices: [{deviceId: '43021FDAQ000UM'}],
            change: removePlaceholder,
          }),
        ),
        firstValueFrom(
          service.previewBatchDeviceConfigUpdate({
            devices: [{deviceId: 'ANDROID-INIT-XYZ'}],
            change: removePlaceholder,
          }),
        ),
      ]);
      const rejected = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: [{deviceId: '43021FDAQ000UM'}],
          change: removePlaceholder,
        }),
      );
      const updated = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: [{deviceId: '43021FDAQ000UM'}],
          change: removePlaceholder,
          acknowledgesPublicAccess: true,
        }),
      );
      const after = await firstValueFrom(
        service.getDeviceConfig('43021FDAQ000UM', ''),
      );

      expect(openBothPreview.groups?.[0]?.removedValues).toEqual([
        placeholderOwner,
      ]);
      expect(openBothPreview.groups?.[0]?.addedValues).toEqual([]);
      expect(openBothPreview.groups?.[0]?.removesCallerAccess).toBeFalse();
      expect(openBothPreview.groups?.[0]?.publicAccessChange).toBe(
        'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS',
      );
      expect(openConfigPreview.groups?.[0]?.publicAccessChange).toBe(
        'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION',
      );
      expect(rejected.updatedCount).toBe(0);
      expect(rejected.failures?.[0]?.error?.code).toBe(
        'PUBLIC_ACCESS_DETECTED',
      );
      expect(updated.updatedCount).toBe(1);
      expect(after.deviceConfig?.permissions).toEqual({
        owners: [],
        executors: [],
      });
    });

    it('omits placeholder executor from diffs and drops it on real executor or owner changes', async () => {
      const placeholderOwner = 'mobileharness-device-default-owner';
      const placeholderExecutor = 'mobileharness-device-default-executor';
      await Promise.all([
        firstValueFrom(
          service.updateDeviceConfig({
            id: 'ANDROID-INIT-XYZ',
            section: ConfigSection.ALL,
            config: {
              permissions: {owners: [], executors: [placeholderExecutor]},
            },
          }),
        ),
        firstValueFrom(
          service.updateDeviceConfig({
            id: '43021FDAQ000UM',
            section: ConfigSection.ALL,
            config: {
              permissions: {
                owners: ['derekchen'],
                executors: [placeholderExecutor],
              },
            },
          }),
        ),
      ]);
      const openDevice = [{deviceId: 'ANDROID-INIT-XYZ'}];
      const ownedDevice = [{deviceId: '43021FDAQ000UM'}];

      const [clearPreview, addExecPreview, toUnclaimedPreview] =
        await Promise.all([
          firstValueFrom(
            service.previewBatchDeviceConfigUpdate({
              devices: openDevice,
              change: {executors: {replaceAll: {principals: []}}},
            }),
          ),
          firstValueFrom(
            service.previewBatchDeviceConfigUpdate({
              devices: openDevice,
              change: {executors: {add: {principals: ['alice']}}},
            }),
          ),
          firstValueFrom(
            service.previewBatchDeviceConfigUpdate({
              devices: ownedDevice,
              change: {owners: {replaceAll: {principals: [placeholderOwner]}}},
            }),
          ),
        ]);
      const noopClear = await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices: openDevice,
          change: {executors: {replaceAll: {principals: []}}},
        }),
      );
      const afterNoop = await firstValueFrom(
        service.getDeviceConfig('ANDROID-INIT-XYZ', ''),
      );
      const [addExecResult, addOwnerResult] = await Promise.all([
        firstValueFrom(
          service.batchUpdateDeviceConfigs({
            devices: openDevice,
            change: {executors: {add: {principals: ['alice']}}},
          }),
        ),
        firstValueFrom(
          service.batchUpdateDeviceConfigs({
            devices: ownedDevice,
            change: {owners: {add: {principals: ['bob']}}},
          }),
        ),
      ]);
      const [afterOpen, afterOwned] = await Promise.all([
        firstValueFrom(service.getDeviceConfig('ANDROID-INIT-XYZ', '')),
        firstValueFrom(service.getDeviceConfig('43021FDAQ000UM', '')),
      ]);

      expect(clearPreview.groups).toEqual([]);
      expect(clearPreview.alreadyMatchesCount).toBe(1);
      expect(noopClear.updatedCount).toBe(1);
      expect(noopClear.failures).toEqual([]);
      expect(afterNoop.deviceConfig?.permissions?.executors).toEqual([
        placeholderExecutor,
      ]);
      expect(addExecPreview.groups?.[0]?.removedValues).toEqual([]);
      expect(addExecPreview.groups?.[0]?.addedValues).toEqual(['alice']);
      expect(addExecPreview.groups?.[0]?.publicAccessChange).toBe(
        'PUBLIC_ACCESS_CHANGE_CLOSES',
      );
      expect(toUnclaimedPreview.groups?.[0]?.removesCallerAccess).toBeFalse();
      expect(toUnclaimedPreview.groups?.[0]?.publicAccessChange).toBe(
        'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION',
      );
      expect(addExecResult.updatedCount).toBe(1);
      expect(addOwnerResult.updatedCount).toBe(1);
      expect(afterOpen.deviceConfig?.permissions?.executors).toEqual(['alice']);
      expect(afterOwned.deviceConfig?.permissions).toEqual({
        owners: ['derekchen', 'bob'],
        executors: [],
      });
    });

    it('normalizes stored Wi-Fi when grouping and diffing batch device configs', async () => {
      await Promise.all([
        firstValueFrom(
          service.updateDeviceConfig({
            id: 'ANDROID-INIT-XYZ',
            section: ConfigSection.WIFI,
            config: {
              wifi: {
                type: 'custom',
                ssid: '',
                psk: 'stale-empty',
                scanSsid: true,
              },
            },
          }),
        ),
        firstValueFrom(
          service.updateDeviceConfig({
            id: '43021FDAQ000UM',
            section: ConfigSection.WIFI,
            config: {
              wifi: {
                type: 'none',
                ssid: 'OldNet',
                psk: 'stale-none',
                scanSsid: true,
              },
            },
          }),
        ),
        firstValueFrom(
          service.updateDeviceConfig({
            id: 'device-id-for-1-hit-1',
            section: ConfigSection.WIFI,
            config: {
              wifi: {
                type: 'custom',
                ssid: '  Lab-5G  ',
                psk: 'test-psk',
                scanSsid: true,
              },
            },
          }),
        ),
      ]);
      const devices = [
        {deviceId: 'ANDROID-INIT-XYZ'},
        {deviceId: '43021FDAQ000UM'},
        {deviceId: 'EMPTY-CONFIG-DEVICE'},
        {deviceId: 'device-id-for-1-hit-1'},
      ];

      const [state, noneOnlyState, clearPreview, matchPreview] =
        await Promise.all([
          firstValueFrom(
            service.getBatchDeviceConfigState({
              devices,
              field: 'BATCH_DEVICE_CONFIG_FIELD_WIFI',
            }),
          ),
          firstValueFrom(
            service.getBatchDeviceConfigState({
              devices: [{deviceId: '43021FDAQ000UM'}],
              field: 'BATCH_DEVICE_CONFIG_FIELD_WIFI',
            }),
          ),
          firstValueFrom(
            service.previewBatchDeviceConfigUpdate({
              devices,
              change: {wifi: {clearWifi: {}}},
            }),
          ),
          firstValueFrom(
            service.previewBatchDeviceConfigUpdate({
              devices: [{deviceId: 'device-id-for-1-hit-1'}],
              change: {
                wifi: {
                  wifi: {ssid: 'Lab-5G', psk: 'test-psk', scanSsid: true},
                },
              },
            }),
          ),
        ]);

      expect(state.wifi?.groups).toEqual([
        {
          ssid: 'Lab-5G',
          scanSsid: true,
          hasPsk: true,
          psk: 'test-psk',
          devices: [{deviceId: 'device-id-for-1-hit-1'}],
          hostCount: 0,
        },
        {
          ssid: '',
          scanSsid: false,
          hasPsk: false,
          psk: '',
          devices: [
            {deviceId: 'ANDROID-INIT-XYZ'},
            {deviceId: '43021FDAQ000UM'},
            {deviceId: 'EMPTY-CONFIG-DEVICE'},
          ],
          hostCount: 0,
        },
      ]);
      expect(noneOnlyState.wifi?.groups).toEqual([
        {
          ssid: '',
          scanSsid: false,
          hasPsk: false,
          psk: '',
          devices: [{deviceId: '43021FDAQ000UM'}],
          hostCount: 0,
        },
      ]);
      expect(clearPreview.alreadyMatchesCount).toBe(3);
      expect(clearPreview.groups).toEqual([
        {
          keptValues: [],
          removedValues: ['Lab-5G'],
          addedValues: [],
          devices: [{deviceId: 'device-id-for-1-hit-1'}],
          hostCount: 0,
        },
      ]);
      expect(matchPreview.alreadyMatchesCount).toBe(1);
      expect(matchPreview.groups).toEqual([]);
    });

    it('trims Wi-Fi SSIDs consistently and rejects blank or empty Wi-Fi targets', async () => {
      const devices = [{deviceId: '43021FDAQ000UM'}];

      await expectAsync(
        firstValueFrom(
          service.previewBatchDeviceConfigUpdate({
            devices,
            change: {wifi: {wifi: {ssid: '   '}}},
          }),
        ),
      ).toBeRejected();
      await expectAsync(
        firstValueFrom(
          service.batchUpdateDeviceConfigs({
            devices,
            change: {wifi: {}},
          }),
        ),
      ).toBeRejected();

      await firstValueFrom(
        service.batchUpdateDeviceConfigs({
          devices,
          change: {wifi: {wifi: {ssid: '  Lab-5G  ', psk: '', scanSsid: false}}},
        }),
      );
      const afterPreview = await firstValueFrom(
        service.previewBatchDeviceConfigUpdate({
          devices,
          change: {wifi: {wifi: {ssid: ' Lab-5G ', psk: '', scanSsid: false}}},
        }),
      );

      expect(afterPreview.alreadyMatchesCount).toBe(1);
      expect(afterPreview.groups).toEqual([]);
    });
  });
});
