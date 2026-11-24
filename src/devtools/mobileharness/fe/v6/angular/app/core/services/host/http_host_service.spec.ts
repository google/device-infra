import {provideHttpClient} from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';

import {APP_DATA, AppData} from '../../models/app_data';
import {
  DecommissionHostResponse,
  DeployableVersion,
  GetHostDebugInfoResponse,
  GetPopularFlagsResponse,
  HostHeaderInfo,
  PopularFlag,
  PreflightLabServerReleaseResponse,
  ReleaseLabServerRequest,
  ReleaseLabServerResponse,
  RestartLabServerResponse,
  StartLabServerResponse,
  StopLabServerResponse,
} from '../../models/host_action';
import {
  DeviceProxyType,
  DeviceSummary,
  HostOverview,
  HostOverviewPageData,
  RunAsCandidateType,
} from '../../models/host_overview';

import {HOST_SERVICE} from './host_service';
import {HttpHostService} from './http_host_service';

describe('HttpHostService', () => {
  let service: HttpHostService;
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
          provide: HOST_SERVICE,
          useClass: HttpHostService,
        },
      ],
    });
    service = TestBed.inject(HOST_SERVICE) as HttpHostService;
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('should retrieve a host header info', () => {
    const mockHeaderInfo: HostHeaderInfo = {
      hostName: 'test-host',
      actions: {
        configuration: {
          enabled: true,
          visible: true,
          tooltip: '',
          isReady: true,
        },
        debug: {enabled: true, visible: true, tooltip: '', isReady: true},
        decommission: {
          enabled: false,
          visible: true,
          tooltip: '',
          isReady: true,
        },
        advancedOperations: {
          enabled: false,
          visible: false,
          tooltip: '',
          isReady: true,
        },
      },
    };
    service.getHostHeaderInfo('test-host').subscribe((info) => {
      expect(info).toEqual(mockHeaderInfo);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/header-info',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockHeaderInfo);
  });

  it('should retrieve a host overview', () => {
    const mockOverviewData: HostOverviewPageData = {
      headerInfo: {hostName: 'test-host'} as HostHeaderInfo,
      overviewContent: {hostName: 'test-host'} as HostOverview,
    };
    service.getHostOverview('test-host').subscribe((overview) => {
      expect(overview).toEqual(mockOverviewData);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/overview',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockOverviewData);
  });

  it('should retrieve host device summaries', () => {
    const mockDeviceSummaries: DeviceSummary[] = [
      {id: 'device-1'} as DeviceSummary,
    ];
    service.getHostDeviceSummaries('test-host').subscribe((response) => {
      expect(response).toEqual({deviceSummaries: mockDeviceSummaries});
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/devices',
    );
    expect(req.request.method).toBe('GET');
    req.flush({deviceSummaries: mockDeviceSummaries});
  });

  it('should retrieve host debug info', () => {
    const mockDebugInfo: GetHostDebugInfoResponse = {
      results: [],
      timestamp: '2025-11-19T14:59:33Z',
    };
    service.getHostDebugInfo('test-host').subscribe((info) => {
      expect(info).toEqual(mockDebugInfo);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/debug-info',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockDebugInfo);
  });

  it('should retrieve popular flags', () => {
    const mockPopularFlags: PopularFlag[] = [{name: 'flag1'} as PopularFlag];
    const mockResponse: GetPopularFlagsResponse = {flags: mockPopularFlags};
    service.getPopularFlags('test-host').subscribe((response) => {
      expect(response).toEqual(mockResponse);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/popular-flags',
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockResponse);
  });

  it('should update pass-through flags', () => {
    service.updatePassThroughFlags('test-host', '--new-flag').subscribe();
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/updatePassThroughFlags',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({flags: '--new-flag'});
    req.flush({});
  });

  it('should retrieve release configs', () => {
    const mockResponse: PreflightLabServerReleaseResponse = {
      ready: {
        versions: [{name: 'config1'} as DeployableVersion],
      },
    };
    service.preflightLabServerRelease('test-host').subscribe((response) => {
      expect(response).toEqual(mockResponse);
    });
    const req = httpMock.expectOne(
      `http://testdomain.com/v6/hosts/test-host/preflightLabServerRelease`,
    );
    expect(req.request.method).toBe('GET');
    req.flush(mockResponse);
  });

  it('should decommission host', () => {
    const mockResponse: DecommissionHostResponse = {};
    service.decommissionHost('test-host').subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host:decommission',
    );
    expect(req.request.method).toBe('POST');
    req.flush(mockResponse);
  });

  it('should decommission missing devices', () => {
    service.decommissionMissingDevices('test-host', ['device-1']).subscribe();
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/decommissionMissingDevices',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({deviceIds: ['device-1']});
    req.flush({});
  });

  it('should deploy host release', () => {
    const mockReq: ReleaseLabServerRequest = {
      version: '1.2.3',
      flags: '--foo',
    };
    const mockResponse: ReleaseLabServerResponse = {
      trackingUrl: 'http://tracking.url',
    };
    service.releaseLabServer('test-host', mockReq).subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host:deploy',
    );
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(mockReq);
    req.flush(mockResponse);
  });

  it('should start host server', () => {
    const mockResponse: StartLabServerResponse = {
      trackingUrl: 'http://tracking.url',
    };
    service.startLabServer('test-host').subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host:start',
    );
    expect(req.request.method).toBe('POST');
    req.flush(mockResponse);
  });

  it('should restart host server', () => {
    const mockResponse: RestartLabServerResponse = {
      trackingUrl: 'http://tracking.url',
    };
    service.restartLabServer('test-host').subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host:restart',
    );
    expect(req.request.method).toBe('POST');
    req.flush(mockResponse);
  });

  it('should stop host server', () => {
    const mockResponse: StopLabServerResponse = {
      trackingUrl: 'http://tracking.url',
    };
    service.stopLabServer('test-host').subscribe((res) => {
      expect(res).toEqual(mockResponse);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host:stop',
    );
    expect(req.request.method).toBe('POST');
    req.flush(mockResponse);
  });

  it('should default omitted repeated fields to empty arrays in checkRemoteControlEligibility', () => {
    service.checkRemoteControlEligibility('test-host', []).subscribe((res) => {
      expect(res.results.length).toBe(1);
      expect(res.results[0].supportedProxyTypes).toEqual([]);
      expect(res.results[0].runAsOptions).toEqual([]);
      expect(res.results[0].subDeviceResults).toEqual([]);
      expect(res.sessionOptions?.commonProxyTypes).toEqual([]);
      expect(res.sessionOptions?.commonRunAsOptions).toEqual([]);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/checkRemoteControlEligibility',
    );
    expect(req.request.method).toBe('POST');
    req.flush({
      results: [{deviceId: 'dev-1', isEligible: true}],
      sessionOptions: {maxDurationHours: 12},
    });

    service.checkRemoteControlEligibility('test-host', []).subscribe((res) => {
      expect(res.results).toEqual([]);
    });
    const emptyReq = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/checkRemoteControlEligibility',
    );
    emptyReq.flush({});
  });

  it('should return proxy type names from the backend as DeviceProxyType values', () => {
    const backendProxyTypes = ['ADB_AND_VIDEO', 'ADB_ONLY', 'USB_IP'];
    const modelProxyTypes = [
      DeviceProxyType.ADB_AND_VIDEO,
      DeviceProxyType.ADB_ONLY,
      DeviceProxyType.USB_IP,
    ];
    service.checkRemoteControlEligibility('test-host', []).subscribe((res) => {
      expect(res.results[0].supportedProxyTypes).toEqual(modelProxyTypes);
      expect(res.results[1].supportedProxyTypes).toEqual([
        DeviceProxyType.DEVICE_PROXY_TYPE_UNSPECIFIED,
      ]);
      expect(res.sessionOptions?.commonProxyTypes).toEqual(modelProxyTypes);
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts/test-host/checkRemoteControlEligibility',
    );
    req.flush({
      status: 'READY',
      results: [
        {
          deviceId: 'dev-1',
          isEligible: true,
          supportedProxyTypes: backendProxyTypes,
        },
        {
          deviceId: 'testbed-1',
          isEligible: true,
          supportedProxyTypes: ['DEVICE_PROXY_TYPE_UNSPECIFIED'],
        },
      ],
      sessionOptions: {
        commonProxyTypes: backendProxyTypes,
        maxDurationHours: 12,
      },
    });
  });

  describe('Run as candidates of checkRemoteControlEligibility', () => {
    const url =
      'http://testdomain.com/v6/hosts/test-host/checkRemoteControlEligibility';

    it('keeps the candidates that the backend describes', () => {
      const described = [
        {name: 'group-a', tooltip: 'Team A', type: 'USER'},
        {name: 'user1', tooltip: 'user1 (owner)', type: 'GROUP'},
      ];
      service
        .checkRemoteControlEligibility('test-host', [])
        .subscribe((res) => {
          expect(res.results[0].runAsOptions).toEqual([
            {
              name: 'group-a',
              tooltip: 'Team A',
              type: RunAsCandidateType.USER,
            },
            {
              name: 'user1',
              tooltip: 'user1 (owner)',
              type: RunAsCandidateType.GROUP,
            },
          ]);
        });

      httpMock.expectOne(url).flush({
        results: [
          {
            deviceId: 'dev-1',
            isEligible: true,
            runAsOptions: described,
          },
        ],
        sessionOptions: {commonRunAsOptions: described},
      });
    });

    it('keeps the common candidates that the backend describes', () => {
      const described = [{name: 'group-a', tooltip: 'Team A', type: 'GROUP'}];
      service
        .checkRemoteControlEligibility('test-host', [])
        .subscribe((res) => {
          expect(res.sessionOptions?.commonRunAsOptions).toEqual([
            {
              name: 'group-a',
              tooltip: 'Team A',
              type: RunAsCandidateType.GROUP,
            },
          ]);
        });

      httpMock.expectOne(url).flush({
        results: [
          {deviceId: 'dev-1', isEligible: true, runAsOptions: described},
        ],
        sessionOptions: {commonRunAsOptions: described},
      });
    });
  });
});
