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
import {filter} from 'rxjs/operators';

import {
  DeviceWifi,
  TargetDeviceWifi,
} from '../../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../../core/services/config/config_service';
import {ConfigErrorBannerComponent} from '../../../../shared/components/config_common/error_banner/error_banner';
import {
  WifiFormComponent,
  WifiSuggestion,
} from '../../../../shared/components/config_common/wifi_form/wifi_form';
import {ConfirmDialog} from '../../../../shared/components/confirm_dialog/confirm_dialog';
import {Dialog} from '../../../../shared/components/dialog/dialog';
import {useUnsavedChangesGuard} from '../../../../shared/composables/unsaved_changes_guard';
import {getErrorMessage} from '../../../../shared/utils/error_utils';

/** Data the dialog is opened with. */
export interface HostWifiDialogData {
  readonly hostName: string;
}

/** What the dialog closes with once the host Wi-Fi is saved or removed. */
export type HostWifiDialogResult =
  | {readonly kind: 'saved'; readonly ssid: string}
  | {readonly kind: 'removed'};

/** Returns the network with a trimmed name and explicit defaults. */
function normalize(wifi: DeviceWifi | undefined): DeviceWifi {
  return {
    ssid: (wifi?.ssid ?? '').trim(),
    psk: wifi?.psk ?? '',
    scanSsid: Boolean(wifi?.scanSsid),
  };
}

/** Dialog editing the Wi-Fi network of a host. */
@Component({
  selector: 'app-host-wifi-dialog',
  standalone: true,
  templateUrl: './host_wifi_dialog.ng.html',
  styleUrl: './host_wifi_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigErrorBannerComponent,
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
  readonly loadError = computed(() =>
    getErrorMessage(this.hostWifi.error(), 'Request failed.'),
  );
  private readonly response = computed(() =>
    this.hostWifi.hasValue() ? this.hostWifi.value() : undefined,
  );

  /** The Wi-Fi saved on the host; its name is empty when none is set. */
  readonly savedWifi = computed(() => normalize(this.response()?.currentWifi));
  /** The network in the form; the saved one until the user edits it. */
  readonly wifi = linkedSignal<DeviceWifi>(() => this.savedWifi());

  /** Networks used on other hosts, offered under the network name. */
  readonly suggestions = computed<WifiSuggestion[]>(() =>
    (this.response()?.candidateWifis ?? []).map((candidate) => ({
      wifi: candidate.wifi,
      usageCount: candidate.usedOnOtherHostsCount ?? 0,
    })),
  );

  readonly isSaving = signal(false);
  /** Why the last save or removal failed; empty when it did not. */
  readonly saveError = signal('');

  private readonly isDirty = computed(() => {
    const saved = this.savedWifi();
    const edited = normalize(this.wifi());
    return (
      edited.ssid !== saved.ssid ||
      edited.psk !== saved.psk ||
      edited.scanSsid !== saved.scanSsid
    );
  });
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
    const wifi = normalize(this.wifi());
    this.store({wifi}, {kind: 'saved', ssid: wifi.ssid});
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
        this.store({clearWifi: {}}, {kind: 'removed'});
      });
  }

  /**
   * Sends the Wi-Fi to set or remove and closes the dialog with the result.
   * The dialog stays locked meanwhile; when it fails, the dialog shows the
   * error and keeps the edits.
   */
  private store(target: TargetDeviceWifi, result: HostWifiDialogResult): void {
    this.isSaving.set(true);
    this.saveError.set('');
    this.configService
      .updateHostWifiConfig({hostName: this.data.hostName, target})
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.dialogRef.close(result);
        },
        error: (err: unknown) => {
          this.saveError.set(getErrorMessage(err, 'Request failed.'));
          this.isSaving.set(false);
        },
      });
  }
}
