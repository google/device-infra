import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
} from '@angular/core';
import {
  ComponentFixture,
  DeferBlockBehavior,
  DeferBlockState,
  TestBed,
} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {By} from '@angular/platform-browser';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';
import {firstValueFrom, of, Subject, timer} from 'rxjs';

import {DEVICE_VERSION_DESCRIPTION} from '../../../../core/constants/device_version_constants';
import type {ActionButtonState} from '../../../../core/models/action_common';
import {DeviceOverview} from '../../../../core/models/device_overview';
import {DEVICE_SERVICE} from '../../../../core/services/device/device_service';
import {Environment} from '../../../../core/services/environment';
import {FeatureEnablementService} from '../../../../core/services/feature_enablement_service';

import {DeviceErrorDialog} from '../../../../shared/components/device_error_dialog/device_error_dialog';
import {IS_ASSISTANT_ENABLED} from '../../../../shared/components/diagnose_in_assistant/diagnose_in_assistant';
import {DeviceActionService} from '../../../../shared/services/device_action_service';
import {RemoteControlService} from '../../../../shared/services/remote_control_service';
import {DeviceConfigV2Dialog} from '../device_config/device_config_v2/device_config_v2_dialog';
import type {DeviceConfigV2DialogResult} from '../device_config/device_config_v2/device_config_v2_models';
import {DeviceOverviewTab} from './device_overview_tab';

@Component({
  standalone: true,
  imports: [DeviceOverviewTab],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="detail-sheet-host"
      [style.width.px]="containerWidth"
      style="container: detail-sheet / inline-size;"
    >
      <app-device-overview-tab
        [device]="device"
        [isGoogle1p]="isGoogle1p"
        [configurationAction]="configurationAction"
      ></app-device-overview-tab>
    </div>
  `,
})
class TestHostComponent {
  device!: DeviceOverview;
  isGoogle1p = true;
  configurationAction: ActionButtonState = {
    visible: true,
    enabled: true,
  } as ActionButtonState;
  containerWidth = 800;
}

describe('DeviceOverviewTab Component', () => {
  const mockDevice: DeviceOverview = {
    id: '1234567890',
    basicInfo: {
      batteryLevel: 95,
      build: 'AP1A.240405.002',
      form: 'physical',
      hardware: 'g/2345a',
      model: 'Pixel 9',
      network: {wifiRssi: -58, hasInternet: true},
      os: 'Android',
      version: '15',
    },
    capabilities: {
      supportedDrivers: [
        'AndroidInstrumentation',
        'AndroidGUnit',
        'AndroidMonkey',
        'AndroidRoboTest',
        'AndroidTradefedTest',
        'FlutterDriver',
        'MoblyAospTest',
        'MoblyTest',
      ],
      supportedDecorators: [
        'AndroidBugreportDecorator',
        'AndroidCrashMonitorDecorator',
        'AndroidFilePullerDecorator',
        'AndroidLogCatDecorator',
        'AndroidScreenshotDecorator',
      ],
    },
    healthAndActivity: {
      state: 'IN_SERVICE_IDLE',
      title: 'In Service (Idle)',
      subtitle: 'The device is healthy and ready for new tasks.',
      deviceStatus: {
        status: 'IDLE',
        isCritical: false,
      },
      deviceTypes: [
        {
          type: 'AndroidRealDevice',
          isAbnormal: false,
        },
      ],
      lastInServiceTime: '2025-09-09T03:33:47.715Z',
    },
    dimensions: {
      supported: {
        'From Device Config': {
          dimensions: [
            {name: 'pool', value: 'pixel-prod'},
            {name: 'os', value: '14'},
          ],
        },
      },
      required: {},
    },
    permissions: {
      executors: ['test-runner-service-account', 'auto-recovery-service'],
      owners: ['user-a', 'group-infra-team', 'derekchen'],
    },
    host: {
      name: 'host-a-1.prod.example.com',
      ip: '192.168.1.101',
    },
    properties: {
      'test-type': 'instrumentation',
      'max-run-time': '3600',
      'network-requirement': 'full',
      'encryption-state': 'encrypted',
    },
    subDevices: [
      {
        id: 'sub-device-1',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'uuid', value: '11111'},
          {name: 'model', value: 'pixel'},
        ],
      },
      {
        id: 'sub-device-2',
        types: [{type: 'AndroidRealDevice', isAbnormal: false}],
        dimensions: [
          {name: 'uuid', value: '22222'},
          {name: 'model', value: 'pixel'},
        ],
      },
    ],
  };

  let fixture: ComponentFixture<TestHostComponent>;
  let component: DeviceOverviewTab;
  let configureDevice: jasmine.Spy;
  /** Whether the Configuration action edits only the dimensions (ATS). */
  let isDeviceDimensionsConfigEnabled = false;
  let isInternalConfigV2Enabled = false;

  beforeEach(async () => {
    configureDevice = jasmine.createSpy('configureDevice');
    await TestBed.configureTestingModule({
      deferBlockBehavior: DeferBlockBehavior.Manual,
      imports: [
        DeviceOverviewTab,
        TestHostComponent,
        NoopAnimationsModule, // This makes test faster and more stable.
      ],
      providers: [
        provideRouter([]),
        {
          provide: DEVICE_SERVICE,
          useValue: {
            getTestbedConfig: () => of({yamlContent: '', codeSearchLink: ''}),
            getDeviceErrors: () => of({deviceErrors: []}),
          },
        },
        {
          provide: DeviceActionService,
          useValue: {configureDevice},
        },
        {
          provide: FeatureEnablementService,
          useValue: {
            isDeviceDimensionsConfigEnabled: () =>
              isDeviceDimensionsConfigEnabled,
            isInternalConfigV2Enabled: () => isInternalConfigV2Enabled,
          },
        },
        {
          provide: RemoteControlService,
          useValue: {},
        },
        {
          provide: IS_ASSISTANT_ENABLED,
          useValue: () => true,
        },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHostComponent);
    fixture.componentInstance.device = JSON.parse(
      JSON.stringify(mockDevice),
    ) as DeviceOverview;
    fixture.detectChanges();
    component = fixture.debugElement.query(
      By.directive(DeviceOverviewTab),
    ).componentInstance;
  });

  it('has no Edit button on the dimensions by default', () => {
    expect(
      fixture.nativeElement.querySelector('.dimension-edit-button'),
    ).toBeNull();
  });

  describe('when the Configuration action edits only the dimensions', () => {
    beforeAll(() => {
      isDeviceDimensionsConfigEnabled = true;
    });

    afterAll(() => {
      isDeviceDimensionsConfigEnabled = false;
    });

    function getEditButtons(): HTMLButtonElement[] {
      const root: HTMLElement = fixture.nativeElement;
      return Array.from(
        root.querySelectorAll<HTMLButtonElement>('.dimension-edit-button'),
      );
    }

    it('has an Edit button on the dimensions from the device config', () => {
      const headers: HTMLElement[] = Array.from(
        fixture.nativeElement.querySelectorAll('.dimension-source-header'),
      );

      const editable = headers
        .filter((header) => header.querySelector('.dimension-edit-button'))
        .map((header) =>
          header.querySelector('.dimension-source-title')?.textContent?.trim(),
        );
      expect(editable.length).toBeGreaterThan(0);
      for (const title of editable) {
        expect(title).toContain('From Device Config');
      }
    });

    it('opens the device configuration on Edit and tells when it is saved', () => {
      const deviceChanged = jasmine.createSpy('deviceChanged');
      component.deviceChanged.subscribe(deviceChanged);

      getEditButtons()[0].click();

      expect(configureDevice).toHaveBeenCalledTimes(1);
      const [deviceId, hostName, , , onSuccess] =
        configureDevice.calls.mostRecent().args;
      expect(deviceId).toBe(mockDevice.id);
      expect(hostName).toBe(mockDevice.host.name);
      onSuccess();
      expect(deviceChanged).toHaveBeenCalledTimes(1);
    });

    it('hides Edit when the configuration action is hidden', () => {
      fixture.componentInstance.configurationAction = {
        visible: false,
        enabled: true,
      } as ActionButtonState;
      fixture.componentRef.changeDetectorRef.markForCheck();
      fixture.detectChanges();

      expect(getEditButtons()).toEqual([]);
    });

    it('disables Edit while the device cannot be configured', () => {
      fixture.componentInstance.configurationAction = {
        visible: true,
        enabled: false,
      } as ActionButtonState;
      fixture.componentRef.changeDetectorRef.markForCheck();
      fixture.detectChanges();

      expect(getEditButtons()[0].disabled).toBeTrue();
    });
  });

  it('should be created', () => {
    expect(component).toBeTruthy();
  });

  it('should search dimensions', async () => {
    component.dimensionsSearchTerm = 'pixel';
    component.onDimensionsSearchChange();
    // Wait for the debounceTime (100ms) plus a small buffer.
    await firstValueFrom(timer(150));
    fixture.detectChanges();
    expect(component.filteredDimensions()).toEqual([
      {
        section: 'supported',
        source: 'From Device Config',
        key: 'pool',
        value: 'pixel-prod',
        keyLower: 'pool',
        valueLower: 'pixel-prod',
      },
    ]);
  });

  it('renders required dimensions before supported dimensions', () => {
    const sectionTitles = fixture.debugElement
      .queryAll(By.css('#overview-dimensions .dimension-section-title'))
      .map((el) => el.nativeElement.textContent.trim());
    expect(sectionTitles).toEqual([
      'Required Dimensions',
      'Supported Dimensions',
    ]);
  });

  it('should search capabilities', async () => {
    // Search drivers
    component.driversSearchTerm = 'mobly';
    component.onDriversSearchChange();
    // Wait for the debounceTime (100ms) plus a small buffer.
    await firstValueFrom(timer(150));
    fixture.detectChanges();

    // Check drivers filtered
    expect(component.filteredDrivers()).toEqual(['MoblyAospTest', 'MoblyTest']);
    // Check decorators not affected (shows all)
    expect(component.filteredDecorators().length).toBe(5);

    // Search decorators
    component.decoratorsSearchTerm = 'bugreport';
    component.onDecoratorsSearchChange();
    await firstValueFrom(timer(150));
    fixture.detectChanges();

    // Check decorators filtered
    expect(component.filteredDecorators()).toEqual([
      'AndroidBugreportDecorator',
    ]);
    // Drivers should remain filtered by previous search
    expect(component.filteredDrivers()).toEqual(['MoblyAospTest', 'MoblyTest']);

    // Empty arrays (printed by Envoy) should render "None" instead of filter inputs
    fixture.componentInstance.device = {
      ...fixture.componentInstance.device,
      capabilities: {
        supportedDrivers: [],
        supportedDecorators: [],
      },
    };
    fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
    fixture.detectChanges();
    expect(component.filteredDrivers()).toEqual([]);
    expect(component.filteredDecorators()).toEqual([]);
    const noDataEls = fixture.debugElement.queryAll(
      By.css('#capabilities-content .no-data'),
    );
    expect(noDataEls.length).toBe(2);
  });

  it('should return IN_SERVICE_BUSY when device is busy', async () => {
    component.device.healthAndActivity.state = 'IN_SERVICE_BUSY';
    component.device.healthAndActivity.title = 'In Service (Busy)';
    component.device.healthAndActivity.subtitle =
      'The device is busy running tasks.';
    component.device.healthAndActivity.deviceStatus = {
      status: 'BUSY',
      isCritical: false,
    };
    component.device.healthAndActivity.deviceTypes = [
      {
        type: 'AndroidRealDevice',
        isAbnormal: false,
      },
    ];
    component.device.healthAndActivity.lastInServiceTime =
      '2025-09-09T03:33:47.715Z';
    expect(
      component.getHealthStateUI(component.device.healthAndActivity.state),
    ).toEqual({
      icon: 'sync',
      iconColorClass: 'text-blue-600',
      iconBgColorClass: 'bg-blue-100',
      isSpinning: true,
    });
  });

  it('getHealthUI should render TRANSITIONING from uiState (e.g. lameduck)', async () => {
    component.device.healthAndActivity.uiState = 'TRANSITIONING';
    component.device.healthAndActivity.state = 'OUT_OF_SERVICE_TEMP_MAINT';
    component.device.healthAndActivity.title = 'In Transition (Lameduck)';
    component.device.healthAndActivity.subtitle =
      'The device is draining and finishing current work before its host is updated.';
    component.device.healthAndActivity.deviceStatus = {
      status: 'LAMEDUCK',
      isCritical: false,
    };
    expect(component.getHealthUI(component.device.healthAndActivity)).toEqual({
      icon: 'warning',
      iconColorClass: 'text-amber-600',
      iconBgColorClass: 'bg-amber-100',
      isSpinning: false,
    });
  });

  it('getHealthUI should fall back to legacy state when uiState is unset', async () => {
    component.device.healthAndActivity.uiState = undefined;
    component.device.healthAndActivity.state = 'IN_SERVICE_IDLE';
    component.device.healthAndActivity.deviceStatus = {
      status: 'IDLE',
      isCritical: false,
    };
    expect(component.getHealthUI(component.device.healthAndActivity)).toEqual({
      icon: 'check_circle',
      iconColorClass: 'text-green-600',
      iconBgColorClass: 'bg-green-100',
      isSpinning: false,
    });
  });

  it('should return OUT_OF_SERVICE_RECOVERING when device is recovering', async () => {
    component.device.healthAndActivity.state = 'OUT_OF_SERVICE_RECOVERING';
    component.device.healthAndActivity.title = 'Out of Service (Recovering)';
    component.device.healthAndActivity.subtitle =
      'The device is recovering from an error.';
    component.device.healthAndActivity.deviceStatus = {
      status: 'RECOVERING',
      isCritical: false,
    };
    component.device.healthAndActivity.deviceTypes = [
      {
        type: 'AndroidRealDevice',
        isAbnormal: false,
      },
    ];
    component.device.healthAndActivity.lastInServiceTime =
      '2025-09-09T03:33:47.715Z';
    expect(
      component.getHealthStateUI(component.device.healthAndActivity.state),
    ).toEqual({
      icon: 'autorenew',
      iconColorClass: 'text-amber-600',
      iconBgColorClass: 'bg-amber-100',
      isSpinning: true,
    });
  });

  it('should return OUT_OF_SERVICE_TEMP_MAINT when device is in temporary maintenance', async () => {
    component.device.healthAndActivity.state = 'OUT_OF_SERVICE_TEMP_MAINT';
    component.device.healthAndActivity.title =
      'Out of Service (Temporary Maintenance)';
    component.device.healthAndActivity.subtitle =
      'The device is in temporary maintenance.';
    component.device.healthAndActivity.deviceStatus = {
      status: 'MAINTENANCE',
      isCritical: false,
    };
    component.device.healthAndActivity.deviceTypes = [
      {
        type: 'AndroidRealDevice',
        isAbnormal: false,
      },
    ];
    component.device.healthAndActivity.lastInServiceTime =
      '2025-09-09T03:33:47.715Z';
    expect(
      component.getHealthStateUI(component.device.healthAndActivity.state),
    ).toEqual({
      icon: 'warning',
      iconColorClass: 'text-amber-600',
      iconBgColorClass: 'bg-amber-100',
      isSpinning: false,
    });
  });

  it('should return OUT_OF_SERVICE_NEEDS_FIXING when device needs fixing', async () => {
    component.device.healthAndActivity.state = 'OUT_OF_SERVICE_NEEDS_FIXING';
    component.device.healthAndActivity.title = 'Out of Service (Needs Fixing)';
    component.device.healthAndActivity.subtitle =
      'The device needs fixing or troubleshooting.';
    component.device.healthAndActivity.deviceStatus = {
      status: 'NEEDS_REPAIR',
      isCritical: true,
    };
    component.device.healthAndActivity.deviceTypes = [
      {
        type: 'AndroidRealDevice',
        isAbnormal: true,
      },
    ];
    component.device.healthAndActivity.lastInServiceTime =
      '2025-09-09T03:33:47.715Z';
    expect(
      component.getHealthStateUI(component.device.healthAndActivity.state),
    ).toEqual({
      icon: 'error',
      iconColorClass: 'text-red-600',
      iconBgColorClass: 'bg-red-100',
      isSpinning: false,
    });
  });

  it('should return network_wifi_3_bar signal icon and Good quality text when wifi rssi is -75', async () => {
    expect(component.getWifiSignalIcon(-75)).toEqual('network_wifi_3_bar');
    expect(component.getWifiQualityText(-75)).toEqual('Good');
  });

  it('should return network_wifi_2_bar signal icon and Okay quality text when wifi rssi is -85', async () => {
    expect(component.getWifiSignalIcon(-85)).toEqual('network_wifi_2_bar');
    expect(component.getWifiQualityText(-85)).toEqual('Okay');
  });

  it('should return network_wifi_1_bar signal icon and Weak quality text when wifi rssi is -105', async () => {
    expect(component.getWifiSignalIcon(-105)).toEqual('network_wifi_1_bar');
    expect(component.getWifiQualityText(-105)).toEqual('Weak');
  });

  it('renders internet status for true, false, and undefined hasInternet with wifiRssi', () => {
    const cdr = fixture.debugElement
      .query(By.directive(DeviceOverviewTab))
      .injector.get(ChangeDetectorRef);

    // hasInternet === true -> Internet access
    component.device.basicInfo.network = {wifiRssi: -58, hasInternet: true};
    cdr.markForCheck();
    fixture.detectChanges();
    let internetStatus = fixture.debugElement.query(By.css('.internet-status'));
    expect(internetStatus.nativeElement.textContent).toContain(
      'Internet access',
    );
    expect(
      internetStatus
        .query(By.css('.internet-icon'))
        .nativeElement.textContent.trim(),
    ).toBe('public');

    // hasInternet === false -> No internet access
    component.device.basicInfo.network = {wifiRssi: -58, hasInternet: false};
    cdr.markForCheck();
    fixture.detectChanges();
    internetStatus = fixture.debugElement.query(By.css('.internet-status'));
    expect(internetStatus.nativeElement.textContent).toContain(
      'No internet access',
    );
    expect(
      internetStatus
        .query(By.css('.internet-icon'))
        .nativeElement.textContent.trim(),
    ).toBe('public_off');

    // hasInternet === undefined with wifiRssi present -> Unknown without signal_wifi_off
    component.device.basicInfo.network = {wifiRssi: -58};
    cdr.markForCheck();
    fixture.detectChanges();
    internetStatus = fixture.debugElement.query(By.css('.internet-status'));
    expect(internetStatus.nativeElement.textContent).toContain('Unknown');
    expect(internetStatus.query(By.css('.internet-icon'))).toBeNull();

    // Both wifiRssi and hasInternet undefined on an Android device -> Unknown with signal_wifi_off
    component.device.isAndroid = true;
    component.device.basicInfo.network = {};
    cdr.markForCheck();
    fixture.detectChanges();
    internetStatus = fixture.debugElement.query(By.css('.internet-status'));
    expect(internetStatus.nativeElement.textContent).toContain('Unknown');
    expect(
      internetStatus
        .query(By.css('.internet-icon'))
        .nativeElement.textContent.trim(),
    ).toBe('signal_wifi_off');
  });

  it('should load testbed config and disable button if empty', async () => {
    fixture.detectChanges();
    expect(component.testbedConfig()).toEqual({
      yamlContent: '',
      codeSearchLink: '',
    });

    const button = fixture.debugElement.query(
      By.css('#overview-subdevices .operation-button'),
    );
    expect(button.nativeElement.classList.contains('disabled')).toBeTrue();
  });

  it('should enable button if testbed config is not empty', async () => {
    // Override the mock for this test
    spyOn(TestBed.inject(DEVICE_SERVICE), 'getTestbedConfig').and.returnValue(
      of({yamlContent: 'some content', codeSearchLink: 'some-link'}),
    );

    component.loadTestbedConfig();
    fixture.detectChanges();

    const button = fixture.debugElement.query(
      By.css('#overview-subdevices .operation-button'),
    );
    expect(button.nativeElement.classList.contains('disabled')).toBeFalse();
  });

  it('should hide battery if device is a testbed', () => {
    const originalSubDevices = component.device.subDevices;
    expect(originalSubDevices?.length).toBe(2);
    const cdr = fixture.debugElement
      .query(By.directive(DeviceOverviewTab))
      .injector.get(ChangeDetectorRef);

    // A standard device: sub_devices omitted (ESF) or printed empty (Envoy).
    component.device.subDevices = undefined;
    fixture.detectChanges();
    let batteryEl = fixture.debugElement.query(By.css('dt[title="Battery"]'));
    expect(batteryEl).toBeTruthy();

    component.device.subDevices = [];
    cdr.markForCheck();
    fixture.detectChanges();
    batteryEl = fixture.debugElement.query(By.css('dt[title="Battery"]'));
    expect(batteryEl).toBeTruthy();

    // A testbed: has sub-devices.
    component.device.subDevices = originalSubDevices;
    cdr.markForCheck();
    fixture.detectChanges();
    batteryEl = fixture.debugElement.query(By.css('dt[title="Battery"]'));
    expect(batteryEl).toBeFalsy();
  });

  it('renders version-info icon with aria-label bound to DEVICE_VERSION_DESCRIPTION', () => {
    const versionInfo = fixture.debugElement.query(
      By.css('dt.label-with-help .version-info'),
    );
    expect(versionInfo).not.toBeNull();
    expect(versionInfo.nativeElement.getAttribute('aria-label')).toBe(
      DEVICE_VERSION_DESCRIPTION,
    );
  });

  it('treats FORM_UNSPECIFIED and UNKNOWN form as N/A on Android and hides Form on non-Android', () => {
    const cdr = fixture.debugElement
      .query(By.directive(DeviceOverviewTab))
      .injector.get(ChangeDetectorRef);

    for (const formValue of ['FORM_UNSPECIFIED', 'UNKNOWN'] as const) {
      component.device.isAndroid = true;
      component.device.basicInfo.form = formValue;
      cdr.markForCheck();
      fixture.detectChanges();
      let formDt = fixture.debugElement.query(By.css('dt[title="Form"]'));
      expect(formDt).not.toBeNull();
      expect(formDt.nativeElement.nextElementSibling?.textContent?.trim()).toBe(
        'N/A',
      );
      expect(
        formDt.nativeElement.nextElementSibling?.getAttribute('title'),
      ).toBe('N/A');

      component.device.isAndroid = false;
      component.device.basicInfo.form = formValue;
      cdr.markForCheck();
      fixture.detectChanges();
      formDt = fixture.debugElement.query(By.css('dt[title="Form"]'));
      expect(formDt).toBeNull();
    }
  });

  it('shows Diagnose in Assistant after the state headline only when out of service', () => {
    expect(
      fixture.nativeElement.querySelector('.health-title-row a.diagnose-chip'),
    ).toBeNull();

    fixture.componentInstance.device = {
      ...mockDevice,
      healthAndActivity: {
        ...mockDevice.healthAndActivity,
        state: 'IDLE_BUT_QUARANTINED',
        uiState: 'BLOCKED',
        title: 'Quarantined',
        deviceStatus: {status: 'IDLE', isCritical: false},
      },
    };
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    cdr.markForCheck();
    fixture.detectChanges();

    const chip = fixture.nativeElement.querySelector(
      '.health-title-row a.diagnose-chip',
    ) as HTMLAnchorElement;
    expect(chip).not.toBeNull();
    expect(chip.getAttribute('href')).toContain(
      'q=Why%20is%20device%201234567890%20on%20host-a-1.prod.example.com%20quarantined%20and%20unavailable%20for%20tests%3F',
    );
  });

  it('openDeviceErrorDialog opens DeviceErrorDialog immediately without pre-fetching device errors', () => {
    const dialogOpenSpy = spyOn(TestBed.inject(MatDialog), 'open');
    const getDeviceErrorsSpy = spyOn(
      TestBed.inject(DEVICE_SERVICE),
      'getDeviceErrors',
    );

    component.openDeviceErrorDialog();

    expect(getDeviceErrorsSpy).not.toHaveBeenCalled();
    expect(dialogOpenSpy).toHaveBeenCalledWith(
      DeviceErrorDialog,
      jasmine.objectContaining({
        data: {
          deviceId: mockDevice.id,
          hostName: mockDevice.host.name,
        },
        autoFocus: false,
      }),
    );
  });

  it('renders error health state without a colored left border', () => {
    fixture.componentInstance.device = {
      ...mockDevice,
      healthAndActivity: {
        ...mockDevice.healthAndActivity,
        state: 'OUT_OF_SERVICE_NEEDS_FIXING',
        uiState: 'ERROR',
        title: 'Needs Manual Repair',
        subtitle: 'Device needs fixing.',
        deviceStatus: {status: 'NEEDS_REPAIR', isCritical: true},
      },
    };
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    cdr.markForCheck();
    fixture.detectChanges();

    const detailsEl = fixture.nativeElement.querySelector(
      '.health-details',
    ) as HTMLElement;
    expect(detailsEl).not.toBeNull();
    expect(getComputedStyle(detailsEl).borderLeftWidth).toBe('0px');
    expect(
      fixture.nativeElement.querySelector('.summary-icon-bg.bg-red-100'),
    ).not.toBeNull();
  });

  it('disables even sub-device collapsing via CSS container query at 1080px and wider', () => {
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    const wrapper = fixture.nativeElement.querySelector(
      '.sub-device-cards-wrapper',
    ) as HTMLElement;
    const header = fixture.nativeElement.querySelector(
      '.sub-device-card .panel-header',
    ) as HTMLElement;
    const expandIcon = fixture.nativeElement.querySelector(
      '.sub-device-card .expand-icon',
    ) as HTMLElement;
    const panelContent = fixture.nativeElement.querySelector(
      '.sub-device-card .panel-content',
    ) as HTMLElement;
    const content = fixture.nativeElement.querySelector(
      '.sub-device-card .panel-content .content',
    ) as HTMLElement;
    // Disable transition delays so computed visibility and grid rows reflect
    // the settled CSS state synchronously.
    panelContent.style.transitionDuration = '0s';
    content.style.transitionDuration = '0s';

    // Narrow detail-sheet (< 1080px): even sub-devices remain collapsible.
    expect(wrapper.classList.contains('even-sub-devices')).toBeTrue();
    expect(getComputedStyle(expandIcon).display).not.toBe('none');
    expect(getComputedStyle(header).pointerEvents).not.toBe('none');
    expect(getComputedStyle(header).cursor).toBe('pointer');

    header.click();
    fixture.detectChanges();
    expect(panelContent.classList.contains('expanded')).toBeFalse();
    expect(getComputedStyle(header).borderBottomWidth).toBe('0px');
    expect(getComputedStyle(panelContent).gridTemplateRows).toBe('0px');

    // Wide detail-sheet (>= 1080px): even sub-devices stay expanded and
    // non-collapsible purely through CSS without ResizeObserver plumbing.
    fixture.componentInstance.containerWidth = 1100;
    cdr.markForCheck();
    fixture.detectChanges();

    expect(panelContent.classList.contains('expanded')).toBeFalse();
    expect(getComputedStyle(expandIcon).display).toBe('none');
    expect(getComputedStyle(header).pointerEvents).toBe('none');
    expect(getComputedStyle(header).cursor).toBe('default');
    expect(getComputedStyle(header).borderBottomWidth).toBe('1px');
    expect(getComputedStyle(content).visibility).toBe('visible');
    expect(getComputedStyle(panelContent).gridTemplateRows).not.toBe('0px');

    // Odd sub-device counts stay collapsible even at >= 1080px.
    fixture.componentInstance.device = {
      ...mockDevice,
      subDevices: [mockDevice.subDevices![0]],
    };
    cdr.markForCheck();
    fixture.detectChanges();

    const oddWrapper = fixture.nativeElement.querySelector(
      '.sub-device-cards-wrapper',
    ) as HTMLElement;
    const oddHeader = fixture.nativeElement.querySelector(
      '.sub-device-card .panel-header',
    ) as HTMLElement;
    const oddExpandIcon = fixture.nativeElement.querySelector(
      '.sub-device-card .expand-icon',
    ) as HTMLElement;
    expect(oddWrapper.classList.contains('even-sub-devices')).toBeFalse();
    expect(getComputedStyle(oddExpandIcon).display).not.toBe('none');
    expect(getComputedStyle(oddHeader).pointerEvents).not.toBe('none');
    expect(getComputedStyle(oddHeader).cursor).toBe('pointer');
  });

  it('opens DeviceConfigV2Dialog on onEditPermission only for flag-on Google 1P', async () => {
    const isInternalSpy = spyOn(
      TestBed.inject(Environment),
      'isGoogleInternal',
    ).and.returnValue(true);
    const afterClosed$ = new Subject<DeviceConfigV2DialogResult | undefined>();
    const openSpy = spyOn(TestBed.inject(MatDialog), 'open').and.returnValue({
      afterClosed: () => afterClosed$.asObservable(),
    } as MatDialogRef<DeviceConfigV2Dialog>);
    const deviceChanged = jasmine.createSpy('deviceChanged');
    component.deviceChanged.subscribe(deviceChanged);

    // Flag off keeps the existing flow.
    isInternalConfigV2Enabled = false;
    component.onEditPermission(new MouseEvent('click'));
    expect(configureDevice).toHaveBeenCalledTimes(1);
    expect(openSpy).not.toHaveBeenCalled();

    // Flag on with non-1P or non-internal keeps the existing flow.
    const cdr = fixture.debugElement.injector.get(ChangeDetectorRef);
    isInternalConfigV2Enabled = true;
    try {
      fixture.componentInstance.isGoogle1p = false;
      cdr.markForCheck();
      fixture.detectChanges();
      expect(component.isGoogle1p).toBeFalse();
      component.onEditPermission(new MouseEvent('click'));
      expect(configureDevice).toHaveBeenCalledTimes(2);

      fixture.componentInstance.isGoogle1p = true;
      cdr.markForCheck();
      fixture.detectChanges();
      expect(component.isGoogle1p).toBeTrue();
      isInternalSpy.and.returnValue(false);
      component.onEditPermission(new MouseEvent('click'));
      expect(configureDevice).toHaveBeenCalledTimes(3);

      // Flag on in Google 1P opens DeviceConfigV2Dialog lazily on permissions.
      isInternalSpy.and.returnValue(true);
      component.onEditPermission(new MouseEvent('click'));
      component.onEditPermission(new MouseEvent('click'));
      expect(configureDevice).toHaveBeenCalledTimes(3);
      fixture.detectChanges();
      for (const block of await fixture.getDeferBlocks()) {
        await block.render(DeferBlockState.Complete);
      }
      fixture.detectChanges();
      await fixture.whenStable();

      expect(openSpy).toHaveBeenCalledOnceWith(DeviceConfigV2Dialog, {
        autoFocus: false,
        data: {
          deviceId: mockDevice.id,
          hostName: mockDevice.host.name,
          initialSection: 'permissions',
        },
      });

      afterClosed$.next('saved');
      afterClosed$.complete();
      fixture.detectChanges();
      expect(deviceChanged).toHaveBeenCalledTimes(1);
    } finally {
      isInternalConfigV2Enabled = false;
    }
  });
});
