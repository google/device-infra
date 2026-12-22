import {TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {Subject} from 'rxjs';

import {DimensionList} from '../../core/models/device_config_models';
import {ConfirmDialog} from '../../shared/components/confirm_dialog/confirm_dialog';
import {SnackBarService} from '../../shared/services/snackbar_service';
import {DeviceConfigTemplateApplyDialog} from './apply_dialog/device_config_template_apply_dialog';
import {DeviceConfigTemplateFlow} from './device_config_template_flow';
import {DeviceConfigTemplateDialog} from './template_dialog/device_config_template_dialog';
import {DeviceConfigTemplateDialogResult} from './template_dialog/device_config_template_dialog_utils';

describe('DeviceConfigTemplateFlow', () => {
  let flow: DeviceConfigTemplateFlow;
  let onUpdated: jasmine.Spy;
  let updated: boolean;
  let mockDialog: jasmine.SpyObj<MatDialog>;
  let mockSnackBar: jasmine.SpyObj<SnackBarService>;
  /** Emits what the opened Device config template dialog closes with. */
  let templateResult: Subject<DeviceConfigTemplateDialogResult | undefined>;
  /** Emits the button the user picks in the opened confirmation dialog. */
  let confirmResult: Subject<string>;
  /** Emits what the opened Apply template changes dialog closes with. */
  let applyResult: Subject<string | undefined>;

  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const RECOVERY = {
    name: 'recovery',
    dimensionList: SUPPORTED,
    values: ['wipe'],
  };
  const RECOVERY_CHANGE = {
    name: 'recovery',
    dimensionList: SUPPORTED,
    addedValues: ['wipe'],
    differingDeviceCount: 12,
  };
  const SAVED = {deviceConfigTemplate: {dimensions: [RECOVERY]}};

  function createDialogRef(result: Subject<unknown>): MatDialogRef<unknown> {
    const dialogRef = jasmine.createSpyObj<MatDialogRef<unknown>>(
      'MatDialogRef',
      ['afterClosed'],
    );
    dialogRef.componentInstance = {hasUpdates: () => updated};
    dialogRef.afterClosed.and.returnValue(result);
    return dialogRef;
  }

  beforeEach(() => {
    templateResult = new Subject();
    confirmResult = new Subject();
    applyResult = new Subject();
    const results = new Map<unknown, Subject<unknown>>([
      [DeviceConfigTemplateDialog, templateResult as Subject<unknown>],
      [ConfirmDialog, confirmResult as Subject<unknown>],
      [DeviceConfigTemplateApplyDialog, applyResult as Subject<unknown>],
    ]);
    mockDialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    mockDialog.open.and.callFake((component: unknown) =>
      createDialogRef(results.get(component)!),
    );
    mockSnackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showSuccess',
    ]);

    TestBed.configureTestingModule({
      providers: [
        {provide: MatDialog, useValue: mockDialog},
        {provide: SnackBarService, useValue: mockSnackBar},
      ],
    });
    flow = TestBed.inject(DeviceConfigTemplateFlow);
    updated = false;
    onUpdated = jasmine.createSpy('onUpdated');
    flow.open(onUpdated);
  });

  it('opens the Device config template dialog', () => {
    expect(mockDialog.open).toHaveBeenCalledOnceWith(
      DeviceConfigTemplateDialog,
      {autoFocus: false},
    );
  });

  it('ends when the dialog closes without a change', () => {
    templateResult.next(undefined);

    expect(mockDialog.open).toHaveBeenCalledTimes(1);
    expect(mockSnackBar.showSuccess).not.toHaveBeenCalled();
  });

  it('tells that the template is saved when no existing device differs', () => {
    templateResult.next({kind: 'updated', response: SAVED});

    expect(mockSnackBar.showSuccess).toHaveBeenCalledOnceWith(
      'Template saved. Every existing device already matches this change.',
    );
    expect(mockDialog.open).toHaveBeenCalledTimes(1);
  });

  it('tells that the template is cleared when no existing device differs', () => {
    templateResult.next({kind: 'updated', response: {}});

    expect(mockSnackBar.showSuccess).toHaveBeenCalledOnceWith(
      'Template cleared.',
    );
  });

  describe('when existing devices differ from the saved changes', () => {
    beforeEach(() => {
      templateResult.next({
        kind: 'updated',
        response: {
          ...SAVED,
          changes: [
            RECOVERY_CHANGE,
            {name: 'label', dimensionList: SUPPORTED, differingDeviceCount: 0},
            {name: 'pool', dimensionList: SUPPORTED, removedValues: ['old']},
          ],
          changeDifferingDeviceCount: 12,
        },
      });
    });

    it('asks whether to apply the changes to them', () => {
      expect(mockSnackBar.showSuccess).not.toHaveBeenCalled();
      expect(mockDialog.open.calls.mostRecent().args).toEqual([
        ConfirmDialog,
        {
          data: {
            title: 'Template saved',
            content:
              'Apply this change to the 12 existing devices that differ?',
            type: 'success',
            primaryButtonLabel: 'Review and apply\u2026',
            secondaryButtonLabel: 'Not now',
          },
        },
      ]);
    });

    it('opens the review of the changes on Review and apply', () => {
      confirmResult.next('primary');

      expect(mockDialog.open.calls.mostRecent().args).toEqual([
        DeviceConfigTemplateApplyDialog,
        {
          data: {kind: 'changes', changes: [RECOVERY_CHANGE]},
          autoFocus: false,
        },
      ]);
    });

    it('leaves the existing devices as they are on Not now', () => {
      confirmResult.next('secondary');

      expect(mockDialog.open).toHaveBeenCalledTimes(2);
    });
  });

  it('asks whether to remove the dimensions of a cleared template', () => {
    templateResult.next({
      kind: 'updated',
      response: {
        changes: [
          {
            name: 'pool',
            dimensionList: SUPPORTED,
            removedValues: ['shared'],
            differingDeviceCount: 3,
          },
        ],
        changeDifferingDeviceCount: 3,
      },
    });

    expect(mockDialog.open.calls.mostRecent().args).toEqual([
      ConfirmDialog,
      {
        data: {
          title: 'Template cleared',
          content: 'Remove pool from the 3 existing devices that have it?',
          type: 'success',
          primaryButtonLabel: 'Review and apply\u2026',
          secondaryButtonLabel: 'Not now',
        },
      },
    ]);
  });

  describe('when a saved dimension is applied', () => {
    beforeEach(() => {
      templateResult.next({
        kind: 'apply',
        dimension: {name: 'recovery', dimensionList: SUPPORTED},
      });
    });

    it('opens the review of the devices that differ from it', () => {
      expect(mockDialog.open.calls.mostRecent().args).toEqual([
        DeviceConfigTemplateApplyDialog,
        {
          data: {
            kind: 'saved',
            dimension: {name: 'recovery', dimensionList: SUPPORTED},
          },
          autoFocus: false,
        },
      ]);
    });

    it('opens the Device config template dialog again on Back', () => {
      applyResult.next('back');

      expect(mockDialog.open.calls.mostRecent().args).toEqual([
        DeviceConfigTemplateDialog,
        {autoFocus: false},
      ]);
    });

    it('notifies only after the updated dialog closes', () => {
      updated = true;
      expect(onUpdated).not.toHaveBeenCalled();
      applyResult.next(undefined);
      expect(onUpdated).toHaveBeenCalledTimes(1);
    });

    it('ends when the review is closed', () => {
      applyResult.next(undefined);
      expect(onUpdated).not.toHaveBeenCalled();

      expect(mockDialog.open).toHaveBeenCalledTimes(2);
    });
  });
});
