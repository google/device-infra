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
import {firstValueFrom} from 'rxjs';
import {defaultIfEmpty} from 'rxjs/operators';

import {BulkAccessWizardDialog} from '../access_wizard/bulk_access_wizard_dialog';
import {BulkHostPropertyWizardDialog} from '../host_property_wizard/bulk_host_property_wizard_dialog';
import {
  BulkAccessWizardDialogData,
  BulkConfigDialogResult,
  BulkHostPropertyWizardDialogData,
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
  /** Emits when a wizard finishes with updates before opening a follow-up. */
  readonly updated = output<void>();
  /** Emits the final dialog result once the opened wizard chain closes. */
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
    void this.run(this.request());
  }

  private async run(initial: InternalBulkConfigDialogRequest): Promise<void> {
    let current = initial;
    while (!this.destroyed) {
      let result: BulkConfigDialogResult | undefined;
      try {
        result = await firstValueFrom(
          this.openRequest(current)
            .afterClosed()
            .pipe(
              takeUntilDestroyed(this.destroyRef),
              defaultIfEmpty(undefined),
            ),
        );
      } catch (err) {
        if (!this.destroyed) this.closed.emit(undefined);
        this.errorHandler.handleError(err);
        return;
      }
      if (this.destroyed) return;
      if (result?.followUp) {
        if (result.updated) {
          this.updated.emit();
        }
        current = result.followUp;
        continue;
      }
      this.closed.emit(result);
      return;
    }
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
      case 'host_property':
        return this.dialog.open<
          BulkHostPropertyWizardDialog,
          BulkHostPropertyWizardDialogData,
          BulkConfigDialogResult
        >(BulkHostPropertyWizardDialog, {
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
