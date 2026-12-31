/**
 * @fileoverview Confirmation and progress dialog for reinitializing one or
 * more ATS devices on a host with their latest config.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {merge} from 'rxjs';
import {filter} from 'rxjs/operators';

import {
  ReinitializeDevicesResponse,
  ReinitializeFailure,
} from '../../../core/models/host_overview';
import {HOST_SERVICE} from '../../../core/services/host/host_service';
import {AutofocusDirective} from '../../directives/autofocus/autofocus';
import {SnackBarService} from '../../services/snackbar_service';
import {getErrorMessage} from '../../utils/error_utils';
import {formatPlural} from '../../utils/plural_utils';
import {ApplyFailuresTableComponent} from '../config_common/apply_failures_table/apply_failures_table';
import {ApplyFailure} from '../config_common/apply_failures_table/apply_failures_table_models';
import {ConfigErrorBannerComponent} from '../config_common/error_banner/error_banner';
import {ConfigSelectedTargetsComponent} from '../config_common/selected_targets/selected_targets';
import {Dialog} from '../dialog/dialog';

/** A device that will be sent to `HostService.reinitializeDevices`. */
export interface ReinitializeTargetDevice {
  readonly id: string;
  readonly factoryResetOnInitialize: boolean;
}

/** A selected device that cannot be reinitialized and will be skipped. */
export interface SkippedReinitializeDevice {
  readonly id: string;
  readonly reason: string;
}

/** Input data for {@link ReinitializeDevicesDialog}. */
export interface ReinitializeDevicesDialogData {
  readonly hostName: string;
  /** Devices to send, in table order (at least one). */
  readonly devices: readonly ReinitializeTargetDevice[];
  /** Selected devices skipped before sending (selection toolbar only). */
  readonly skippedDevices?: readonly SkippedReinitializeDevice[];
  /**
   * All selected device IDs when opened from the Host Detail selection
   * toolbar. Omit for single-device entry points.
   */
  readonly selectedDeviceIds?: readonly string[];
}

/**
 * Outcome returned when {@link ReinitializeDevicesDialog} closes after the
 * request reached the lab server (full, partial, or zero accepted results) so
 * the caller should refresh device data and clear any selection. Cancelling or
 * closing after a request failure closes with `undefined`.
 */
export type ReinitializeDevicesDialogResult = 'reload';

type DialogPhase = 'confirm' | 'sending' | 'result' | 'failed';

interface RequestFailureBanner {
  readonly headline: string;
  readonly detail: string;
  readonly canRetry: boolean;
}

interface ResultViewState {
  readonly headline: string;
  readonly detail: string;
  readonly failures: readonly ApplyFailure[];
  readonly showTable: boolean;
  readonly footerLabel: 'Done' | 'Close';
}

/** Dialog confirming and running ATS device reinitialization for one or more devices. */
@Component({
  selector: 'app-reinitialize-devices-dialog',
  standalone: true,
  templateUrl: './reinitialize_devices_dialog.ng.html',
  styleUrl: './reinitialize_devices_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ApplyFailuresTableComponent,
    AutofocusDirective,
    ConfigErrorBannerComponent,
    ConfigSelectedTargetsComponent,
    Dialog,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
  ],
})
export class ReinitializeDevicesDialog {
  readonly data = inject<ReinitializeDevicesDialogData>(MAT_DIALOG_DATA);
  private readonly hostService = inject(HOST_SERVICE);
  private readonly snackBar = inject(SnackBarService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef =
    inject<
      MatDialogRef<ReinitializeDevicesDialog, ReinitializeDevicesDialogResult>
    >(MatDialogRef);

  readonly phase = signal<DialogPhase>('confirm');
  readonly requestFailure = signal<RequestFailureBanner | null>(null);
  readonly resultState = signal<ResultViewState | null>(null);

  readonly isSending = computed(() => this.phase() === 'sending');
  readonly isSingleDevice = this.data.devices.length === 1;
  readonly selectedDeviceIds: readonly string[] =
    this.data.selectedDeviceIds ?? [];
  readonly skippedFailures: readonly ApplyFailure[] = (
    this.data.skippedDevices ?? []
  ).map((device) => ({id: device.id, reason: device.reason}));

  readonly factoryResetCount = this.data.devices.filter(
    (device) => device.factoryResetOnInitialize,
  ).length;
  readonly hasFactoryResetWarning = this.factoryResetCount > 0;

  readonly dialogTitle = this.isSingleDevice
    ? `Reinitialize ${this.data.devices[0]?.id ?? ''}?`
    : `Reinitialize ${formatPlural(this.data.devices.length, 'device')}?`;

  readonly bodyText = this.isSingleDevice
    ? "The device gets its latest config and initializes again, so new tests can't use it for a few minutes. If it's running a test now, it initializes after the test ends."
    : "Each device gets its latest config and initializes again, so new tests can't use it for a few minutes. Devices running a test now initialize after the test ends.";

  readonly factoryResetWarningText = buildFactoryResetWarning(
    this.data.devices.length,
    this.factoryResetCount,
  );

  readonly skippedHeadingText =
    this.skippedFailures.length === 1
      ? '1 selected device will be skipped'
      : `${this.skippedFailures.length.toLocaleString()} selected devices will be skipped`;

  readonly primaryButtonLabel = this.isSingleDevice
    ? 'Reinitialize'
    : `Reinitialize ${formatPlural(this.data.devices.length, 'device')}`;

  constructor() {
    this.dialogRef.disableClose = true;
    merge(
      this.dialogRef.backdropClick(),
      this.dialogRef
        .keydownEvents()
        .pipe(filter((event) => event.key === 'Escape')),
    )
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        this.close();
      });
  }

  /** Closes the dialog unless a request is in flight. */
  close(): void {
    if (this.isSending()) {
      return;
    }
    this.dialogRef.close(this.phase() === 'result' ? 'reload' : undefined);
  }

  /** Sends the eligible device IDs to the host's lab server. */
  submit(): void {
    if (this.isSending() || this.data.devices.length === 0) {
      return;
    }
    this.phase.set('sending');
    this.requestFailure.set(null);

    const deviceIds = this.data.devices.map((device) => device.id);
    this.hostService
      .reinitializeDevices(this.data.hostName, deviceIds)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (response) => {
          this.handleResponse(response);
        },
        error: (err: unknown) => {
          this.phase.set('failed');
          this.requestFailure.set({
            headline: this.isSingleDevice
              ? `Couldn't reinitialize ${this.data.devices[0]?.id ?? ''}`
              : "Couldn't reinitialize devices",
            detail: getErrorMessage(err, 'Request failed.'),
            canRetry: true,
          });
        },
      });
  }

  private handleResponse(response: ReinitializeDevicesResponse): void {
    // Check failure before results because ATS Envoy emits proto3 default
    // `results: []` even when `failure` is populated.
    if (
      response.failure &&
      (response.failure.reason !== 'REASON_UNSPECIFIED' ||
        !!response.failure.message)
    ) {
      this.phase.set('failed');
      this.requestFailure.set(
        mapRequestFailure(response.failure, this.data.devices),
      );
      return;
    }

    const results = response.results ?? [];
    const acceptedCount = results.filter(
      (result) => result.status === 'ACCEPTED',
    ).length;
    const failedResults = results.filter(
      (result) => result.status !== 'ACCEPTED',
    );

    if (failedResults.length === 0 && acceptedCount > 0) {
      const snackbarMessage = this.isSingleDevice
        ? `${this.data.devices[0]?.id ?? ''} will reinitialize with its latest config.`
        : `${formatPlural(this.data.devices.length, 'device')} will reinitialize with their latest config.`;
      this.snackBar.showSuccess(snackbarMessage);
      this.dialogRef.close('reload');
      return;
    }

    const failures: readonly ApplyFailure[] = failedResults.map((result) => ({
      id: result.deviceId,
      reason: result.message,
    }));

    if (acceptedCount > 0) {
      const acceptedPronoun = acceptedCount === 1 ? 'its' : 'their';
      this.resultState.set({
        headline: `${formatPlural(failedResults.length, 'device')} couldn't be reinitialized`,
        detail: `${formatPlural(acceptedCount, 'device')} will reinitialize with ${acceptedPronoun} latest config.`,
        failures,
        showTable: true,
        footerLabel: 'Done',
      });
    } else if (this.isSingleDevice) {
      this.resultState.set({
        headline: `${this.data.devices[0]?.id ?? ''} couldn't be reinitialized`,
        detail: failedResults[0]?.message ?? '',
        failures,
        showTable: false,
        footerLabel: 'Close',
      });
    } else {
      this.resultState.set({
        headline: 'No devices were reinitialized',
        detail: '',
        failures,
        showTable: true,
        footerLabel: 'Close',
      });
    }
    this.phase.set('result');
  }
}

function buildFactoryResetWarning(
  sendCount: number,
  factoryResetCount: number,
): string {
  if (factoryResetCount <= 0) {
    return '';
  }
  if (sendCount === 1) {
    return 'This device is factory reset when it initializes, which erases its data and installed apps.';
  }
  if (factoryResetCount === sendCount) {
    return 'These devices are factory reset when they initialize, which erases their data and installed apps.';
  }
  if (factoryResetCount === 1) {
    return '1 of these devices is factory reset when it initializes, which erases its data and installed apps.';
  }
  return `${factoryResetCount.toLocaleString()} of these devices are factory reset when they initialize, which erases their data and installed apps.`;
}

function mapRequestFailure(
  failure: ReinitializeFailure,
  devices: readonly ReinitializeTargetDevice[],
): RequestFailureBanner {
  switch (failure.reason) {
    case 'LAB_SERVER_UNREACHABLE':
      return {
        headline: "Couldn't reach the lab server",
        detail: failure.message,
        canRetry: true,
      };
    case 'LAB_SERVER_OUTDATED':
      return {
        headline: 'Lab server update needed',
        detail: failure.message,
        canRetry: false,
      };
    case 'LAB_SERVER_NO_DEVICE_CONFIG':
      return {
        headline: "Lab server doesn't load device config",
        detail: failure.message,
        canRetry: false,
      };
    default:
      return {
        headline:
          devices.length === 1
            ? `Couldn't reinitialize ${devices[0]?.id ?? ''}`
            : "Couldn't reinitialize devices",
        detail: failure.message || 'Request failed.',
        canRetry: true,
      };
  }
}
