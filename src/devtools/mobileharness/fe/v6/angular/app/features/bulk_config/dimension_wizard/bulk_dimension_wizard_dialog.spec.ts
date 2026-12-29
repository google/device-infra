import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {DeferBlockBehavior, TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {
  DimensionList,
  GetBatchConfigDimensionKeySuggestionsResponse,
  GetBatchConfigDimensionStateResponse,
  PreviewBatchDeviceDimensionConfigUpdateResponse,
} from '../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {BulkDimensionWizardDialogData} from '../models/bulk_config_models';

import {BulkDimensionWizardDialog} from './bulk_dimension_wizard_dialog';

const DEV_1 = {deviceId: 'dev-1', hostName: 'host-a'};
const DEV_2 = {deviceId: 'dev-2', hostName: 'host-a'};
const DEV_3 = {deviceId: 'dev-3', hostName: 'host-b'};

describe('BulkDimensionWizardDialog', () => {
  /** The container element of the opened dialog. */
  let root: HTMLElement;
  let component: BulkDimensionWizardDialog;
  let mockConfigService: jasmine.SpyObj<ConfigService>;
  let mockDialogRef: MatDialogRef<BulkDimensionWizardDialog, unknown>;

  const devices = [DEV_1, DEV_2, DEV_3];
  let dialogData: BulkDimensionWizardDialogData;

  const MIXED: GetBatchConfigDimensionStateResponse = {
    groups: [
      {
        values: ['shared'],
        matchesTemplate: true,
        hostCount: 1,
        devices: [DEV_1],
      },
      {values: ['lab', 'spare'], hostCount: 1, devices: [DEV_2]},
      {values: [], hostCount: 1, devices: [DEV_3]},
    ],
    otherValueSuggestions: [{values: ['other'], usedOnOtherDevicesCount: 4}],
  };
  const ALL_SHARED: GetBatchConfigDimensionStateResponse = {
    groups: [{values: ['shared'], hostCount: 2, devices}],
  };
  const ALL_UNSET: GetBatchConfigDimensionStateResponse = {
    groups: [{values: [], hostCount: 2, devices}],
    templateSuggestion: {values: ['shared'], usedOnOtherDevicesCount: 0},
    otherValueSuggestions: [{values: ['other'], usedOnOtherDevicesCount: 4}],
  };

  /** Runs change detection on the opened dialog, which lives in an overlay. */
  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  /** Waits for the data the dialog loads, then renders it. */
  async function settle(): Promise<void> {
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
  }

  /** Opens the dialog without waiting for the current values. */
  function startOpening(): void {
    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent(BulkDimensionWizardDialog, {
        autoFocus: false,
        data: dialogData,
      }),
    );
    opener.detectChanges();
    mockDialogRef = opener.componentInstance.dialogRef;
    component = mockDialogRef.componentInstance;
    spyOn(mockDialogRef, 'close');
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    detectChanges();
  }

  async function open(): Promise<void> {
    startOpening();
    await settle();
  }

  function valueInput(): HTMLInputElement {
    return root.querySelector<HTMLInputElement>('.dfm-value-input')!;
  }

  function typeValue(value: string): void {
    const input = valueInput();
    input.value = value;
    input.dispatchEvent(new Event('input', {bubbles: true}));
    detectChanges();
  }

  /** Leaves the values input, which turns the typed text into values. */
  function leaveValueInput(): void {
    valueInput().dispatchEvent(new Event('blur'));
    detectChanges();
  }

  function getText(): string {
    return (root.textContent ?? '').replace(/\s+/g, ' ');
  }

  function getButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === label,
    );
  }

  function click(label: string): void {
    getButton(label)!.click();
    detectChanges();
  }

  function removeRadioInput(): HTMLInputElement {
    return document.body.querySelector<HTMLInputElement>(
      'mat-radio-button[value="remove"] input[type="radio"]',
    )!;
  }

  /** Sets the values on Choose action and goes to Review. */
  async function review(
    values: string[],
    preview: PreviewBatchDeviceDimensionConfigUpdateResponse,
  ): Promise<void> {
    mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
      of(preview),
    );
    component.editedValues.set(values);
    detectChanges();
    click('Next');
    await settle();
  }

  beforeEach(async () => {
    dialogData = {
      devices,
      dimension: {
        dimensionName: 'pool',
        dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
      },
    };
    mockConfigService = jasmine.createSpyObj('ConfigService', [
      'getBatchConfigDimensionKeySuggestions',
      'getBatchConfigDimensionState',
      'previewBatchDeviceDimensionConfigUpdate',
      'batchUpdateDeviceDimensionConfigs',
    ]);
    mockConfigService.getBatchConfigDimensionKeySuggestions.and.returnValue(
      of({
        suggestions: [
          {
            dimensionName: 'label',
            selectedDeviceCount: 3,
            fleetDeviceCount: 5,
            description: 'Lab label',
          },
          {dimensionName: 'team', selectedDeviceCount: 1, fleetDeviceCount: 1},
          {dimensionName: 'zone', selectedDeviceCount: 0, fleetDeviceCount: 4},
        ],
        blockedDimensionNames: ['model'],
      }),
    );
    mockConfigService.getBatchConfigDimensionState.and.returnValue(of(MIXED));
    mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
      of({groups: [], alreadyMatchesCount: 0}),
    );
    mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
      of({errors: {}}),
    );

    await TestBed.configureTestingModule({
      deferBlockBehavior: DeferBlockBehavior.Playthrough,
      imports: [
        BulkDimensionWizardDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: mockConfigService},
      ],
    }).compileComponents();
  });

  it('opens on Choose action and shows the groups in the order of the backend', async () => {
    await open();

    expect(root.querySelector('.config-title')?.textContent?.trim()).toBe(
      'Configure pool',
    );
    const subtitle = root.querySelector('app-config-selected-targets');
    expect(subtitle?.textContent).toContain('Required dimension for');
    expect(subtitle?.textContent).toContain('3 selected devices');
    expect(
      mockConfigService.getBatchConfigDimensionState,
    ).toHaveBeenCalledOnceWith({
      devices,
      dimensionName: 'pool',
      dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
    });
    const rows = Array.from(root.querySelectorAll('tr.cgt-row'), (row) =>
      (row.textContent ?? '').replace(/\s+/g, ' ').trim(),
    );
    expect(rows.length).toBe(3);
    expect(rows[0]).toContain('dev-1');
    expect(rows[0]).toContain('shared');
    expect(rows[0]).toContain('Matches device config template');
    expect(rows[1]).toContain('lab, spare');
    expect(rows[2]).toContain('Not set');
    expect(component.values()).toEqual([]);
    expect(getButton('Next')?.disabled).toBeTrue();
    expect(removeRadioInput().disabled).toBeFalse();
  });

  it('takes over the values of a group on Use and marks its row', async () => {
    await open();

    root.querySelectorAll<HTMLButtonElement>('.cgt-pick')[1].click();
    detectChanges();

    expect(component.values()).toEqual(['lab', 'spare']);
    expect(
      Array.from(root.querySelectorAll('mat-chip-row'), (chip) =>
        chip.textContent?.replace('close', '').trim(),
      ),
    ).toEqual(['lab', 'spare']);
    expect(root.querySelector('.cgt-row.is-selected')?.textContent).toContain(
      'lab, spare',
    );
    expect(getButton('Next')?.disabled).toBeFalse();
  });

  it('prefills the shared values and enables Next only once they change', async () => {
    mockConfigService.getBatchConfigDimensionState.and.returnValue(
      of(ALL_SHARED),
    );
    await open();

    expect(component.values()).toEqual(['shared']);
    expect(root.querySelector('.cgt-table')).toBeNull();
    expect(getText()).toContain(
      'All 3 selected devices currently have shared. Edit to update.',
    );
    expect(getButton('Next')?.disabled).toBeTrue();

    component.editText('extra');
    detectChanges();

    expect(getButton('Next')?.disabled).toBeFalse();
    expect(getText()).not.toContain('Edit to update.');
  });

  it('only suggests selecting another value while choices are available', async () => {
    mockConfigService.getBatchConfigDimensionState.and.returnValue(
      of({...ALL_SHARED, templateSuggestion: {values: ['other']}}),
    );
    await open();
    expect(getText()).toContain('Edit or select another value.');

    typeValue('extra');
    typeValue('');
    expect(component.values()).toEqual(['shared']);
    expect(getText()).not.toContain('Edit or select another value.');
    expect(getText()).toContain('Edit to update.');
    expect(getButton('Next')?.disabled).toBeTrue();
  });

  it('does not merge a late prefill into a typed value', async () => {
    const state = new Subject<GetBatchConfigDimensionStateResponse>();
    mockConfigService.getBatchConfigDimensionState.and.returnValue(state);
    startOpening();
    typeValue('dedicated');
    state.next(ALL_SHARED);
    state.complete();
    await settle();

    expect(component.values()).toEqual([]);
    expect(valueInput().value).toBe('dedicated');
    click('Next');
    await settle();
    const preview = mockConfigService.previewBatchDeviceDimensionConfigUpdate;
    expect(preview.calls.mostRecent().args[0].target).toEqual({
      valueList: {values: ['dedicated']},
    });
  });

  it('clears rejected text along with the chips and refocuses', async () => {
    await open();
    root.querySelectorAll<HTMLButtonElement>('.cgt-pick')[1].click();
    detectChanges();
    typeValue('regex:.*');
    leaveValueInput();
    expect(
      root.querySelector('app-dimension-values-input [role="alert"]'),
    ).not.toBeNull();
    click('Clear values');
    await settle();

    expect(component.values()).toEqual([]);
    expect(valueInput().value).toBe('');
    expect(
      root.querySelector('app-dimension-values-input [role="alert"]'),
    ).toBeNull();
    expect(document.activeElement).toBe(valueInput());
    expect(getButton('Next')?.disabled).toBeTrue();
  });

  it('clears the shared validation error when using a current value set', async () => {
    await open();
    typeValue('exclude');
    leaveValueInput();
    expect(root.querySelector('[role="alert"]')?.textContent).toContain(
      'exclude',
    );

    root.querySelector<HTMLButtonElement>('.cgt-pick')!.click();
    await settle();
    expect(root.querySelector('[role="alert"]')).toBeNull();
    expect(component.values()).toEqual(['shared']);
    expect(valueInput().value).toBe('');
    expect(getButton('Next')?.disabled).toBeFalse();
  });

  it('hides the context hint while an unrepresentable paste error is shown', async () => {
    mockConfigService.getBatchConfigDimensionState.and.returnValue(
      of(ALL_SHARED),
    );
    await open();
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/plain', '"north\nsouth",exclude');
    valueInput().dispatchEvent(
      new ClipboardEvent('paste', {clipboardData, cancelable: true}),
    );
    detectChanges();

    expect(getText()).toContain('Nothing pasted');
    expect(getText()).not.toContain('currently have shared');
    expect(component.values()).toEqual(['shared']);
    typeValue('new');
    expect(getText()).toContain('currently have shared');
  });

  it('previews and applies quoted paste and the next value committed on blur', async () => {
    await open();
    mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
      of({groups: [{devices: [DEV_2, DEV_3]}], alreadyMatchesCount: 1}),
    );
    const input = valueInput();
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

    click('Next');
    await settle();
    const change = {
      dimensionName: 'pool',
      dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
      target: {
        valueList: {values: ['lab, spare', '"lab"', "'lab'", "it's ready"]},
      },
    };
    expect(
      mockConfigService.previewBatchDeviceDimensionConfigUpdate,
    ).toHaveBeenCalledOnceWith({...change, devices});

    click('Apply to 2 devices');
    await settle();
    expect(
      mockConfigService.batchUpdateDeviceDimensionConfigs,
    ).toHaveBeenCalledOnceWith({...change, devices: [DEV_2, DEV_3]});
  });

  it('pastes multiple lines and preserves quoted separators', async () => {
    await open();
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/plain', `lab\r\n"a,b"; 'x;y'\nlab`);
    valueInput().dispatchEvent(
      new ClipboardEvent('paste', {clipboardData, cancelable: true}),
    );
    detectChanges();

    expect(component.values()).toEqual(['lab', 'a,b', 'x;y']);
    expect(valueInput().value).toBe('');
  });

  it('commits a separator only outside a quoted value', async () => {
    await open();
    typeValue('"a');
    const comma = new KeyboardEvent('keydown', {key: ',', cancelable: true});
    valueInput().dispatchEvent(comma);
    expect(comma.defaultPrevented).toBeFalse();
    expect(component.values()).toEqual([]);

    typeValue('"a,b"');
    const end = new KeyboardEvent('keydown', {key: ';', cancelable: true});
    valueInput().dispatchEvent(end);
    detectChanges();
    expect(end.defaultPrevented).toBeTrue();
    expect(component.values()).toEqual(['a,b']);
    expect(valueInput().value).toBe('');
  });

  it('does not add part of a paste containing a reserved value', async () => {
    await open();
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/plain', 'one\nexclude\ntwo');
    valueInput().dispatchEvent(
      new ClipboardEvent('paste', {clipboardData, cancelable: true}),
    );
    detectChanges();
    expect(component.values()).toEqual([]);
    expect(valueInput().value).toBe('one, exclude, two');
    expect(
      root.querySelector('app-dimension-values-input [role="alert"]')
        ?.textContent,
    ).toContain('exclude');
    expect(getButton('Next')?.disabled).toBeTrue();
  });

  it('hides whole sets after edits until the user filters', async () => {
    mockConfigService.getBatchConfigDimensionState.and.returnValue(
      of({...ALL_SHARED, otherValueSuggestions: MIXED.otherValueSuggestions}),
    );
    await open();
    valueInput().focus();
    await settle();
    expect(document.querySelector('mat-option')).not.toBeNull();
    typeValue('extra');
    valueInput().blur();
    await settle();
    expect(component.values()).toEqual(['shared', 'extra']);
    valueInput().focus();
    await settle();
    expect(document.querySelector('mat-option')).toBeNull();
    typeValue('oth');
    await settle();
    const option = document.querySelector('mat-option');
    expect(option?.textContent).toContain('other');
  });

  it('disables Remove when the dimension is set on no selected device', async () => {
    mockConfigService.getBatchConfigDimensionState.and.returnValue(
      of(ALL_UNSET),
    );
    await open();

    expect(removeRadioInput().disabled).toBeTrue();
    expect(getText()).toContain(
      'Not currently set on any of the 3 selected devices.',
    );
    expect(
      root.querySelector<HTMLInputElement>('.dfm-value-input')?.placeholder,
    ).toBe('Enter or choose a value');
  });

  it('refuses a typed value that cannot be stored', async () => {
    await open();

    typeValue('regex:.*');

    // Refused once the text would become a value; Next is off before that.
    expect(
      root.querySelector('app-dimension-values-input [role="alert"]'),
    ).toBeNull();
    expect(getButton('Next')?.disabled).toBeTrue();

    leaveValueInput();

    expect(
      root.querySelector('app-dimension-values-input [role="alert"]')
        ?.textContent,
    ).toContain('"regex:.*" is reserved for job matching');
    expect(getButton('Next')?.disabled).toBeTrue();
  });

  it('reports a failed load and still lets typed values go to Review', async () => {
    mockConfigService.getBatchConfigDimensionState.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );
    await open();

    expect(root.querySelector('[role="alert"]')?.textContent).toContain(
      'Config server unavailable',
    );
    expect(removeRadioInput().disabled).toBeTrue();

    component.editText('shared');
    detectChanges();

    expect(getButton('Next')?.disabled).toBeFalse();
  });

  it('stays on Choose action and says why when the preview fails', async () => {
    await open();
    mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );
    component.editedValues.set(['shared']);
    detectChanges();

    click('Next');
    await settle();

    expect(component.state()).toBe('action');
    expect(
      root.querySelector('app-bulk-dimension-action-step[inert]'),
    ).toBeNull();
    expect(root.querySelector('[role="alert"]')?.textContent).toContain(
      'Failed to check device dimension status: Config server unavailable',
    );
    expect(component.values()).toEqual(['shared']);
  });

  it('reviews the devices that would change, grouped, with every device selected', async () => {
    await open();
    await review(['shared'], {
      groups: [
        {
          removedValues: ['lab', 'spare'],
          addedValues: ['shared'],
          hostCount: 1,
          devices: [DEV_2],
        },
        {addedValues: ['shared'], hostCount: 1, devices: [DEV_3]},
      ],
      alreadyMatchesCount: 1,
    });

    expect(
      mockConfigService.previewBatchDeviceDimensionConfigUpdate,
    ).toHaveBeenCalledOnceWith({
      devices,
      dimensionName: 'pool',
      dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
      target: {valueList: {values: ['shared']}},
    });
    expect(component.state()).toBe('review');
    const summary = root.querySelector('app-dimension-target-summary');
    expect(summary?.textContent).toContain('Required dimension');
    expect(summary?.textContent).toContain('shared');
    expect(summary?.textContent).toContain(
      'Tests must explicitly request matching pool values to use these devices.',
    );
    expect(getText()).toContain(
      'Devices are grouped by their current pool values.',
    );
    expect(root.querySelector('.sgt-head-row')?.textContent).toContain(
      'Changes to current pool',
    );
    expect(root.querySelectorAll('.sgt-row:not(.sgt-head-row)').length).toBe(2);
    expect(component.selectedDeviceKeys().size).toBe(2);
    expect(getText()).toContain('1 selected device already has this value.');
    expect(getButton('Apply to 2 devices')?.disabled).toBeFalse();
  });

  it('reviews and applies the values that were previewed, not a later edit', async () => {
    await open();
    const preview =
      new Subject<PreviewBatchDeviceDimensionConfigUpdateResponse>();
    mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
      preview,
    );
    component.editedValues.set(['shared']);
    detectChanges();
    click('Next');

    expect(
      root.querySelector('app-bulk-dimension-action-step[inert]'),
    ).not.toBeNull();
    expect(getButton('Next')?.disabled).toBeTrue();
    expect(getButton('Cancel')?.disabled).toBeFalse();
    const close = root.querySelector<HTMLButtonElement>(
      'button[aria-label="Close dialog"]',
    );
    expect(close?.disabled).toBeFalse();
    // A programmatic edit cannot change the snapshot being previewed.
    component.editedValues.set(['edited']);
    detectChanges();
    preview.next({groups: [{addedValues: ['shared'], devices: [DEV_3]}]});
    preview.complete();
    await settle();

    expect(
      root.querySelector('app-dimension-target-summary')?.textContent,
    ).toContain('shared');

    click('Apply to 1 device');
    await settle();

    expect(
      mockConfigService.batchUpdateDeviceDimensionConfigs,
    ).toHaveBeenCalledOnceWith({
      devices: [DEV_3],
      dimensionName: 'pool',
      dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
      target: {valueList: {values: ['shared']}},
    });
    expect(getText()).toContain('1 device updated');
    expect(getText()).toContain(
      'Every updated device now has the new pool values.',
    );

    click('Done');

    expect(mockDialogRef.close).toHaveBeenCalledOnceWith({updated: true});
  });

  it('reviews a removal', async () => {
    await open();
    mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
      of({
        groups: [{removedValues: ['shared'], hostCount: 1, devices: [DEV_1]}],
        alreadyMatchesCount: 1,
      }),
    );
    removeRadioInput().click();
    detectChanges();

    expect(getText()).toContain(
      'Clear pool from selected devices. You can exclude specific devices on the next step.',
    );
    expect(root.querySelector('app-dimension-values-input')).toBeNull();
    expect(root.querySelector('.cgt-pick')).toBeNull();

    click('Next');
    await settle();

    expect(
      mockConfigService.previewBatchDeviceDimensionConfigUpdate,
    ).toHaveBeenCalledOnceWith(
      jasmine.objectContaining({target: {clearValues: {}}}),
    );
    const summary = root.querySelector('app-dimension-target-summary');
    expect(summary?.textContent).toContain('Not set (removed)');
    expect(summary?.textContent).toContain(
      'Removing pool allows tests that don',
    );
    expect(getText()).toContain('1 selected device already has pool unset.');

    click('Back');
    await settle();

    expect(component.isRemove()).toBeTrue();
  });

  it('rejects empty and repeated Apply calls', async () => {
    await open();
    await review(['shared'], {
      groups: [{addedValues: ['shared'], devices: [DEV_3]}],
    });
    const selected = component.selectedDeviceKeys();
    component.selectedDeviceKeys.set(new Set());
    detectChanges();
    expect(getButton('Apply to 0 devices')?.disabled).toBeTrue();
    component.apply();
    const update = mockConfigService.batchUpdateDeviceDimensionConfigs;
    expect(update).not.toHaveBeenCalled();

    component.selectedDeviceKeys.set(selected);
    update.and.returnValue(new Subject());
    component.apply();
    component.apply();
    expect(update).toHaveBeenCalledTimes(1);
  });

  it('shows a reason even when the server only supplies an error code', async () => {
    await open();
    await review(['shared'], {groups: [{devices: [DEV_3]}]});
    mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
      of({errors: {'dev-3': {code: 'UNKNOWN'}}}),
    );
    click('Apply to 1 device');
    await settle();
    expect(getText()).toContain('No failure reason provided.');
  });

  it('lists the devices that could not be updated', async () => {
    await open();
    await review(['shared'], {
      groups: [{addedValues: ['shared'], devices: [DEV_2, DEV_3]}],
    });
    mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
      of({
        errors: {'dev-3': {code: 'PERMISSION_DENIED', message: 'Not an owner'}},
      }),
    );

    click('Apply to 2 devices');
    await settle();

    expect(getText()).toContain('1 device could not be updated');
    expect(getText()).toContain('Updated 1 device.');
    const table = root.querySelector('app-apply-failures-table')!;
    expect(table.textContent).toContain('dev-3');
    expect(table.textContent).toContain('Not an owner');
  });

  it('lists failures with their host and the count that the backend reports', async () => {
    await open();
    await review(['shared'], {
      groups: [{addedValues: ['shared'], devices: [DEV_2, DEV_3]}],
    });
    mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
      of({
        updatedCount: 0,
        failures: [
          {
            device: {deviceId: 'dev-3', hostName: 'host-b'},
            error: {code: 'PERMISSION_DENIED', message: 'Not an owner'},
          },
          {device: {deviceId: 'dev-2'}},
        ],
      }),
    );

    click('Apply to 2 devices');
    await settle();

    expect(getText()).toContain('2 devices could not be updated');
    expect(getText()).toContain('Updated 0 device');
    const table = root.querySelector('app-apply-failures-table')!;
    expect(table.textContent).toContain('host-b');
    expect(table.textContent).toContain('Not an owner');
    expect(table.textContent).toContain('No failure reason provided.');
  });

  it('stays on Review and says why when the request failed as a whole', async () => {
    await open();
    await review(['shared'], {
      groups: [{addedValues: ['shared'], devices: [DEV_3]}],
    });
    mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );

    click('Apply to 1 device');
    await settle();

    expect(component.state()).toBe('review');
    expect(root.querySelector('[role="alert"]')?.textContent).toContain(
      'Config server unavailable',
    );

    click('Cancel');

    expect(mockDialogRef.close).toHaveBeenCalledOnceWith(undefined);
  });

  it('offers only to close when no device would change', async () => {
    await open();
    await review(['shared'], {groups: [], alreadyMatchesCount: 3});

    expect(getText()).toContain(
      'All 3 selected devices already have this pool value.',
    );
    expect(getButton('Close')).toBeDefined();
  });

  describe('for a custom dimension', () => {
    beforeEach(() => {
      dialogData = {
        devices,
        customDimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      };
    });

    function keyRows(): HTMLElement[] {
      return Array.from(root.querySelectorAll<HTMLElement>('tr.bk-row'));
    }

    it('waits for the blocked keys, including after a failed request', async () => {
      const keys = new Subject<GetBatchConfigDimensionKeySuggestionsResponse>();
      mockConfigService.getBatchConfigDimensionKeySuggestions.and.returnValues(
        keys,
        of({blockedDimensionNames: ['model']}),
      );
      startOpening();
      component.keyText.set('model');
      detectChanges();
      expect(getButton('Next')?.disabled).toBeTrue();
      component.goToActionWithKey();
      expect(component.state()).toBe('key');
      keys.error(new Error('Unavailable'));
      await settle();
      expect(getButton('Next')?.disabled).toBeTrue();
      component.keysStatus.retry();
      await settle();
      expect(component.keyProblem()).toBe('blocked');
      component.keyText.set('team');
      detectChanges();
      expect(getButton('Next')?.disabled).toBeFalse();
    });

    for (const outcome of ['success', 'failure']) {
      it(`ignores late preview ${outcome} after Back and a key change`, async () => {
        await open();
        component.keyText.set('team');
        component.goToActionWithKey();
        await settle();
        const preview =
          new Subject<PreviewBatchDeviceDimensionConfigUpdateResponse>();
        mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
          preview,
        );
        typeValue('dedicated');
        click('Next');
        expect(component.isLoadingPreview()).toBeTrue();
        click('Back');
        component.keyText.set('zone');
        detectChanges();
        click('Next');
        if (outcome === 'failure') {
          preview.error(new Error('Previous key'));
        } else {
          preview.next({groups: [{devices: [DEV_1]}]});
          preview.complete();
        }
        await settle();
        expect(component.state()).toBe('action');
        expect(component.previewError()).toBe('');
        expect(component.dimensionName()).toBe('zone');
        expect(component.canApply()).toBeFalse();
        expect(component.values()).toEqual([]);
      });
    }

    it('opens on Dimension key with the dimensions of the selected devices', async () => {
      await open();

      expect(component.state()).toBe('key');
      expect(root.querySelector('.config-title')?.textContent?.trim()).toBe(
        'Configure supported dimension',
      );
      expect(
        mockConfigService.getBatchConfigDimensionKeySuggestions,
      ).toHaveBeenCalledOnceWith({
        devices,
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      });
      expect(
        mockConfigService.getBatchConfigDimensionState,
      ).not.toHaveBeenCalled();
      const rows = keyRows();
      expect(rows.length).toBe(2);
      expect(rows[0].textContent).toContain('label');
      expect(rows[0].textContent).toContain('Lab label');
      expect(rows[0].textContent).toContain('On all 3 selected');
      expect(rows[1].textContent).toContain('1 of 3 selected');
      expect(
        root.querySelector<HTMLInputElement>('.bk-key-input')?.placeholder,
      ).toBe('Enter or choose a dimension key');
      expect(getButton('Next')?.disabled).toBeTrue();
    });

    it('selects the highlighted key before Enter advances the wizard', async () => {
      await open();
      const input = root.querySelector<HTMLInputElement>('.bk-key-input')!;
      input.focus();
      input.value = 'zo';
      input.dispatchEvent(new Event('input', {bubbles: true}));
      await settle();
      const press = (key: string, keyCode: number) => {
        input.dispatchEvent(
          new KeyboardEvent('keydown', {
            key,
            keyCode,
            bubbles: true,
            cancelable: true,
          }),
        );
      };
      press('ArrowDown', 40);
      press('Enter', 13);
      await settle();
      expect(component.state()).toBe('key');
      expect(component.keyText()).toBe('zone');
      expect(
        mockConfigService.getBatchConfigDimensionState,
      ).not.toHaveBeenCalled();

      press('Enter', 13);
      await settle();
      expect(component.dimensionName()).toBe('zone');
      expect(component.state()).toBe('action');
    });

    it('takes a key over on Use and configures it in Choose action', async () => {
      await open();

      keyRows()[1].querySelector<HTMLButtonElement>('button')!.click();
      detectChanges();

      expect(component.keyText()).toBe('team');
      expect(keyRows()[1].classList).toContain('is-selected');

      click('Next');
      await settle();

      expect(component.state()).toBe('action');
      expect(root.querySelector('.config-title')?.textContent?.trim()).toBe(
        'Configure team',
      );
      expect(
        mockConfigService.getBatchConfigDimensionState,
      ).toHaveBeenCalledOnceWith({
        devices,
        dimensionName: 'team',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      });
    });

    it('refuses a key that is detected automatically or has other characters', async () => {
      await open();

      component.keyText.set('Model');
      detectChanges();

      expect(root.querySelector('.bk-error')?.textContent).toContain(
        'model is detected automatically by OmniLab',
      );
      expect(getButton('Next')?.disabled).toBeTrue();

      component.keyText.set('my key');
      detectChanges();

      expect(root.querySelector('.bk-error')?.textContent).toContain(
        'Use lowercase letters, digits, underscores, dashes, or dots.',
      );
      expect(getButton('Next')?.disabled).toBeTrue();
    });

    it('starts Choose action afresh for another key, and keeps it for the same key', async () => {
      await open();
      component.keyText.set('team');
      detectChanges();
      click('Next');
      await settle();
      component.editedValues.set(['a']);
      detectChanges();

      click('Back');
      detectChanges();

      expect(component.state()).toBe('key');
      expect(component.keyText()).toBe('team');

      click('Next');
      await settle();

      expect(component.values()).toEqual(['a']);

      click('Back');
      component.keyText.set('zone');
      detectChanges();
      click('Next');
      await settle();

      expect(component.dimensionName()).toBe('zone');
      expect(component.editedValues()).toBeUndefined();
      expect(
        mockConfigService.getBatchConfigDimensionState,
      ).toHaveBeenCalledTimes(2);
    });

    it('preserves a rejected draft error when returning to the same key and clears it on key switch', async () => {
      await open();
      component.keyText.set('team');
      detectChanges();
      click('Next');
      await settle();

      const input = valueInput();
      input.value = 'exclude';
      input.dispatchEvent(new Event('input'));
      input.dispatchEvent(new Event('blur'));
      detectChanges();
      expect(component.rejectedValue()).toBe('exclude');
      expect(getText()).toContain('exclude');

      click('Back');
      detectChanges();
      expect(component.state()).toBe('key');

      click('Next');
      await settle();
      expect(component.rejectedValue()).toBe('exclude');
      expect(getText()).toContain('exclude');

      click('Back');
      component.keyText.set('zone');
      detectChanges();
      click('Next');
      await settle();
      expect(component.rejectedValue()).toBe('');
    });

    it('keeps excluded devices unchecked after Back and reordered equivalent target values', async () => {
      await open();
      component.keyText.set('team');
      detectChanges();
      click('Next');
      await settle();

      mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
        of({
          groups: [{devices: [DEV_2]}, {devices: [DEV_3]}],
          alreadyMatchesCount: 1,
        }),
      );
      mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
        of({updatedCount: 1, failures: [], errors: {}}),
      );

      component.editedValues.set(['a', 'b']);
      detectChanges();
      click('Next');
      await settle();
      expect(component.state()).toBe('review');

      // Uncheck DEV_3 (host-b) in the review table.
      const checkboxes = Array.from(
        root.querySelectorAll<HTMLInputElement>(
          'app-selectable-groups-table input[type="checkbox"]',
        ),
      );
      checkboxes
        .find((cb) => cb.checked && cb.getAttribute('aria-label')?.includes('dev-3'))
        ?.click();
      detectChanges();

      click('Back');
      detectChanges();
      component.editedValues.set(['b', 'a']);
      detectChanges();
      click('Next');
      await settle();

      click('Apply to 1 device');
      await settle();

      expect(
        mockConfigService.batchUpdateDeviceDimensionConfigs,
      ).toHaveBeenCalledOnceWith(
        jasmine.objectContaining({
          devices: [DEV_2],
          target: {valueList: {values: ['b', 'a']}},
        }),
      );
    });
  });

  describe('in 1P v2 mode', () => {
    const BLOCKED_DEV_3 = {
      reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION' as const,
      contacts: ['alice'],
      devices: [DEV_3],
    };

    beforeEach(() => {
      dialogData = {
        devices,
        internalV2: true,
        dimension: {
          dimensionName: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        },
      };
    });

    it('shows updatable counts, blocked disclosure, and a reserved supporting line', async () => {
      mockConfigService.getBatchConfigDimensionState.and.returnValue(
        of({
          groups: [
            {
              values: ['shared'],
              matchesTemplate: true,
              hostCount: 1,
              devices: [DEV_1],
            },
            {values: ['lab'], hostCount: 1, devices: [DEV_2]},
          ],
          blockedGroups: [BLOCKED_DEV_3],
        }),
      );

      await open();

      expect(getText()).toContain('Current values on 2 of 3 selected devices');
      expect(getText()).not.toContain('Matches device config template');
      expect(
        root.querySelector('mat-radio-group')?.getAttribute('aria-label'),
      ).toBe('Action');
      expect(
        root.querySelector('app-config-blocked-targets')?.textContent,
      ).toContain('1 of 3 selected devices can\u2019t be updated');
      const emptySlot = root.querySelector<HTMLElement>('.bd-val-msg');
      expect(emptySlot).not.toBeNull();
      expect(emptySlot?.getAttribute('aria-hidden')).toBe('true');

      typeValue('exclude');
      leaveValueInput();

      expect(
        root.querySelector('app-dimension-values-input [role="alert"]'),
      ).toBeNull();
      expect(
        root.querySelector('.bd-val-msg[role="alert"]')?.textContent,
      ).toContain('"exclude" is reserved for job matching');
    });

    it('words homogeneous hints using the updatable device count when some are blocked', async () => {
      mockConfigService.getBatchConfigDimensionState.and.returnValue(
        of({
          groups: [{values: ['shared'], hostCount: 1, devices: [DEV_1, DEV_2]}],
          blockedGroups: [
            {
              reason: 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
              managingHostName: 'host-b',
              devices: [DEV_3],
            },
          ],
        }),
      );

      await open();

      expect(getText()).toContain(
        'All 2 devices that can be updated currently have shared. Edit to update.',
      );

      removeRadioInput().click();
      detectChanges();

      expect(getText()).toContain(
        'All 2 devices that can be updated currently have shared.',
      );
    });

    it('waits for current values to load before enabling Next', async () => {
      const state = new Subject<GetBatchConfigDimensionStateResponse>();
      mockConfigService.getBatchConfigDimensionState.and.returnValue(state);
      startOpening();

      typeValue('dedicated');

      expect(getButton('Next')?.disabled).toBeTrue();

      state.next(ALL_SHARED);
      state.complete();
      await settle();

      expect(getButton('Next')?.disabled).toBeFalse();
    });

    it('hides the step bar when all devices are blocked and retries load failures', async () => {
      mockConfigService.getBatchConfigDimensionState.and.returnValues(
        of({
          groups: [],
          blockedGroups: [
            {
              reason: 'CONFIG_BLOCKED_REASON_LOAD_FAILED',
              devices,
            },
          ],
        }),
        of(ALL_SHARED),
      );

      await open();

      expect(root.querySelector('app-config-step-bar')).toBeNull();
      expect(root.querySelector('app-bulk-dimension-action-step')).toBeNull();
      expect(getText()).toContain('Couldn\u2019t check the 3 selected devices.');
      expect(getButton('Next')).toBeUndefined();
      expect(getButton('Close')).toBeDefined();

      mockConfigService.getBatchConfigDimensionState.calls.reset();
      click('Try again');
      await settle();

      expect(
        mockConfigService.getBatchConfigDimensionState,
      ).toHaveBeenCalledTimes(1);
      expect(root.querySelector('app-config-step-bar')).not.toBeNull();
      expect(
        root.querySelector('app-bulk-dimension-action-step'),
      ).not.toBeNull();
    });

    it('keeps Back beside Close when a custom dimension is blocked on all devices', async () => {
      dialogData = {
        devices,
        internalV2: true,
        customDimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      };
      mockConfigService.getBatchConfigDimensionState.and.returnValue(
        of({
          groups: [],
          blockedGroups: [
            {
              reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
              contacts: ['alice'],
              devices,
            },
          ],
        }),
      );
      await open();
      component.keyText.set('team');
      detectChanges();

      click('Next');
      await settle();

      expect(getText()).toContain(
        'None of the 3 selected devices can be updated.',
      );
      expect(getButton('Back')).toBeDefined();
      expect(getButton('Close')).toBeDefined();
      expect(getButton('Next')).toBeUndefined();
    });

    it('keeps a live selection line, fixed Apply width label, and blocked disclosure on Review', async () => {
      await open();
      await review(['shared'], {
        groups: [
          {
            addedValues: ['v1', 'v2', 'v3', 'v4', 'v5', 'v6', 'v7', 'v8'],
            hostCount: 1,
            devices: [DEV_1, DEV_2],
          },
        ],
        alreadyMatchesCount: 0,
        blockedGroups: [BLOCKED_DEV_3],
      });

      const liveLine = root.querySelector('p.bw-note[aria-live="polite"]');
      expect(liveLine?.textContent?.trim()).toBe('2 of 2 devices selected.');
      expect(
        root.querySelector('.bd-hold-width-label')?.getAttribute('data-widest'),
      ).toBe('Apply to 2 devices');
      expect(
        root.querySelector('app-selectable-groups-table app-diff-chips')
          ?.textContent,
      ).toContain('+2 more');
      expect(
        root.querySelector('app-config-blocked-targets')?.textContent,
      ).toContain('1 of 3 selected devices can\u2019t be updated');

      component.selectedDeviceKeys.set(new Set());
      detectChanges();

      expect(liveLine?.textContent?.trim()).toBe(
        'No devices are selected, so existing devices keep their current pool.',
      );
      expect(getButton('Apply to 0 devices')?.disabled).toBeTrue();
    });

    it('reports no updatable devices on Review when remaining devices are blocked', async () => {
      await open();
      await review(['shared'], {
        groups: [],
        alreadyMatchesCount: 1,
        blockedGroups: [
          {
            reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
            devices: [DEV_2, DEV_3],
          },
        ],
      });

      expect(getText()).toContain('No selected devices can be updated.');
      expect(
        root.querySelector('app-config-blocked-targets')?.textContent,
      ).toContain('2 of 3 selected devices can\u2019t be updated');
    });

    it('docks preview and apply errors outside the scrolling body', async () => {
      await open();
      mockConfigService.previewBatchDeviceDimensionConfigUpdate.and.returnValue(
        throwError(() => new Error('Preview failed')),
      );
      component.editedValues.set(['shared']);
      detectChanges();

      click('Next');
      await settle();

      expect(root.querySelector('.adt-body app-config-error-banner')).toBeNull();
      expect(
        root.querySelector('app-config-error-banner.ceb-docked')?.textContent,
      ).toContain('Failed to check device dimension status: Preview failed');

      await review(['shared'], {
        groups: [{addedValues: ['shared'], devices: [DEV_1]}],
      });
      mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
        throwError(() => new Error('Apply failed')),
      );

      click('Apply to 1 device');
      await settle();

      expect(root.querySelector('.adt-body app-config-error-banner')).toBeNull();
      expect(
        root.querySelector('app-config-error-banner.ceb-docked')?.textContent,
      ).toContain('Apply failed');
    });

    it('hides the footer while applying and notes blocked devices on success', async () => {
      await open();
      await review(['shared'], {
        groups: [{addedValues: ['shared'], devices: [DEV_1]}],
        alreadyMatchesCount: 1,
        blockedGroups: [BLOCKED_DEV_3],
      });
      const update = new Subject<{updatedCount: number}>();
      mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
        update,
      );

      click('Apply to 1 device');

      expect(root.querySelector('.config-footer')).toBeNull();

      update.next({updatedCount: 1});
      update.complete();
      await settle();

      expect(getText()).toContain('1 device updated');
      expect(getText()).toContain('1 device already matched.');
      expect(getText()).toContain('1 device can\u2019t be updated.');
    });

    it('renders 1P host header, missing-host fallback, and copy button on failures', async () => {
      await open();
      await review(['shared'], {
        groups: [{addedValues: ['shared'], devices: [DEV_1, DEV_2]}],
      });
      mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
        of({
          updatedCount: 0,
          failures: [
            {
              device: {deviceId: 'dev-1', hostName: 'host-a'},
              error: {code: 'UNKNOWN', message: 'Timed out'},
            },
            {
              device: {deviceId: 'dev-2'},
              error: {code: 'PERMISSION_DENIED', message: 'Not an owner'},
            },
          ],
        }),
      );

      click('Apply to 2 devices');
      await settle();

      const table = root.querySelector('app-apply-failures-table');
      expect(table?.textContent).toContain('Host name');
      expect(table?.textContent).toContain('Not reported');
      expect(
        table?.querySelector('app-config-copy-list-button'),
      ).not.toBeNull();
    });

    it('pages current-value groups when more than eleven groups exist', async () => {
      const manyDevices = Array.from({length: 12}, (_, i) => ({
        deviceId: `dev-${i}`,
        hostName: 'host-a',
      }));
      dialogData = {
        devices: manyDevices,
        internalV2: true,
        dimension: {
          dimensionName: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        },
      };
      mockConfigService.getBatchConfigDimensionState.and.returnValue(
        of({
          groups: manyDevices.map((device, i) => ({
            values: [`pool-${i}`],
            hostCount: 1,
            devices: [device],
          })),
        }),
      );

      await open();

      expect(root.querySelectorAll('tr.cgt-row').length).toBe(10);
      expect(
        root.querySelector('app-config-current-groups-table app-config-list-pager')
          ?.textContent,
      ).toContain('Show 2 more');
    });
  });
});
