import {provideHttpClient} from '@angular/common/http';
import {
  HttpTestingController,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';

import {APP_DATA, AppData} from '../../models/app_data';
import {
  BatchPreflightLabServerReleaseResponse,
  BatchReleaseLabServersResponse,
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
  DeviceSummary,
  HostOverview,
  HostOverviewPageData,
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
    expect(req.request.body).toEqual({
      'targets': [],
      'allowPartialEligibility': true,
    });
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

  it('posts batchPreflightLabServerRelease and preserves populated fields', () => {
    const expected: BatchPreflightLabServerReleaseResponse = {
      enabled: true,
      releaseConfigs: [
        {
          name: '[RELEASE] 4.395.0 mobileharness_lab_server',
          version: '4.395.0',
          status: 'LATEST',
          buildTime: '2026-12-20T00:00:00Z',
          releaseName: 'mobileharness_lab_server',
        },
      ],
      hosts: [
        {
          hostName: 'host-1.example.com',
          labType: 'Satellite',
          currentVersion: '4.394.0',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_RUNNING',
          eligibilityStatus: 'HOST_RELEASE_ELIGIBILITY_STATUS_ELIGIBLE',
        },
        {
          hostName: 'host-2.example.com',
          labType: 'Core',
          currentVersion: '4.394.0',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_RUNNING',
          eligibilityStatus:
            'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
          ineligibilityReason: 'Core Lab hosts are managed centrally.',
        },
      ],
    };
    let actual: BatchPreflightLabServerReleaseResponse | undefined;

    service
      .batchPreflightLabServerRelease({
        hostNames: ['host-1.example.com', 'host-2.example.com'],
      })
      .subscribe((res) => {
        actual = res;
      });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts:batchPreflightLabServerRelease',
    );
    req.flush(expected);

    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({
      hostNames: ['host-1.example.com', 'host-2.example.com'],
    });
    expect(actual).toEqual(expected);
  });

  it('normalizes omitted proto3 JSON defaults in batchPreflightLabServerRelease', () => {
    let emptyActual: BatchPreflightLabServerReleaseResponse | undefined;
    let partialActual: BatchPreflightLabServerReleaseResponse | undefined;

    service
      .batchPreflightLabServerRelease({hostNames: ['host-1.example.com']})
      .subscribe((res) => {
        emptyActual = res;
      });
    httpMock
      .expectOne(
        'http://testdomain.com/v6/hosts:batchPreflightLabServerRelease',
      )
      .flush({});

    service
      .batchPreflightLabServerRelease({hostNames: ['host-1.example.com']})
      .subscribe((res) => {
        partialActual = res;
      });
    httpMock
      .expectOne(
        'http://testdomain.com/v6/hosts:batchPreflightLabServerRelease',
      )
      .flush({
        enabled: true,
        releaseConfigs: [{version: '4.394.0', status: ''}],
        hosts: [{hostName: 'host-1.example.com'}],
      });

    expect(emptyActual).toEqual({
      enabled: false,
      releaseConfigs: [],
      hosts: [],
    });
    expect(partialActual).toEqual({
      enabled: true,
      releaseConfigs: [
        {
          name: '',
          version: '4.394.0',
          status: 'VERSION_STATUS_UNSPECIFIED',
          buildTime: '',
        },
      ],
      hosts: [
        {
          hostName: 'host-1.example.com',
          labType: '',
          currentVersion: '',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_UNSPECIFIED',
          eligibilityStatus: 'HOST_RELEASE_ELIGIBILITY_STATUS_UNSPECIFIED',
        },
      ],
    });
  });

  it('posts batchReleaseLabServers and defaults an omitted trackingUrl', () => {
    const request = {
      hostNames: ['host-1.example.com', 'host-2.example.com'],
      version: '4.395.0',
      releaseName: 'mobileharness_lab_server',
    };
    let populated: BatchReleaseLabServersResponse | undefined;
    let empty: BatchReleaseLabServersResponse | undefined;

    service.batchReleaseLabServers(request).subscribe((res) => {
      populated = res;
    });
    const req = httpMock.expectOne(
      'http://testdomain.com/v6/hosts:batchReleaseLabServers',
    );
    req.flush({trackingUrl: 'https://rollouts.example.com/op-1'});

    service.batchReleaseLabServers(request).subscribe((res) => {
      empty = res;
    });
    httpMock
      .expectOne('http://testdomain.com/v6/hosts:batchReleaseLabServers')
      .flush({});

    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(request);
    expect(populated).toEqual({
      trackingUrl: 'https://rollouts.example.com/op-1',
    });
    expect(empty).toEqual({trackingUrl: ''});
  });
});
