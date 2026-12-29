import {ApplicationRef} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialog} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';
import {firstValueFrom, of} from 'rxjs';

import {DeviceTarget} from '../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {BulkConfigDialogResult} from '../models/bulk_config_models';

import {BulkStabilityWizardDialog} from './bulk_stability_wizard_dialog';

const DEV_1: DeviceTarget = {deviceId: 'd1', hostName: 'h1'};
const DEV_2: DeviceTarget = {deviceId: 'd2', hostName: 'h2'};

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

describe('BulkStabilityWizardDialog', () => {
  let configService: jasmine.SpyObj<ConfigService>;

  beforeEach(async () => {
    configService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getBatchDeviceConfigState',
      'previewBatchDeviceConfigUpdate',
      'batchUpdateDeviceConfigs',
    ]);
    await TestBed.configureTestingModule({
      imports: [
        BulkStabilityWizardDialog,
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

  async function openWizard(devices: readonly DeviceTarget[]) {
    const opener = MatTestDialogOpener.withComponent<
      BulkStabilityWizardDialog,
      BulkConfigDialogResult
    >(BulkStabilityWizardDialog, {autoFocus: false, data: {devices}});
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
      'app-bulk-stability-wizard-dialog',
    )!;
    return {root, flush, dialogRef: fixture.componentInstance.dialogRef};
  }

  it('prefills shared limits, shows the table for multiple groups, and omits empty fields on apply', async () => {
    configService.getBatchDeviceConfigState.and.returnValue(
      of({
        updatableCount: 2,
        rebootLimits: {
          minValue: 0,
          maxValue: 2147483647,
          defaultMaxConsecutiveFail: 5,
          defaultMaxConsecutiveTest: 10000,
          groups: [
            {
              maxConsecutiveFail: 5,
              maxConsecutiveTest: 10000,
              devices: [DEV_1],
            },
            {
              maxConsecutiveFail: 5,
              maxConsecutiveTest: 20000,
              devices: [DEV_2],
            },
          ],
        },
      }),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            devices: [DEV_1, DEV_2],
            removedValues: ['5 failed tests in a row'],
            addedValues: ['3 failed tests in a row'],
          },
        ],
      }),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      of({updatedCount: 2}),
    );
    const {root, flush, dialogRef} = await openWizard([DEV_1, DEV_2]);
    const closed = firstValueFrom(dialogRef.afterClosed());
    const inputs = root.querySelectorAll<HTMLInputElement>(
      'app-config-limit-field input',
    );

    expect(inputs[0].value).toBe('5');
    expect(inputs[1].value).toBe('');
    expect(root.textContent).toContain(
      'Currently 10,000 to 20,000 (default 10,000).',
    );
    expect(root.querySelector('app-config-current-groups-table')).not.toBeNull();
    expect(findButton(root, 'Next').disabled).toBeTrue();

    setInput(inputs[0], '10,00');
    await flush();
    expect(findButton(root, 'Next').disabled).toBeTrue();

    setInput(inputs[0], '3');
    await flush();
    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    await flush();
    expect(
      document.querySelector('app-bulk-stability-wizard-dialog'),
    ).not.toBeNull();

    findButton(root, 'Next').click();
    await flush();
    expect(root.textContent).toContain('Reboot limits');
    expect(root.textContent).toContain('3 failed tests in a row');
    expect(root.textContent).toContain(
      'Devices are grouped by their current limits.',
    );

    findButton(root, 'Apply to 2 devices').click();
    await flush();
    expect(configService.batchUpdateDeviceConfigs).toHaveBeenCalledOnceWith({
      devices: [DEV_1, DEV_2],
      change: {rebootLimits: {maxConsecutiveFail: 3}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain(
      'Lab servers pick up changes within about a minute.',
    );

    findButton(root, 'Done').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('hides current table for one group, confirms access loss, and retries retryable failures', async () => {
    const singleGroupState = (devices: DeviceTarget[]) => ({
      updatableCount: devices.length,
      rebootLimits: {
        minValue: 0,
        maxValue: 2147483647,
        defaultMaxConsecutiveFail: 5,
        defaultMaxConsecutiveTest: 10000,
        groups: [{maxConsecutiveFail: 5, maxConsecutiveTest: 10000, devices}],
      },
    });
    configService.getBatchDeviceConfigState.and.returnValues(
      of(singleGroupState([DEV_1, DEV_2])),
      of(singleGroupState([DEV_2])),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            devices: [DEV_1, DEV_2],
            addedValues: ['0 failed tests in a row'],
            removesCallerAccess: true,
          },
        ],
      }),
      of({
        alreadyMatchesCount: 0,
        groups: [{devices: [DEV_2], addedValues: ['0 failed tests in a row']}],
      }),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      of({
        updatedCount: 1,
        failures: [
          {
            device: DEV_2,
            error: {code: 'UNKNOWN', message: 'Busy'},
            retryable: true,
          },
        ],
      }),
    );
    const {root, flush, dialogRef} = await openWizard([DEV_1, DEV_2]);
    const closed = firstValueFrom(dialogRef.afterClosed());

    expect(root.querySelector('app-config-current-groups-table')).toBeNull();
    const inputs = root.querySelectorAll<HTMLInputElement>(
      'app-config-limit-field input',
    );
    setInput(inputs[0], '0');
    setInput(inputs[1], '');
    await flush();
    findButton(root, 'Next').click();
    await flush();

    expect(root.textContent).toContain(
      'These devices get their host\u2019s default owners. You would lose access to them.',
    );
    findButton(root, 'Apply to 2 devices').click();
    await flush();
    const confirmDialog = document.querySelector<HTMLElement>(
      'app-bulk-v2-confirm-dialog',
    )!;
    expect(confirmDialog.textContent).toContain('Lose access to 2 devices?');
    findButton(confirmDialog, 'Apply').click();
    await flush();

    expect(configService.batchUpdateDeviceConfigs).toHaveBeenCalledOnceWith({
      devices: [DEV_1, DEV_2],
      change: {rebootLimits: {maxConsecutiveFail: 0}},
      acknowledgesAccessLoss: true,
      acknowledgesPublicAccess: false,
    });
    findButton(root, 'Try again with 1 device').click();
    await flush();
    expect(findButton(root, 'Apply to 1 device')).toBeDefined();

    findButton(root, 'Cancel').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('fills both fields when clicking Use on a current-limits row', async () => {
    configService.getBatchDeviceConfigState.and.returnValue(
      of({
        updatableCount: 2,
        rebootLimits: {
          minValue: 0,
          maxValue: 2147483647,
          defaultMaxConsecutiveFail: 5,
          defaultMaxConsecutiveTest: 10000,
          groups: [
            {maxConsecutiveFail: 2, maxConsecutiveTest: 500, devices: [DEV_1]},
            {maxConsecutiveFail: 5, maxConsecutiveTest: 10000, devices: [DEV_2]},
          ],
        },
      }),
    );
    const {root, flush} = await openWizard([DEV_1, DEV_2]);

    const useBtn = root.querySelector<HTMLButtonElement>(
      'button[aria-label="Use 2 failed tests in a row, 500 tests between reboots"]',
    )!;
    useBtn.click();
    await flush();

    const inputs = root.querySelectorAll<HTMLInputElement>(
      'app-config-limit-field input',
    );
    expect(inputs[0].value).toBe('2');
    expect(inputs[1].value).toBe('500');
    expect(findButton(root, 'Next').disabled).toBeFalse();
  });
});
