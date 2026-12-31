import {HttpErrorResponse} from '@angular/common/http';
import {TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {MatSnackBarRef} from '@angular/material/snack-bar';
import {of, Subject, throwError} from 'rxjs';

import {DeviceHeaderInfo} from '../../core/models/device_action';
import {
  DEVICE_SERVICE,
  DeviceService,
} from '../../core/services/device/device_service';
import {FeatureEnablementService} from '../../core/services/feature_enablement_service';
import {DeviceConfig} from '../../features/device_detail/components/device_config/device_config';
import {DeviceDimensionsDialog} from '../../features/device_detail/components/device_config/device_dimensions_dialog/device_dimensions_dialog';
import {DeviceEmpty} from '../../features/device_detail/components/device_config/device_empty/device_empty';
import {DeviceWizard} from '../../features/device_detail/components/device_config/device_wizard/device_wizard';
import {FlashDialog} from '../../features/device_detail/components/flash_dialog/flash_dialog';
import {LogcatLinkDialog} from '../../features/device_detail/components/logcat_link_dialog/logcat_link_dialog';
import {QuarantineDialog} from '../../features/device_detail/components/quarantine_dialog/quarantine_dialog';
import {ScreenshotDialog} from '../../features/device_detail/components/screenshot_dialog/screenshot_dialog';
import {AccessDeniedContent} from '../components/access_denied_content/access_denied_content';
import {ActionErrorContent} from '../components/action_error_content/action_error_content';
import {ConfirmDialog} from '../components/confirm_dialog/confirm_dialog';
import {
  ReinitializeDevicesDialog,
  ReinitializeDevicesDialogData,
  ReinitializeDevicesDialogResult,
} from '../components/reinitialize_devices_dialog/reinitialize_devices_dialog';
import {SnackBar} from '../components/snackbar/snackbar';
import {DeviceActionService} from './device_action_service';
import {SnackBarService} from './snackbar_service';

describe('DeviceActionService', () => {
  let service: DeviceActionService;
  let deviceServiceSpy: jasmine.SpyObj<DeviceService>;
  let dialogSpy: jasmine.SpyObj<MatDialog>;
  let snackBarSpy: jasmine.SpyObj<SnackBarService>;
  let featureEnablementSpy: jasmine.SpyObj<FeatureEnablementService>;
  let mockSnackBarRef: jasmine.SpyObj<MatSnackBarRef<SnackBar>>;

  beforeEach(() => {
    deviceServiceSpy = jasmine.createSpyObj('DeviceService', [
      'takeScreenshot',
      'getLogcat',
      'unquarantineDevice',
      'getDeviceHeaderInfo',
      'prepareDevice',
    ]);
    dialogSpy = jasmine.createSpyObj('MatDialog', ['open']);
    snackBarSpy = jasmine.createSpyObj('SnackBarService', [
      'showInfo',
      'showSuccess',
      'showError',
      'showInProgress',
    ]);
    featureEnablementSpy = jasmine.createSpyObj('FeatureEnablementService', [
      'isDeviceDimensionsConfigEnabled',
    ]);
    featureEnablementSpy.isDeviceDimensionsConfigEnabled.and.returnValue(false);
    mockSnackBarRef = jasmine.createSpyObj('MatSnackBarRef', ['dismiss']);
    snackBarSpy.showInProgress.and.returnValue(mockSnackBarRef);

    TestBed.configureTestingModule({
      providers: [
        DeviceActionService,
        {provide: DEVICE_SERVICE, useValue: deviceServiceSpy},
        {provide: MatDialog, useValue: dialogSpy},
        {provide: SnackBarService, useValue: snackBarSpy},
        {provide: FeatureEnablementService, useValue: featureEnablementSpy},
      ],
    });

    service = TestBed.inject(DeviceActionService);
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('should call takeScreenshot, open ScreenshotDialog and show success snackbar on success', () => {
    const mockResponse = {
      screenshotUrl: 'http://screenshot-url',
      capturedAt: '123456',
    };
    deviceServiceSpy.takeScreenshot.and.returnValue(of(mockResponse));

    service.takeScreenshot('device-1', 'test-host').subscribe();

    expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
      'Taking screenshot...',
    );
    expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
    expect(deviceServiceSpy.takeScreenshot).toHaveBeenCalledWith(
      'device-1',
      'test-host',
    );
    expect(snackBarSpy.showSuccess).toHaveBeenCalledWith(
      'Screenshot taken successfully.',
    );
    expect(dialogSpy.open).toHaveBeenCalledWith(
      ScreenshotDialog,
      jasmine.objectContaining({
        data: {
          deviceId: 'device-1',
          screenshotUrl: 'http://screenshot-url',
          capturedAt: '123456',
        },
      }),
    );
  });

  it('should show error snackbar when takeScreenshot fails', () => {
    deviceServiceSpy.takeScreenshot.and.returnValue(
      throwError(() => new Error('Screenshot error')),
    );

    service.takeScreenshot('device-1', 'test-host').subscribe({
      error: (err) => {
        expect(err.message).toBe('Screenshot error');
      },
    });

    expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
      'Taking screenshot...',
    );
    expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
    expect(snackBarSpy.showError).toHaveBeenCalledWith(
      'Failed to take screenshot.',
    );
  });

  it('should fetch logcat, open in new tab and show success snackbar', () => {
    const mockResponse = {
      logUrl: 'http://mock-log-url',
      capturedAt: '123456',
    };
    deviceServiceSpy.getLogcat.and.returnValue(of(mockResponse));
    spyOn(window, 'open');

    service.getLogcat('device-1', 'test-host').subscribe();

    expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
      'Getting logcat...',
    );
    expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
    expect(deviceServiceSpy.getLogcat).toHaveBeenCalledWith(
      'device-1',
      'test-host',
    );
    expect(snackBarSpy.showSuccess).toHaveBeenCalledWith(
      'Logcat retrieved successfully. And opened in a new browser tab.',
    );
    expect(window.open).toHaveBeenCalled();
    const openArgs = (window.open as jasmine.Spy).calls.mostRecent().args;
    expect(openArgs[0]).toBe('http://mock-log-url');
    expect(openArgs[1]).toBe('_blank');

    expect(dialogSpy.open).toHaveBeenCalledWith(
      LogcatLinkDialog,
      jasmine.objectContaining({
        data: {
          logUrl: 'http://mock-log-url',
        },
      }),
    );
  });

  it('should show error snackbar when getLogcat fails', () => {
    deviceServiceSpy.getLogcat.and.returnValue(
      throwError(() => new Error('Logcat error')),
    );

    service.getLogcat('device-1', 'test-host').subscribe({
      error: (err) => {
        expect(err.message).toBe('Logcat error');
      },
    });

    expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
      'Getting logcat...',
    );
    expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
    expect(snackBarSpy.showError).toHaveBeenCalledWith('Failed to get logcat.');
  });

  it('should open FlashDialog with parameters', () => {
    service.flashDevice('device-1', 'host-1', {
      deviceType: 'Pixel',
      requiredDimensions: 'dim-1',
    });

    expect(dialogSpy.open).toHaveBeenCalledWith(
      FlashDialog,
      jasmine.objectContaining({
        data: {
          deviceId: 'device-1',
          hostName: 'host-1',
          deviceType: 'Pixel',
          requiredDimensions: 'dim-1',
        },
      }),
    );
  });

  it('should quarantine device by opening QuarantineDialog when not quarantined', () => {
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of(true));
    dialogSpy.open.and.returnValue(mockDialogRef);

    service
      .quarantineDevice('device-1', {
        quarantineInfo: {isQuarantined: false},
        hostName: 'test-host',
      })
      .subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      QuarantineDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          deviceId: 'device-1',
          isUpdate: false,
        }),
      }),
    );
  });

  it('should prepare device on confirm', () => {
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of('primary'));
    dialogSpy.open.and.returnValue(mockDialogRef);

    deviceServiceSpy.prepareDevice.and.returnValue(of(undefined));

    service.prepareDevice('device-1', 'test-host').subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          title: 'Prepare Device device-1?',
        }),
      }),
    );
    expect(deviceServiceSpy.prepareDevice).toHaveBeenCalledWith(
      'device-1',
      'test-host',
    );
    expect(snackBarSpy.showSuccess).toHaveBeenCalled();
  });

  it('should unquarantine device on confirm when already quarantined', () => {
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of('primary'));
    dialogSpy.open.and.returnValue(mockDialogRef);

    deviceServiceSpy.unquarantineDevice.and.returnValue(of(undefined));

    service
      .quarantineDevice('device-1', {
        quarantineInfo: {isQuarantined: true},
        hostName: 'test-host',
      })
      .subscribe();

    expect(dialogSpy.open).toHaveBeenCalledWith(
      ConfirmDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          title: 'Unquarantine Device device-1?',
        }),
      }),
    );
    expect(deviceServiceSpy.unquarantineDevice).toHaveBeenCalledWith(
      'device-1',
      'test-host',
    );
    expect(snackBarSpy.showSuccess).toHaveBeenCalled();
  });

  it('should show error snackbar when unquarantine fails', () => {
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of('primary'));
    dialogSpy.open.and.returnValue(mockDialogRef);

    deviceServiceSpy.unquarantineDevice.and.returnValue(
      throwError(() => new Error('Unquarantine failed')),
    );

    service
      .quarantineDevice('device-1', {
        quarantineInfo: {isQuarantined: true},
        hostName: 'test-host',
      })
      .subscribe({
        error: (err) => {
          expect(err.message).toBe('Unquarantine failed');
        },
      });

    expect(snackBarSpy.showError).toHaveBeenCalledWith(
      'Failed to unquarantine device.',
    );
  });

  it('should check status, and unquarantine device when retrieved status is quarantined', () => {
    const mockHeader = {quarantine: {isQuarantined: true}};
    deviceServiceSpy.getDeviceHeaderInfo.and.returnValue(
      of(mockHeader as unknown as DeviceHeaderInfo),
    );

    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of('primary'));
    dialogSpy.open.and.returnValue(mockDialogRef);

    deviceServiceSpy.unquarantineDevice.and.returnValue(of(undefined));

    service.quarantineDevice('device-1', {hostName: 'test-host'}).subscribe();

    expect(deviceServiceSpy.getDeviceHeaderInfo).toHaveBeenCalledWith(
      'device-1',
      'test-host',
    );
    expect(deviceServiceSpy.unquarantineDevice).toHaveBeenCalledWith(
      'device-1',
      'test-host',
    );
  });

  it('should show error snackbar when fetching status fails', () => {
    deviceServiceSpy.getDeviceHeaderInfo.and.returnValue(
      throwError(() => new Error('Status fetch failed')),
    );

    service.quarantineDevice('device-1', {hostName: 'test-host'}).subscribe({
      error: (err) => {
        expect(err.message).toBe('Status fetch failed');
      },
    });

    expect(snackBarSpy.showError).toHaveBeenCalledWith(
      'Failed to fetch device quarantine status.',
    );
  });

  it('should open QuarantineDialog with update options', () => {
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    dialogSpy.open.and.returnValue(mockDialogRef);

    service.changeQuarantine('device-1', 'test-host', 'expiry-time');

    expect(dialogSpy.open).toHaveBeenCalledWith(
      QuarantineDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          deviceId: 'device-1',
          isUpdate: true,
          currentExpiry: 'expiry-time',
          hostName: 'test-host',
        }),
      }),
    );
  });

  it('should open FlashDialog with default empty strings when parameters are omitted', () => {
    service.flashDevice('device-1', 'host-1');

    expect(dialogSpy.open).toHaveBeenCalledWith(
      FlashDialog,
      jasmine.objectContaining({
        data: {
          deviceId: 'device-1',
          hostName: 'host-1',
          deviceType: '',
          requiredDimensions: '',
        },
      }),
    );
  });

  it('should check status, and open QuarantineDialog when retrieved status is not quarantined', () => {
    const mockHeader = {}; // missing quarantine!
    deviceServiceSpy.getDeviceHeaderInfo.and.returnValue(
      of(mockHeader as unknown as DeviceHeaderInfo),
    );

    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    mockDialogRef.afterClosed.and.returnValue(of(true));
    dialogSpy.open.and.returnValue(mockDialogRef);

    service.quarantineDevice('device-1', {hostName: 'test-host'}).subscribe();

    expect(deviceServiceSpy.getDeviceHeaderInfo).toHaveBeenCalledWith(
      'device-1',
      'test-host',
    );
    expect(dialogSpy.open).toHaveBeenCalledWith(
      QuarantineDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          deviceId: 'device-1',
          isUpdate: false,
        }),
      }),
    );
  });

  it('should open QuarantineDialog with empty currentExpiry when expiry is omitted in changeQuarantine', () => {
    const mockDialogRef = jasmine.createSpyObj('MatDialogRef', ['afterClosed']);
    dialogSpy.open.and.returnValue(mockDialogRef);

    service.changeQuarantine('device-1', 'test-host');

    expect(dialogSpy.open).toHaveBeenCalledWith(
      QuarantineDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          deviceId: 'device-1',
          isUpdate: true,
          currentExpiry: '',
        }),
      }),
    );
  });

  describe('takeScreenshot error handling', () => {
    it('should open AccessDeniedContent when status is 403 (PERMISSION_DENIED)', () => {
      const errorResponse = new HttpErrorResponse({
        status: 403,
        statusText: 'Forbidden',
        error: {code: 7, message: 'Lacks permission'},
      });
      deviceServiceSpy.takeScreenshot.and.returnValue(
        throwError(() => errorResponse),
      );

      service.takeScreenshot('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
        'Taking screenshot...',
      );
      expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
      expect(dialogSpy.open).toHaveBeenCalledWith(
        ConfirmDialog,
        jasmine.objectContaining({
          data: jasmine.objectContaining({
            title: 'Access Denied',
            contentComponent: AccessDeniedContent,
            contentComponentInputs: {
              devices: [{id: 'device-1'}],
              action: 'take screenshot of',
            },
          }),
        }),
      );
    });

    it('should open warning ConfirmDialog when status is 501 (UNIMPLEMENTED)', () => {
      const errorResponse = new HttpErrorResponse({
        status: 501,
        statusText: 'Not Implemented',
        error: {
          error: {
            code: 501,
            message:
              'Taking screenshots on iOS 17+ devices is not supported on this lab host yet.',
          },
        },
      });
      deviceServiceSpy.takeScreenshot.and.returnValue(
        throwError(() => errorResponse),
      );

      service.takeScreenshot('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
        'Taking screenshot...',
      );
      expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
      expect(snackBarSpy.showError).not.toHaveBeenCalled();
      expect(dialogSpy.open).toHaveBeenCalledWith(
        ConfirmDialog,
        jasmine.objectContaining({
          data: {
            title: 'Action Not Supported',
            content:
              'Taking screenshots on iOS 17+ devices is not supported on this lab host yet.',
            type: 'warning',
            primaryButtonLabel: 'Close',
          },
        }),
      );
    });

    it('should fall back to action message when 501 error has no message', () => {
      deviceServiceSpy.takeScreenshot.and.returnValue(
        throwError(() => ({status: 501})),
      );

      service.takeScreenshot('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(dialogSpy.open).toHaveBeenCalledWith(
        ConfirmDialog,
        jasmine.objectContaining({
          data: {
            title: 'Action Not Supported',
            content: 'Failed to take screenshot.',
            type: 'warning',
            primaryButtonLabel: 'Close',
          },
        }),
      );
    });

    it('should open ActionErrorContent when error status is non-403 (e.g. 404)', () => {
      const errorResponse = new HttpErrorResponse({
        status: 404,
        statusText: 'Not Found',
        error: {code: 5, message: 'Device not found'},
      });
      deviceServiceSpy.takeScreenshot.and.returnValue(
        throwError(() => errorResponse),
      );

      service.takeScreenshot('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
        'Taking screenshot...',
      );
      expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
      expect(dialogSpy.open).toHaveBeenCalledWith(
        ActionErrorContent,
        jasmine.objectContaining({
          data: jasmine.objectContaining({
            errorMessage: 'Device not found',
          }),
        }),
      );
    });

    it('should open ActionErrorContent when RPC fails', () => {
      const error = new Error('RPC Failure');
      error.stack = 'mock stack trace';
      deviceServiceSpy.takeScreenshot.and.returnValue(throwError(() => error));

      service.takeScreenshot('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
        'Taking screenshot...',
      );
      expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
      expect(dialogSpy.open).toHaveBeenCalledWith(
        ActionErrorContent,
        jasmine.objectContaining({
          data: {
            errorMessage: 'RPC Failure',
            errorDetails: 'mock stack trace',
            errorTitle: 'Failed to take screenshot',
          },
        }),
      );
    });
  });

  describe('getLogcat error handling', () => {
    it('should open AccessDeniedContent when status is 403 (PERMISSION_DENIED)', () => {
      const errorResponse = new HttpErrorResponse({
        status: 403,
        statusText: 'Forbidden',
        error: {code: 7, message: 'Lacks permission'},
      });
      deviceServiceSpy.getLogcat.and.returnValue(
        throwError(() => errorResponse),
      );

      service.getLogcat('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
        'Getting logcat...',
      );
      expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
      expect(dialogSpy.open).toHaveBeenCalledWith(
        ConfirmDialog,
        jasmine.objectContaining({
          data: jasmine.objectContaining({
            title: 'Access Denied',
            contentComponent: AccessDeniedContent,
            contentComponentInputs: {
              devices: [{id: 'device-1'}],
              action: 'get logcat of',
            },
          }),
        }),
      );
    });

    it('should open ActionErrorContent when error status is non-403 (e.g. 404)', () => {
      const errorResponse = new HttpErrorResponse({
        status: 404,
        statusText: 'Not Found',
        error: {code: 5, message: 'Device not found'},
      });
      deviceServiceSpy.getLogcat.and.returnValue(
        throwError(() => errorResponse),
      );

      service.getLogcat('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
        'Getting logcat...',
      );
      expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
      expect(dialogSpy.open).toHaveBeenCalledWith(
        ActionErrorContent,
        jasmine.objectContaining({
          data: jasmine.objectContaining({
            errorMessage: 'Device not found',
          }),
        }),
      );
    });

    it('should open ActionErrorContent when RPC fails', () => {
      const error = new Error('RPC Failure');
      error.stack = 'mock stack trace';
      deviceServiceSpy.getLogcat.and.returnValue(throwError(() => error));

      service.getLogcat('device-1', 'test-host').subscribe({
        error: () => {},
      });

      expect(snackBarSpy.showInProgress).toHaveBeenCalledWith(
        'Getting logcat...',
      );
      expect(mockSnackBarRef.dismiss).toHaveBeenCalled();
      expect(dialogSpy.open).toHaveBeenCalledWith(
        ActionErrorContent,
        jasmine.objectContaining({
          data: {
            errorMessage: 'RPC Failure',
            errorDetails: 'mock stack trace',
            errorTitle: 'Failed to get logcat',
          },
        }),
      );
    });
  });

  describe('configureDevice', () => {
    it('does not open a follow-up dialog when DeviceConfig closes without a result', () => {
      const configDialogRef = jasmine.createSpyObj('MatDialogRef', [
        'afterClosed',
      ]);
      configDialogRef.afterClosed.and.returnValue(of(undefined));
      dialogSpy.open.and.returnValue(configDialogRef);
      const onSuccess = jasmine.createSpy('onSuccess');

      service.configureDevice(
        'device-1',
        'test-host',
        '1.2.3.4',
        'default',
        onSuccess,
      );

      expect(dialogSpy.open).toHaveBeenCalledTimes(1);
      expect(dialogSpy.open).toHaveBeenCalledWith(
        DeviceConfig,
        jasmine.objectContaining({
          data: {
            deviceId: 'device-1',
            hostName: 'test-host',
            hostIp: '1.2.3.4',
            universe: 'default',
            onSuccess,
          },
        }),
      );
    });

    it('opens DeviceWizard with onSuccess when DeviceConfig returns new in internal env', () => {
      const configDialogRef = jasmine.createSpyObj('MatDialogRef', [
        'afterClosed',
      ]);
      configDialogRef.afterClosed.and.returnValue(
        of({
          action: 'new',
          deviceId: 'device-1',
          config: null,
          universe: 'default',
        }),
      );
      dialogSpy.open.and.returnValue(configDialogRef);
      const onSuccess = jasmine.createSpy('onSuccess');

      service.configureDevice(
        'device-1',
        'test-host',
        '1.2.3.4',
        'default',
        onSuccess,
      );

      expect(dialogSpy.open).toHaveBeenCalledWith(
        DeviceWizard,
        jasmine.objectContaining({
          data: {
            source: 'new',
            deviceId: 'device-1',
            config: null,
            hostName: 'test-host',
            universe: 'default',
            onSuccess,
          },
        }),
      );
    });

    it('opens DeviceWizard with onSuccess when DeviceConfig returns copy', () => {
      const configDialogRef = jasmine.createSpyObj('MatDialogRef', [
        'afterClosed',
      ]);
      configDialogRef.afterClosed.and.returnValue(
        of({
          action: 'copy',
          deviceId: 'device-1',
          config: null,
          universe: 'default',
        }),
      );
      dialogSpy.open.and.returnValue(configDialogRef);
      const onSuccess = jasmine.createSpy('onSuccess');

      service.configureDevice(
        'device-1',
        'test-host',
        '1.2.3.4',
        'default',
        onSuccess,
      );

      expect(dialogSpy.open).toHaveBeenCalledWith(
        DeviceWizard,
        jasmine.objectContaining({
          data: {
            source: 'copy',
            deviceId: 'device-1',
            config: null,
            hostName: 'test-host',
            universe: 'default',
            onSuccess,
          },
        }),
      );
    });

    describe('when only the dimensions of a device are configured', () => {
      let dimensionsDialogRef: jasmine.SpyObj<MatDialogRef<unknown>>;
      let dimensionsResult: Subject<string | undefined>;
      let onSuccess: jasmine.Spy;

      beforeEach(() => {
        featureEnablementSpy.isDeviceDimensionsConfigEnabled.and.returnValue(
          true,
        );
        dimensionsResult = new Subject<string | undefined>();
        dimensionsDialogRef = jasmine.createSpyObj('MatDialogRef', [
          'afterClosed',
        ]);
        dimensionsDialogRef.afterClosed.and.returnValue(dimensionsResult);
        dialogSpy.open.and.returnValue(dimensionsDialogRef);
        onSuccess = jasmine.createSpy('onSuccess');

        service.configureDevice(
          'device-1',
          'test-host',
          '1.2.3.4',
          'default',
          onSuccess,
        );
      });

      it('opens the dialog that edits the dimensions of the device', () => {
        expect(dialogSpy.open).toHaveBeenCalledOnceWith(
          DeviceDimensionsDialog,
          {
            data: {deviceId: 'device-1', hostName: 'test-host'},
            autoFocus: false,
          },
        );
      });

      it('tells that the configuration is saved and runs onSuccess', () => {
        dimensionsResult.next('saved');

        expect(snackBarSpy.showSuccess).toHaveBeenCalledOnceWith(
          'Saved dimensions for device-1.',
        );
        expect(onSuccess).toHaveBeenCalledTimes(1);
      });

      it('does nothing when the dialog closes without saving', () => {
        dimensionsResult.next(undefined);

        expect(snackBarSpy.showSuccess).not.toHaveBeenCalled();
        expect(onSuccess).not.toHaveBeenCalled();
      });
    });

    it('forwards onSuccess through resetConfiguration to DeviceWizard', () => {
      const configDialogRef = jasmine.createSpyObj('MatDialogRef', [
        'afterClosed',
      ]);
      configDialogRef.afterClosed.and.returnValue(
        of({action: 'reset', deviceId: 'device-1', universe: 'default'}),
      );
      const emptyDialogRef = jasmine.createSpyObj('MatDialogRef', [
        'afterClosed',
      ]);
      emptyDialogRef.afterClosed.and.returnValue(
        of({
          action: 'copy',
          deviceId: 'device-1',
          config: null,
          universe: 'default',
        }),
      );
      dialogSpy.open.and.returnValues(
        configDialogRef,
        emptyDialogRef,
        jasmine.createSpyObj('MatDialogRef', ['afterClosed']),
      );
      const onSuccess = jasmine.createSpy('onSuccess');

      service.configureDevice(
        'device-1',
        'test-host',
        '1.2.3.4',
        'default',
        onSuccess,
      );

      expect(dialogSpy.open).toHaveBeenCalledWith(
        DeviceEmpty,
        jasmine.objectContaining({
          data: jasmine.objectContaining({
            deviceId: 'device-1',
            hostName: 'test-host',
            hostIp: '1.2.3.4',
            universe: 'default',
          }),
        }),
      );
      expect(dialogSpy.open).toHaveBeenCalledWith(
        DeviceWizard,
        jasmine.objectContaining({
          data: {
            source: 'copy',
            deviceId: 'device-1',
            config: null,
            hostName: 'test-host',
            universe: 'default',
            onSuccess,
          },
        }),
      );
    });
  });

  describe('reinitializeDevices', () => {
    const dialogData: ReinitializeDevicesDialogData = {
      hostName: 'test-host',
      devices: [{id: 'device-1', factoryResetOnInitialize: false}],
    };

    it('opens ReinitializeDevicesDialog and calls onSuccess when it closes with reload', () => {
      const dialogResult = new Subject<ReinitializeDevicesDialogResult>();
      const reinitializeDialogRef = jasmine.createSpyObj<
        MatDialogRef<ReinitializeDevicesDialog, ReinitializeDevicesDialogResult>
      >('MatDialogRef', ['afterClosed']);
      reinitializeDialogRef.afterClosed.and.returnValue(dialogResult);
      dialogSpy.open.and.returnValue(reinitializeDialogRef);
      const onSuccess = jasmine.createSpy('onSuccess');

      service.reinitializeDevices(dialogData, onSuccess);

      expect(dialogSpy.open).toHaveBeenCalledOnceWith(
        ReinitializeDevicesDialog,
        {
          data: dialogData,
          autoFocus: false,
        },
      );
      expect(onSuccess).not.toHaveBeenCalled();

      dialogResult.next('reload');
      dialogResult.complete();

      expect(onSuccess).toHaveBeenCalledTimes(1);
    });

    it('does not call onSuccess when ReinitializeDevicesDialog closes without reload', () => {
      const reinitializeDialogRef = jasmine.createSpyObj<
        MatDialogRef<ReinitializeDevicesDialog, ReinitializeDevicesDialogResult>
      >('MatDialogRef', ['afterClosed']);
      reinitializeDialogRef.afterClosed.and.returnValue(of(undefined));
      dialogSpy.open.and.returnValue(reinitializeDialogRef);
      const onSuccess = jasmine.createSpy('onSuccess');

      service.reinitializeDevices(dialogData, onSuccess);

      expect(onSuccess).not.toHaveBeenCalled();
    });
  });
});
