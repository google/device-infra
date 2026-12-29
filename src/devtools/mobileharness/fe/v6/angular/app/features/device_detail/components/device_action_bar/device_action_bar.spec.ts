import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  signal,
} from '@angular/core';
import {
  ComponentFixture,
  DeferBlockBehavior,
  DeferBlockState,
  TestBed,
} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter, Router} from '@angular/router';
import {ActionBarAction} from '@deviceinfra/app/core/constants/action_bar_config';
import {APP_DATA} from '@deviceinfra/app/core/models/app_data';
import {Observable, of, Subject, throwError} from 'rxjs';
import {
  GetLogcatResponse,
  TakeScreenshotResponse,
} from '../../../../core/models/device_action';
import {DeviceOverviewPageData} from '../../../../core/models/device_overview';
import {EnvUniverseService} from '../../../../core/services/env_universe_service';
import {Environment} from '../../../../core/services/environment';
import {FeatureEnablementService} from '../../../../core/services/feature_enablement_service';
import {FakeHostService} from '../../../../core/services/host/fake_host_service';
import {HOST_SERVICE} from '../../../../core/services/host/host_service';
import {ConfirmDialog} from '../../../../shared/components/confirm_dialog/confirm_dialog';
import {ComingSoonService} from '../../../../shared/services/coming_soon_service';
import {DeviceActionService} from '../../../../shared/services/device_action_service';
import {RemoteControlService} from '../../../../shared/services/remote_control_service';
import {SnackBarService} from '../../../../shared/services/snackbar_service';
import {DeviceConfigV2Dialog} from '../device_config/device_config_v2/device_config_v2_dialog';
import type {DeviceConfigV2DialogResult} from '../device_config/device_config_v2/device_config_v2_models';

import {DeviceActionBar} from './device_action_bar';

@Component({
  imports: [DeviceActionBar],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      style="container: detail-sheet / inline-size;"
      [style.width.px]="containerWidth()"
    >
      <app-device-action-bar [pageData]="pageData()"></app-device-action-bar>
    </div>
  `,
})
class DeviceActionBarContainerHostComponent {
  readonly containerWidth = signal(600);
  readonly pageData = signal<DeviceOverviewPageData>(
    {} as DeviceOverviewPageData,
  );
}

describe('DeviceActionBar', () => {
  let component: DeviceActionBar;
  let fixture: ComponentFixture<DeviceActionBar>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let hostService: FakeHostService;
  let remoteControlService: jasmine.SpyObj<RemoteControlService>;
  let comingSoonService: jasmine.SpyObj<ComingSoonService>;
  let deviceActionService: jasmine.SpyObj<DeviceActionService>;

  const mockPageData: DeviceOverviewPageData = {
    overview: {
      id: 'test-device',
      host: {name: 'test-host', ip: '1.2.3.4'},
      healthAndActivity: {
        title: 'Idle',
        subtitle: 'Device is idle',
        state: 'IN_SERVICE_IDLE',
        deviceStatus: {status: 'IDLE', isCritical: false},
        deviceTypes: [{type: 'AndroidRealDevice', isAbnormal: false}],
        lastInServiceTime: null,
      },
      basicInfo: {
        model: 'Pixel 8',
        version: '14',
        form: 'physical',
        os: 'Android',
        batteryLevel: 100,
        network: {wifiRssi: -50, hasInternet: true},
        hardware: 'husky',
        build: 'latest',
      },
      permissions: {owners: [], executors: []},
      capabilities: {supportedDrivers: [], supportedDecorators: []},
      dimensions: {supported: {}, required: {}},
      properties: {},
    },
    headerInfo: {
      id: 'test-device',
      quarantine: {isQuarantined: false, expiry: ''},
      actions: {
        screenshot: {enabled: true, visible: true, tooltip: '', isReady: true},
        logcat: {enabled: true, visible: true, tooltip: '', isReady: true},
        flash: {
          state: {
            enabled: true,
            visible: true,
            tooltip: '',
            isReady: true,
          },
          params: {deviceType: 'AndroidRealDevice', requiredDimensions: ''},
        },
        remoteControl: {
          enabled: true,
          visible: true,
          tooltip: '',
          isReady: true,
        },
        quarantine: {enabled: true, visible: true, tooltip: '', isReady: true},
        configuration: {
          enabled: true,
          visible: true,
          tooltip: 'Configure device',
          isReady: true,
        },
        decommission: {
          enabled: true,
          visible: true,
          tooltip: '',
          isReady: true,
        },
      },
    },
  };

  let mockEnvironment: jasmine.SpyObj<Environment>;
  let featureEnablementService: jasmine.SpyObj<FeatureEnablementService>;

  beforeEach(async () => {
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    hostService = new FakeHostService();
    comingSoonService = jasmine.createSpyObj('ComingSoonService', [
      'show',
      'showForDevice',
      'showForHost',
    ]);

    mockEnvironment = jasmine.createSpyObj('Environment', ['isGoogleInternal']);
    mockEnvironment.isGoogleInternal.and.returnValue(true);
    featureEnablementService = jasmine.createSpyObj(
      'FeatureEnablementService',
      [
        'isDeviceConfigEnabled',
        'isDeviceDimensionsConfigEnabled',
        'isInternalConfigV2Enabled',
      ],
    );
    featureEnablementService.isDeviceConfigEnabled.and.returnValue(true);
    featureEnablementService.isDeviceDimensionsConfigEnabled.and.returnValue(
      false,
    );
    featureEnablementService.isInternalConfigV2Enabled.and.returnValue(false);

    remoteControlService = jasmine.createSpyObj('RemoteControlService', [
      'startRemoteControl',
    ]);
    remoteControlService.startRemoteControl.and.returnValue(of(undefined));

    deviceActionService = jasmine.createSpyObj('DeviceActionService', [
      'takeScreenshot',
      'flashDevice',
      'getLogcat',
      'quarantineDevice',
      'changeQuarantine',
      'configureDevice',
    ]);
    deviceActionService.takeScreenshot.and.returnValue(
      of({} as TakeScreenshotResponse),
    );
    deviceActionService.getLogcat.and.returnValue(of({} as GetLogcatResponse));
    deviceActionService.quarantineDevice.and.returnValue(of(undefined));
    deviceActionService.changeQuarantine.and.returnValue(of(undefined));

    await TestBed.configureTestingModule({
      deferBlockBehavior: DeferBlockBehavior.Manual,
      imports: [DeviceActionBar, NoopAnimationsModule],
      providers: [
        provideRouter([]),
        {provide: HOST_SERVICE, useValue: hostService},
        {provide: MatDialog, useValue: dialog},
        {provide: RemoteControlService, useValue: remoteControlService},
        {provide: ComingSoonService, useValue: comingSoonService},
        {provide: DeviceActionService, useValue: deviceActionService},
        {provide: APP_DATA, useValue: {applicationId: 'test-app'}},
        {provide: Environment, useValue: mockEnvironment},
        {
          provide: FeatureEnablementService,
          useValue: featureEnablementService,
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(DeviceActionBar);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('pageData', mockPageData);
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('should render configuration button', () => {
    const configButton = fixture.nativeElement.querySelector(
      '[data-testid="configuration-button-2xl"]',
    );
    expect(configButton).toBeTruthy();
    expect(configButton.disabled).toBeFalse();
  });

  it('should disable configuration button if enabled is false', () => {
    fixture.componentRef.setInput('pageData', {
      ...mockPageData,
      headerInfo: {
        ...mockPageData.headerInfo,
        actions: {
          ...mockPageData.headerInfo.actions!,
          configuration: {
            enabled: false,
            visible: true,
            tooltip: 'Disabled',
            isReady: true,
          },
        },
      },
    });
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    cdr.markForCheck();
    fixture.detectChanges();
    const configButton = fixture.nativeElement.querySelector(
      '[data-testid="configuration-button-2xl"]',
    ) as HTMLButtonElement;
    expect(configButton).toBeTruthy();
    expect(configButton.disabled).toBeTrue();
  });

  it('should disable flash button if enabled is false', () => {
    fixture.componentRef.setInput('pageData', {
      ...mockPageData,
      headerInfo: {
        ...mockPageData.headerInfo,
        actions: {
          ...mockPageData.headerInfo.actions!,
          flash: {
            state: {
              enabled: false,
              visible: true,
              tooltip: 'Disabled',
              isReady: true,
            },
            params: {deviceType: 'AndroidRealDevice', requiredDimensions: ''},
          },
        },
      },
    });
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    cdr.markForCheck();
    fixture.detectChanges();
    const flashButton = fixture.nativeElement.querySelector(
      '[data-testid="flash-button-2xl"]',
    ) as HTMLButtonElement;
    expect(flashButton).toBeTruthy();
    expect(flashButton.disabled).toBeTrue();
  });

  it('should show coming soon popup if an action is not ready', () => {
    fixture.componentRef.setInput('pageData', {
      ...mockPageData,
      headerInfo: {
        ...mockPageData.headerInfo,
        actions: {
          ...mockPageData.headerInfo.actions!,
          screenshot: {
            enabled: true,
            visible: true,
            tooltip: 'Coming Soon',
            isReady: false,
          },
        },
      },
    });
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    cdr.markForCheck();
    fixture.detectChanges();

    const screenshotButton = fixture.nativeElement.querySelector(
      '[data-testid="screenshot-button-2xl"]',
    );
    screenshotButton.click();

    expect(comingSoonService.showForDevice).toHaveBeenCalledWith(
      ActionBarAction.DEVICE_SCREENSHOT,
      component.legacyFeUrl,
      'test-host',
      '1.2.3.4',
      'test-device',
    );

    expect(deviceActionService.takeScreenshot).not.toHaveBeenCalled();
  });

  it('should call deviceActionService.takeScreenshot when screenshot button is clicked', () => {
    const screenshotButton = fixture.nativeElement.querySelector(
      '[data-testid="screenshot-button-2xl"]',
    );
    screenshotButton.click();

    expect(deviceActionService.takeScreenshot).toHaveBeenCalledWith(
      'test-device',
      'test-host',
    );
  });

  it('should show loading spinner and disable button while taking screenshot', () => {
    const screenshotSubject = new Subject<TakeScreenshotResponse>();
    deviceActionService.takeScreenshot.and.returnValue(
      screenshotSubject.asObservable(),
    );

    const screenshotButton = fixture.nativeElement.querySelector(
      '[data-testid="screenshot-button-2xl"]',
    ) as HTMLButtonElement;

    expect(screenshotButton.disabled).toBeFalse();
    expect(screenshotButton.querySelector('.spin-animation')).toBeNull();

    screenshotButton.click();
    fixture.detectChanges();

    expect(screenshotButton.disabled).toBeTrue();
    expect(screenshotButton.querySelector('.spin-animation')).toBeTruthy();
    expect(screenshotButton.textContent).toContain('Taking...');

    screenshotSubject.next({
      screenshotUrl: 'http://mock-url',
      capturedAt: '123456',
    });
    screenshotSubject.complete();
    fixture.detectChanges();

    expect(screenshotButton.disabled).toBeFalse();
    expect(screenshotButton.querySelector('.spin-animation')).toBeNull();
    expect(screenshotButton.textContent).toContain('Screenshot');
  });

  it('should call startRemoteControl when remote control button is clicked', () => {
    const remoteControlButton = fixture.nativeElement.querySelector(
      '[data-testid="remoteControl-button-2xl"]',
    );
    remoteControlButton.click();

    expect(remoteControlService.startRemoteControl).toHaveBeenCalledWith(
      'test-host',
      jasmine.any(Array),
      false,
    );
  });

  it('should call deviceActionService.flashDevice when flash button is clicked', () => {
    const flashButton = fixture.nativeElement.querySelector(
      '[data-testid="flash-button-2xl"]',
    );
    flashButton.click();

    expect(deviceActionService.flashDevice).toHaveBeenCalledWith(
      'test-device',
      'test-host',
      mockPageData.headerInfo.actions!.flash!.params,
    );
  });

  it('should call deviceActionService.quarantineDevice when quarantine button is clicked', () => {
    const quarantineButton = fixture.nativeElement.querySelector(
      '[data-testid="quarantine-button-2xl"]',
    );
    quarantineButton.click();

    expect(deviceActionService.quarantineDevice).toHaveBeenCalledWith(
      'test-device',
      {
        quarantineInfo: {
          isQuarantined: false,
          expiry: '',
        },
        hostName: 'test-host',
      },
    );
  });

  it('should call deviceActionService.quarantineDevice with isQuarantined: true when unquarantine button is clicked', () => {
    fixture.componentRef.setInput('pageData', {
      ...mockPageData,
      headerInfo: {
        ...mockPageData.headerInfo,
        quarantine: {isQuarantined: true, expiry: '2025-12-31T23:59:59Z'},
      },
    });
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    cdr.markForCheck();
    fixture.detectChanges();

    const unquarantineButton = fixture.nativeElement.querySelector(
      '[data-testid="quarantine-group-2xl"] .main-action',
    );
    unquarantineButton.click();

    expect(deviceActionService.quarantineDevice).toHaveBeenCalledWith(
      'test-device',
      {
        quarantineInfo: {
          isQuarantined: true,
          expiry: '2025-12-31T23:59:59Z',
        },
        hostName: 'test-host',
      },
    );
  });

  it('should call deviceActionService.changeQuarantine on changeQuarantine', () => {
    component.onChangeQuarantine();

    expect(deviceActionService.changeQuarantine).toHaveBeenCalledWith(
      'test-device',
      'test-host',
      '',
    );
  });

  it('should call deviceActionService.configureDevice on onConfiguration', () => {
    component.onConfiguration();

    expect(deviceActionService.configureDevice).toHaveBeenCalledWith(
      'test-device',
      'test-host',
      '1.2.3.4',
      '',
      undefined,
    );
  });

  it('tells that the device changed once its dimensions are saved', () => {
    featureEnablementService.isDeviceDimensionsConfigEnabled.and.returnValue(
      true,
    );
    const deviceChanged = jasmine.createSpy('deviceChanged');
    component.deviceChanged.subscribe(deviceChanged);

    component.onConfiguration();
    const onSuccess =
      deviceActionService.configureDevice.calls.mostRecent().args[4]!;
    onSuccess();

    expect(deviceChanged).toHaveBeenCalledTimes(1);
  });

  it('opens device configuration for openDeviceConfig=true and removes the parameter', async () => {
    const router = TestBed.inject(Router);
    const navigateSpy = spyOn(router, 'navigate').and.callThrough();

    await router.navigate([], {queryParams: {'openDeviceConfig': 'true'}});

    expect(deviceActionService.configureDevice).toHaveBeenCalledOnceWith(
      'test-device',
      'test-host',
      '1.2.3.4',
      '',
      undefined,
    );
    expect(navigateSpy).toHaveBeenCalledWith(
      [],
      jasmine.objectContaining({
        queryParams: {'openDeviceConfig': null},
        queryParamsHandling: 'merge',
        replaceUrl: true,
      }),
    );
  });

  it('does not open device configuration without openDeviceConfig=true', async () => {
    await TestBed.inject(Router).navigate([], {
      queryParams: {'openDeviceConfig': 'false'},
    });

    expect(deviceActionService.configureDevice).not.toHaveBeenCalled();
  });

  it('renders Remove label and opens Remove Missing Device dialog on click', () => {
    const dialogRefSpy = jasmine.createSpyObj<MatDialogRef<ConfirmDialog>>(
      'MatDialogRef',
      ['afterClosed'],
    );
    dialogRefSpy.afterClosed.and.returnValue(of('cancel'));
    dialog.open.and.returnValue(dialogRefSpy);

    const snackBar = TestBed.inject(SnackBarService);
    const showSuccessSpy = spyOn(snackBar, 'showSuccess');
    const showErrorSpy = spyOn(snackBar, 'showError');
    const decommissionSpy = spyOn(
      hostService,
      'decommissionMissingDevices',
    ).and.returnValue(of(undefined));

    const removeButton = fixture.nativeElement.querySelector(
      '[data-testid="decommission-button-2xl"]',
    ) as HTMLButtonElement;
    expect(removeButton).toBeTruthy();
    expect(removeButton.textContent).toContain('Remove');
    expect(removeButton.textContent).not.toContain('Decommission');

    removeButton.click();

    expect(dialog.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          title: 'Remove Missing Device',
          primaryButtonLabel: 'Remove',
          secondaryButtonLabel: 'Cancel',
        }),
      }),
    );

    const dialogConfig = dialog.open.calls.mostRecent().args[1] as {
      data: {onConfirm: () => Observable<void>};
    };
    dialogConfig.data.onConfirm().subscribe();
    expect(decommissionSpy).toHaveBeenCalledWith('test-host', ['test-device']);
    expect(showSuccessSpy).toHaveBeenCalledWith(
      'Device test-device removed successfully.\nIt may take a few minutes to take effect on the UI side.',
    );

    decommissionSpy.and.returnValue(throwError(() => ({})));
    dialogConfig.data.onConfirm().subscribe({error: () => {}});
    expect(showErrorSpy).toHaveBeenCalledWith('Failed to remove device');
  });

  describe('when internal config v2 is enabled', () => {
    beforeEach(() => {
      featureEnablementService.isInternalConfigV2Enabled.and.returnValue(true);
    });

    it('opens DeviceConfigV2Dialog lazily in Google 1P and emits deviceChanged on save', async () => {
      const afterClosed$ = new Subject<
        DeviceConfigV2DialogResult | undefined
      >();
      dialog.open.and.returnValue({
        afterClosed: () => afterClosed$.asObservable(),
      } as MatDialogRef<DeviceConfigV2Dialog>);
      const deviceChanged = jasmine.createSpy('deviceChanged');
      component.deviceChanged.subscribe(deviceChanged);

      component.onConfiguration();
      component.onConfiguration();
      fixture.detectChanges();
      for (const block of await fixture.getDeferBlocks()) {
        await block.render(DeferBlockState.Complete);
      }
      fixture.detectChanges();
      await fixture.whenStable();

      expect(deviceActionService.configureDevice).not.toHaveBeenCalled();
      expect(dialog.open).toHaveBeenCalledOnceWith(DeviceConfigV2Dialog, {
        autoFocus: false,
        data: {deviceId: 'test-device', hostName: 'test-host'},
      });

      afterClosed$.next(undefined);
      afterClosed$.complete();
      fixture.detectChanges();
      expect(deviceChanged).not.toHaveBeenCalled();

      const secondClosed$ = new Subject<
        DeviceConfigV2DialogResult | undefined
      >();
      dialog.open.and.returnValue({
        afterClosed: () => secondClosed$.asObservable(),
      } as MatDialogRef<DeviceConfigV2Dialog>);
      await TestBed.inject(Router).navigate([], {
        queryParams: {'universe': 'google_1p'},
      });
      component.onConfiguration();
      fixture.detectChanges();
      for (const block of await fixture.getDeferBlocks()) {
        await block.render(DeferBlockState.Complete);
      }
      fixture.detectChanges();
      await fixture.whenStable();

      secondClosed$.next('saved');
      secondClosed$.complete();
      fixture.detectChanges();
      expect(deviceChanged).toHaveBeenCalledTimes(1);
    });

    it('keeps the existing flow for Partner ATS universes and non-internal builds', async () => {
      await TestBed.inject(Router).navigate([], {
        queryParams: {'universe': 'xiaomi'},
      });
      component.onConfiguration();
      expect(deviceActionService.configureDevice).toHaveBeenCalledTimes(1);
      expect(dialog.open).not.toHaveBeenCalled();

      await TestBed.inject(Router).navigate([], {queryParams: {}});
      spyOn(
        TestBed.inject(EnvUniverseService),
        'isGoogleInternal',
      ).and.returnValue(false);
      component.onConfiguration();
      expect(deviceActionService.configureDevice).toHaveBeenCalledTimes(2);
      expect(dialog.open).not.toHaveBeenCalled();
    });
  });

  describe('when the device configuration is not enabled', () => {
    beforeEach(() => {
      featureEnablementService.isDeviceConfigEnabled.and.returnValue(false);
      const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
      cdr.markForCheck();
      fixture.detectChanges();
    });

    it('should hide the configuration button', () => {
      expect(component.getAction('configuration')).toBeUndefined();
      expect(
        fixture.nativeElement.querySelector(
          '[data-testid="configuration-button-2xl"]',
        ),
      ).toBeNull();
    });

    it('ignores openDeviceConfig=true', async () => {
      await TestBed.inject(Router).navigate([], {
        queryParams: {'openDeviceConfig': 'true'},
      });

      expect(deviceActionService.configureDevice).not.toHaveBeenCalled();
    });
  });

  it('folds secondary actions based on detail-sheet container width', () => {
    const hostFixture = TestBed.createComponent(
      DeviceActionBarContainerHostComponent,
    );
    hostFixture.componentInstance.pageData.set(mockPageData);
    hostFixture.detectChanges();
    const compiled = hostFixture.nativeElement as HTMLElement;
    const smEl = compiled.querySelector<HTMLElement>('.header-actions-sm')!;
    const xlEl = compiled.querySelector<HTMLElement>('.header-actions-xl')!;
    const twoXlEl = compiled.querySelector<HTMLElement>('.header-actions-2xl')!;

    expect(getComputedStyle(smEl).display).toBe('flex');
    expect(getComputedStyle(xlEl).display).toBe('none');
    expect(getComputedStyle(twoXlEl).display).toBe('none');

    hostFixture.componentInstance.containerWidth.set(920);
    hostFixture.detectChanges();
    expect(getComputedStyle(smEl).display).toBe('none');
    expect(getComputedStyle(xlEl).display).toBe('flex');
    expect(getComputedStyle(twoXlEl).display).toBe('none');

    hostFixture.componentInstance.containerWidth.set(1160);
    hostFixture.detectChanges();
    expect(getComputedStyle(smEl).display).toBe('none');
    expect(getComputedStyle(xlEl).display).toBe('none');
    expect(getComputedStyle(twoXlEl).display).toBe('flex');
  });
});
