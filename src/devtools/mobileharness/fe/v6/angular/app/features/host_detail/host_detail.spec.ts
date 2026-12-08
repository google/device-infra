import {ComponentFixture, TestBed} from '@angular/core/testing';
import {Title} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';
import {
  ActivatedRoute,
  convertToParamMap,
  ParamMap,
  provideRouter,
} from '@angular/router';
import {BehaviorSubject, Observable, of, Subject, throwError} from 'rxjs';
import {APP_DATA} from '../../core/models/app_data';
import {
  DeviceSummary,
  GetHostDeviceSummariesResponse,
  HostOverviewPageData,
} from '../../core/models/host_overview';
import {FakeHostService} from '../../core/services/host/fake_host_service';
import {HOST_SERVICE} from '../../core/services/host/host_service';
import {ClipboardService} from '../../shared/services/clipboard_service';
import {DeviceActionService} from '../../shared/services/device_action_service';
import {LoadingService} from '../../shared/services/loading_service';
import {SnackBarService} from '../../shared/services/snackbar_service';

import {HostDetail} from './host_detail';

function createMockPageData(isAte: boolean): HostOverviewPageData {
  const hiddenAction = {
    visible: false,
    enabled: false,
    isReady: false,
    tooltip: '',
  };
  return {
    headerInfo: {
      hostName: 'host-a-1.example.com',
      actions: {
        configuration: hiddenAction,
        debug: hiddenAction,
        decommission: hiddenAction,
        advancedOperations: hiddenAction,
      },
    },
    overviewContent: {
      hostName: 'host-a-1.example.com',
      ip: '192.168.1.1',
      os: 'gLinux',
      labType: 'Satellite',
      deviceManagerType: 'MH',
      isAte,
      labServer: {
        connectivity: {
          state: 'RUNNING',
          title: 'Running',
          tooltip: 'Host is running.',
        },
        version: 'R123.45.6',
        passThroughFlags: '',
      },
      daemonServer: {
        status: {
          state: 'RUNNING',
          title: 'Running',
          tooltip: 'Daemon is running.',
        },
        version: '24.08.01',
      },
      properties: {},
      showPassThroughFlags: true,
    },
  };
}

/**
 * Triggers change detection, flushes microtasks so `rxResource` settles on
 * both Angular 20 (async Promise resolution) and Angular 22 (sync fast-path),
 * and re-runs change detection without waiting on macrotask timers.
 */
async function detectChangesAndFlush(
  fixture: ComponentFixture<HostDetail>,
): Promise<void> {
  fixture.detectChanges();
  await Promise.resolve();
  await Promise.resolve();
  fixture.detectChanges();
}

describe('HostDetail Component', () => {
  let fixture: ComponentFixture<HostDetail>;
  let component: HostDetail;
  let mockSnackBarService: jasmine.SpyObj<SnackBarService>;
  let mockClipboardService: jasmine.SpyObj<ClipboardService>;
  let hostService: FakeHostService;
  let paramMapSubject: BehaviorSubject<ParamMap>;
  let queryParamMapSubject: BehaviorSubject<ParamMap>;

  beforeEach(async () => {
    paramMapSubject = new BehaviorSubject<ParamMap>(
      convertToParamMap({'hostName': 'host-a-1.example.com'}),
    );
    queryParamMapSubject = new BehaviorSubject<ParamMap>(convertToParamMap({}));
    mockSnackBarService = jasmine.createSpyObj('SnackBarService', [
      'showSuccess',
      'showError',
      'showInProgress',
    ]);
    mockClipboardService = jasmine.createSpyObj('ClipboardService', [
      'copyToClipboard',
    ]);
    await TestBed.configureTestingModule({
      imports: [HostDetail],
      providers: [
        provideNoopAnimations(),
        provideRouter([]),
        {
          provide: ActivatedRoute,
          useValue: {
            paramMap: paramMapSubject.asObservable(),
            queryParamMap: queryParamMapSubject.asObservable(),
            queryParams: of({}),
          },
        },
        {provide: HOST_SERVICE, useClass: FakeHostService},
        {
          provide: DeviceActionService,
          useValue: jasmine.createSpyObj('DeviceActionService', [
            'takeScreenshot',
            'getLogcat',
            'flashDevice',
            'quarantineDevice',
          ]),
        },
        {provide: SnackBarService, useValue: mockSnackBarService},
        {provide: ClipboardService, useValue: mockClipboardService},
        {provide: APP_DATA, useValue: {applicationId: 'arsenal'}},
      ],
    }).compileComponents();

    hostService = TestBed.inject(HOST_SERVICE) as FakeHostService;
    // HostDetail throttles its loads from the moment it is created.
    jasmine.clock().install();
    fixture = TestBed.createComponent(HostDetail);
    component = fixture.componentInstance;
  });

  afterEach(() => {
    jasmine.clock().uninstall();
  });

  it('should be created', () => {
    fixture.detectChanges();
    expect(component).toBeTruthy();
  });

  it('should not render an ATE badge in the header for an ATE host', async () => {
    spyOn(hostService, 'getHostOverview').and.returnValue(
      of(createMockPageData(true)),
    );

    await detectChangesAndFlush(fixture);
    const compiled = fixture.nativeElement as HTMLElement;
    const titleGroup = compiled.querySelector('.host-title-group');
    expect(titleGroup).not.toBeNull();
    expect(titleGroup?.textContent).not.toContain('ATE');
  });

  it('names the host in the browser page title', () => {
    const title = TestBed.inject(Title);
    title.setTitle('Previous page');

    fixture.detectChanges();

    expect(title.getTitle()).toBe(
      'Host host-a-1.example.com - OmniLab Console',
    );
  });

  it('shows only the product name in the browser page title in embedded mode', () => {
    const title = TestBed.inject(Title);
    title.setTitle('Previous page');
    queryParamMapSubject.next(convertToParamMap({'is_embedded_mode': 'true'}));

    fixture.detectChanges();

    expect(title.getTitle()).toBe('OmniLab Console');
  });

  it('renders a Hosts breadcrumb without IP in the top bar and keeps hero copy action', async () => {
    spyOn(hostService, 'getHostOverview').and.returnValue(
      of(createMockPageData(false)),
    );

    await detectChangesAndFlush(fixture);
    const compiled = fixture.nativeElement as HTMLElement;
    const header = compiled.querySelector('.card-header') as HTMLElement;
    const hostsLink = header.querySelector<HTMLAnchorElement>('.hosts-link');
    const hostIdText = header.querySelector<HTMLElement>('.host-id-text');

    expect(hostsLink).not.toBeNull();
    expect(hostsLink?.textContent?.trim()).toBe('Hosts');
    expect(hostsLink?.getAttribute('href')).toBe('/hosts');
    expect(hostIdText?.textContent?.trim()).toBe('host-a-1.example.com');
    expect(header.textContent).not.toContain('192.168.1.1');

    const heroTitle = compiled.querySelector('.host-title')?.textContent;
    const copyButton = compiled.querySelector<HTMLButtonElement>(
      'button[title="Copy host name to clipboard"]',
    );
    expect(heroTitle).toContain('host-a-1.example.com');
    expect(copyButton).not.toBeNull();

    copyButton!.click();
    expect(mockClipboardService.copyToClipboard).toHaveBeenCalledWith(
      'host-a-1.example.com',
    );
  });
  it('cancels the previous host overview request when navigating to another host', () => {
    let firstOverviewUnsubscribed = false;
    spyOn(hostService, 'getHostOverview').and.callFake((hostName) => {
      if (hostName === 'host-a-1.example.com') {
        return new Observable<HostOverviewPageData>(() => () => {
          firstOverviewUnsubscribed = true;
        });
      }
      return new Subject<HostOverviewPageData>();
    });

    fixture.detectChanges();
    expect(firstOverviewUnsubscribed).toBeFalse();

    // Advance past HostDetail's 1000ms throttleTime window.
    jasmine.clock().tick(1000);
    paramMapSubject.next(
      convertToParamMap({'hostName': 'host-b-2.example.com'}),
    );
    fixture.detectChanges();

    expect(firstOverviewUnsubscribed).toBeTrue();
  });

  it('renders an error state when no host name is provided in the route', async () => {
    const loadingService = TestBed.inject(LoadingService);
    const title = TestBed.inject(Title);
    paramMapSubject.next(convertToParamMap({}));
    // Advance past HostDetail's 1000ms throttleTime window.
    jasmine.clock().tick(1000);

    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain(
      'No host name provided in the route.',
    );
    expect(loadingService.isLoading()).toBeFalse();
    expect(title.getTitle()).toBe('OmniLab Console');
  });

  it('shows refresh progress and success snackbars and reloads overview and devices on triggerRefresh()', async () => {
    const loadingService = TestBed.inject(LoadingService);
    const snackBarRef = jasmine.createSpyObj<
      ReturnType<SnackBarService['showInProgress']>
    >('MatSnackBarRef', ['dismiss']);
    mockSnackBarService.showInProgress.and.returnValue(snackBarRef);

    const overviewSpy = spyOn(hostService, 'getHostOverview').and.callFake(() =>
      of(createMockPageData(false)),
    );
    const devicesSpy = spyOn(
      hostService,
      'getHostDeviceSummaries',
    ).and.returnValue(of({deviceSummaries: []}));

    await detectChangesAndFlush(fixture);
    expect(loadingService.isLoading()).toBeFalse();
    expect(overviewSpy).toHaveBeenCalledTimes(1);
    expect(devicesSpy).toHaveBeenCalledTimes(1);

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    await detectChangesAndFlush(fixture);

    expect(loadingService.isLoading()).toBeFalse();
    expect(mockSnackBarService.showInProgress).toHaveBeenCalledOnceWith(
      'Refreshing host data...',
    );
    expect(snackBarRef.dismiss).toHaveBeenCalledTimes(1);
    expect(mockSnackBarService.showSuccess).toHaveBeenCalledOnceWith(
      'Host data refreshed.',
    );
    expect(overviewSpy).toHaveBeenCalledTimes(2);
    expect(devicesSpy).toHaveBeenCalledTimes(2);

    // Destroying after a completed refresh does not re-dismiss the cleared snackbar.
    fixture.destroy();
    expect(snackBarRef.dismiss).toHaveBeenCalledTimes(1);
  });

  it('keeps previously loaded host data visible and shows an error snackbar when refreshing the same host fails', async () => {
    const loadingService = TestBed.inject(LoadingService);
    const snackBarRef = jasmine.createSpyObj<
      ReturnType<SnackBarService['showInProgress']>
    >('MatSnackBarRef', ['dismiss']);
    mockSnackBarService.showInProgress.and.returnValue(snackBarRef);

    let callCount = 0;
    spyOn(hostService, 'getHostOverview').and.callFake(() => {
      callCount++;
      return callCount === 1
        ? of(createMockPageData(false))
        : throwError(() => new Error('temporary failure'));
    });
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      of({deviceSummaries: []}),
    );

    await detectChangesAndFlush(fixture);
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.main-card')).not.toBeNull();
    expect(compiled.querySelector('.host-title')?.textContent).toContain(
      'host-a-1.example.com',
    );

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    await detectChangesAndFlush(fixture);

    expect(loadingService.isLoading()).toBeFalse();
    expect(mockSnackBarService.showInProgress).toHaveBeenCalledOnceWith(
      'Refreshing host data...',
    );
    expect(snackBarRef.dismiss).toHaveBeenCalledTimes(1);
    expect(mockSnackBarService.showError).toHaveBeenCalledOnceWith(
      'Failed to refresh host data for host: host-a-1.example.com.',
    );
    expect(compiled.querySelector('.main-card')).not.toBeNull();
    expect(compiled.textContent).not.toContain('Failed to load host data');
  });

  it('reports clipboard success and failure via useCopyToClipboard', () => {
    mockClipboardService.copyToClipboard.and.returnValue(true);
    component.copyToClipboard('host-a-1.example.com');
    expect(mockSnackBarService.showSuccess).toHaveBeenCalledOnceWith(
      'Copied to clipboard!',
    );

    mockClipboardService.copyToClipboard.and.returnValue(false);
    component.copyToClipboard('host-a-1.example.com');
    expect(mockSnackBarService.showError).toHaveBeenCalledOnceWith(
      'Failed to copy text.',
    );
  });

  it('cleans up loading overlay, refresh snackbar, and page title on destroy', () => {
    const loadingService = TestBed.inject(LoadingService);
    const title = TestBed.inject(Title);
    const snackBarRef = jasmine.createSpyObj<
      ReturnType<SnackBarService['showInProgress']>
    >('MatSnackBarRef', ['dismiss']);
    mockSnackBarService.showInProgress.and.returnValue(snackBarRef);

    let callCount = 0;
    spyOn(hostService, 'getHostOverview').and.callFake(() => {
      callCount++;
      return callCount === 1
        ? of(createMockPageData(false))
        : new Subject<HostOverviewPageData>();
    });
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      new Subject<GetHostDeviceSummariesResponse>(),
    );

    fixture.detectChanges();
    expect(title.getTitle()).toBe(
      'Host host-a-1.example.com - OmniLab Console',
    );

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    fixture.detectChanges();
    expect(loadingService.isLoading()).toBeTrue();

    fixture.destroy();

    expect(snackBarRef.dismiss).toHaveBeenCalledTimes(1);
    expect(loadingService.isLoading()).toBeFalse();
    expect(title.getTitle()).toBe('OmniLab Console');
  });

  it('dismisses an in-flight refresh snackbar when navigating to a route with no host name', async () => {
    const loadingService = TestBed.inject(LoadingService);
    const snackBarRef = jasmine.createSpyObj<
      ReturnType<SnackBarService['showInProgress']>
    >('MatSnackBarRef', ['dismiss']);
    mockSnackBarService.showInProgress.and.returnValue(snackBarRef);

    let callCount = 0;
    spyOn(hostService, 'getHostOverview').and.callFake(() => {
      callCount++;
      return callCount === 1
        ? of(createMockPageData(false))
        : new Subject<HostOverviewPageData>();
    });
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      new Subject<GetHostDeviceSummariesResponse>(),
    );

    await detectChangesAndFlush(fixture);

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    fixture.detectChanges();
    expect(snackBarRef.dismiss).not.toHaveBeenCalled();

    jasmine.clock().tick(1000);
    paramMapSubject.next(convertToParamMap({}));
    await detectChangesAndFlush(fixture);

    expect(snackBarRef.dismiss).toHaveBeenCalledTimes(1);
    expect(loadingService.isLoading()).toBeFalse();
  });

  it('dismisses an in-flight refresh snackbar when navigating to another host', async () => {
    const snackBarRef = jasmine.createSpyObj<
      ReturnType<SnackBarService['showInProgress']>
    >('MatSnackBarRef', ['dismiss']);
    mockSnackBarService.showInProgress.and.returnValue(snackBarRef);

    let callCount = 0;
    spyOn(hostService, 'getHostOverview').and.callFake(() => {
      callCount++;
      return callCount === 1
        ? of(createMockPageData(false))
        : new Subject<HostOverviewPageData>();
    });
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      new Subject<GetHostDeviceSummariesResponse>(),
    );

    await detectChangesAndFlush(fixture);

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    fixture.detectChanges();
    expect(snackBarRef.dismiss).not.toHaveBeenCalled();

    jasmine.clock().tick(1000);
    paramMapSubject.next(
      convertToParamMap({'hostName': 'host-b-2.example.com'}),
    );
    fixture.detectChanges();

    expect(snackBarRef.dismiss).toHaveBeenCalledTimes(1);
  });

  function createMockDeviceSummary(id: string): DeviceSummary {
    return {
      id,
      healthState: {
        health: 'IN_SERVICE_IDLE',
        title: 'In Service (Idle)',
        tooltip: 'Healthy',
      },
      types: [{type: 'AndroidRealDevice', isAbnormal: false}],
      deviceStatus: {status: 'IDLE', isCritical: false},
      label: '',
      requiredDims: '',
      model: 'Pixel 9',
      version: '16',
    };
  }

  it('fetches device summaries in parallel with host overview without duplicate calls', async () => {
    const overviewSubject = new Subject<HostOverviewPageData>();
    const deviceSummariesSubject =
      new Subject<GetHostDeviceSummariesResponse>();
    const overviewSpy = spyOn(hostService, 'getHostOverview').and.returnValue(
      overviewSubject,
    );
    const devicesSpy = spyOn(
      hostService,
      'getHostDeviceSummaries',
    ).and.returnValue(deviceSummariesSubject);

    fixture.detectChanges();

    expect(overviewSpy).toHaveBeenCalledOnceWith('host-a-1.example.com');
    expect(devicesSpy).toHaveBeenCalledOnceWith('host-a-1.example.com');

    // Device summaries resolve before host overview completes.
    deviceSummariesSubject.next({
      deviceSummaries: [createMockDeviceSummary('device-parallel-1')],
    });
    deviceSummariesSubject.complete();

    overviewSubject.next(createMockPageData(false));
    overviewSubject.complete();
    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(devicesSpy).toHaveBeenCalledTimes(1);
    expect(compiled.querySelector('.device-loading-bar')).toBeNull();
    expect(compiled.textContent).toContain('device-parallel-1');
  });

  it('renders host overview immediately while device summaries are still loading', async () => {
    const overviewSubject = new Subject<HostOverviewPageData>();
    const deviceSummariesSubject =
      new Subject<GetHostDeviceSummariesResponse>();
    spyOn(hostService, 'getHostOverview').and.returnValue(overviewSubject);
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      deviceSummariesSubject,
    );

    fixture.detectChanges();

    overviewSubject.next(createMockPageData(false));
    overviewSubject.complete();
    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.host-title')?.textContent).toContain(
      'host-a-1.example.com',
    );
    expect(compiled.querySelector('.device-loading-bar')).not.toBeNull();

    deviceSummariesSubject.next({
      deviceSummaries: [createMockDeviceSummary('device-delayed-1')],
    });
    deviceSummariesSubject.complete();
    await detectChangesAndFlush(fixture);

    expect(compiled.querySelector('.device-loading-bar')).toBeNull();
    expect(compiled.textContent).toContain('device-delayed-1');
  });

  it('keeps host overview rendered and shows an error when device summaries fail', async () => {
    const overviewSubject = new Subject<HostOverviewPageData>();
    const deviceSummariesSubject =
      new Subject<GetHostDeviceSummariesResponse>();
    spyOn(hostService, 'getHostOverview').and.returnValue(overviewSubject);
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      deviceSummariesSubject,
    );

    fixture.detectChanges();

    deviceSummariesSubject.error(new Error('backend unavailable'));
    overviewSubject.next(createMockPageData(false));
    overviewSubject.complete();
    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.host-title')?.textContent).toContain(
      'host-a-1.example.com',
    );
    expect(mockSnackBarService.showError).toHaveBeenCalledWith(
      'Failed to load devices: backend unavailable',
    );
  });

  it('cancels the in-flight device summaries request when host overview fails', async () => {
    let deviceRequestUnsubscribed = false;
    spyOn(hostService, 'getHostOverview').and.returnValue(
      throwError(() => new Error('host not found')),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      new Observable<GetHostDeviceSummariesResponse>(() => () => {
        deviceRequestUnsubscribed = true;
      }),
    );

    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(deviceRequestUnsubscribed).toBeTrue();
    expect(compiled.textContent).toContain('host not found');
  });

  it('refetches host overview and device summaries in parallel on triggerRefresh', async () => {
    const refreshSnackBarRef = jasmine.createSpyObj<
      ReturnType<SnackBarService['showInProgress']>
    >('MatSnackBarRef', ['dismiss']);
    mockSnackBarService.showInProgress.and.returnValue(refreshSnackBarRef);
    const overviewSubjects = [
      new Subject<HostOverviewPageData>(),
      new Subject<HostOverviewPageData>(),
    ];
    const deviceSubjects = [
      new Subject<GetHostDeviceSummariesResponse>(),
      new Subject<GetHostDeviceSummariesResponse>(),
    ];
    let overviewCalls = 0;
    let deviceCalls = 0;

    spyOn(hostService, 'getHostOverview').and.callFake(
      () => overviewSubjects[overviewCalls++],
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.callFake(
      () => deviceSubjects[deviceCalls++],
    );

    fixture.detectChanges();
    deviceSubjects[0].next({
      deviceSummaries: [createMockDeviceSummary('device-v1')],
    });
    deviceSubjects[0].complete();
    overviewSubjects[0].next(createMockPageData(false));
    overviewSubjects[0].complete();
    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('device-v1');

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    fixture.detectChanges();

    expect(overviewCalls).toBe(2);
    expect(deviceCalls).toBe(2);

    deviceSubjects[1].next({
      deviceSummaries: [createMockDeviceSummary('device-v2')],
    });
    deviceSubjects[1].complete();
    overviewSubjects[1].next(createMockPageData(false));
    overviewSubjects[1].complete();
    await detectChangesAndFlush(fixture);

    expect(deviceCalls).toBe(2);
    expect(refreshSnackBarRef.dismiss).toHaveBeenCalled();
    expect(mockSnackBarService.showSuccess).toHaveBeenCalledWith(
      'Host data refreshed.',
    );
    expect(compiled.textContent).toContain('device-v2');
    expect(compiled.textContent).not.toContain('device-v1');
  });

  it('dismisses refresh snackbar and keeps existing devices when refresh overview fails', async () => {
    const refreshSnackBarRef = jasmine.createSpyObj<
      ReturnType<SnackBarService['showInProgress']>
    >('MatSnackBarRef', ['dismiss']);
    mockSnackBarService.showInProgress.and.returnValue(refreshSnackBarRef);
    let refreshDeviceUnsubscribed = false;
    let overviewCalls = 0;
    let deviceCalls = 0;

    spyOn(hostService, 'getHostOverview').and.callFake(() =>
      overviewCalls++ === 0
        ? of(createMockPageData(false))
        : throwError(() => new Error('refresh failed')),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.callFake(() =>
      deviceCalls++ === 0
        ? of({deviceSummaries: [createMockDeviceSummary('device-v1')]})
        : new Observable<GetHostDeviceSummariesResponse>(() => () => {
            refreshDeviceUnsubscribed = true;
          }),
    );

    await detectChangesAndFlush(fixture);
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.textContent).toContain('device-v1');

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    await detectChangesAndFlush(fixture);

    expect(refreshDeviceUnsubscribed).toBeTrue();
    expect(refreshSnackBarRef.dismiss).toHaveBeenCalled();
    expect(mockSnackBarService.showError).toHaveBeenCalledWith(
      'Failed to refresh host data for host: host-a-1.example.com.',
    );
    expect(compiled.textContent).toContain('device-v1');
  });

  it('unsubscribes in-flight overview and device requests when superseded by refresh', () => {
    let firstOverviewUnsubscribed = false;
    let firstDeviceUnsubscribed = false;
    let overviewCalls = 0;
    let deviceCalls = 0;

    spyOn(hostService, 'getHostOverview').and.callFake(() =>
      overviewCalls++ === 0
        ? new Observable<HostOverviewPageData>(() => () => {
            firstOverviewUnsubscribed = true;
          })
        : new Subject<HostOverviewPageData>(),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.callFake(() =>
      deviceCalls++ === 0
        ? new Observable<GetHostDeviceSummariesResponse>(() => () => {
            firstDeviceUnsubscribed = true;
          })
        : new Subject<GetHostDeviceSummariesResponse>(),
    );

    fixture.detectChanges();
    expect(firstOverviewUnsubscribed).toBeFalse();
    expect(firstDeviceUnsubscribed).toBeFalse();

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    fixture.detectChanges();

    expect(firstOverviewUnsubscribed).toBeTrue();
    expect(firstDeviceUnsubscribed).toBeTrue();
  });

  it('keeps handed-off device fetch alive if refresh overview fails', async () => {
    const initialDeviceSubject = new Subject<GetHostDeviceSummariesResponse>();
    let initialDeviceUnsubscribed = false;
    let overviewCalls = 0;
    let deviceCalls = 0;

    spyOn(hostService, 'getHostOverview').and.callFake(() =>
      overviewCalls++ === 0
        ? of(createMockPageData(false))
        : throwError(() => new Error('refresh failed')),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.callFake(() =>
      deviceCalls++ === 0
        ? new Observable<GetHostDeviceSummariesResponse>((subscriber) => {
            const sub = initialDeviceSubject.subscribe(subscriber);
            return () => {
              initialDeviceUnsubscribed = true;
              sub.unsubscribe();
            };
          })
        : new Subject<GetHostDeviceSummariesResponse>(),
    );

    await detectChangesAndFlush(fixture);
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.device-loading-bar')).not.toBeNull();

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    await detectChangesAndFlush(fixture);

    expect(initialDeviceUnsubscribed).toBeFalse();

    initialDeviceSubject.next({
      deviceSummaries: [createMockDeviceSummary('device-from-initial')],
    });
    initialDeviceSubject.complete();
    await detectChangesAndFlush(fixture);

    expect(compiled.querySelector('.device-loading-bar')).toBeNull();
    expect(compiled.textContent).toContain('device-from-initial');
  });

  it('cancels handed-off device fetch when replacement refresh overview succeeds', async () => {
    let initialDeviceUnsubscribed = false;
    let deviceCalls = 0;

    spyOn(hostService, 'getHostOverview').and.returnValue(
      of(createMockPageData(false)),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.callFake(() =>
      deviceCalls++ === 0
        ? new Observable<GetHostDeviceSummariesResponse>(() => () => {
            initialDeviceUnsubscribed = true;
          })
        : of({deviceSummaries: [createMockDeviceSummary('device-v2')]}),
    );

    await detectChangesAndFlush(fixture);
    expect(initialDeviceUnsubscribed).toBeFalse();

    jasmine.clock().tick(1000);
    component.triggerRefresh();
    await detectChangesAndFlush(fixture);

    expect(initialDeviceUnsubscribed).toBeTrue();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'device-v2',
    );
  });

  it('cancels handed-off device fetch when navigating to a different host', async () => {
    let firstHostDeviceUnsubscribed = false;
    spyOn(hostService, 'getHostOverview').and.callFake((hostName) =>
      hostName === 'host-a-1.example.com'
        ? of(createMockPageData(false))
        : new Subject<HostOverviewPageData>(),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.callFake((hostName) =>
      hostName === 'host-a-1.example.com'
        ? new Observable<GetHostDeviceSummariesResponse>(() => () => {
            firstHostDeviceUnsubscribed = true;
          })
        : new Subject<GetHostDeviceSummariesResponse>(),
    );

    await detectChangesAndFlush(fixture);
    expect(firstHostDeviceUnsubscribed).toBeFalse();

    jasmine.clock().tick(1000);
    paramMapSubject.next(
      convertToParamMap({'hostName': 'host-b-2.example.com'}),
    );
    fixture.detectChanges();

    expect(firstHostDeviceUnsubscribed).toBeTrue();
  });

  it('cancels handed-off device fetch when the component is destroyed', async () => {
    let deviceUnsubscribed = false;
    spyOn(hostService, 'getHostOverview').and.returnValue(
      of(createMockPageData(false)),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      new Observable<GetHostDeviceSummariesResponse>(() => () => {
        deviceUnsubscribed = true;
      }),
    );

    await detectChangesAndFlush(fixture);
    expect(deviceUnsubscribed).toBeFalse();

    fixture.destroy();

    expect(deviceUnsubscribed).toBeTrue();
  });

  it('handles synchronous throw from getHostDeviceSummaries without breaking hostPageData', async () => {
    spyOn(hostService, 'getHostOverview').and.returnValue(
      of(createMockPageData(false)),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.throwError(
      new Error('sync devices error'),
    );

    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.host-title')?.textContent).toContain(
      'host-a-1.example.com',
    );
    expect(mockSnackBarService.showError).toHaveBeenCalledWith(
      'Failed to load devices: sync devices error',
    );
  });

  it('handles synchronous throw from getHostOverview and cancels device fetch', async () => {
    let deviceUnsubscribed = false;
    spyOn(hostService, 'getHostOverview').and.throwError(
      new Error('sync overview error'),
    );
    spyOn(hostService, 'getHostDeviceSummaries').and.returnValue(
      new Observable<GetHostDeviceSummariesResponse>(() => () => {
        deviceUnsubscribed = true;
      }),
    );

    await detectChangesAndFlush(fixture);

    const compiled = fixture.nativeElement as HTMLElement;
    expect(deviceUnsubscribed).toBeTrue();
    expect(compiled.textContent).toContain('sync overview error');
  });
});
