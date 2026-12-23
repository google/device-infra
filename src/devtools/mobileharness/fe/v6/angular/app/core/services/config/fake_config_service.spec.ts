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
              errors: {
                'CFG-LAB-11': {
                  code: 'UNKNOWN',
                  message: 'Failed to write the device config (simulated).',
                },
              },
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

  it('fails to load the dimensions of an unknown device', (done) => {
    service.getDeviceDimensionConfig({deviceId: 'no-such-device'}).subscribe({
      error: (err: Error) => {
        expect(err.message).toContain('no-such-device');
        done();
      },
    });
  });
});
