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

import {BatchReleaseDialog} from './batch_release_dialog';
import {
  BatchReleaseDialogData,
  BatchReleaseDialogResult,
} from './batch_release_utils';

/**
 * Renderless host component that opens `BatchReleaseDialog` on mount and emits
 * its close result. Callers reference this component solely inside a `@defer`
 * block so the 1P-only dialog and its styles split into a lazy chunk outside
 * the initial OSS bundle during Angular CLI builds.
 */
@Component({
  selector: 'app-batch-release-dialog-host',
  template: '',
  host: {'hidden': ''},
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BatchReleaseDialogHost implements OnInit {
  readonly data = input.required<BatchReleaseDialogData>();
  readonly closed = output<BatchReleaseDialogResult | undefined>();

  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);

  ngOnInit(): void {
    this.dialog
      .open<
        BatchReleaseDialog,
        BatchReleaseDialogData,
        BatchReleaseDialogResult
      >(BatchReleaseDialog, {
        autoFocus: false,
        data: this.data(),
      })
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result?: BatchReleaseDialogResult) => {
        this.closed.emit(result);
      });
  }
}
