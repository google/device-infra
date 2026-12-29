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

import {HostConfigV2Dialog} from './host_config_v2_dialog';
import {
  HostConfigV2DialogData,
  HostConfigV2DialogResult,
} from './host_config_v2_models';

/**
 * Renderless host component that opens `HostConfigV2Dialog` on mount and emits
 * its close result. Callers reference this component solely inside a `@defer`
 * block so the 1P-only dialog and its styles split into a lazy chunk outside
 * the initial OSS bundle during Angular CLI builds.
 */
@Component({
  selector: 'app-host-config-v2-dialog-host',
  template: '',
  host: {'hidden': ''},
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HostConfigV2DialogHost implements OnInit {
  readonly data = input.required<HostConfigV2DialogData>();
  readonly closed = output<HostConfigV2DialogResult | undefined>();

  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);

  ngOnInit(): void {
    this.dialog
      .open<
        HostConfigV2Dialog,
        HostConfigV2DialogData,
        HostConfigV2DialogResult
      >(HostConfigV2Dialog, {
        autoFocus: false,
        data: this.data(),
      })
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result?: HostConfigV2DialogResult) => {
        this.closed.emit(result);
      });
  }
}
