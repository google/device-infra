import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {
  ApplyDeviceConfigTemplateResponse,
  DimensionList,
  GetDeviceConfigTemplateDriftResponse,
  TemplateDimensionChange,
  TemplateDimensionDrift,
} from '../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {DeviceConfigTemplateApplyDialog} from './device_config_template_apply_dialog';
import {DeviceConfigTemplateApplyDialogData} from './device_config_template_apply_utils';

describe('DeviceConfigTemplateApplyDialog', () => {
  /** The container element of the opened dialog. */
  let root: HTMLElement;
  let mockConfigService: jasmine.SpyObj<ConfigService>;
  let dialogRef: MatDialogRef<DeviceConfigTemplateApplyDialog>;

  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

  const RECOVERY: TemplateDimensionChange = {
    name: 'recovery',
    dimensionList: SUPPORTED,
    removedValues: ['wipe'],
    addedValues: ['test_harness'],
    differingDeviceCount: 3,
  };
  const POOL: TemplateDimensionChange = {
    name: 'pool',
    dimensionList: REQUIRED,
    addedValues: ['shared'],
    differingDeviceCount: 1,
  };
  const LABEL: TemplateDimensionChange = {
    name: 'label',
    dimensionList: SUPPORTED,
    removedValues: ['lab_a'],
  };

  /** Drifts by the names of their dimensions. */
  const DRIFTS: Record<string, TemplateDimensionDrift> = {
    'recovery': {
      name: 'recovery',
      dimensionList: SUPPORTED,
      templateValues: ['test_harness'],
      groups: [
        {
          removedValues: ['wipe'],
          addedValues: ['test_harness'],
          hostCount: 1,
          devices: [
            {deviceId: 'd1', hostName: 'h1'},
            {deviceId: 'd2', hostName: 'h1'},
          ],
        },
        {
          removedValues: ['none'],
          addedValues: ['test_harness'],
          hostCount: 1,
          devices: [{deviceId: 'd3', hostName: 'h1'}],
        },
      ],
    },
    'pool': {
      name: 'pool',
      dimensionList: REQUIRED,
      templateValues: ['shared'],
      groups: [
        {
          addedValues: ['shared'],
          hostCount: 1,
          devices: [{deviceId: 'd3', hostName: 'h1'}],
        },
      ],
    },
  };

  function getText(): string {
    return (root.textContent ?? '').replace(/\s+/g, ' ');
  }

  /** Runs change detection on the opened dialog, which lives in an overlay. */
  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  function queryAll(selector: string): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>(selector));
  }

  function queryInputs(selector: string): HTMLInputElement[] {
    return Array.from(root.querySelectorAll<HTMLInputElement>(selector));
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

  /**
   * Clicks a checkbox of the shown step: the first one is for all devices,
   * the others are for one group each.
   */
  function toggle(checkboxIndex: number): void {
    queryInputs('.sgt-row .sgt-check input')[checkboxIndex].click();
    detectChanges();
  }

  /** Returns the label, and the selection if shown, of each step. */
  function getSteps(): string[] {
    return queryAll('mat-step-header').map((step) =>
      Array.from(
        step.querySelectorAll(
          '.mat-step-icon-content, .csb-step-name, .csb-step-sub',
        ),
        (part) => part.textContent?.trim() ?? '',
      )
        .filter(Boolean)
        .join(' '),
    );
  }

  /** Waits for the data the dialog loads, then renders it. */
  async function settle(): Promise<void> {
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
  }

  /** Opens the dialog for the changes of a saved template edit. */
  async function open(changes: TemplateDimensionChange[]): Promise<void> {
    await openWith({kind: 'changes', changes});
  }

  async function openWith(
    data: DeviceConfigTemplateApplyDialogData,
  ): Promise<void> {
    startOpening(data);
    await settle();
  }

  /** Opens the dialog without waiting for the devices it loads. */
  function startOpening(data: DeviceConfigTemplateApplyDialogData): void {
    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent<DeviceConfigTemplateApplyDialog>(
        DeviceConfigTemplateApplyDialog,
        {data, autoFocus: false},
      ),
    );
    opener.detectChanges();
    dialogRef = opener.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    detectChanges();
  }

  beforeEach(async () => {
    mockConfigService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getDeviceConfigTemplateDrift',
      'applyDeviceConfigTemplate',
    ]);
    mockConfigService.getDeviceConfigTemplateDrift.and.callFake((request) =>
      of({drifts: request.dimensions.map(({name}) => DRIFTS[name])}),
    );
    await TestBed.configureTestingModule({
      imports: [
        DeviceConfigTemplateApplyDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: mockConfigService},
      ],
    }).compileComponents();
  });

  it('tells when no existing device needs the changes', async () => {
    await open([LABEL]);

    expect(getText()).toContain('No existing device needs this change.');
    expect(
      mockConfigService.getDeviceConfigTemplateDrift,
    ).not.toHaveBeenCalled();
    expect(getButton('Apply to 0 devices')).toBeUndefined();
    click('Close');
    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  it('shows each dimension with its own change, whatever the order the devices load in', async () => {
    mockConfigService.getDeviceConfigTemplateDrift.and.returnValue(
      of({drifts: [DRIFTS['pool'], DRIFTS['recovery']]}),
    );

    await open([RECOVERY, POOL]);

    expect(
      dialogRef.componentInstance
        .steps()
        .map(({drift, change}) => [drift.name, change?.name]),
    ).toEqual([
      ['pool', 'pool'],
      ['recovery', 'recovery'],
    ]);
  });

  it('shows the title and what applying means while the devices load', () => {
    mockConfigService.getDeviceConfigTemplateDrift.and.returnValue(
      new Subject<GetDeviceConfigTemplateDriftResponse>(),
    );

    startOpening({kind: 'changes', changes: [RECOVERY]});

    expect(getText()).toContain('Apply template changes');
    expect(getText()).toContain(
      'Existing devices keep their current values until you apply the change to them.',
    );
    expect(getText()).toContain('Loading devices');
  });

  it('shows why the devices could not be loaded', async () => {
    mockConfigService.getDeviceConfigTemplateDrift.and.returnValue(
      throwError(() => ({error: {message: 'Request failed (503)'}})),
    );

    await open([RECOVERY]);

    expect(getText()).toContain("Couldn't load devices. Request failed (503)");
    click('Close');
    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  describe('one change', () => {
    const RECOVERY_RESULT = {name: 'recovery', dimensionList: SUPPORTED};
    let applyResponse: Subject<ApplyDeviceConfigTemplateResponse>;

    beforeEach(async () => {
      applyResponse = new Subject<ApplyDeviceConfigTemplateResponse>();
      mockConfigService.applyDeviceConfigTemplate.and.returnValue(
        applyResponse,
      );
      await open([RECOVERY]);
    });

    it('loads the devices that differ from the dimension', () => {
      expect(
        mockConfigService.getDeviceConfigTemplateDrift,
      ).toHaveBeenCalledOnceWith({
        dimensions: [{name: 'recovery', dimensionList: SUPPORTED}],
      });
      expect(getText()).toContain('Apply template changes');
      expect(getText()).toContain('Select devices to update');
    });

    it('applies the change from its step, without steps to go through', () => {
      expect(getSteps()).toEqual([]);
      expect(getButton('Next')).toBeUndefined();
      expect(getButton('Apply to 0 devices')).toBeDefined();
    });

    it('starts with no device selected and cannot apply to no device', () => {
      expect(getButton('Apply to 0 devices')?.disabled).toBeTrue();

      toggle(0);
      expect(getButton('Apply to 3 devices')?.disabled).toBeFalse();

      toggle(0);
      expect(getButton('Apply to 0 devices')?.disabled).toBeTrue();
    });

    it('ignores empty, pending and completed Apply calls', () => {
      const dialog = dialogRef.componentInstance;
      dialog.apply();
      expect(
        mockConfigService.applyDeviceConfigTemplate,
      ).not.toHaveBeenCalled();
      toggle(1);
      dialog.apply();
      dialog.apply();
      expect(dialog.hasUpdates()).toBeFalse();
      applyResponse.next({
        results: [{...RECOVERY_RESULT, updatedDeviceIds: ['d1']}],
      });
      applyResponse.complete();
      dialog.apply();
      expect(dialog.hasUpdates()).toBeTrue();
      expect(mockConfigService.applyDeviceConfigTemplate).toHaveBeenCalledTimes(
        1,
      );
    });

    it('applies the template values to the selected devices', () => {
      toggle(1);
      click('Apply to 2 devices');

      expect(
        mockConfigService.applyDeviceConfigTemplate,
      ).toHaveBeenCalledOnceWith({
        applies: [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            values: ['test_harness'],
            devices: [
              {deviceId: 'd1', hostName: 'h1'},
              {deviceId: 'd2', hostName: 'h1'},
            ],
          },
        ],
      });
      expect(getText()).toContain('Applying to 2 devices');
      expect(dialogRef.disableClose).toBeTrue();
    });

    it('stays open on Escape once a device is selected, and closes on Cancel', () => {
      toggle(1);

      root.dispatchEvent(
        new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
      );
      expect(dialogRef.close).not.toHaveBeenCalled();

      click('Cancel');
      expect(dialogRef.close).toHaveBeenCalledTimes(1);
    });

    it('closes on Escape while no device is selected', () => {
      root.dispatchEvent(
        new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
      );

      expect(dialogRef.close).toHaveBeenCalledTimes(1);
    });

    it('shows what happened to the change once it is applied', () => {
      toggle(1);
      click('Apply to 2 devices');
      applyResponse.next({
        results: [{...RECOVERY_RESULT, updatedDeviceIds: ['d1', 'd2']}],
      });
      applyResponse.complete();
      detectChanges();

      expect(getText()).toContain('2 devices updated');
      expect(getText()).toContain('1 device was excluded.');
      expect(getText()).not.toContain('Template changes applied');
      expect(queryAll('app-apply-failures-table').length).toBe(0);

      click('Done');
      expect(dialogRef.close).toHaveBeenCalledTimes(1);
    });

    it('tells that every updated device matches when none was left out', () => {
      toggle(0);
      click('Apply to 3 devices');
      applyResponse.next({
        results: [{...RECOVERY_RESULT, updatedDeviceIds: ['d1', 'd2', 'd3']}],
      });
      applyResponse.complete();
      detectChanges();

      expect(getText()).toContain('3 devices updated');
      expect(getText()).toContain(
        'Every updated device now matches the template.',
      );
    });

    it('lists the devices that could not be updated with the reason', () => {
      toggle(1);
      click('Apply to 2 devices');
      applyResponse.next({
        results: [
          {
            ...RECOVERY_RESULT,
            updatedDeviceIds: ['d1'],
            errors: {'d2': {code: 'UNKNOWN', message: 'Device not found'}},
          },
        ],
      });
      applyResponse.complete();
      detectChanges();

      expect(getText()).toContain('1 device could not be updated');
      expect(getText()).toContain('Applied to 1 device.');
      expect(
        queryAll('app-apply-failures-table th').map((cell) =>
          cell.textContent?.trim(),
        ),
      ).toEqual(['Device ID', 'Reason']);
      expect(
        queryAll('app-apply-failures-table td').map((cell) =>
          cell.textContent?.trim(),
        ),
      ).toEqual(['d2', 'Device not found']);
    });

    it('stays on selection, preserves selections, and lets the user retry when the apply request fails', () => {
      toggle(1);
      click('Apply to 2 devices');
      applyResponse.error({error: {message: 'Request failed (503)'}});
      detectChanges();

      expect(getText()).toContain('Could not confirm the update');
      expect(getText()).toContain('Request failed (503)');
      expect(queryAll('app-apply-failures-table').length).toBe(0);
      expect(
        queryInputs('app-template-change-step input[type="checkbox"]').filter(
          (cb) => cb.checked,
        ).length,
      ).toBe(1);

      const retryResponse = new Subject<ApplyDeviceConfigTemplateResponse>();
      mockConfigService.applyDeviceConfigTemplate.and.returnValue(retryResponse);
      click('Apply to 2 devices');
      expect(
        mockConfigService.applyDeviceConfigTemplate,
      ).toHaveBeenCalledTimes(2);
      expect(
        mockConfigService.applyDeviceConfigTemplate.calls.mostRecent().args[0],
      ).toEqual({
        applies: [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            values: ['test_harness'],
            devices: [
              {deviceId: 'd1', hostName: 'h1'},
              {deviceId: 'd2', hostName: 'h1'},
            ],
          },
        ],
      });

      retryResponse.next({
        results: [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            updatedCount: 2,
            updatedDeviceIds: ['d1', 'd2'],
          },
        ],
      });
      retryResponse.complete();
      detectChanges();

      expect(getText()).toContain('2 devices updated');
    });
  });

  describe('saved template value', () => {
    beforeEach(async () => {
      await openWith({
        kind: 'saved',
        dimension: {name: 'pool', dimensionList: REQUIRED},
      });
    });

    it('loads the devices that differ from the value', () => {
      expect(
        mockConfigService.getDeviceConfigTemplateDrift,
      ).toHaveBeenCalledOnceWith({
        dimensions: [{name: 'pool', dimensionList: REQUIRED}],
      });
    });

    it('shows the value as it is, with no device selected', () => {
      expect(getText()).toContain('Template value pool');
      expect(
        queryAll('app-dimension-target-summary mat-chip').map((chip) =>
          chip.textContent?.trim(),
        ),
      ).toEqual(['shared']);
      expect(getButton('Apply to 0 devices')?.disabled).toBeTrue();
    });

    it('returns to the saved template on Back', () => {
      click('Back');

      expect(dialogRef.close).toHaveBeenCalledOnceWith('back');
    });
  });

  it('omits the follow-up hint for a skipped removal', async () => {
    mockConfigService.getDeviceConfigTemplateDrift.and.returnValue(
      of({
        drifts: [
          DRIFTS['recovery'],
          {
            name: 'label',
            dimensionList: SUPPORTED,
            groups: [
              {
                removedValues: ['lab_a'],
                devices: [{deviceId: 'd3', hostName: 'h1'}],
              },
            ],
          },
        ],
      }),
    );
    mockConfigService.applyDeviceConfigTemplate.and.returnValue(
      of({
        results: [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            updatedDeviceIds: ['d1', 'd2'],
          },
        ],
      }),
    );
    await open([RECOVERY, {...LABEL, differingDeviceCount: 1}]);
    toggle(1);
    click('Next');
    click('Next');
    click('Apply to 2 devices');

    expect(getText()).toContain('Template changes applied');
    expect(getText()).toContain('label Not applied');
    expect(getText()).not.toContain('To apply a change later');
  });

  describe('several changes', () => {
    beforeEach(async () => {
      mockConfigService.applyDeviceConfigTemplate.and.returnValue(
        of({
          results: [
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              updatedDeviceIds: ['d1', 'd2'],
            },
          ],
        }),
      );
      await open([RECOVERY, LABEL, POOL]);
    });

    it('load the devices of the changed dimensions that devices differ from in one request', () => {
      expect(
        mockConfigService.getDeviceConfigTemplateDrift,
      ).toHaveBeenCalledOnceWith({
        dimensions: [
          {name: 'recovery', dimensionList: SUPPORTED},
          {name: 'pool', dimensionList: REQUIRED},
        ],
      });
    });

    it('have a step for each change that devices differ from, then a review', () => {
      expect(getSteps()).toEqual(['1 recovery', '2 pool', '3 Review']);
      expect(getText()).toContain('Template change recovery');
      expect(getButton('Back')).toBeUndefined();
      expect(getButton('Next')).toBeDefined();
    });

    it('go step by step and show what was selected in the steps already seen', () => {
      toggle(1);
      click('Next');

      expect(getSteps()).toEqual([
        'check recovery 2 devices',
        '2 pool',
        '3 Review',
      ]);
      expect(getText()).toContain('Template change pool');

      click('Back');

      expect(getSteps()).toEqual([
        '1 recovery',
        '2 pool Not applied',
        '3 Review',
      ]);
      expect(getText()).toContain('Template change recovery');
    });

    it('do not open a step from the steps before Next has led to it', () => {
      const [, pool] = queryAll('mat-step-header');

      pool.click();
      detectChanges();

      expect(pool.getAttribute('aria-disabled')).toBe('true');
      expect(getText()).toContain('Template change recovery');
    });

    it('open a step again from the steps once Next has led to it', () => {
      click('Next');
      click('Back');

      queryAll('mat-step-header')[1].click();
      detectChanges();

      expect(getText()).toContain('Template change pool');
    });

    it('end with a review of what is applied to how many devices', () => {
      toggle(1);
      click('Next');
      click('Next');

      expect(getText()).toContain('Changes to apply');
      expect(
        queryAll('.ata-review tr[mat-row]').map((row) => [
          row.querySelector('.ata-review-key')?.textContent?.trim(),
          row.querySelector('.ata-review-devices')?.textContent?.trim(),
        ]),
      ).toEqual([
        ['recovery', '2 devices'],
        ['pool', 'Not applied'],
      ]);
      expect(getText()).toContain('2 devices will be updated.');
      expect(getButton('Apply to 2 devices')?.disabled).toBeFalse();
    });

    it('return to the step of a change on Edit', () => {
      click('Next');
      click('Next');

      queryAll('.ata-edit')[1].click();
      detectChanges();

      expect(getText()).toContain('Template change pool');
    });

    it('open a step already seen from the steps', () => {
      click('Next');

      queryAll('mat-step-header')[0].click();
      detectChanges();

      expect(getText()).toContain('Template change recovery');
    });

    it('do not open the review from the steps before every step is seen', () => {
      queryAll('mat-step-header')[2].click();
      detectChanges();

      expect(getText()).toContain('Template change recovery');
    });

    it('apply each change to its devices and skip a change without devices', () => {
      toggle(1);
      click('Next');
      click('Next');
      click('Apply to 2 devices');

      expect(
        mockConfigService.applyDeviceConfigTemplate,
      ).toHaveBeenCalledOnceWith({
        applies: [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            values: ['test_harness'],
            devices: [
              {deviceId: 'd1', hostName: 'h1'},
              {deviceId: 'd2', hostName: 'h1'},
            ],
          },
        ],
      });
      expect(getText()).toContain('Template changes applied');
      expect(getText()).toContain('recovery 2 devices updated');
      expect(getText()).toContain('pool Not applied');
      expect(getText()).toContain('To apply a change later');
    });

    it('apply all changes in one request and count a device once', () => {
      toggle(0);
      click('Next');
      toggle(0);
      click('Next');

      expect(getText()).toContain('3 devices will be updated.');
      click('Apply to 3 devices');

      expect(
        mockConfigService.applyDeviceConfigTemplate,
      ).toHaveBeenCalledOnceWith({
        applies: [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            values: ['test_harness'],
            devices: [
              {deviceId: 'd1', hostName: 'h1'},
              {deviceId: 'd2', hostName: 'h1'},
              {deviceId: 'd3', hostName: 'h1'},
            ],
          },
          {
            name: 'pool',
            dimensionList: REQUIRED,
            values: ['shared'],
            devices: [{deviceId: 'd3', hostName: 'h1'}],
          },
        ],
      });
    });
  });
});
