/**
 * @fileoverview Confirmation dialog that copies a shared host's saved device
 * configuration onto its devices and switches the host to per-device mode.
 */

import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  Injector,
  signal,
  viewChild,
} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

import {SwitchHostToPerDeviceConfigResponse} from '../../../../../core/models/host_config_models';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {ConfigBlockedTargetsComponent} from '../../../../../shared/components/config_common/blocked_targets/blocked_targets';
import {ConfigCopyListButtonComponent} from '../../../../../shared/components/config_common/copy_list_button/copy_list_button';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../../../shared/composables/unsaved_changes_guard';
import {
  buildSwitchFailureView,
  buildSwitchSummary,
  SwitchFailureView,
} from './host_defaults_flow_utils';

/** Input data passed to {@link SwitchToPerDeviceDialog}. */
export interface SwitchToPerDeviceDialogData {
  readonly hostName: string;
  readonly preview: SwitchHostToPerDeviceConfigResponse;
}

/** Centered M3 confirmation dialog for leaving shared device config mode. */
@Component({
  selector: 'app-switch-to-per-device-dialog',
  templateUrl: './switch_to_per_device_dialog.ng.html',
  styleUrl: './switch_to_per_device_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigBlockedTargetsComponent,
    ConfigCopyListButtonComponent,
    Dialog,
    MatButtonModule,
    MatProgressSpinnerModule,
  ],
})
export class SwitchToPerDeviceDialog {
  readonly data = inject<SwitchToPerDeviceDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<SwitchToPerDeviceDialog, boolean>>(MatDialogRef);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly primaryBtn = viewChild('primaryBtn', {read: ElementRef});

  protected readonly summary = buildSwitchSummary(this.data.preview);
  protected readonly isBusy = signal(false);
  protected readonly failure = signal<SwitchFailureView | null>(null);
  protected readonly title = computed(
    () => this.failure()?.title ?? 'Switch to per-device config?',
  );

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.isBusy(),
      close: () => {
        this.cancel();
      },
    });
  }

  protected cancel(): void {
    if (this.isBusy()) return;
    this.dialogRef.close(false);
  }

  protected attempt(): void {
    if (this.isBusy()) return;
    this.isBusy.set(true);
    this.configService
      .switchHostToPerDeviceConfig({hostName: this.data.hostName})
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (response) => {
          this.isBusy.set(false);
          if (response?.switched) {
            this.dialogRef.close(true);
            return;
          }
          this.showFailure(response ?? null);
        },
        error: () => {
          this.isBusy.set(false);
          this.showFailure(null);
        },
      });
  }

  private showFailure(
    response: SwitchHostToPerDeviceConfigResponse | null,
  ): void {
    this.failure.set(buildSwitchFailureView(response));
    afterNextRender(
      () => {
        const el: unknown = this.primaryBtn()?.nativeElement;
        if (el instanceof HTMLButtonElement) {
          el.focus({preventScroll: true});
        }
      },
      {injector: this.injector},
    );
  }
}
