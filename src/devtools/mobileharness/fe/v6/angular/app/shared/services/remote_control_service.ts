import {Injectable, Type, inject} from '@angular/core';
import {MatDialog} from '@angular/material/dialog';
import {
  CheckRemoteControlEligibilityResponse,
  DeviceProxyType,
  DeviceTarget,
  EligibilityStatus,
  RemoteControlDevicesRequest,
} from '@deviceinfra/app/core/models/host_overview';
import {HOST_SERVICE} from '@deviceinfra/app/core/services/host/host_service';
import {ConfirmDialog} from '@deviceinfra/app/shared/components/confirm_dialog/confirm_dialog';
import {SnackBarService} from '@deviceinfra/app/shared/services/snackbar_service';
import {getErrorMessage} from '@deviceinfra/app/shared/utils/error_utils';
import {openInNewTab} from '@deviceinfra/app/shared/utils/safe_dom';
import {Observable, of, throwError} from 'rxjs';
import {catchError, filter, switchMap, tap} from 'rxjs/operators';
import {AccessDeniedContent} from '../components/access_denied_content/access_denied_content';
import {RemoteControlDialog} from '../components/remote_control/dialog/remote_control_dialog';
import {ConnectionErrorContent} from '../components/remote_control/feedback/connection_error_content';
import {IncompatibleDevicesContent} from '../components/remote_control/feedback/incompatible_devices_content';
import {
  PROXY_TYPE_LABELS,
  RemoteControlDeviceInfo,
  RemoteControlDialogData,
} from '../components/remote_control/remote_control.types';

/** Service for managing remote control sessions. */
@Injectable({providedIn: 'root'})
export class RemoteControlService {
  private readonly dialog = inject(MatDialog);
  private readonly hostService = inject(HOST_SERVICE);
  private readonly snackBar = inject(SnackBarService);

  startRemoteControl(
    hostName: string,
    selectedDevices: RemoteControlDeviceInfo[],
    isSubDevice = false,
  ): Observable<unknown> {
    if (selectedDevices.length === 0) {
      this.snackBar.showError('Please select at least one device.');
      return of(undefined);
    }
    if (selectedDevices.length > 3) {
      this.snackBar.showError(
        'Can not remote control more than 3 devices at the same time.',
      );
      return of(undefined);
    }

    const targets: DeviceTarget[] = selectedDevices.map((d) => ({
      deviceId: d.id,
      subDeviceId: isSubDevice ? d.subDevices?.[0]?.id : undefined,
    }));

    return this.hostService
      .checkRemoteControlEligibility(hostName, targets)
      .pipe(
        // Handles only the eligibility request. A failure to start the session
        // is reported where the session starts, so it must not reach this.
        catchError((err: unknown) => {
          console.error(err);
          this.snackBar.showError(
            `Failed to check proxy compatibility: ${getErrorMessage(err)}`,
          );
          return throwError(() => err);
        }),
        switchMap((response) => {
          if (
            response.status !== EligibilityStatus.READY ||
            !response.sessionOptions
          ) {
            this.showIneligibilityDialog(response, selectedDevices);
            return of(undefined);
          }

          const dialogData: RemoteControlDialogData = {
            devices: selectedDevices,
            eligibilityResults: response.results,
            sessionOptions: response.sessionOptions,
            isSubDevice,
            hostName,
          };

          const dialogRef = this.dialog.open(RemoteControlDialog, {
            panelClass: 'remote-control-dialog-panel',
            width: '640px',
            maxWidth: 'calc(100vw - 32px)',
            maxHeight: '90vh',
            autoFocus: '.rc-modal-container',
            ariaLabel: 'Remote control',
            data: dialogData,
            // A click outside does not close the dialog. The dialog closes
            // itself on Escape.
            disableClose: true,
          });

          return dialogRef.afterClosed().pipe(
            filter((req): req is RemoteControlDevicesRequest => !!req),
            tap((req) => {
              const count = req.deviceConfigs.length;
              this.snackBar.showSuccess(
                count === 1
                  ? 'Starting remote control session...'
                  : `Starting remote control for ${count} devices...`,
              );
            }),
            switchMap((req) =>
              this.hostService.remoteControlDevices(hostName, req).pipe(
                tap((res) => {
                  if (!res?.sessions || res.sessions.length === 0) {
                    this.snackBar.showError(
                      'No sessions found in the response.',
                    );
                    return;
                  }
                  const failures: string[] = [];
                  for (const session of res.sessions) {
                    if (session.sessionUrl) {
                      openInNewTab(session.sessionUrl);
                    } else {
                      failures.push(
                        session.errorMessage ||
                          `No session URL returned for device ${session.deviceId}`,
                      );
                    }
                  }
                  // One snackbar for all failed devices: separate snackbars
                  // would replace each other and leave only the last visible.
                  if (failures.length === 1) {
                    this.snackBar.showError(
                      `Failed to start remote control: ${failures[0]}`,
                    );
                  } else if (failures.length > 1) {
                    this.snackBar.showError(
                      `Failed to start remote control for ${failures.length} devices: ${failures.join('; ')}`,
                    );
                  }
                }),
                catchError((err: unknown) => {
                  this.snackBar.showError(
                    `Failed to start remote control: ${getErrorMessage(err)}`,
                  );
                  return throwError(() => err);
                }),
              ),
            ),
          );
        }),
      );
  }

  private openFeedbackDialog(
    title: string,
    contentComponent: Type<unknown>,
    contentComponentInputs: Record<string, unknown>,
    type: 'warning' | 'error' = 'warning',
  ): void {
    this.dialog.open(ConfirmDialog, {
      panelClass: ['confirm-dialog-panel', 'gm3-confirm-dialog-panel'],
      data: {
        title,
        contentComponent,
        contentComponentInputs,
        type,
        primaryButtonLabel: 'Close',
      },
    });
  }

  private showIneligibilityDialog(
    response: CheckRemoteControlEligibilityResponse,
    selectedDevices: RemoteControlDeviceInfo[],
  ): void {
    switch (response.status) {
      case EligibilityStatus.BLOCK_DEVICES_INELIGIBLE: {
        const invalidDevices = response.results
          .filter((d) => !d.isEligible)
          .map((d) => ({
            id: d.deviceId,
            reason: d.ineligibilityReason?.message || 'Unknown reason',
          }));
        this.openFeedbackDialog(
          'Unable to Start Remote Control',
          IncompatibleDevicesContent,
          {
            'invalidDevices': invalidDevices,
            'isSingleDevice': selectedDevices.length === 1,
          },
        );
        break;
      }
      case EligibilityStatus.BLOCK_NO_COMMON_PROXY: {
        const eligibleResults = response.results.filter((d) => d.isEligible);
        if (selectedDevices.length === 1 || eligibleResults.length === 1) {
          const singleEligibleId = eligibleResults[0]?.deviceId;
          const device =
            selectedDevices.find((d) => d.id === singleEligibleId) ??
            selectedDevices[0];
          this.openFeedbackDialog('Connection Error', ConnectionErrorContent, {
            'device': {id: device.id},
            'isTestbed': device.isTestbed,
          });
        } else {
          const capabilitiesList = eligibleResults.map((d) => {
            const modes = d.supportedProxyTypes
              .map((m: DeviceProxyType) => PROXY_TYPE_LABELS[m] || 'Unknown')
              .join(', ');
            return {id: d.deviceId, modes: modes || 'None'};
          });
          this.openFeedbackDialog('Connection Error', ConnectionErrorContent, {
            'capabilitiesList': capabilitiesList,
          });
        }
        break;
      }
      case EligibilityStatus.BLOCK_ALL_PERMISSION_DENIED: {
        this.openFeedbackDialog(
          'Access Denied',
          AccessDeniedContent,
          {'devices': selectedDevices.map((d) => ({id: d.id}))},
          'error',
        );
        break;
      }
      default:
        break;
    }
  }
}
