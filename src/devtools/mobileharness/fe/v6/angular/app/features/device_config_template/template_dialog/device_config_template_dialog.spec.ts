import {
  ApplicationRef,
  getDebugNode,
  provideZonelessChangeDetection,
} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {
  DimensionList,
  GetDeviceConfigTemplateResponse,
  UpdateDeviceConfigTemplateResponse,
} from '../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {DimensionFormComponent} from '../../../shared/components/config_common/dimension_form/dimension_form';
import {ConfirmDialog} from '../../../shared/components/confirm_dialog/confirm_dialog';
import {DeviceConfigTemplateDialog} from './device_config_template_dialog';

describe('DeviceConfigTemplateDialog', () => {
  /** The container element of the opened dialog. */
  let root: HTMLElement;
  let mockConfigService: jasmine.SpyObj<ConfigService>;
  let dialogRef: MatDialogRef<DeviceConfigTemplateDialog>;
  /** Spies on the dialogs that the opened dialog opens itself. */
  let dialogOpenSpy: jasmine.Spy;
  let confirmDialogRef: jasmine.SpyObj<MatDialogRef<ConfirmDialog>>;
  /** Emits the button the user picks in the opened confirmation dialog. */
  let confirmResult: Subject<string>;

  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

  const EMPTY_TEMPLATE: GetDeviceConfigTemplateResponse = {
    deviceConfigTemplate: {dimensions: []},
    curatedDimensions: [{dimensionName: 'recovery', dimensionList: SUPPORTED}],
    candidateKeys: [
      {dimensionName: 'label', dimensionList: SUPPORTED, deviceCount: 3},
    ],
    blockedDimensionNames: ['model'],
  };

  const SAVED_TEMPLATE: GetDeviceConfigTemplateResponse = {
    ...EMPTY_TEMPLATE,
    deviceConfigTemplate: {
      dimensions: [
        {
          name: 'recovery',
          dimensionList: SUPPORTED,
          values: ['wipe', 'test_harness'],
          differingDeviceCount: 12,
        },
        {
          name: 'label',
          dimensionList: SUPPORTED,
          values: ['lab_a'],
          differingDeviceCount: 1,
        },
        {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
      ],
    },
    deviceCount: 98,
  };

  /** Runs change detection on the opened dialog, which lives in an overlay. */
  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  function getText(): string {
    return root.textContent ?? '';
  }

  function getButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === label,
    );
  }

  function getForm(): DimensionFormComponent | undefined {
    const form = root.querySelector('app-dimension-form');
    return form ? getDebugNode(form)?.componentInstance : undefined;
  }

  function clickBackdrop(): void {
    document.querySelector<HTMLElement>('.cdk-overlay-backdrop')!.click();
  }

  function pressEscape(): void {
    document.body.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
  }

  /** Returns the cell texts of each row of the read-only template. */
  function getOverviewRows(): string[][] {
    const rows = Array.from(
      root.querySelectorAll<HTMLElement>('.adt-overview-row'),
    );
    return rows.map((row) =>
      Array.from(
        row.querySelectorAll(
          '.adt-overview-key, .adt-overview-chip, .adt-overview-drift, .adt-overview-differs',
        ),
        (cell) => (cell.textContent ?? '').replace('chevron_right', '').trim(),
      ),
    );
  }

  /** Waits for the data the dialog loads, then renders it. */
  async function settle(): Promise<void> {
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
  }

  /** Opens the dialog; from then on, the dialogs it opens are spied on. */
  async function openDialog(): Promise<void> {
    dialogOpenSpy.and.callThrough();
    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent<DeviceConfigTemplateDialog>(
        DeviceConfigTemplateDialog,
        {autoFocus: false},
      ),
    );
    opener.detectChanges();
    dialogOpenSpy.calls.reset();
    dialogOpenSpy.and.returnValue(confirmDialogRef);
    dialogRef = opener.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    const containers = document.querySelectorAll<HTMLElement>(
      'mat-dialog-container',
    );
    root = containers[containers.length - 1];
    await settle();
  }

  /** Opens the dialog on the given template; an empty one by default. */
  async function open(template = EMPTY_TEMPLATE): Promise<void> {
    mockConfigService.getDeviceConfigTemplate.and.returnValue(of(template));
    await openDialog();
  }

  /** Adds the Supported dimension recovery: wipe in the editor. */
  function addRecovery(): void {
    const form = getForm()!;
    form.addRow(SUPPORTED);
    form.setRowName(0, 'recovery');
    form.setRowValues(0, ['wipe']);
    detectChanges();
  }

  beforeEach(async () => {
    mockConfigService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getDeviceConfigTemplate',
      'updateDeviceConfigTemplate',
      'getDimensionValueSuggestions',
    ]);
    mockConfigService.getDimensionValueSuggestions.and.returnValue(
      of({candidateValues: []}),
    );
    confirmResult = new Subject<string>();
    confirmDialogRef = jasmine.createSpyObj<MatDialogRef<ConfirmDialog>>(
      'MatDialogRef',
      ['afterClosed'],
    );
    confirmDialogRef.afterClosed.and.returnValue(confirmResult);

    await TestBed.configureTestingModule({
      imports: [
        DeviceConfigTemplateDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: mockConfigService},
      ],
    }).compileComponents();
    dialogOpenSpy = spyOn(TestBed.inject(MatDialog), 'open');
  });

  it('opens an empty template in the editor with Save template disabled', async () => {
    await open();

    expect(getText()).toContain('Device config template');
    expect(getText()).toContain('No supported dimensions in template.');
    expect(getText()).toContain('No required dimensions in template.');
    expect(getButton('Cancel')).toBeDefined();
    expect(getButton('Save template')?.disabled).toBeTrue();
  });

  it('passes the loaded template data to the dimension editor', async () => {
    await open();

    const form = getForm()!;
    expect(form.dimensions()).toEqual([]);
    expect(form.curatedDimensions()).toEqual(EMPTY_TEMPLATE.curatedDimensions!);
    expect(form.candidateKeys()).toEqual(EMPTY_TEMPLATE.candidateKeys!);
    expect(form.blockedDimensionNames()).toEqual(['model']);
  });

  it('offers only to close while the template loads', async () => {
    const template = new Subject<GetDeviceConfigTemplateResponse>();
    mockConfigService.getDeviceConfigTemplate.and.returnValue(template);

    const opening = openDialog();
    detectChanges();

    expect(getButton('Close')).toBeDefined();
    expect(getButton('Cancel')).toBeUndefined();
    expect(getButton('Save template')).toBeUndefined();

    template.next(EMPTY_TEMPLATE);
    template.complete();
    await opening;

    expect(getButton('Save template')).toBeDefined();
  });

  it('shows the load error and offers only to close', async () => {
    mockConfigService.getDeviceConfigTemplate.and.returnValue(
      throwError(() => ({error: {message: 'Request failed (503)'}})),
    );

    await openDialog();

    expect(getText()).toContain("Couldn't load the template.");
    expect(getText()).toContain('Request failed (503)');
    expect(getButton('Save template')).toBeUndefined();
    expect(getButton('Retry')).toBeUndefined();

    getButton('Close')!.click();

    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  it('closes the dialog on Cancel when no template is saved', async () => {
    await open();

    getButton('Cancel')!.click();

    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  describe('saved template', () => {
    beforeEach(async () => {
      await open(SAVED_TEMPLATE);
    });

    it('opens read-only with how many devices differ from each dimension', () => {
      expect(getOverviewRows()).toEqual([
        ['recovery', 'wipe', 'test_harness', '12 devices differ'],
        ['label', 'lab_a', '1 device differs'],
        ['pool', 'shared', 'Matches all 98 devices'],
      ]);
      expect(getForm()).toBeUndefined();
      expect(getButton('Close')).toBeDefined();
      expect(getButton('Save template')).toBeUndefined();
    });

    it('formats large device counts', async () => {
      await open({
        ...SAVED_TEMPLATE,
        deviceConfigTemplate: {
          dimensions: [
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              values: ['wipe'],
              differingDeviceCount: 1200,
            },
            {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
          ],
        },
        deviceCount: 5000,
      });

      expect(getOverviewRows()).toEqual([
        ['recovery', 'wipe', '1,200 devices differ'],
        ['pool', 'shared', 'Matches all 5,000 devices'],
      ]);
    });

    it('tells that the only device matches', async () => {
      await open({
        ...SAVED_TEMPLATE,
        deviceConfigTemplate: {
          dimensions: [
            {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
          ],
        },
        deviceCount: 1,
      });

      expect(getOverviewRows()).toEqual([
        ['pool', 'shared', 'Matches 1 device'],
      ]);
    });

    it('tells nothing about devices when the controller has none', async () => {
      await open({
        ...SAVED_TEMPLATE,
        deviceConfigTemplate: {
          dimensions: [
            {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
          ],
        },
        deviceCount: 0,
      });

      expect(getOverviewRows()).toEqual([['pool', 'shared']]);
    });

    it('shows the empty copy for a dimension list without dimensions', async () => {
      await open({
        ...SAVED_TEMPLATE,
        deviceConfigTemplate: {
          dimensions: [
            {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
          ],
        },
      });

      expect(getText()).not.toContain('No supported dimensions in template.');
      expect(getText()).toContain('No required dimensions in template.');
    });

    it('closes to apply a dimension to the devices that differ from it', () => {
      root.querySelector<HTMLElement>('.adt-overview-differs')!.click();

      expect(dialogRef.close).toHaveBeenCalledOnceWith({
        kind: 'apply',
        dimension: {name: 'recovery', dimensionList: SUPPORTED},
      });
      expect(dialogOpenSpy).not.toHaveBeenCalled();
    });

    it('opens the editor with the saved dimensions on Edit template', () => {
      getButton('Edit template')!.click();
      detectChanges();

      expect(getText()).toContain('Edit device config template');
      expect(getOverviewRows()).toEqual([]);
      expect(
        getForm()!
          .draft()
          .map((dimension) => dimension.name),
      ).toEqual(['recovery', 'label', 'pool']);
      expect(getButton('Save template')?.disabled).toBeTrue();
    });

    it('returns to the read-only template on Cancel', () => {
      getButton('Edit template')!.click();
      detectChanges();

      getButton('Cancel')!.click();
      detectChanges();

      expect(dialogOpenSpy).not.toHaveBeenCalled();
      expect(dialogRef.close).not.toHaveBeenCalled();
      expect(getOverviewRows().length).toBe(3);
    });
  });

  describe('unsaved edits', () => {
    const DISCARD_DIALOG = {
      data: {
        title: 'Discard changes?',
        content: 'Your edits to the device config template are not saved.',
        type: 'warning',
        primaryButtonLabel: 'Discard',
        secondaryButtonLabel: 'Keep editing',
      },
    };

    beforeEach(async () => {
      await open(SAVED_TEMPLATE);
      getButton('Edit template')!.click();
      detectChanges();
      getForm()!.setRowValues(0, ['wipe']);
      detectChanges();
    });

    it('are dropped on Cancel once the user confirms', () => {
      getButton('Cancel')!.click();
      detectChanges();

      expect(dialogOpenSpy).toHaveBeenCalledOnceWith(
        ConfirmDialog,
        DISCARD_DIALOG,
      );
      expect(getForm()).toBeDefined();

      confirmResult.next('primary');
      detectChanges();

      expect(getOverviewRows()[0]).toEqual([
        'recovery',
        'wipe',
        'test_harness',
        '12 devices differ',
      ]);
      expect(dialogRef.close).not.toHaveBeenCalled();
    });

    it('are kept when the user chooses to keep editing', () => {
      getButton('Cancel')!.click();
      confirmResult.next('secondary');
      detectChanges();

      expect(getForm()!.draft()[0].values).toEqual(['wipe']);
      expect(dialogRef.close).not.toHaveBeenCalled();
    });

    it('ask for confirmation before the dialog closes', () => {
      root.querySelector<HTMLElement>('.close-button')!.click();
      clickBackdrop();
      pressEscape();

      expect(dialogOpenSpy).toHaveBeenCalledTimes(3);
      expect(dialogRef.close).not.toHaveBeenCalled();

      confirmResult.next('primary');

      expect(dialogRef.close).toHaveBeenCalled();
    });
  });

  describe('clearing', () => {
    let saveResponse: Subject<UpdateDeviceConfigTemplateResponse>;

    beforeEach(async () => {
      saveResponse = new Subject<UpdateDeviceConfigTemplateResponse>();
      mockConfigService.updateDeviceConfigTemplate.and.returnValue(
        saveResponse,
      );
      await open(SAVED_TEMPLATE);
      getButton('Clear template')!.click();
    });

    it('asks for confirmation first', () => {
      expect(dialogOpenSpy).toHaveBeenCalledOnceWith(ConfirmDialog, {
        data: {
          title: 'Clear template?',
          content:
            'New devices will no longer get dimensions from the template. ' +
            'Next you can choose whether to remove them from existing ' +
            'devices too.',
          type: 'error',
          customIcon: 'delete',
          primaryButtonLabel: 'Clear template',
          secondaryButtonLabel: 'Cancel',
        },
      });

      confirmResult.next('secondary');

      expect(
        mockConfigService.updateDeviceConfigTemplate,
      ).not.toHaveBeenCalled();
    });

    it('saves a template without dimensions and closes with the response', () => {
      confirmResult.next('primary');
      detectChanges();

      expect(
        mockConfigService.updateDeviceConfigTemplate,
      ).toHaveBeenCalledOnceWith({dimensions: []});
      expect(getButton('Clearing\u2026')?.disabled).toBeTrue();
      expect(getButton('Edit template')?.disabled).toBeTrue();

      const updated = {
        changes: [{name: 'pool', dimensionList: REQUIRED, values: []}],
        changeDifferingDeviceCount: 3,
      };
      saveResponse.next(updated);

      expect(dialogRef.close).toHaveBeenCalledOnceWith({
        kind: 'updated',
        response: updated,
      });
    });

    it('shows why clearing failed and keeps the template', () => {
      confirmResult.next('primary');
      saveResponse.error({error: {message: 'Request failed (503)'}});
      detectChanges();

      expect(getText()).toContain("Couldn't clear the template. Try again.");
      expect(getText()).toContain('Request failed (503)');
      expect(getOverviewRows().length).toBe(3);
      expect(getButton('Clear template')?.disabled).toBeFalse();
    });

    it('does not carry the error of clearing into the editor', () => {
      confirmResult.next('primary');
      saveResponse.error({error: {message: 'Request failed (503)'}});
      detectChanges();

      getButton('Edit template')!.click();
      detectChanges();

      expect(getText()).not.toContain('Request failed (503)');
      expect(getText()).not.toContain("Couldn't save the template.");
    });
  });

  it('saves existing chips, pasted quoted values and the next value committed on blur', async () => {
    await open({
      ...EMPTY_TEMPLATE,
      deviceConfigTemplate: {
        dimensions: [
          {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
        ],
      },
    });
    getButton('Edit template')!.click();
    await settle();
    mockConfigService.updateDeviceConfigTemplate.and.returnValue(
      new Subject<UpdateDeviceConfigTemplateResponse>(),
    );
    const input = root.querySelector<HTMLInputElement>('.dfm-value-input')!;
    input.focus();
    await settle();
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/plain', `"lab, spare"; '"lab"'\n"'lab'"`);
    const paste = new ClipboardEvent('paste', {
      clipboardData,
      cancelable: true,
      bubbles: true,
    });
    input.dispatchEvent(paste);
    expect(paste.defaultPrevented).toBeTrue();
    await settle();
    expect(input.value).toBe('');

    input.value += "it's ready";
    input.dispatchEvent(new Event('input', {bubbles: true}));
    await settle();
    input.blur();
    await settle();
    expect(input.value).toBe('');

    getButton('Save template')!.click();
    expect(
      mockConfigService.updateDeviceConfigTemplate,
    ).toHaveBeenCalledOnceWith({
      dimensions: [
        {
          name: 'recovery',
          dimensionList: SUPPORTED,
          values: ['wipe', 'lab, spare', '"lab"', "'lab'", "it's ready"],
        },
      ],
    });
  });

  describe('saving', () => {
    let saveResponse: Subject<UpdateDeviceConfigTemplateResponse>;

    beforeEach(async () => {
      saveResponse = new Subject<UpdateDeviceConfigTemplateResponse>();
      mockConfigService.updateDeviceConfigTemplate.and.returnValue(
        saveResponse,
      );
      await open();
      addRecovery();
    });

    it('sends the edited dimensions', () => {
      getButton('Save template')!.click();

      expect(
        mockConfigService.updateDeviceConfigTemplate,
      ).toHaveBeenCalledOnceWith({
        dimensions: [
          {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
        ],
      });
    });

    it('locks the dialog until the template is saved', () => {
      getButton('Save template')!.click();
      detectChanges();

      expect(getButton('Save template')?.disabled).toBeTrue();
      expect(getButton('Cancel')?.disabled).toBeTrue();
      expect(root.querySelector('.adt-body')!.hasAttribute('inert')).toBeTrue();
      clickBackdrop();
      expect(dialogRef.close).not.toHaveBeenCalled();
    });

    it('closes with the response once the template is saved', () => {
      const updated = {
        changes: [
          {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
        ],
        changeDifferingDeviceCount: 12,
      };
      getButton('Save template')!.click();
      saveResponse.next(updated);

      expect(dialogRef.close).toHaveBeenCalledOnceWith({
        kind: 'updated',
        response: updated,
      });
      expect(dialogOpenSpy).not.toHaveBeenCalled();
    });

    it('shows why saving failed and keeps the edits for another try', () => {
      getButton('Save template')!.click();
      saveResponse.error({error: {message: 'Request failed (503)'}});
      detectChanges();

      expect(getText()).toContain("Couldn't save the template. Try again.");
      expect(getText()).toContain('Request failed (503)');
      expect(dialogRef.close).not.toHaveBeenCalled();
      expect(getButton('Cancel')?.disabled).toBeFalse();
      expect(getButton('Save template')?.disabled).toBeFalse();
      expect(getForm()!.draft()).toEqual([
        {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
      ]);
    });
  });
});
