/**
 * @fileoverview Configure Wi-Fi dialog of one ATS host: sets the Wi-Fi
 * network that the devices connected to the host join, or removes it.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  linkedSignal,
  signal,
} from '@angular/core';
import {rxResource, takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {filter, map} from 'rxjs/operators';

import {
  DeviceWifi,
  TargetDeviceWifi,
} from '../../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../../core/services/config/config_service';
import {ConfigErrorBannerComponent} from '../../../../shared/components/config_common/error_banner/error_banner';
import {ConfigLoadStatusComponent} from '../../../../shared/components/config_common/load_status/load_status';
import {WifiFormComponent} from '../../../../shared/components/config_common/wifi_form/wifi_form';
import {
  hasWifiEdits,
  toEditedWifi,
} from '../../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {ConfirmDialog} from '../../../../shared/components/confirm_dialog/confirm_dialog';
import {Dialog} from '../../../../shared/components/dialog/dialog';
import {useUnsavedChangesGuard} from '../../../../shared/composables/unsaved_changes_guard';
import {getErrorMessage} from '../../../../shared/utils/error_utils';

import {
  HostWifiDialogData,
  HostWifiDialogResult,
  HostWifiFailure,
  toHostWifiResult,
} from './host_wifi_dialog_utils';

/** Dialog editing the Wi-Fi network of a host. */
@Component({
  selector: 'app-host-wifi-dialog',
  templateUrl: './host_wifi_dialog.ng.html',
  styleUrl: './host_wifi_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigErrorBannerComponent,
    ConfigLoadStatusComponent,
    Dialog,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
    WifiFormComponent,
  ],
})
export class HostWifiDialog {
  private readonly configService = inject(CONFIG_SERVICE);
  readonly data = inject<HostWifiDialogData>(MAT_DIALOG_DATA);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef =
    inject<MatDialogRef<HostWifiDialog, HostWifiDialogResult>>(MatDialogRef);

  /** The Wi-Fi of the host with the networks used on other hosts. */
  readonly hostWifi = rxResource({
    stream: () =>
      this.configService.getHostWifiConfig({hostName: this.data.hostName}),
  });
  private readonly response = computed(() =>
    this.hostWifi.hasValue() ? this.hostWifi.value() : undefined,
  );

  /** The Wi-Fi saved on the host; its name is empty when none is set. */
  readonly savedWifi = computed(() =>
    toEditedWifi(this.response()?.currentWifi),
  );
  /** The network in the form; the saved one until the user edits it. */
  readonly wifi = linkedSignal<DeviceWifi>(() => this.savedWifi());

  /** Networks used on other hosts, offered under the network name. */
  readonly suggestions = computed(() => this.response()?.candidateWifis ?? []);

  readonly pendingAction = signal<'save' | 'remove' | null>(null);
  readonly isSaving = computed(() => this.pendingAction() !== null);
  /** What failed last, a save or a removal, and why; unset when nothing did. */
  readonly failure = signal<HostWifiFailure | undefined>(undefined);

  /** Whether the form differs from the saved Wi-Fi in any field. */
  private readonly isDirty = computed(() =>
    hasWifiEdits(this.savedWifi(), this.wifi()),
  );
  /** A network needs a name, and saving needs a change. */
  readonly canSave = computed(
    () => !this.isSaving() && this.isDirty() && this.wifi().ssid.trim() !== '',
  );

  /** Asks before unsaved edits are dropped, also on Escape and backdrop. */
  private readonly guard = useUnsavedChangesGuard(this.dialogRef, {
    isDirty: () => this.isDirty(),
    isLocked: () => this.isSaving(),
    message: `Your Wi-Fi edits for ${this.data.hostName} are not saved.`,
  });

  /** Closes the dialog, unless it is saving or the user keeps their edits. */
  close(): void {
    this.guard.close();
  }

  /** Saves the network in the form as the Wi-Fi of the host. */
  save(): void {
    if (!this.canSave()) return;
    this.store({wifi: this.wifi()});
  }

  /** Removes the Wi-Fi of the host, after confirmation. */
  remove(): void {
    this.dialog
      .open(ConfirmDialog, {
        data: {
          title: `Remove Wi-Fi from ${this.data.hostName}?`,
          content:
            `Removes the host Wi-Fi setting (${this.savedWifi().ssid}). ` +
            'Connected devices stay on their current network.',
          type: 'error',
          customIcon: 'delete',
          primaryButtonLabel: 'Remove Wi-Fi',
          secondaryButtonLabel: 'Cancel',
        },
      })
      .afterClosed()
      .pipe(
        filter((result) => result === 'primary'),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe(() => {
        this.store({clearWifi: {}});
      });
  }

  /**
   * Sends the Wi-Fi to set or remove and closes the dialog with the result.
   * The dialog stays locked meanwhile; when it fails, the dialog shows the
   * error and keeps the edits.
   */
  private store(target: TargetDeviceWifi): void {
    const isRemoval = target.clearWifi !== undefined;
    this.pendingAction.set(isRemoval ? 'remove' : 'save');
    this.failure.set(undefined);
    this.configService
      .updateHostWifiConfig({hostName: this.data.hostName, target})
      .pipe(
        map((response) => toHostWifiResult(response, isRemoval)),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: (result) => {
          this.dialogRef.close(result);
        },
        error: (err: unknown) => {
          this.failure.set({
            isRemoval,
            message: getErrorMessage(err, 'Request failed.'),
          });
          this.pendingAction.set(null);
        },
      });
  }
}
