import {provideHttpClient} from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {APP_DATA, AppData} from '../../models/app_data';
import {
  ApplyDeviceConfigTemplateRequest,
  ApplyDeviceConfigTemplateResponse,
  BatchGetDeviceDimensionConfigsResponse,
  BatchGetDeviceWifiConfigsRequest,
  BatchGetDeviceWifiConfigsResponse,
  BatchUpdateDeviceDimensionConfigsResponse,
  BatchUpdateDeviceWifiConfigsRequest,
  BatchUpdateDeviceWifiConfigsResponse,
  DeviceConfig,
  DeviceConfigChangeStatus,
  DimensionList,
  GetBatchConfigDimensionKeySuggestionsResponse,
  GetBatchConfigOptionsResponse,
  GetDeviceConfigResult,
  GetDeviceConfigTemplateDriftRequest,
  GetDeviceConfigTemplateDriftResponse,
  GetDeviceConfigTemplateResponse,
  GetDimensionValueSuggestionsResponse,
  GetWifiSuggestionsResponse,
  RecommendedWifi,
  UpdateDeviceConfigRequest,
  UpdateDeviceConfigTemplateRequest,
  UpdateDeviceConfigTemplateResponse,
} from '../../models/device_config_models';
import {UpdateHostConfigRequest} from '../../models/host_config_models';
import {normalizeHostConfig} from '../../utils/host_config_utils';
import {CONFIG_SERVICE} from './config_service';
import {HttpConfigService} from './http_config_service';

describe('HttpConfigService', () => {
  let service: HttpConfigService;
  let httpMock: HttpTestingController;
  const mockAppData: AppData = {
    labConsoleServerUrl: 'http://testdomain.com',
  } as AppData;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {provide: APP_DATA, useValue: mockAppData},
        {
          provide: CONFIG_SERVICE,
          useClass: HttpConfigService,
        },
      ],
    });
    service = TestBed.inject(CONFIG_SERVICE) as HttpConfigService;
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('should retrieve a device config', () => {
    const mockDeviceConfig: GetDeviceConfigResult = {
      deviceConfig: {
        // Add properties as needed
      },
    } as GetDeviceConfigResult;

    service.getDeviceConfig('test-device', 'test-host').subscribe((config) => {
      expect(config).toEqual(mockDeviceConfig);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices/test-device/config?host_name=test-host',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockDeviceConfig);
  });

  it('should update device config via POST to :update', () => {
    const mockRequest = {
      id: 'test-device',
    } as unknown as UpdateDeviceConfigRequest;
    service.updateDeviceConfig(mockRequest).subscribe();

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices/test-device/config:update',
    );
    expect(req.request.method).toBe('POST');
    req.flush({success: true});
  });

  it('should retrieve recommended wifi and map from object', () => {
    const mockRecommendedWifi: RecommendedWifi[] = [
      {ssid: 'wifi-1', psk: 'psk1'},
    ];
    service.getRecommendedWifi().subscribe((recommendations) => {
      expect(recommendations).toEqual(mockRecommendedWifi);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/wifi/recommendations',
    );
    expect(req.request.method).toBe('GET');
    req.flush({recommendations: mockRecommendedWifi});
  });

  it('should check device config permission via POST', () => {
    service
      .checkDeviceConfigPermission('test-device', 'test-universe')
      .subscribe();

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices/test-device/config:checkConfigPermission',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      id: 'test-device',
      universe: 'test-universe',
    });
    req.flush({hasPermission: true});
  });

  it('should check host config permission via POST', () => {
    service.checkHostConfigPermission('test-host', 'test-universe').subscribe();

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/config:checkConfigPermission',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      hostName: 'test-host',
      universe: 'test-universe',
    });
    req.flush({hasPermission: true});
  });

  it('should get host default device config via POST and map from object', () => {
    const mockConfig: DeviceConfig = {permissions: {owners: ['admin']}};
    service.getHostDefaultDeviceConfig('test-host').subscribe((config) => {
      expect(config).toEqual(mockConfig);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host:getDefaultDeviceConfig',
    );
    expect(req.request.method).toBe('POST');
    req.flush({deviceConfig: mockConfig});
  });

  it('should get host default device config and return null if deviceConfig is missing', () => {
    service.getHostDefaultDeviceConfig('test-host').subscribe((config) => {
      expect(config).toBeNull();
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host:getDefaultDeviceConfig',
    );
    expect(req.request.method).toBe('POST');
    req.flush({});
  });

  it('should update host config via POST to :update', () => {
    const mockRequest = {
      hostName: 'test-host',
    } as unknown as UpdateHostConfigRequest;
    service.updateHostConfig(mockRequest).subscribe();

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/config:update',
    );
    expect(req.request.method).toBe('POST');
    req.flush({success: true});
  });

  it('should unlock host properties via POST to :unlockHostProperties', () => {
    service.unlockHostProperties('test-host').subscribe();

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/config:unlockHostProperties',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({hostName: 'test-host'});
    req.flush({success: true});
  });

  it('should retrieve a host config', () => {
    const rawHostConfig = {
      permissions: {hostAdmins: ['admin1']},
    };
    const mockHostConfigResult = {
      hostConfig: rawHostConfig,
    };

    service.getHostConfig('test-host').subscribe((result) => {
      expect(result.hostConfig).toEqual(normalizeHostConfig(rawHostConfig));
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/config',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockHostConfigResult);
  });

  it('returns null deviceConfig when omitted from getDeviceConfig response', () => {
    let actual: GetDeviceConfigResult | undefined;

    service.getDeviceConfig('test-device', 'test-host').subscribe((result) => {
      actual = result;
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices/test-device/config?host_name=test-host',
    );
    req.flush({});

    expect(actual).toBeDefined();
    expect(actual?.deviceConfig).toBeNull();
    expect(actual?.uiStatus).toBeDefined();
  });

  it('normalizes partial deviceConfig in getDeviceConfig response', () => {
    let actual: GetDeviceConfigResult | undefined;

    service.getDeviceConfig('test-device', 'test-host').subscribe((result) => {
      actual = result;
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices/test-device/config?host_name=test-host',
    );
    req.flush({
      deviceConfig: {
        permissions: {owners: ['owner-1']},
      },
    });

    expect(actual?.deviceConfig).toEqual({
      permissions: {
        owners: ['owner-1'],
        executors: [],
      },
      wifi: {
        type: 'none',
        ssid: 'GoogleGuest',
        psk: '',
        scanSsid: false,
      },
      dimensions: {
        supported: [],
        required: [],
      },
      settings: {
        maxConsecutiveFail: 5,
        maxConsecutiveTest: 10000,
      },
    });
  });

  it('encodes device IDs in single-device config request paths', () => {
    const updateRequest = {
      id: 'dev/1#a',
    } as unknown as UpdateDeviceConfigRequest;

    service.getDeviceConfig('192.0.2.1:5555', 'lab/host#1').subscribe();
    service.getDeviceConfig('dev/1#a', '').subscribe();
    service.checkDeviceConfigPermission('dev/1#a', 'google_1p').subscribe();
    service.updateDeviceConfig(updateRequest).subscribe();

    const tcpGetReq = httpMock.expectOne(
      (req) =>
        req.url === 'http://testdomain.com/v6/devices/192.0.2.1%3A5555/config',
    );
    const getReq = httpMock.expectOne(
      'http://testdomain.com/v6/devices/dev%2F1%23a/config',
    );
    const permReq = httpMock.expectOne(
      'http://testdomain.com/v6/devices/dev%2F1%23a/config:checkConfigPermission',
    );
    const updateReq = httpMock.expectOne(
      'http://testdomain.com/v6/devices/dev%2F1%23a/config:update',
    );
    expect(tcpGetReq.request.method).toBe('GET');
    expect(tcpGetReq.request.params.get('host_name')).toBe('lab/host#1');
    expect(getReq.request.method).toBe('GET');
    expect(permReq.request.method).toBe('POST');
    expect(permReq.request.body).toEqual({
      id: 'dev/1#a',
      universe: 'google_1p',
    });
    expect(updateReq.request.method).toBe('POST');
    expect(updateReq.request.body).toEqual({id: 'dev/1#a'});
    tcpGetReq.flush({});
    getReq.flush({});
    permReq.flush({});
    updateReq.flush({success: true});
  });

  it('encodes host names in single-host config request paths', () => {
    const hostName = 'lab/host#1';
    const updateRequest = {
      hostName,
    } as unknown as UpdateHostConfigRequest;

    service.getHostDefaultDeviceConfig(hostName).subscribe();
    service.getHostConfig(hostName).subscribe();
    service.checkHostConfigPermission(hostName, 'google_1p').subscribe();
    service.updateHostConfig(updateRequest).subscribe();
    service.unlockHostProperties(hostName).subscribe();

    const defaultReq = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/lab%2Fhost%231:getDefaultDeviceConfig',
    );
    const getReq = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/lab%2Fhost%231/config',
    );
    const permReq = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/lab%2Fhost%231/config:checkConfigPermission',
    );
    const updateReq = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/lab%2Fhost%231/config:update',
    );
    const unlockReq = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/lab%2Fhost%231/config:unlockHostProperties',
    );
    expect(defaultReq.request.method).toBe('POST');
    expect(defaultReq.request.body).toEqual({});
    expect(getReq.request.method).toBe('GET');
    expect(permReq.request.method).toBe('POST');
    expect(permReq.request.body).toEqual({
      hostName: 'lab/host#1',
      universe: 'google_1p',
    });
    expect(updateReq.request.method).toBe('POST');
    expect(updateReq.request.body).toEqual({hostName: 'lab/host#1'});
    expect(unlockReq.request.method).toBe('POST');
    expect(unlockReq.request.body).toEqual({hostName: 'lab/host#1'});
    defaultReq.flush({});
    getReq.flush({});
    permReq.flush({});
    updateReq.flush({success: true});
    unlockReq.flush({success: true});
  });

  describe('single-host Wi-Fi', () => {
    const hostName = 'lab/host#1';
    const url = 'http://testdomain.com/v6/hosts/lab%2Fhost%231/config/wifi';
    const wifi = {ssid: 'lab', psk: 'secret', scanSsid: true};

    it('gets the current network and candidates for an encoded host', () => {
      const response = {
        hostName,
        currentWifi: {ssid: 'old'},
        candidateWifis: [{wifi, usedOnOtherHostsCount: 3}],
      };
      service.getHostWifiConfig({hostName}).subscribe((res) => {
        expect(res).toEqual(response);
      });

      const req = httpMock.expectOne({method: 'GET', url});
      expect(req.request.body).toBeNull();
      req.flush(response);
    });

    it('posts set and clear targets with the original host name', () => {
      for (const target of [{wifi}, {clearWifi: {}}]) {
        const request = {hostName, target};
        const response = {currentWifi: target.wifi ?? {ssid: ''}};
        service.updateHostWifiConfig(request).subscribe((res) => {
          expect(res).toEqual(response);
        });

        const req = httpMock.expectOne({method: 'POST', url: `${url}:update`});
        expect(req.request.body).toEqual(request);
        req.flush(response);
      }
    });
  });

  describe('bulk host Wi-Fi', () => {
    const hostNames = ['host-1', 'host-2'];
    const wifi = {ssid: 'lab', psk: 'secret', scanSsid: true};

    it('posts selected hosts and returns groups and candidates', () => {
      const response = {
        groups: [{hostNames, currentWifi: {ssid: 'old'}}],
        candidateWifis: [{wifi, usedOnOtherHostsCount: 4}],
      };
      service.batchGetHostWifiConfigs({hostNames}).subscribe((res) => {
        expect(res).toEqual(response);
      });

      const req = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/hosts:batchGetWifiConfigs',
      });
      expect(req.request.body).toEqual({hostNames});
      req.flush(response);
    });

    it('posts the target and returns preview labels and match count', () => {
      const request = {hostNames, target: {wifi}};
      const response = {
        groups: [
          {
            hostNames: ['host-1'],
            keptValues: ['lab'],
            removedValues: [],
            addedValues: ['New password', 'Hidden'],
          },
        ],
        alreadyMatchesCount: 1,
      };
      service.previewBatchHostWifiConfigUpdate(request).subscribe((res) => {
        expect(res).toEqual(response);
      });

      const req = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/hosts:previewBatchWifiConfigUpdate',
      });
      expect(req.request.body).toEqual(request);
      req.flush(response);
    });

    it('posts a clear target and returns successes and per-host errors', () => {
      const request = {hostNames, target: {clearWifi: {}}};
      const response = {
        updatedHostNames: ['host-1'],
        errors: {'host-2': {code: 'PERMISSION_DENIED' as const}},
      };
      service.batchUpdateHostWifiConfigs(request).subscribe((res) => {
        expect(res).toEqual(response);
      });

      const req = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/hosts:batchUpdateWifiConfigs',
      });
      expect(req.request.body).toEqual(request);
      req.flush(response);
    });
  });

  it('should retrieve wifi suggestions via GET', () => {
    const mockSuggestions: GetWifiSuggestionsResponse = {
      candidateWifis: [
        {
          wifi: {
            ssid: 'suggested-wifi',
            psk: '',
            scanSsid: false,
          },
          fleetInUse: {deviceCount: 15},
        },
      ],
    };

    service.getWifiSuggestions().subscribe((res) => {
      expect(res).toEqual(mockSuggestions);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/wifi:suggestions',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockSuggestions);
  });

  it('should batch get device wifi configs via POST', () => {
    const mockResponse: BatchGetDeviceWifiConfigsResponse = {
      entries: [
        {
          deviceId: 'dev-1',
          hostName: 'host-1',
          currentWifi: {ssid: 'wifi-1', psk: '', scanSsid: false},
          status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        },
      ],
    };

    const mockRequest: BatchGetDeviceWifiConfigsRequest = {
      devices: [{deviceId: 'dev-1', hostName: 'host-1'}],
    };

    service.batchGetDeviceWifiConfigs(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices:batchGetWifiConfigs',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('should batch update device wifi configs via POST', () => {
    const mockRequest: BatchUpdateDeviceWifiConfigsRequest = {
      devices: [{deviceId: 'dev-1', hostName: 'host-1'}],
      target: {wifi: {ssid: 'wifi-1', psk: 'secret', scanSsid: false}},
    };

    service.batchUpdateDeviceWifiConfigs(mockRequest).subscribe((res) => {
      expect(res.errors).toEqual({});
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices:batchUpdateWifiConfigs',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush({errors: {}});
  });

  it('should batch update device wifi configs and return errors map with UpdateError', () => {
    const mockRequest: BatchUpdateDeviceWifiConfigsRequest = {
      devices: [
        {deviceId: 'dev-1', hostName: 'host-1'},
        {deviceId: 'dev-2', hostName: 'host-2'},
      ],
      target: {wifi: {ssid: 'wifi-1', psk: 'secret', scanSsid: false}},
    };
    const mockResponse: BatchUpdateDeviceWifiConfigsResponse = {
      errors: {
        'dev-2': {
          code: 'PERMISSION_DENIED',
          message: 'User does not have write access to device',
        },
      },
    };

    service.batchUpdateDeviceWifiConfigs(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
      expect(res.errors?.['dev-2'].code).toBe('PERMISSION_DENIED');
      expect(res.errors?.['dev-2'].message).toBe(
        'User does not have write access to device',
      );
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices:batchUpdateWifiConfigs',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('should retrieve batch config options via GET', () => {
    const mockResponse: GetBatchConfigOptionsResponse = {
      dimensions: [
        {
          dimensionName: 'recovery',
          dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
          description:
            'Recovery action between tests, such as wipe or test_harness',
        },
      ],
      allowCustomDimensions: true,
    };

    service.getBatchConfigOptions().subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/batch:options',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockResponse);
  });

  it('should call getBatchConfigDimensionKeySuggestions via POST', () => {
    const mockResponse: GetBatchConfigDimensionKeySuggestionsResponse = {
      suggestions: [
        {
          dimensionName: 'recovery',
          selectedDeviceCount: 2,
          fleetDeviceCount: 8420,
          description:
            'Recovery action between tests, such as wipe or test_harness',
        },
      ],
      blockedDimensionNames: ['model', 'sdk_version', 'subdevice_dimensions'],
    };

    const mockRequest = {
      devices: [
        {deviceId: 'dev-1', hostName: 'host-1'},
        {deviceId: 'dev-2', hostName: 'host-2'},
      ],
      dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
    };

    service
      .getBatchConfigDimensionKeySuggestions(mockRequest)
      .subscribe((res) => {
        expect(res).toEqual(mockResponse);
      });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/dimensions:keySuggestions',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('should call getDimensionValueSuggestions via GET with query params', () => {
    const mockResponse: GetDimensionValueSuggestionsResponse = {
      candidateValues: [{values: ['true'], deviceCount: 5420}],
    };

    service
      .getDimensionValueSuggestions({
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      })
      .subscribe((res) => {
        expect(res).toEqual(mockResponse);
      });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/dimensions:valueSuggestions?dimension_name=recovery&dimension_list=DIMENSION_LIST_SUPPORTED',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockResponse);
  });

  it('passes the target device of getDimensionValueSuggestions', () => {
    service
      .getDimensionValueSuggestions({
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        targetDeviceId: 'dev-1',
      })
      .subscribe();

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/dimensions:valueSuggestions' +
        '?dimension_name=recovery&dimension_list=DIMENSION_LIST_SUPPORTED' +
        '&target_device_id=dev-1',
    );
    expect(req.request.method).toBe('GET');
    req.flush({});
  });

  it('should call batchGetDeviceDimensionConfigs via POST', () => {
    const mockResponse: BatchGetDeviceDimensionConfigsResponse = {
      entries: [
        {
          deviceId: 'dev-1',
          hostName: 'host-1',
          values: ['true'],
          status:
            DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES,
        },
      ],
    };

    const mockRequest = {
      devices: [{deviceId: 'dev-1', hostName: 'host-1'}],
      dimensionName: 'recovery',
      dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      target: {valueList: {values: ['true']}},
    };

    service.batchGetDeviceDimensionConfigs(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices:batchGetDimensionConfigs',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('should call batchUpdateDeviceDimensionConfigs via POST', () => {
    const mockResponse: BatchUpdateDeviceDimensionConfigsResponse = {
      errors: {
        'dev-2': {code: 'PERMISSION_DENIED', message: 'No write permission'},
      },
    };

    const mockRequest = {
      devices: [
        {deviceId: 'dev-1', hostName: 'host-1'},
        {deviceId: 'dev-2', hostName: 'host-2'},
      ],
      dimensionName: 'recovery',
      dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      target: {valueList: {values: ['true']}},
    };

    service.batchUpdateDeviceDimensionConfigs(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices:batchUpdateDimensionConfigs',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('retrieves the batch dimension state and previews an update via POST', () => {
    const selection = {
      devices: [{deviceId: 'dev-1', hostName: 'host-1'}],
      dimensionName: 'recovery',
      dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
    };
    const state = {groups: [{values: ['true'], devices: selection.devices}]};
    const previewRequest = {...selection, target: {clearValues: {}}};
    const preview = {groups: [], alreadyMatchesCount: 1};

    service.getBatchConfigDimensionState(selection).subscribe((res) => {
      expect(res).toEqual(state);
    });
    service
      .previewBatchDeviceDimensionConfigUpdate(previewRequest)
      .subscribe((res) => {
        expect(res).toEqual(preview);
      });

    const stateReq = httpMock.expectOne(
      'http://testdomain.com/v6/configs/dimensions:batchState',
    );
    expect(stateReq.request.method).toBe('POST');
    expect(stateReq.request.body).toEqual(selection);
    stateReq.flush(state);
    const previewReq = httpMock.expectOne(
      'http://testdomain.com/v6/devices:previewBatchDimensionConfigUpdate',
    );
    expect(previewReq.request.method).toBe('POST');
    expect(previewReq.request.body).toEqual(previewRequest);
    previewReq.flush(preview);
  });

  it('retrieves device config template via GET', () => {
    const mockResponse: GetDeviceConfigTemplateResponse = {
      deviceConfigTemplate: {
        dimensions: [
          {
            name: 'recovery',
            dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
            values: ['test_harness'],
            differingDeviceCount: 0,
          },
        ],
      },
      deviceCount: 10,
    };

    service.getDeviceConfigTemplate().subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/device-template',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockResponse);
  });

  it('updates device config template via POST', () => {
    const mockRequest: UpdateDeviceConfigTemplateRequest = {
      dimensions: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          values: ['shared'],
        },
      ],
    };
    const mockResponse: UpdateDeviceConfigTemplateResponse = {
      deviceConfigTemplate: {dimensions: mockRequest.dimensions},
      changes: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          addedValues: ['shared'],
          differingDeviceCount: 4,
        },
      ],
      changeDifferingDeviceCount: 4,
    };

    service.updateDeviceConfigTemplate(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/device-template:update',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('retrieves device config template drift via POST', () => {
    const mockRequest: GetDeviceConfigTemplateDriftRequest = {
      dimensions: [
        {name: 'pool', dimensionList: DimensionList.DIMENSION_LIST_REQUIRED},
      ],
    };
    const mockResponse: GetDeviceConfigTemplateDriftResponse = {
      drifts: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          templateValues: ['shared'],
          groups: [
            {
              addedValues: ['shared'],
              hostCount: 1,
              devices: [{deviceId: 'dev-1', hostName: 'host-1'}],
            },
          ],
          alreadyMatchesCount: 3,
        },
      ],
    };

    service.getDeviceConfigTemplateDrift(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/device-template:drift',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('applies device config template via POST', () => {
    const mockRequest: ApplyDeviceConfigTemplateRequest = {
      applies: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          values: ['shared'],
          devices: [{deviceId: 'dev-1', hostName: 'host-1'}],
        },
      ],
    };
    const mockResponse: ApplyDeviceConfigTemplateResponse = {
      results: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          updatedDeviceIds: ['dev-1'],
          errors: {},
        },
      ],
    };

    service.applyDeviceConfigTemplate(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/configs/device-template:apply',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockRequest);
    req.flush(mockResponse);
  });

  it('gets the dimensions of a device via GET', () => {
    const mockResponse = {
      deviceId: 'dev-1',
      hostName: 'host-1',
      dimensions: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          values: ['shared'],
        },
      ],
    };

    service
      .getDeviceDimensionConfig({deviceId: 'dev-1', hostName: 'host-1'})
      .subscribe((res) => {
        expect(res).toEqual(mockResponse);
      });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices/dev-1/config/dimensions?host_name=host-1',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockResponse);
  });

  it('encodes the device ID in the URLs of the device dimensions', () => {
    service.getDeviceDimensionConfig({deviceId: 'host/a:dev#1'}).subscribe();
    service
      .updateDeviceDimensionConfig({deviceId: 'host/a:dev#1', dimensions: []})
      .subscribe();

    httpMock
      .expectOne(
        'http://testdomain.com/v6/devices/host%2Fa%3Adev%231/config/dimensions',
      )
      .flush({});
    httpMock
      .expectOne(
        'http://testdomain.com/v6/devices/host%2Fa%3Adev%231/config/dimensions:update',
      )
      .flush({});
  });

  it('updates the dimensions of a device via POST', () => {
    const mockRequest = {
      deviceId: 'dev-1',
      hostName: 'host-1',
      dimensions: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          values: ['shared'],
        },
      ],
    };
    const mockResponse = {dimensions: mockRequest.dimensions};

    service.updateDeviceDimensionConfig(mockRequest).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });

    const req = httpMock.expectOne(
      'http://testdomain.com/v6/devices/dev-1/config/dimensions:update',
    );
    expect(req.request.method).toBe('POST');
    // The device ID is in the URL only.
    expect(req.request.body).toEqual({
      hostName: 'host-1',
      dimensions: mockRequest.dimensions,
    });
    req.flush(mockResponse);
  });

  describe('1P batch and host default config', () => {
    it('posts batch device config state, preview, and update requests', () => {
      const devices = [{deviceId: 'dev-1', hostName: 'host-1'}];
      const stateReqBody = {
        devices,
        field: 'BATCH_DEVICE_CONFIG_FIELD_OWNERS' as const,
      };
      const stateRes = {updatableCount: 1, blockedGroups: []};
      const previewReqBody = {
        devices,
        change: {rebootLimits: {maxConsecutiveFail: 3}},
      };
      const previewRes = {groups: [], alreadyMatchesCount: 1};
      const updateReqBody = {
        devices,
        change: {owners: {replaceAll: {principals: []}}},
        acknowledgesAccessLoss: true,
        acknowledgesPublicAccess: true,
      };
      const updateRes = {updatedCount: 1, failures: []};
      let actualState: unknown;
      let actualPreview: unknown;
      let actualUpdate: unknown;

      service.getBatchDeviceConfigState(stateReqBody).subscribe((res) => {
        actualState = res;
      });
      service
        .previewBatchDeviceConfigUpdate(previewReqBody)
        .subscribe((res) => {
          actualPreview = res;
        });
      service.batchUpdateDeviceConfigs(updateReqBody).subscribe((res) => {
        actualUpdate = res;
      });

      const stateReq = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/devices:batchGetConfigState',
      });
      expect(stateReq.request.body).toEqual(stateReqBody);
      stateReq.flush(stateRes);
      const previewReq = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/devices:previewBatchConfigUpdate',
      });
      expect(previewReq.request.body).toEqual(previewReqBody);
      previewReq.flush(previewRes);
      const updateReq = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/devices:batchUpdateConfigs',
      });
      expect(updateReq.request.body).toEqual(updateReqBody);
      updateReq.flush(updateRes);
      expect(actualState).toEqual(stateRes);
      expect(actualPreview).toEqual(previewRes);
      expect(actualUpdate).toEqual(updateRes);
    });

    it('posts batch host config state, preview, and update requests', () => {
      const hostNames = ['host-1', 'host-2'];
      const stateReqBody = {hostNames, hostAdmins: {}};
      const stateRes = {updatableCount: 2, blockedGroups: []};
      const previewReqBody = {
        hostNames,
        change: {hostProperty: {key: 'pool', clearValues: {}}},
      };
      const previewRes = {groups: [], alreadyMatchesCount: 2};
      const updateReqBody = {
        hostNames,
        change: {hostAdmins: {add: {principals: ['alice']}}},
      };
      const updateRes = {updatedCount: 2, failures: []};
      let actualState: unknown;
      let actualPreview: unknown;
      let actualUpdate: unknown;

      service.getBatchHostConfigState(stateReqBody).subscribe((res) => {
        actualState = res;
      });
      service.previewBatchHostConfigUpdate(previewReqBody).subscribe((res) => {
        actualPreview = res;
      });
      service.batchUpdateHostConfigs(updateReqBody).subscribe((res) => {
        actualUpdate = res;
      });

      const stateReq = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/hosts:batchGetConfigState',
      });
      expect(stateReq.request.body).toEqual(stateReqBody);
      stateReq.flush(stateRes);
      const previewReq = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/hosts:previewBatchConfigUpdate',
      });
      expect(previewReq.request.body).toEqual(previewReqBody);
      previewReq.flush(previewRes);
      const updateReq = httpMock.expectOne({
        method: 'POST',
        url: 'http://testdomain.com/v6/hosts:batchUpdateConfigs',
      });
      expect(updateReq.request.body).toEqual(updateReqBody);
      updateReq.flush(updateRes);
      expect(actualState).toEqual(stateRes);
      expect(actualPreview).toEqual(previewRes);
      expect(actualUpdate).toEqual(updateRes);
    });

    it('posts host default drift, apply, and switch requests with encoded host names', () => {
      const hostName = 'lab/host#1';
      const baseUrl = 'http://testdomain.com/v6/hosts/lab%2Fhost%231/config';
      const item = {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS' as const};
      const driftReqBody = {hostName, items: [item], includeGroups: true};
      const driftRes = {
        deviceCount: 4,
        volatileIdDeviceCount: 0,
        differingDeviceCount: 1,
        items: [],
      };
      const applyReqBody = {hostName, applies: [{item, deviceIds: ['dev-1']}]};
      const applyRes = {updatedCount: 1, itemResults: [], failures: []};
      const switchReqBody = {hostName, validateOnly: true};
      const switchRes = {
        switched: false,
        deviceCount: 4,
        volatileIdDeviceCount: 0,
        copyTargetCount: 4,
        copiedDeviceCount: 0,
      };
      let actualDrift: unknown;
      let actualApply: unknown;
      let actualSwitch: unknown;

      service
        .getHostDefaultDeviceConfigDrift(driftReqBody)
        .subscribe((res) => {
          actualDrift = res;
        });
      service.applyHostDefaultDeviceConfig(applyReqBody).subscribe((res) => {
        actualApply = res;
      });
      service.switchHostToPerDeviceConfig(switchReqBody).subscribe((res) => {
        actualSwitch = res;
      });

      const driftReq = httpMock.expectOne({
        method: 'POST',
        url: `${baseUrl}:getDefaultDeviceConfigDrift`,
      });
      expect(driftReq.request.body).toEqual(driftReqBody);
      driftReq.flush(driftRes);
      const applyReq = httpMock.expectOne({
        method: 'POST',
        url: `${baseUrl}:applyDefaultDeviceConfig`,
      });
      expect(applyReq.request.body).toEqual(applyReqBody);
      applyReq.flush(applyRes);
      const switchReq = httpMock.expectOne({
        method: 'POST',
        url: `${baseUrl}:switchToPerDeviceConfig`,
      });
      expect(switchReq.request.body).toEqual(switchReqBody);
      switchReq.flush(switchRes);
      expect(actualDrift).toEqual(driftRes);
      expect(actualApply).toEqual(applyRes);
      expect(actualSwitch).toEqual(switchRes);
    });
  });
});
