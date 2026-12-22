/**
 * @fileoverview The ATS device config template flow: the Device config
 * template dialog and what follows it. After the template changed, the user
 * is asked whether to apply the changes to the existing devices that differ
 * from them, and reviews them in the Apply template changes dialog.
 */

import {Injectable, inject} from '@angular/core';
import {MatDialog} from '@angular/material/dialog';
import {EMPTY, Observable, of} from 'rxjs';
import {filter, map, switchMap} from 'rxjs/operators';

import {UpdateDeviceConfigTemplateResponse} from '../../core/models/device_config_models';
import {ConfirmDialog} from '../../shared/components/confirm_dialog/confirm_dialog';
import {SnackBarService} from '../../shared/services/snackbar_service';
import {DeviceConfigTemplateApplyDialog} from './apply_dialog/device_config_template_apply_dialog';
import {
  DeviceConfigTemplateApplyDialogData,
  DeviceConfigTemplateApplyDialogResult,
} from './apply_dialog/device_config_template_apply_utils';
import {getApplyPrompt} from './device_config_template_flow_utils';
import {DeviceConfigTemplateDialog} from './template_dialog/device_config_template_dialog';
import {DeviceConfigTemplateDialogResult} from './template_dialog/device_config_template_dialog_utils';

/** Opens the dialogs of the ATS device config template, one after the other. */
@Injectable({providedIn: 'root'})
export class DeviceConfigTemplateFlow {
  private readonly dialog = inject(MatDialog);
  private readonly snackBar = inject(SnackBarService);

  /**
   * Opens the Device config template dialog. When the user saved changes and
   * wants to apply them, or picked a saved dimension that devices differ from,
   * opens the review of those devices; Back in the review of a saved dimension
   * returns to the Device config template dialog.
   */
  open(onUpdated?: () => void): void {
    this.dialog
      .open<DeviceConfigTemplateDialog, void, DeviceConfigTemplateDialogResult>(
        DeviceConfigTemplateDialog,
        {autoFocus: false},
      )
      .afterClosed()
      .pipe(
        // What the user did in the Device config template dialog decides
        // which devices are reviewed next, if any.
        switchMap((result) => {
          switch (result?.kind) {
            // Save template or Clear template: the template is stored. Offer
            // to apply what changed to the existing devices that differ.
            case 'updated':
              return this.offerToApply(result.response);
            // "N devices differ" on a saved dimension: nothing changed.
            // Review the devices that differ from that dimension right away.
            case 'apply':
              return of<DeviceConfigTemplateApplyDialogData>({
                kind: 'saved',
                dimension: result.dimension,
              });
            // Close or Cancel: the flow ends here.
            default:
              return EMPTY;
          }
        }),
        // The Apply template changes dialog reviews the devices and updates
        // the ones the user selects.
        switchMap((data) => {
          const ref = this.dialog.open<
            DeviceConfigTemplateApplyDialog,
            DeviceConfigTemplateApplyDialogData,
            DeviceConfigTemplateApplyDialogResult
          >(DeviceConfigTemplateApplyDialog, {data, autoFocus: false});
          // Capture the signal before Material clears componentInstance. Escape,
          // backdrop and the header close button need not return a result.
          const hasUpdates = ref.componentInstance.hasUpdates;
          return ref
            .afterClosed()
            .pipe(map((result) => ({result, updated: hasUpdates()})));
        }),
      )
      .subscribe(({result, updated}) => {
        if (updated) onUpdated?.();
        if (result === 'back') this.open(onUpdated);
      });
  }

  /**
   * Tells that the template is stored. When existing devices differ from the
   * changed dimensions, asks whether to apply the changes to them; emits the
   * changes to review when the user wants to.
   */
  private offerToApply({
    deviceConfigTemplate,
    changes = [],
    changeDifferingDeviceCount = 0,
  }: UpdateDeviceConfigTemplateResponse): Observable<DeviceConfigTemplateApplyDialogData> {
    const isCleared = !deviceConfigTemplate?.dimensions?.length;
    const differingChanges = changes.filter(
      (change) => change.differingDeviceCount,
    );
    // No existing device differs from what changed: only confirm the save.
    if (!changeDifferingDeviceCount || !differingChanges.length) {
      this.snackBar.showSuccess(
        isCleared
          ? 'Template cleared.'
          : 'Template saved. Every existing device already matches this change.',
      );
      return EMPTY;
    }
    return this.dialog
      .open(ConfirmDialog, {
        data: {
          title: isCleared ? 'Template cleared' : 'Template saved',
          content: getApplyPrompt(differingChanges, changeDifferingDeviceCount),
          type: 'success',
          primaryButtonLabel: 'Review and apply\u2026',
          secondaryButtonLabel: 'Not now',
        },
      })
      .afterClosed()
      .pipe(
        // "Review and apply…" continues; "Not now" leaves the devices as
        // they are.
        filter((result) => result === 'primary'),
        map(
          (): DeviceConfigTemplateApplyDialogData => ({
            kind: 'changes',
            changes: differingChanges,
          }),
        ),
      );
  }
}
