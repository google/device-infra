import {ApplicationRef} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialog} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';
import {firstValueFrom, of, throwError} from 'rxjs';

import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {BulkConfigDialogResult} from '../models/bulk_config_models';

import {BulkHostPropertyWizardDialog} from './bulk_host_property_wizard_dialog';

function findButton(root: ParentNode, label: string): HTMLButtonElement {
  const match = Array.from(root.querySelectorAll('button')).find(
    (btn) => btn.textContent?.trim() === label,
  );
  expect(match).withContext(`button "${label}"`).toBeDefined();
  return match!;
}

function setInput(input: HTMLInputElement, value: string): void {
  input.value = value;
  input.dispatchEvent(new Event('input'));
}

describe('BulkHostPropertyWizardDialog', () => {
  let configService: jasmine.SpyObj<ConfigService>;

  beforeEach(async () => {
    configService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getBatchHostConfigState',
      'previewBatchHostConfigUpdate',
      'batchUpdateHostConfigs',
    ]);
    await TestBed.configureTestingModule({
      imports: [
        BulkHostPropertyWizardDialog,
        MatTestDialogOpenerModule,
        NoopAnimationsModule,
      ],
      providers: [
        provideRouter([]),
        {provide: CONFIG_SERVICE, useValue: configService},
      ],
    }).compileComponents();
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
  });

  async function openWizard(hostNames: readonly string[]) {
    const opener = MatTestDialogOpener.withComponent<
      BulkHostPropertyWizardDialog,
      BulkConfigDialogResult
    >(BulkHostPropertyWizardDialog, {autoFocus: false, data: {hostNames}});
    const fixture = TestBed.createComponent(opener);
    const appRef = TestBed.inject(ApplicationRef);
    const flush = async () => {
      fixture.detectChanges();
      appRef.tick();
      await fixture.whenStable();
      await appRef.whenStable();
      fixture.detectChanges();
      appRef.tick();
    };
    await flush();
    const root = document.querySelector<HTMLElement>(
      'app-bulk-host-property-wizard-dialog',
    )!;
    return {root, flush, dialogRef: fixture.componentInstance.dialogRef};
  }

  it('validates keys, preserves literal commas in Set, and applies across hosts', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 2,
        hostPropertyKeys: {
          suggestions: [{key: 'rack', selectedHostCount: 2}],
          blockedPropertyKeys: ['reserved_key'],
        },
      }),
      of({
        updatableCount: 2,
        hostProperty: {
          groups: [
            {values: ['r1'], hostNames: ['h1']},
            {values: [], hostNames: ['h2']},
          ],
          otherValueSuggestions: [{values: ['r2, east'], hostCount: 3}],
        },
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h1', 'h2'], addedValues: ['r2, east']}],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValue(of({updatedCount: 2}));
    const {root, flush, dialogRef} = await openWizard(['h1', 'h2']);
    const closed = firstValueFrom(dialogRef.afterClosed());

    expect(root.textContent).toContain('Configure host property');
    const keyInput = root.querySelector<HTMLInputElement>('#bhp-key-input')!;
    setInput(keyInput, 'reserved_key');
    await flush();
    expect(root.textContent).toContain('reserved_key can\u2019t be set here.');
    expect(findButton(root, 'Next').disabled).toBeTrue();

    root.querySelector<HTMLButtonElement>('button[aria-label="Use rack"]')!.click();
    await flush();
    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    await flush();
    expect(
      document.querySelector('app-bulk-host-property-wizard-dialog'),
    ).not.toBeNull();

    findButton(root, 'Next').click();
    await flush();
    expect(root.textContent).toContain('Configure rack');
    expect(root.textContent).toContain('Host property for');
    expect(root.querySelector('app-config-current-groups-table')).not.toBeNull();

    const valueInput = root.querySelector<HTMLInputElement>(
      'input[aria-label="Value for rack"]',
    )!;
    setInput(valueInput, '  r2, east  ');
    await flush();
    findButton(root, 'Next').click();
    await flush();

    expect(root.textContent).toContain('Changes to current rack');
    findButton(root, 'Apply to 2 hosts').click();
    await flush();

    expect(configService.batchUpdateHostConfigs).toHaveBeenCalledOnceWith({
      hostNames: ['h1', 'h2'],
      change: {hostProperty: {key: 'rack', valueList: {values: ['r2, east']}}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain(
      'Every updated host now has the new rack value.',
    );
    findButton(root, 'Done').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('preserves key case, supports Remove and Back, and retries only retryable hosts', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 3,
        hostPropertyKeys: {
          suggestions: [{key: 'LabTier', selectedHostCount: 3}],
        },
      }),
      of({
        updatableCount: 3,
        hostProperty: {
          groups: [{values: ['gold'], hostNames: ['h1', 'h2', 'h3']}],
        },
      }),
      of({
        updatableCount: 3,
        hostProperty: {
          groups: [{values: ['gold'], hostNames: ['h1', 'h2', 'h3']}],
        },
      }),
      of({
        updatableCount: 1,
        hostProperty: {groups: [{values: ['gold'], hostNames: ['h2']}]},
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h1', 'h2', 'h3'], removedValues: ['gold']}],
      }),
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h2'], removedValues: ['gold']}],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValue(
      of({
        updatedCount: 1,
        failures: [
          {
            hostName: 'h2',
            error: {code: 'UNKNOWN', message: 'Busy'},
            retryable: true,
          },
          {
            hostName: 'h3',
            error: {code: 'PERMISSION_DENIED', message: 'Denied'},
            retryable: false,
          },
        ],
      }),
    );
    const {root, flush, dialogRef} = await openWizard(['h1', 'h2', 'h3']);
    const closed = firstValueFrom(dialogRef.afterClosed());

    setInput(
      root.querySelector<HTMLInputElement>('#bhp-key-input')!,
      '  LabTier  ',
    );
    await flush();
    findButton(root, 'Next').click();
    await flush();
    expect(
      configService.getBatchHostConfigState.calls.mostRecent().args[0],
    ).toEqual({
      hostNames: ['h1', 'h2', 'h3'],
      hostProperty: {key: 'LabTier'},
    });
    findButton(root, 'Back').click();
    await flush();
    expect(root.textContent).toContain('Configure host property');
    expect(configService.getBatchHostConfigState).toHaveBeenCalledTimes(2);
    findButton(root, 'Next').click();
    await flush();

    const removeLabel = Array.from(root.querySelectorAll('label')).find(
      (el) => el.textContent?.trim() === 'Remove LabTier',
    )!;
    removeLabel.click();
    await flush();
    findButton(root, 'Next').click();
    await flush();
    expect(root.textContent).toContain('Not set (removed)');

    findButton(root, 'Apply to 3 hosts').click();
    await flush();
    expect(configService.batchUpdateHostConfigs).toHaveBeenCalledOnceWith({
      hostNames: ['h1', 'h2', 'h3'],
      change: {hostProperty: {key: 'LabTier', clearValues: {}}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });

    findButton(root, 'Try again with 1 host').click();
    await flush();
    expect(
      configService.previewBatchHostConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({
      hostNames: ['h2'],
      change: {hostProperty: {key: 'LabTier', clearValues: {}}},
    });
    expect(findButton(root, 'Apply to 1 host')).toBeDefined();

    findButton(root, 'Cancel').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('shows empty Review on Remove retry when the property is already unset', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 1,
        hostPropertyKeys: {suggestions: [{key: 'tier', selectedHostCount: 1}]},
      }),
      of({
        updatableCount: 1,
        hostProperty: {groups: [{values: ['gold'], hostNames: ['h1']}]},
      }),
      of({
        updatableCount: 1,
        hostProperty: {groups: [{values: [], hostNames: ['h1']}]},
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h1'], removedValues: ['gold']}],
      }),
      of({alreadyMatchesCount: 1, groups: []}),
    );
    configService.batchUpdateHostConfigs.and.returnValue(
      throwError(() => new Error('RPC timeout')),
    );
    const {root, flush} = await openWizard(['h1']);

    root
      .querySelector<HTMLButtonElement>('button[aria-label="Use tier"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();
    root
      .querySelector<HTMLInputElement>('input[type="radio"][value="remove"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 1 host').click();
    await flush();
    findButton(root, 'Try again with 1 host').click();
    await flush();

    expect(
      configService.previewBatchHostConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({
      hostNames: ['h1'],
      change: {hostProperty: {key: 'tier', clearValues: {}}},
    });
    expect(root.textContent).toContain(
      'The selected host already has tier unset.',
    );

    findButton(root, 'Back').click();
    await flush();

    expect(
      root.querySelector<HTMLInputElement>('input[type="radio"][value="set"]')!
        .checked,
    ).toBeTrue();
    expect(
      root.querySelector<HTMLInputElement>(
        'input[type="radio"][value="remove"]',
      )!.disabled,
    ).toBeTrue();
    expect(
      root.querySelector<HTMLInputElement>('input[aria-label="Value for tier"]')!
        .value,
    ).toBe('');
    expect(findButton(root, 'Next').disabled).toBeTrue();
  });

  it('returns to Step 1 on Back from Step 2 load error and all-blocked states', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 1,
        hostPropertyKeys: {suggestions: [{key: 'rack', selectedHostCount: 1}]},
      }),
      throwError(() => new Error('Backend down')),
      of({
        updatableCount: 0,
        blockedGroups: [
          {reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION', hostNames: ['h1']},
        ],
      }),
    );
    const {root, flush} = await openWizard(['h1']);

    root
      .querySelector<HTMLButtonElement>('button[aria-label="Use rack"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();
    expect(root.textContent).toContain('Couldn\u2019t load the current values.');

    findButton(root, 'Back').click();
    await flush();
    expect(root.textContent).toContain('Configure host property');
    expect(root.querySelector('#bhp-key-input')).not.toBeNull();

    findButton(root, 'Next').click();
    await flush();
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(findButton(root, 'Close')).toBeDefined();

    findButton(root, 'Back').click();
    await flush();
    expect(root.textContent).toContain('Configure host property');
    expect(root.querySelector('#bhp-key-input')).not.toBeNull();
  });

  it('hides Use on multi-value rows while keeping the Use slot spacer', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 2,
        hostPropertyKeys: {suggestions: [{key: 'tags', selectedHostCount: 2}]},
      }),
      of({
        updatableCount: 2,
        hostProperty: {
          groups: [
            {values: ['a', 'b'], hostNames: ['h1']},
            {values: ['c'], hostNames: ['h2']},
          ],
        },
      }),
    );
    const {root, flush} = await openWizard(['h1', 'h2']);

    root
      .querySelector<HTMLButtonElement>('button[aria-label="Use tags"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();

    const rows = Array.from(root.querySelectorAll<HTMLElement>('tr.cgt-row'));
    expect(rows[0].querySelector('.cgt-pick')).toBeNull();
    expect(rows[0].querySelector('.cgt-static')?.textContent?.trim()).toBe(
      'a, b',
    );
    expect(
      rows[0].querySelector('.cgt-use-slot')?.getAttribute('aria-hidden'),
    ).toBe('true');
    expect(
      rows[1].querySelector('button[aria-label="Use c"]'),
    ).not.toBeNull();
  });

  it('shows all other-host value suggestions for an untouched homogeneous prefill', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 1,
        hostPropertyKeys: {suggestions: [{key: 'tier', selectedHostCount: 1}]},
      }),
      of({
        updatableCount: 1,
        hostProperty: {
          groups: [{values: ['gold'], hostNames: ['h1']}],
          otherValueSuggestions: [
            {values: ['silver'], hostCount: 2},
            {values: ['bronze'], hostCount: 1},
          ],
        },
      }),
    );
    const {root, flush} = await openWizard(['h1']);

    root
      .querySelector<HTMLButtonElement>('button[aria-label="Use tier"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();

    const valueInput = root.querySelector<HTMLInputElement>(
      'input[aria-label="Value for tier"]',
    )!;
    expect(valueInput.value).toBe('gold');
    valueInput.focus();
    valueInput.dispatchEvent(new Event('focusin'));
    await flush();

    const optionNames = () =>
      Array.from(
        document.querySelectorAll<HTMLElement>('[role="option"] .bhp-option-name'),
        (el) => el.textContent?.trim(),
      );
    expect(optionNames()).toEqual(['silver', 'bronze']);

    setInput(valueInput, 'sil');
    await flush();
    expect(optionNames()).toEqual(['silver']);

    document.querySelector<HTMLElement>('[role="option"]')!.click();
    await flush();
    expect(valueInput.value).toBe('silver');
    valueInput.click();
    await flush();
    expect(optionNames()).toEqual(['silver', 'bronze']);
  });

  it('hides the step bar and shows Close when all hosts are blocked on Step 1', async () => {
    configService.getBatchHostConfigState.and.returnValue(
      of({
        updatableCount: 0,
        blockedGroups: [
          {
            reason: 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
            hostNames: ['h1'],
          },
        ],
      }),
    );
    const {root} = await openWizard(['h1']);

    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(findButton(root, 'Close')).toBeDefined();
  });
});
