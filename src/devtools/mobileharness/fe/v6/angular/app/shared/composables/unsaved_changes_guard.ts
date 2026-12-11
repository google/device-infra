/**
 * @fileoverview Keeps a dialog with unsaved edits from closing by accident.
 */

import {DestroyRef, inject} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {merge, Observable, of} from 'rxjs';
import {filter} from 'rxjs/operators';

import {ConfirmDialog} from '../components/confirm_dialog/confirm_dialog';

/** Options of {@link useUnsavedChangesGuard}. */
export interface UnsavedChangesGuardOptions {
  /** Whether the dialog has edits that closing it would drop. */
  readonly isDirty: () => boolean;
  /** Whether the dialog must stay open for now, e.g. while it is saving. */
  readonly isLocked: () => boolean;
  /** Tells the user what is not saved, in the confirmation. */
  readonly message: string;
}

/**
 * Makes the dialog decide itself when it closes: Escape, a click on the
 * backdrop and `close()` close it at once when it has no unsaved edits, and
 * ask the user to discard them otherwise. Call it in an injection context.
 */
export function useUnsavedChangesGuard(
  dialogRef: MatDialogRef<unknown>,
  options: UnsavedChangesGuardOptions,
) {
  const dialog = inject(MatDialog);
  const destroyRef = inject(DestroyRef);

  /**
   * Emits once the edits can be dropped: at once when there are none,
   * otherwise when the user confirms to discard them.
   */
  const confirmDiscard = (): Observable<unknown> => {
    if (!options.isDirty()) return of(undefined);
    return dialog
      .open(ConfirmDialog, {
        data: {
          title: 'Discard changes?',
          content: options.message,
          type: 'warning',
          primaryButtonLabel: 'Discard',
          secondaryButtonLabel: 'Keep editing',
        },
      })
      .afterClosed()
      .pipe(filter((result) => result === 'primary'));
  };

  /** Closes the dialog, unless it is locked or the user keeps their edits. */
  const close = (): void => {
    if (options.isLocked()) return;
    confirmDiscard().subscribe(() => {
      dialogRef.close();
    });
  };

  dialogRef.disableClose = true;
  merge(
    dialogRef.backdropClick(),
    dialogRef.keydownEvents().pipe(filter((event) => event.key === 'Escape')),
  )
    .pipe(takeUntilDestroyed(destroyRef))
    .subscribe(close);

  return {confirmDiscard, close};
}
