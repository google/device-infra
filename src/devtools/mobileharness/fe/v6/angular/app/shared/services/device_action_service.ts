import {Injectable, inject} from '@angular/core';
import {MatDialog} from '@angular/material/dialog';
import {Observable, throwError} from 'rxjs';
import {
  catchError,
  filter,
  finalize,
  switchMap,
  take,
  tap,
} from 'rxjs/operators';

import {
  GetLogcatResponse,
  QuarantineDialogData,
  ScreenshotDialogData,
  TakeScreenshotResponse,
} from '../../core/models/device_action';
import {DeviceConfig as DeviceConfigModel} from '../../core/models/device_config_models';
import {DEVICE_SERVICE} from '../../core/services/device/device_service';
import {FeatureEnablementService} from '../../core/services/feature_enablement_service';
import {DeviceConfig} from '../../features/device_detail/components/device_config/device_config';
import {DeviceDimensionsDialog} from '../../features/device_detail/components/device_config/device_dimensions_dialog/device_dimensions_dialog';
import {
  DeviceDimensionsDialogData,
  DeviceDimensionsDialogResult,
} from '../../features/device_detail/components/device_config/device_dimensions_dialog/device_dimensions_dialog_utils';
import {DeviceEmpty} from '../../features/device_detail/components/device_config/device_empty/device_empty';
import {
  DeviceWizard,
  type DeviceWizardDialogData,
} from '../../features/device_detail/components/device_config/device_wizard/device_wizard';
import {FlashDialog} from '../../features/device_detail/components/flash_dialog/flash_dialog';
import {LogcatLinkDialog} from '../../features/device_detail/components/logcat_link_dialog/logcat_link_dialog';
import {QuarantineDialog} from '../../features/device_detail/components/quarantine_dialog/quarantine_dialog';
import {ScreenshotDialog} from '../../features/device_detail/components/screenshot_dialog/screenshot_dialog';
import {AccessDeniedContent} from '../components/access_denied_content/access_denied_content';
import {ActionErrorContent} from '../components/action_error_content/action_error_content';
import {ConfirmDialog} from '../components/confirm_dialog/confirm_dialog';
import {
  ReinitializeDevicesDialog,
  type ReinitializeDevicesDialogData,
  type ReinitializeDevicesDialogResult,
} from '../components/reinitialize_devices_dialog/reinitialize_devices_dialog';
import {formatErrorDetails, getErrorMessage} from '../utils/error_utils';
import {openInNewTab} from '../utils/safe_dom';
import {SnackBarService} from './snackbar_service';

/**
 * Service to encapsulate shared UI action orchestration for devices (Screenshot, Logcat, Flash, Quarantine).
 * Resourced and shared between DeviceActionBar and HostOverview.
 */
@Injectable({providedIn: 'root'})
export class DeviceActionService {
  private readonly deviceService = inject(DEVICE_SERVICE);
  private readonly dialog = inject(MatDialog);
  private readonly snackBar = inject(SnackBarService);
  private readonly featureEnablementService = inject(FeatureEnablementService);

  /**
   * Takes a screenshot of the device.
   * Shows a snackbar in progress, calls the device service, opens a dialog with the result, and handles errors.
   * @param deviceId The ID of the device.
   * @param hostName The name of the host.
   * @return An Observable of type TakeScreenshotResponse.
   */
  takeScreenshot(
    deviceId: string,
    hostName: string,
  ): Observable<TakeScreenshotResponse> {
    const snackBarRef = this.snackBar.showInProgress('Taking screenshot...');
    return this.deviceService.takeScreenshot(deviceId, hostName).pipe(
      tap((response) => {
        this.snackBar.showSuccess('Screenshot taken successfully.');
        this.dialog.open(ScreenshotDialog, {
          data: {
            deviceId,
            screenshotUrl: response.screenshotUrl,
            capturedAt: response.capturedAt,
          } as ScreenshotDialogData,
        });
      }),
      catchError((err) =>
        this.handleActionError(
          err,
          deviceId,
          'take screenshot of',
          'Failed to take screenshot',
        ),
      ),
      finalize(() => {
        snackBarRef.dismiss();
      }),
    );
  }

  /**
   * Gets the logcat of the device.
   * Shows a snackbar in progress, calls the device service, opens the log URL in a new tab, and handles errors.
   * @param deviceId The ID of the device.
   * @param hostName The name of the host.
   * @return An Observable of type GetLogcatResponse.
   */
  getLogcat(deviceId: string, hostName: string): Observable<GetLogcatResponse> {
    const snackBarRef = this.snackBar.showInProgress('Getting logcat...');
    return this.deviceService.getLogcat(deviceId, hostName).pipe(
      tap((response) => {
        this.snackBar.showSuccess(
          'Logcat retrieved successfully. And opened in a new browser tab.',
        );
        openInNewTab(response.logUrl);

        // Use dedicated LogcatLinkDialog to show the link prominently and bypass popup blockers.
        this.dialog.open(LogcatLinkDialog, {
          data: {
            logUrl: response.logUrl,
          },
        });
      }),
      catchError((err) =>
        this.handleActionError(
          err,
          deviceId,
          'get logcat of',
          'Failed to get logcat',
        ),
      ),
      finalize(() => {
        snackBarRef.dismiss();
      }),
    );
  }

  flashDevice(
    deviceId: string,
    hostName: string,
    params?: {deviceType?: string; requiredDimensions?: string},
  ): void {
    this.dialog.open(FlashDialog, {
      data: {
        deviceId,
        hostName,
        deviceType: params?.deviceType || '',
        requiredDimensions: params?.requiredDimensions || '',
      },
    });
  }

  /**
   * Quarantines or unquarantines the device.
   * Checks the quarantine status if not provided, and shows either an unquarantine confirmation dialog or a quarantine dialog.
   * @param deviceId The ID of the device.
   * @param options The options for quarantine, including quarantine info and host name.
   * @return An Observable that completes when the action is confirmed or cancelled.
   */
  quarantineDevice(
    deviceId: string,
    options: {
      quarantineInfo?: {isQuarantined: boolean; expiry?: string};
      hostName: string;
    },
  ): Observable<unknown> {
    const handleQuarantineFlow$ = (
      isQuarantined: boolean,
    ): Observable<unknown> => {
      if (isQuarantined) {
        const unquarantineDialogRef = this.dialog.open(ConfirmDialog, {
          data: {
            title: `Unquarantine Device ${deviceId}?`,
            content:
              'This action will make the device available for test allocation immediately.',
            type: 'info',
            primaryButtonLabel: 'Unquarantine',
            secondaryButtonLabel: 'Cancel',
          },
        });
        return unquarantineDialogRef.afterClosed().pipe(
          filter((result) => result === 'primary'),
          tap(() => {
            this.snackBar.showInfo('Unquarantining device...');
          }),
          switchMap(() =>
            this.deviceService.unquarantineDevice(deviceId, options.hostName),
          ),
          tap(() => {
            this.snackBar.showSuccess(
              'Device unquarantined successfully.\nIt may take a few minutes to take effect at the UI side.',
            );
          }),
          catchError((err) => {
            this.snackBar.showError('Failed to unquarantine device.');
            console.error(err);
            return throwError(() => err);
          }),
        );
      } else {
        const dialogRef = this.dialog.open(QuarantineDialog, {
          data: {
            deviceId,
            isUpdate: false,
            title: `Quarantine Device - ${deviceId}`,
            description: `Quarantining device <strong>${deviceId}</strong> will make it <strong>unavailable</strong> for new test allocations for the specified duration.
               <ul class="list-disc list-inside text-xs text-gray-600 mt-2 space-y-1">
                   <li>If a test is currently running, quarantine will take effect after it finishes.</li>
                   <li>The device will be automatically unquarantined when the duration expires.</li>
                   <li>You can manually unquarantine or change the duration at any time after the device is quarantined.</li>
               </ul>`,
            confirmText: 'Quarantine',
            hostName: options.hostName,
          } as QuarantineDialogData,
        });
        return dialogRef.afterClosed();
      }
    };

    if (options.quarantineInfo) {
      return handleQuarantineFlow$(options.quarantineInfo.isQuarantined);
    } else {
      this.snackBar.showInfo('Checking device quarantine status...');
      return this.deviceService
        .getDeviceHeaderInfo(deviceId, options.hostName)
        .pipe(
          switchMap((headerInfo) => {
            const isQuarantined = headerInfo.quarantine?.isQuarantined ?? false;
            return handleQuarantineFlow$(isQuarantined);
          }),
          catchError((err) => {
            this.snackBar.showError(
              'Failed to fetch device quarantine status.',
            );
            console.error(err);
            return throwError(() => err);
          }),
        );
    }
  }

  /**
   * Updates the quarantine duration of the device.
   * Opens a quarantine dialog in update mode.
   * @param deviceId The ID of the device.
   * @param hostName The name of the host.
   * @param expiry The current expiry time (optional).
   * @return An Observable that completes when the dialog is closed.
   */
  changeQuarantine(
    deviceId: string,
    hostName: string,
    expiry?: string,
  ): Observable<unknown> {
    const dialogRef = this.dialog.open(QuarantineDialog, {
      data: {
        deviceId,
        isUpdate: true,
        currentExpiry: expiry || '',
        title: `Update Quarantine Duration - ${deviceId}`,
        description: `Please specify a new duration for how long <strong>${deviceId}</strong> should remain quarantined, starting from now.`,
        confirmText: 'Update',
        hostName,
      } as QuarantineDialogData,
    });
    return dialogRef.afterClosed();
  }

  configureDevice(
    deviceId: string,
    hostName: string,
    hostIp: string,
    universe?: string,
    onSuccess?: () => void,
  ): void {
    // ATS configures only the dimensions of a device.
    if (this.featureEnablementService.isDeviceDimensionsConfigEnabled()) {
      this.configureDeviceDimensions(deviceId, hostName, onSuccess);
      return;
    }

    const dialogRef = this.dialog.open(DeviceConfig, {
      data: {deviceId, hostName, hostIp, universe, onSuccess},
      autoFocus: false,
    });

    dialogRef
      .afterClosed()
      .pipe(take(1))
      .subscribe((result) => {
        if (!result) {
          return;
        }

        if (result.action === 'reset') {
          this.resetConfiguration(
            result.deviceId,
            hostName,
            hostIp,
            result.universe,
            onSuccess,
          );
          return;
        }

        this.createOrCopyConfiguration(
          result.action,
          result.deviceId,
          result.config,
          hostName,
          result.universe,
          onSuccess,
        );
      });
  }

  /**
   * Opens the Device configuration dialog that edits the dimensions of the
   * device. `onSuccess` runs once they are saved.
   */
  private configureDeviceDimensions(
    deviceId: string,
    hostName: string,
    onSuccess?: () => void,
  ): void {
    this.dialog
      .open<
        DeviceDimensionsDialog,
        DeviceDimensionsDialogData,
        DeviceDimensionsDialogResult
      >(DeviceDimensionsDialog, {
        data: {deviceId, hostName},
        autoFocus: false,
      })
      .afterClosed()
      .subscribe((result) => {
        if (result === 'saved') {
          this.snackBar.showSuccess(`Saved dimensions for ${deviceId}.`);
          onSuccess?.();
        }
      });
  }

  private resetConfiguration(
    deviceId: string,
    hostName: string,
    hostIp: string,
    universe?: string,
    onSuccess?: () => void,
  ) {
    this.dialog
      .open(DeviceEmpty, {
        data: {
          deviceId,
          hostName,
          hostIp,
          universe,
          title:
            'You are about to clear the existing configuration for this device. Your current settings will be discarded. Please choose how you want to proceed.',
        },
        autoFocus: false,
      })
      .afterClosed()
      .pipe(take(1))
      .subscribe((result) => {
        if (!result) {
          return;
        }

        this.createOrCopyConfiguration(
          result.action,
          result.deviceId,
          result.config,
          hostName,
          result.universe,
          onSuccess,
        );
      });
  }

  private createOrCopyConfiguration(
    action: string,
    deviceId: string,
    config: DeviceConfigModel | null,
    hostName: string,
    universe?: string,
    onSuccess?: () => void,
  ) {
    if (action === 'new' || action === 'copy') {
      this.openDeviceWizard(
        action,
        deviceId,
        config,
        hostName,
        universe,
        onSuccess,
      );
    }
  }

  /**
   * Opens the device wizard dialog.
   * @param action The action type (e.g., 'new', 'copy').
   * @param deviceId The ID of the device.
   * @param config The device configuration model or null.
   * @param hostName The name of the host.
   * @param universe The universe (optional).
   * @param onSuccess Callback invoked after configuration is saved (optional).
   */
  private openDeviceWizard(
    action: string,
    deviceId: string,
    config: DeviceConfigModel | null,
    hostName: string,
    universe?: string,
    onSuccess?: () => void,
  ) {
    this.dialog.open<DeviceWizard, DeviceWizardDialogData>(DeviceWizard, {
      data: {source: action, deviceId, config, hostName, universe, onSuccess},
      autoFocus: false,
    });
  }

  /**
   * Prepares the device.
   * Opens a confirmation dialog first. If confirmed, shows an in-progress snackbar,
   * calls the backend API, and updates the snackbar with success/error results.
   *
   * @param deviceId The ID of the device to prepare.
   * @param hostName The name of the host.
   * @return An Observable that completes when the prepare operation finishes.
   */
  prepareDevice(deviceId: string, hostName: string): Observable<unknown> {
    const dialogRef = this.dialog.open(ConfirmDialog, {
      data: {
        title: `Prepare Device ${deviceId}?`,
        content: 'This action will prepare the device. It may take some time.',
        type: 'info',
        primaryButtonLabel: 'Prepare',
        secondaryButtonLabel: 'Cancel',
      },
    });

    let snackBarRef: ReturnType<SnackBarService['showInProgress']> | undefined;

    return dialogRef.afterClosed().pipe(
      filter((result) => result === 'primary'),
      tap(() => {
        // show snackbar "preparing the device: xxxx" with in progress icon keep spinning
        snackBarRef = this.snackBar.showInProgress(
          `Preparing the device ${deviceId}...`,
        );
      }),
      switchMap(() => {
        return this.deviceService.prepareDevice(deviceId, hostName);
      }),
      tap(() => {
        // Device preparation runs asynchronously on the backend (often ~10
        // minutes), so notify the user that preparation is in progress rather
        // than complete; callers can still refresh via the returned observable.
        this.snackBar.showSuccess(
          `Device ${deviceId} preparation is in progress. It may take several minutes to take effect on the UI side.`,
        );
      }),
      catchError((err) =>
        this.handleActionError(
          err,
          deviceId,
          'prepare',
          'Failed to prepare device',
        ),
      ),
      finalize(() => {
        if (snackBarRef) {
          snackBarRef.dismiss();
        }
      }),
    );
  }

  /**
   * Opens the Reinitialize confirmation and progress dialog for one or more
   * ATS devices on a host. `onSuccess` runs when the dialog closes after
   * reaching the lab server (every device accepted, partial, or none accepted).
   */
  reinitializeDevices(
    data: ReinitializeDevicesDialogData,
    onSuccess?: () => void,
  ): void {
    this.dialog
      .open<
        ReinitializeDevicesDialog,
        ReinitializeDevicesDialogData,
        ReinitializeDevicesDialogResult
      >(ReinitializeDevicesDialog, {
        data,
        autoFocus: false,
      })
      .afterClosed()
      .pipe(take(1))
      .subscribe((result) => {
        if (result === 'reload') {
          onSuccess?.();
        }
      });
  }

  private handleActionError(
    err: unknown,
    deviceId: string,
    actionDesc: string,
    failedActionMsg: string,
  ): Observable<never> {
    if (isPermissionDeniedError(err)) {
      this.dialog.open(ConfirmDialog, {
        data: {
          title: 'Access Denied',
          contentComponent: AccessDeniedContent,
          contentComponentInputs: {
            devices: [{id: deviceId}],
            action: actionDesc,
          },
          type: 'error',
          primaryButtonLabel: 'Close',
        },
      });
    } else if (isUnimplementedError(err)) {
      this.dialog.open(ConfirmDialog, {
        data: {
          title: 'Action Not Supported',
          content: getErrorMessage(err, `${failedActionMsg}.`),
          type: 'warning',
          primaryButtonLabel: 'Close',
        },
      });
    } else {
      this.snackBar.showError(`${failedActionMsg}.`);
      console.error(err);
      this.dialog.open(ActionErrorContent, {
        data: {
          errorMessage: getErrorMessage(err, failedActionMsg),
          errorDetails: formatErrorDetails(err),
          errorTitle: failedActionMsg,
        },
      });
    }
    return throwError(() => err);
  }
}

function isPermissionDeniedError(err: unknown): boolean {
  return hasHttpStatus(err, 403);
}

function isUnimplementedError(err: unknown): boolean {
  return hasHttpStatus(err, 501);
}

function hasHttpStatus(err: unknown, status: number): boolean {
  if (err && typeof err === 'object') {
    const errObj = err as Record<string, unknown>;
    if (errObj['status'] === status) {
      return true;
    }
  }
  return false;
}
