/**
 * @fileoverview M3 basic confirmation dialog used by the 1P single-device and
 * single-host configuration flows.
 */

import {ChangeDetectionStrategy, Component, inject} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';

import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../../../shared/composables/unsaved_changes_guard';
import {SingleConfigConfirmSpec} from './single_config_utils';

/**
 * Centered 480px M3 basic confirmation dialog without an icon or close button.
 * Closes with `true` when the primary action is clicked and `false` otherwise.
 */
@Component({
  selector: 'app-single-config-confirm-dialog',
  templateUrl: './single_config_confirm_dialog.ng.html',
  styleUrl: './single_config_confirm_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Dialog, MatButtonModule],
})
export class SingleConfigConfirmDialog {
  readonly data = inject<SingleConfigConfirmSpec>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<SingleConfigConfirmDialog, boolean>>(MatDialogRef);

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => false,
      close: () => {
        this.cancel();
      },
    });
  }

  /** Accepts the confirmation and closes with `true`. */
  confirm(): void {
    this.dialogRef.close(true);
  }

  /** Dismisses the confirmation and closes with `false`. */
  cancel(): void {
    this.dialogRef.close(false);
  }
}
