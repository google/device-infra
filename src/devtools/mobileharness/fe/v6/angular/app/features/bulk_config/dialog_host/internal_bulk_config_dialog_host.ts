/**
 * @fileoverview Renderless host that opens 1P v2 batch configuration dialogs on
 * mount. Referenced solely inside `@defer` blocks so the 1P-only wizards stay
 * out of the initial OSS bundle.
 */

import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ErrorHandler,
  inject,
  input,
  OnInit,
  output,
} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {Observable} from 'rxjs';
import {finalize} from 'rxjs/operators';

import {BulkAccessWizardDialog} from '../access_wizard/bulk_access_wizard_dialog';
import {
  BulkAccessWizardDialogData,
  BulkConfigDialogResult,
  BulkStabilityWizardDialogData,
  BulkV2WifiWizardDialogData,
  InternalBulkConfigDialogRequest,
} from '../models/bulk_config_models';
import {BulkStabilityWizardDialog} from '../stability_wizard/bulk_stability_wizard_dialog';
import {BulkV2WifiWizardDialog} from '../v2_wifi_wizard/bulk_v2_wifi_wizard_dialog';

/**
 * Opens the 1P v2 batch configuration wizard described by `request` when
 * mounted and emits its close result.
 */
@Component({
  selector: 'app-internal-bulk-config-dialog-host',
  template: '',
  host: {'hidden': ''},
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class InternalBulkConfigDialogHost implements OnInit {
  /** Wizard request to open when this host mounts. */
  readonly request = input.required<InternalBulkConfigDialogRequest>();
  /** Emits the dialog result once the opened wizard closes. */
  readonly closed = output<BulkConfigDialogResult | undefined>();

  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);
  private readonly errorHandler = inject(ErrorHandler);
  private destroyed = false;

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.destroyed = true;
    });
  }

  ngOnInit(): void {
    let afterClosed$: Observable<BulkConfigDialogResult | undefined>;
    try {
      afterClosed$ = this.openRequest(this.request()).afterClosed();
    } catch (err) {
      if (!this.destroyed) this.closed.emit(undefined);
      this.errorHandler.handleError(err);
      return;
    }
    let emitted = false;
    const emitOnce = (result?: BulkConfigDialogResult) => {
      if (emitted || this.destroyed) return;
      emitted = true;
      this.closed.emit(result);
    };
    afterClosed$
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          emitOnce(undefined);
        }),
      )
      .subscribe({
        next: (result) => {
          emitOnce(result);
        },
        error: (err) => {
          emitOnce(undefined);
          this.errorHandler.handleError(err);
        },
      });
  }

  private openRequest(
    request: InternalBulkConfigDialogRequest,
  ): MatDialogRef<unknown, BulkConfigDialogResult> {
    switch (request.kind) {
      case 'access':
        return this.dialog.open<
          BulkAccessWizardDialog,
          BulkAccessWizardDialogData,
          BulkConfigDialogResult
        >(BulkAccessWizardDialog, {
          autoFocus: false,
          data: request.data,
        });
      case 'wifi':
        return this.dialog.open<
          BulkV2WifiWizardDialog,
          BulkV2WifiWizardDialogData,
          BulkConfigDialogResult
        >(BulkV2WifiWizardDialog, {
          autoFocus: false,
          data: request.data,
        });
      case 'stability':
        return this.dialog.open<
          BulkStabilityWizardDialog,
          BulkStabilityWizardDialogData,
          BulkConfigDialogResult
        >(BulkStabilityWizardDialog, {
          autoFocus: false,
          data: request.data,
        });
      default: {
        const exhaustive: never = request;
        throw new Error(`Unhandled dialog request: ${String(exhaustive)}`);
      }
    }
  }
}
