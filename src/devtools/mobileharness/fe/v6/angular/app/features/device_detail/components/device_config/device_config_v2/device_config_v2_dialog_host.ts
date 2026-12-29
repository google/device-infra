import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  inject,
  input,
  OnInit,
  output,
} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatDialog} from '@angular/material/dialog';

import {DeviceConfigV2Dialog} from './device_config_v2_dialog';
import {
  DeviceConfigV2DialogData,
  DeviceConfigV2DialogResult,
} from './device_config_v2_models';

/**
 * Renderless host component that opens `DeviceConfigV2Dialog` on mount and
 * emits its close result. Callers reference this component solely inside a
 * `@defer` block so the 1P-only dialog and its styles split into a lazy chunk
 * outside the initial OSS bundle during Angular CLI builds.
 */
@Component({
  selector: 'app-device-config-v2-dialog-host',
  template: '',
  host: {'hidden': ''},
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DeviceConfigV2DialogHost implements OnInit {
  readonly data = input.required<DeviceConfigV2DialogData>();
  readonly closed = output<DeviceConfigV2DialogResult | undefined>();

  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);

  ngOnInit(): void {
    this.dialog
      .open<
        DeviceConfigV2Dialog,
        DeviceConfigV2DialogData,
        DeviceConfigV2DialogResult
      >(DeviceConfigV2Dialog, {
        autoFocus: false,
        data: this.data(),
      })
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result?: DeviceConfigV2DialogResult) => {
        this.closed.emit(result);
      });
  }
}
