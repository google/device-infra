/**
 * @fileoverview The ATS device config template flow: the Device config
 * template dialog and what follows it. After the template changed, the user
 * is asked whether to apply the changes to the existing devices that differ
 * from them, and reviews them in the Apply template changes dialog.
 */

import {Injectable, inject} from '@angular/core';
import {MatDialog} from '@angular/material/dialog';
import {Observable} from 'rxjs';
import {filter, switchMap} from 'rxjs/operators';

import {
  TemplateDimension,
  UpdateDeviceConfigTemplateResponse,
} from '../../core/models/device_config_models';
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
   * Opens the Device config template dialog and continues with what the user
   * did in it.
   */
  open(): void {
    this.dialog
      .open<DeviceConfigTemplateDialog, void, DeviceConfigTemplateDialogResult>(
        DeviceConfigTemplateDialog,
        {autoFocus: false},
      )
      .afterClosed()
      .subscribe((result) => {
        if (result?.updated) {
          this.offerToApply(result.updated);
        } else if (result?.dimensionToApply) {
          this.applyDimension(result.dimensionToApply);
        }
      });
  }

  /**
   * Tells that the template is stored. When existing devices differ from the
   * changed dimensions, asks whether to apply the changes to them and opens
   * their review.
   */
  private offerToApply({
    deviceConfigTemplate,
    changes = [],
    changeDifferingDeviceCount = 0,
  }: UpdateDeviceConfigTemplateResponse): void {
    const isCleared = !deviceConfigTemplate?.dimensions?.length;
    if (changes.length === 0 || changeDifferingDeviceCount === 0) {
      this.snackBar.showSuccess(
        isCleared
          ? 'Template cleared.'
          : 'Template saved. Every existing device already matches this change.',
      );
      return;
    }
    this.dialog
      .open(ConfirmDialog, {
        data: {
          title: isCleared ? 'Template cleared' : 'Template saved',
          content: getApplyPrompt(changes, changeDifferingDeviceCount),
          type: 'success',
          primaryButtonLabel: 'Review and apply\u2026',
          secondaryButtonLabel: 'Not now',
        },
      })
      .afterClosed()
      .pipe(
        filter((result) => result === 'primary'),
        switchMap(() => this.openApplyDialog({changes})),
      )
      .subscribe();
  }

  /**
   * Opens the review of the devices that differ from a saved dimension. Back
   * in the review returns to the Device config template dialog.
   */
  private applyDimension({
    name,
    dimensionList,
    values,
  }: TemplateDimension): void {
    this.openApplyDialog({
      changes: [{name, dimensionList, values}],
      isForSavedTemplate: true,
    })
      .pipe(filter((result) => result === 'back'))
      .subscribe(() => {
        this.open();
      });
  }

  /** Opens the Apply template changes dialog; emits what it closes with. */
  private openApplyDialog(
    data: DeviceConfigTemplateApplyDialogData,
  ): Observable<DeviceConfigTemplateApplyDialogResult | undefined> {
    return this.dialog
      .open<
        DeviceConfigTemplateApplyDialog,
        DeviceConfigTemplateApplyDialogData,
        DeviceConfigTemplateApplyDialogResult
      >(DeviceConfigTemplateApplyDialog, {data, autoFocus: false})
      .afterClosed();
  }
}
