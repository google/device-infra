/**
 * @fileoverview Centered M3 basic confirmation dialog used by 1P v2 batch
 * configuration wizards before applying access-changing updates.
 */

import {ChangeDetectionStrategy, Component, inject} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
} from '@angular/material/dialog';
import {firstValueFrom} from 'rxjs';
import {defaultIfEmpty} from 'rxjs/operators';

import {Dialog} from '../../../shared/components/dialog/dialog';

/** Input data for {@link BulkV2ConfirmDialog}. */
export interface BulkV2ConfirmDialogData {
  readonly title: string;
  readonly message?: string;
  readonly items?: readonly string[];
  readonly primaryLabel: string;
  readonly secondaryLabel?: string;
  readonly danger?: boolean;
}

/**
 * Renders a 480px M3 basic confirmation dialog with no close icon button and no
 * footer divider. Closes with `true` when the primary button is clicked.
 */
@Component({
  selector: 'app-bulk-v2-confirm-dialog',
  templateUrl: './bulk_v2_confirm_dialog.ng.html',
  styleUrl: './bulk_v2_confirm_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Dialog, MatButtonModule],
})
export class BulkV2ConfirmDialog {
  protected readonly data = inject<BulkV2ConfirmDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<BulkV2ConfirmDialog, boolean>>(MatDialogRef);

  protected readonly secondaryLabel = this.data.secondaryLabel ?? 'Go back';

  protected onPrimary(): void {
    this.dialogRef.close(true);
  }

  protected onSecondary(): void {
    this.dialogRef.close(false);
  }
}

/** Opens {@link BulkV2ConfirmDialog} and resolves to whether it was accepted. */
export async function openBulkV2Confirm(
  dialog: MatDialog,
  data: BulkV2ConfirmDialogData,
): Promise<boolean> {
  const result = await firstValueFrom(
    dialog
      .open<BulkV2ConfirmDialog, BulkV2ConfirmDialogData, boolean>(
        BulkV2ConfirmDialog,
        {autoFocus: false, data},
      )
      .afterClosed()
      .pipe(defaultIfEmpty(undefined)),
  );
  return result === true;
}
