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

import {DeviceTarget} from '../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {
  BulkConfigDialogResult,
  BulkV2WifiWizardDialogData,
} from '../models/bulk_config_models';

import {BulkV2WifiWizardDialog} from './bulk_v2_wifi_wizard_dialog';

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

describe('BulkV2WifiWizardDialog', () => {
  let configService: jasmine.SpyObj<ConfigService>;

  beforeEach(async () => {
    configService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getBatchDeviceConfigState',
      'previewBatchDeviceConfigUpdate',
      'batchUpdateDeviceConfigs',
      'getBatchHostConfigState',
      'previewBatchHostConfigUpdate',
      'batchUpdateHostConfigs',
    ]);
    await TestBed.configureTestingModule({
      imports: [
        BulkV2WifiWizardDialog,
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

  async function openWizard(data: BulkV2WifiWizardDialogData) {
    const opener = MatTestDialogOpener.withComponent<
      BulkV2WifiWizardDialog,
      BulkConfigDialogResult
    >(BulkV2WifiWizardDialog, {autoFocus: false, data});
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
      'app-bulk-v2-wifi-wizard-dialog',
    )!;
    return {root, flush, dialogRef: fixture.componentInstance.dialogRef};
  }

  it('requires a password when using an omitted-password row, reveals it in Review, and applies', async () => {
    configService.getBatchDeviceConfigState.and.returnValue(
      of({
        updatableCount: 2,
        wifi: {
          groups: [
            {ssid: 'SecureLab', hasPsk: true, scanSsid: true, devices: [DEV_1]},
            {ssid: '', devices: [DEV_2]},
          ],
          suggestions: [
            {wifi: {ssid: 'HostNet'}, hasPsk: true, hostDefault: {hostCount: 1}},
          ],
        },
      }),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [{devices: [DEV_1, DEV_2], addedValues: ['SecureLab']}],
      }),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      of({updatedCount: 2}),
    );
    const {root, flush, dialogRef} = await openWizard({devices: [DEV_1, DEV_2]});
    const closed = firstValueFrom(dialogRef.afterClosed());

    const queryUseBtn = () =>
      root.querySelector<HTMLButtonElement>(
        'button[aria-label="Use SecureLab"]',
      )!;
    queryUseBtn().click();
    await flush();

    expect(queryUseBtn().getAttribute('aria-pressed')).toBe('false');
    expect(root.textContent).toContain('Enter the password for this network.');
    expect(findButton(root, 'Next').disabled).toBeTrue();

    const pskInput = root.querySelector<HTMLInputElement>(
      'app-wifi-form input[type="password"]',
    )!;
    setInput(pskInput, 'example-pass');
    await flush();
    expect(queryUseBtn().getAttribute('aria-pressed')).toBe('false');
    expect(findButton(root, 'Next').disabled).toBeFalse();

    findButton(root, 'Next').click();
    await flush();
    expect(root.textContent).toContain('Password protected, hidden');
    expect(root.querySelector('.bw-rv-psk-val')).toBeNull();
    findButton(root, 'Show password').click();
    await flush();
    expect(root.querySelector('.bw-rv-psk-val')?.textContent?.trim()).toBe(
      'example-pass',
    );
    findButton(root, 'Hide password').click();
    await flush();
    expect(root.querySelector('.bw-rv-psk-val')).toBeNull();

    findButton(root, 'Apply to 2 devices').click();
    await flush();
    expect(configService.batchUpdateDeviceConfigs).toHaveBeenCalledOnceWith({
      devices: [DEV_1, DEV_2],
      change: {
        wifi: {wifi: {ssid: 'SecureLab', psk: 'example-pass', scanSsid: true}},
      },
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain('Every updated device now uses SecureLab.');

    findButton(root, 'Done').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('removes Wi-Fi, confirms first-save access loss, and retries retryable failures', async () => {
    configService.getBatchDeviceConfigState.and.returnValues(
      of({
        updatableCount: 2,
        wifi: {groups: [{ssid: 'OpenLab', devices: [DEV_1, DEV_2]}]},
      }),
      of({
        updatableCount: 1,
        wifi: {groups: [{ssid: 'OpenLab', devices: [DEV_2]}]},
      }),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            devices: [DEV_1, DEV_2],
            removedValues: ['OpenLab'],
            removesCallerAccess: true,
          },
        ],
      }),
      of({
        alreadyMatchesCount: 0,
        groups: [{devices: [DEV_2], removedValues: ['OpenLab']}],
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
    const {root, flush, dialogRef} = await openWizard({devices: [DEV_1, DEV_2]});
    const closed = firstValueFrom(dialogRef.afterClosed());

    expect(findButton(root, 'Next').disabled).toBeTrue();
    const removeLabel = Array.from(root.querySelectorAll('label')).find(
      (el) => el.textContent?.trim() === 'Remove Wi-Fi',
    )!;
    removeLabel.click();
    await flush();
    expect(root.textContent).toContain(
      'All 2 selected devices currently use OpenLab.',
    );

    findButton(root, 'Next').click();
    await flush();
    expect(root.textContent).toContain('Not set (removed)');
    expect(root.textContent).toContain('Removes default Wi-Fi from target devices.');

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
      change: {wifi: {clearWifi: {}}},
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

  it('clears an omitted-password draft on Remove retry when Wi-Fi is still set', async () => {
    const securedState = {
      updatableCount: 1,
      wifi: {groups: [{ssid: 'SecureLab', hasPsk: true, devices: [DEV_1]}]},
    };
    const removePreview = {
      alreadyMatchesCount: 0,
      groups: [{devices: [DEV_1], removedValues: ['SecureLab']}],
    };
    configService.getBatchDeviceConfigState.and.returnValues(
      of(securedState),
      of(securedState),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValues(
      of(removePreview),
      of(removePreview),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      of({
        updatedCount: 0,
        failures: [
          {
            device: DEV_1,
            error: {code: 'UNKNOWN', message: 'Busy'},
            retryable: true,
          },
        ],
      }),
    );
    const {root, flush} = await openWizard({devices: [DEV_1]});

    root
      .querySelector<HTMLInputElement>('input[type="radio"][value="remove"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 1 device').click();
    await flush();
    findButton(root, 'Try again with 1 device').click();
    await flush();
    findButton(root, 'Back').click();
    await flush();
    root
      .querySelector<HTMLInputElement>('input[type="radio"][value="set"]')!
      .click();
    await flush();

    expect(
      root.querySelector<HTMLInputElement>('app-wifi-form input')!.value,
    ).toBe('');
    expect(findButton(root, 'Next').disabled).toBeTrue();
  });

  it('shows empty Review on Remove retry when Wi-Fi is already unset', async () => {
    configService.getBatchDeviceConfigState.and.returnValues(
      of({
        updatableCount: 1,
        wifi: {groups: [{ssid: 'SecureLab', hasPsk: true, devices: [DEV_1]}]},
      }),
      of({updatableCount: 1, wifi: {groups: [{ssid: '', devices: [DEV_1]}]}}),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{devices: [DEV_1], removedValues: ['SecureLab']}],
      }),
      of({alreadyMatchesCount: 1, groups: []}),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      throwError(() => new Error('RPC timeout')),
    );
    const {root, flush} = await openWizard({devices: [DEV_1]});

    root
      .querySelector<HTMLInputElement>('input[type="radio"][value="remove"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 1 device').click();
    await flush();
    findButton(root, 'Try again with 1 device').click();
    await flush();

    expect(
      configService.previewBatchDeviceConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({devices: [DEV_1], change: {wifi: {clearWifi: {}}}});
    expect(root.textContent).toContain(
      'The selected device already has Wi-Fi unset.',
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
      root.querySelector<HTMLInputElement>('app-wifi-form input')!.value,
    ).toBe('');
    expect(findButton(root, 'Next').disabled).toBeTrue();
  });

  it('prefills presetWifi and blocks Escape while keeping Remove disabled when unset', async () => {
    configService.getBatchDeviceConfigState.and.returnValue(
      of({updatableCount: 1, wifi: {groups: [{ssid: '', devices: [DEV_1]}]}}),
    );
    const {root, flush} = await openWizard({
      devices: [DEV_1],
      presetWifi: {ssid: 'NewLab', psk: '', scanSsid: false},
    });

    const ssidInput = root.querySelector<HTMLInputElement>('app-wifi-form input')!;
    expect(ssidInput.value).toBe('NewLab');
    expect(findButton(root, 'Next').disabled).toBeFalse();
    const removeRadio = root.querySelector<HTMLInputElement>(
      'input[type="radio"][value="remove"]',
    )!;
    expect(removeRadio.disabled).toBeTrue();

    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    await flush();
    expect(document.querySelector('app-bulk-v2-wifi-wizard-dialog')).not.toBeNull();
  });

  it('sets host default Wi-Fi, shows shared-host caution, and returns a capped follow-up above 1,000 devices', async () => {
    const followUpTargets: DeviceTarget[] = Array.from(
      {length: 1000},
      (_, i) => ({deviceId: `d-${i}`, hostName: 'h1'}),
    );
    configService.getBatchHostConfigState.and.returnValue(
      of({
        updatableCount: 2,
        wifi: {groups: [{ssid: '', hostNames: ['h1', 'h2']}]},
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            hostNames: ['h1'],
            addedValues: ['LabNet'],
            sharedHostConfig: true,
            sharedDeviceCount: 4,
          },
          {hostNames: ['h2'], addedValues: ['LabNet']},
        ],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValue(
      of({
        updatedCount: 2,
        perDeviceWifiDeviceCount: 1200,
        perDeviceWifiTargets: followUpTargets,
      }),
    );
    const {root, flush, dialogRef} = await openWizard({
      hostNames: ['h1', 'h2'],
    });
    const closed = firstValueFrom(dialogRef.afterClosed());

    expect(configService.getBatchHostConfigState).toHaveBeenCalledOnceWith({
      hostNames: ['h1', 'h2'],
      defaultWifi: {},
    });
    expect(root.textContent).toContain('Configure default Wi-Fi');
    expect(root.textContent).toContain('Set default Wi-Fi');
    expect(root.textContent).toContain('Remove default Wi-Fi');
    expect(root.textContent).toContain(
      'New devices on these hosts start with this network. Devices that already have a configuration keep their own.',
    );

    const ssidInput = root.querySelector<HTMLInputElement>(
      'app-wifi-form input',
    )!;
    setInput(ssidInput, 'LabNet');
    await flush();
    findButton(root, 'Next').click();
    await flush();

    expect(root.textContent).toContain(
      'Shares one configuration with its 4 devices, so their Wi-Fi changes too.',
    );
    findButton(root, 'Apply to 2 hosts').click();
    await flush();

    expect(configService.batchUpdateHostConfigs).toHaveBeenCalledOnceWith({
      hostNames: ['h1', 'h2'],
      change: {defaultWifi: {wifi: {ssid: 'LabNet', psk: '', scanSsid: false}}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain(
      '1,200 devices on these hosts keep their own Wi-Fi setting. You can configure 1,000 at a time.',
    );
    findButton(root, 'Configure Wi-Fi on 1,000 devices').click();
    await flush();

    expect(await closed).toEqual({
      updated: true,
      followUp: {
        kind: 'wifi',
        data: {
          devices: followUpTargets,
          presetWifi: {ssid: 'LabNet', psk: '', scanSsid: false},
        },
      },
    });
  });

  it('removes host default Wi-Fi without follow-up and retries only retryable hosts', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 2,
        wifi: {groups: [{ssid: 'OpenLab', hostNames: ['h1', 'h2']}]},
      }),
      of({
        updatableCount: 1,
        wifi: {groups: [{ssid: 'OpenLab', hostNames: ['h2']}]},
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h1', 'h2'], removedValues: ['OpenLab']}],
      }),
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h2'], removedValues: ['OpenLab']}],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValues(
      of({
        updatedCount: 0,
        failures: [
          {
            hostName: 'h1',
            error: {code: 'PERMISSION_DENIED', message: 'Denied'},
            retryable: false,
          },
          {
            hostName: 'h2',
            error: {code: 'UNKNOWN', message: 'Busy'},
            retryable: true,
          },
        ],
      }),
      of({
        updatedCount: 1,
        perDeviceWifiDeviceCount: 5,
        perDeviceWifiTargets: [DEV_1],
      }),
    );
    const {root, flush} = await openWizard({hostNames: ['h1', 'h2']});

    root
      .querySelector<HTMLInputElement>('input[type="radio"][value="remove"]')!
      .click();
    await flush();
    findButton(root, 'Next').click();
    await flush();

    expect(root.textContent).toContain(
      'Removes the default Wi-Fi. New devices on these hosts start without a network. Devices that already have a configuration keep their own.',
    );
    findButton(root, 'Apply to 2 hosts').click();
    await flush();

    findButton(root, 'Try again with 1 host').click();
    await flush();
    expect(
      configService.previewBatchHostConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({
      hostNames: ['h2'],
      change: {defaultWifi: {clearWifi: {}}},
    });
    expect(root.textContent).toContain(
      'New devices on this host start without a network.',
    );

    findButton(root, 'Apply to 1 host').click();
    await flush();
    expect(root.textContent).toContain('1 host updated');
    expect(root.textContent).toContain(
      'Removed the default Wi-Fi from every updated host.',
    );
    expect(root.textContent).not.toContain('Configure Wi-Fi on');
  });

  it('shows empty Review on host Remove retry when default Wi-Fi is already unset', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 1,
        wifi: {groups: [{ssid: 'SecureLab', hasPsk: true, hostNames: ['h1']}]},
      }),
      of({updatableCount: 1, wifi: {groups: [{ssid: '', hostNames: ['h1']}]}}),
    );
    configService.previewBatchHostConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h1'], removedValues: ['SecureLab']}],
      }),
      of({alreadyMatchesCount: 1, groups: []}),
    );
    configService.batchUpdateHostConfigs.and.returnValue(
      throwError(() => new Error('RPC timeout')),
    );
    const {root, flush} = await openWizard({hostNames: ['h1']});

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
    ).toEqual({hostNames: ['h1'], change: {defaultWifi: {clearWifi: {}}}});
    expect(root.textContent).toContain(
      'The selected host already has Wi-Fi unset.',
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
    expect(root.textContent).toContain('Set default Wi-Fi');
    expect(
      root.querySelector<HTMLInputElement>('app-wifi-form input')!.value,
    ).toBe('');
    expect(findButton(root, 'Next').disabled).toBeTrue();
  });
});
