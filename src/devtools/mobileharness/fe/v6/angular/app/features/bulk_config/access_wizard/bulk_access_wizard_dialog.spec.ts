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
  DeviceTarget,
  GetBatchDeviceConfigStateResponse,
} from '../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {PLACEHOLDER_OWNER} from '../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  BulkAccessWizardDialogData,
  BulkConfigDialogResult,
} from '../models/bulk_config_models';

import {BulkAccessWizardDialog} from './bulk_access_wizard_dialog';

const DEV_1: DeviceTarget = {deviceId: 'd1', hostName: 'h1'};
const DEV_2: DeviceTarget = {deviceId: 'd2', hostName: 'h2'};
const DEV_3: DeviceTarget = {deviceId: 'd3', hostName: 'h3'};

function findButton(root: ParentNode, label: string): HTMLButtonElement {
  const match = Array.from(root.querySelectorAll('button')).find(
    (btn) => btn.textContent?.trim() === label,
  );
  expect(match).withContext(`button "${label}"`).toBeDefined();
  return match!;
}

function selectRadio(root: ParentNode, label: string): void {
  const radioLabel = Array.from(root.querySelectorAll('label')).find(
    (el) => el.textContent?.trim() === label,
  );
  expect(radioLabel).withContext(`radio "${label}"`).toBeDefined();
  radioLabel!.click();
}

function typeNames(root: ParentNode, value: string): void {
  const input = root.querySelector<HTMLInputElement>(
    'app-config-principal-input input',
  )!;
  input.value = value;
  input.dispatchEvent(new Event('input'));
}

describe('BulkAccessWizardDialog', () => {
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
        BulkAccessWizardDialog,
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

  async function openWizard(data: BulkAccessWizardDialogData) {
    const opener = MatTestDialogOpener.withComponent<
      BulkAccessWizardDialog,
      BulkConfigDialogResult
    >(BulkAccessWizardDialog, {autoFocus: false, data});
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
      'app-bulk-access-wizard-dialog',
    )!;
    return {fixture, flush, root, dialogRef: fixture.componentInstance.dialogRef};
  }

  it('recovers from load error and all-blocked states via Try again', async () => {
    const ready: GetBatchDeviceConfigStateResponse = {
      updatableCount: 1,
      principals: {usages: [{principal: 'alice', targetCount: 1}]},
    };
    configService.getBatchDeviceConfigState.and.returnValues(
      throwError(() => new Error('Backend down')),
      of({
        updatableCount: 0,
        blockedGroups: [
          {reason: 'CONFIG_BLOCKED_REASON_LOAD_FAILED', devices: [DEV_1]},
        ],
      }),
      of(ready),
    );
    const {root, flush} = await openWizard({field: 'owners', devices: [DEV_1]});

    expect(root.textContent).toContain('Couldn\u2019t load the current values.');
    findButton(root, 'Try again').click();
    await flush();
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(findButton(root, 'Close')).toBeDefined();

    findButton(root, 'Try again').click();
    await flush();
    expect(root.textContent).toContain('Current owners on selected devices');
  });

  it('prefills Replace all, flags no-op Add, shows Unclaimed tooltip, and applies', async () => {
    configService.getBatchDeviceConfigState.and.returnValue(
      of({
        updatableCount: 2,
        principals: {
          usages: [{principal: 'alice', targetCount: 2}],
          sharedList: {principals: ['alice']},
        },
      }),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            devices: [DEV_1, DEV_2],
            keptValues: ['alice'],
            removedValues: [PLACEHOLDER_OWNER],
            addedValues: ['carol'],
          },
        ],
      }),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      of({updatedCount: 2}),
    );
    const {root, flush, dialogRef} = await openWizard({
      field: 'owners',
      devices: [DEV_1, DEV_2],
    });
    const closed = firstValueFrom(dialogRef.afterClosed());

    selectRadio(root, 'Replace all owners');
    await flush();
    expect(root.textContent).toContain(
      'All 2 devices already have exactly this owner.',
    );
    expect(findButton(root, 'Next').disabled).toBeTrue();

    selectRadio(root, 'Add owners');
    await flush();
    typeNames(root, 'alice');
    await flush();
    expect(root.textContent).toContain(
      'Already on all 2 devices. Nothing to add.',
    );
    expect(findButton(root, 'Next').disabled).toBeTrue();

    typeNames(root, 'carol');
    await flush();
    findButton(root, 'Next').click();
    await flush();

    const unclaimed = root.querySelector(`[title="${PLACEHOLDER_OWNER}"]`);
    expect(unclaimed?.textContent).toContain('Unclaimed');
    findButton(root, 'Apply to 2 devices').click();
    await flush();

    expect(configService.batchUpdateDeviceConfigs).toHaveBeenCalledOnceWith({
      devices: [DEV_1, DEV_2],
      change: {owners: {add: {principals: ['carol']}}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain('2 devices updated');
    expect(root.textContent).toContain('Access changes can take up to 5 minutes.');

    findButton(root, 'Done').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('caps Add at 100 names while keeping Remove uncapped', async () => {
    const names = Array.from({length: 101}, (_, i) => `user-${i}`);
    configService.getBatchDeviceConfigState.and.returnValue(
      of({
        updatableCount: 2,
        principals: {
          usages: names.map((principal) => ({principal, targetCount: 1})),
        },
      }),
    );
    const {root, flush} = await openWizard({
      field: 'owners',
      devices: [DEV_1, DEV_2],
    });

    typeNames(root, names.join(', '));
    await flush();
    expect(root.textContent).toContain('101 names. The limit is 100.');
    expect(findButton(root, 'Next').disabled).toBeTrue();

    selectRadio(root, 'Remove owners');
    await flush();
    typeNames(root, names.join(', '));
    await flush();
    expect(findButton(root, 'Next').disabled).toBeFalse();
  });

  it('docks preview errors and blocks Escape once input is entered', async () => {
    configService.getBatchDeviceConfigState.and.returnValue(
      of({updatableCount: 1, principals: {usages: []}}),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValue(
      throwError(() => new Error('RPC failed')),
    );
    const {root, flush, dialogRef} = await openWizard({
      field: 'owners',
      devices: [DEV_1],
    });

    typeNames(root, 'bob');
    await flush();
    root.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));
    await flush();
    expect(document.querySelector('app-bulk-access-wizard-dialog')).not.toBeNull();

    findButton(root, 'Next').click();
    await flush();
    expect(root.textContent).toContain('Couldn\u2019t prepare the review');
    expect(root.textContent).toContain('Nothing was changed. Try again.');

    const closed = firstValueFrom(dialogRef.afterClosed());
    findButton(root, 'Cancel').click();
    await flush();
    expect(await closed).toBeUndefined();
  });

  it('hides Unclaimed for executors and confirms combined and self-only access changes', async () => {
    configService.getBatchDeviceConfigState.and.returnValue(
      of({
        updatableCount: 2,
        principals: {
          usages: [{principal: 'bob', targetCount: 2}],
          unclaimedCount: 1,
        },
      }),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            devices: [DEV_1],
            removedValues: ['bob'],
            publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS',
          },
          {devices: [DEV_2], removedValues: ['bob'], removesCallerAccess: true},
        ],
      }),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(of({updatedCount: 2}));
    const {root, flush} = await openWizard({
      field: 'executors',
      devices: [DEV_1, DEV_2],
    });

    expect(root.textContent).not.toContain('Unclaimed');
    selectRadio(root, 'Remove executors');
    await flush();
    typeNames(root, 'bob');
    await flush();
    findButton(root, 'Next').click();
    await flush();

    findButton(root, 'Apply to 2 devices').click();
    await flush();
    const confirm = document.querySelector<HTMLElement>(
      'app-bulk-v2-confirm-dialog',
    )!;
    expect(confirm.textContent).toContain('Apply these executor changes?');
    expect(confirm.textContent).toContain(
      '1 device will have no owners or executors, so anyone at Google can run tests on it.',
    );
    expect(confirm.textContent).toContain(
      'You will lose access to 1 other device, because it gets its host\u2019s default owners.',
    );
    findButton(confirm, 'Go back').click();
    await flush();
    expect(configService.batchUpdateDeviceConfigs).not.toHaveBeenCalled();

    // Deselecting d1 leaves only d2's access-loss group.
    const d1Checkbox = root.querySelector<HTMLInputElement>(
      'input[type="checkbox"][aria-label="Update d1 on h1"]',
    )!;
    d1Checkbox.click();
    await flush();
    findButton(root, 'Apply to 1 device').click();
    await flush();
    const selfConfirm = document.querySelector<HTMLElement>(
      'app-bulk-v2-confirm-dialog',
    )!;
    expect(selfConfirm.textContent).toContain('Lose access to 1 device?');
    expect(selfConfirm.textContent).toContain(
      'This device has no saved config yet. Applying gives it one with its host\u2019s default owners, and you aren\u2019t one of them. An owner can add you.',
    );
    findButton(selfConfirm, 'Go back').click();
    await flush();
    d1Checkbox.click();
    await flush();

    findButton(root, 'Apply to 2 devices').click();
    await flush();
    findButton(
      document.querySelector('app-bulk-v2-confirm-dialog')!,
      'Apply',
    ).click();
    await flush();
    expect(configService.batchUpdateDeviceConfigs).toHaveBeenCalledOnceWith({
      devices: [DEV_1, DEV_2],
      change: {executors: {remove: {principals: ['bob']}}},
      acknowledgesAccessLoss: true,
      acknowledgesPublicAccess: true,
    });
  });

  it('shows empty Review on Remove retry when the last owner was already removed', async () => {
    configService.getBatchDeviceConfigState.and.returnValues(
      of({
        updatableCount: 1,
        principals: {usages: [{principal: 'alice', targetCount: 1}]},
      }),
      of({
        updatableCount: 1,
        principals: {usages: [], emptyCount: 1},
      }),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{devices: [DEV_1], removedValues: ['alice']}],
      }),
      of({alreadyMatchesCount: 1, groups: []}),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      throwError(() => new Error('RPC timeout')),
    );
    const {root, flush} = await openWizard({field: 'owners', devices: [DEV_1]});

    selectRadio(root, 'Remove owners');
    await flush();
    typeNames(root, 'alice');
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 1 device').click();
    await flush();
    expect(root.textContent).toContain(
      'Couldn\u2019t confirm the update for 1 device',
    );

    findButton(root, 'Try again with 1 device').click();
    await flush();

    expect(
      configService.previewBatchDeviceConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({
      devices: [DEV_1],
      change: {owners: {remove: {principals: ['alice']}}},
    });
    expect(root.textContent).toContain(
      '1 selected device doesn\u2019t have this owner.',
    );

    findButton(root, 'Back').click();
    await flush();

    expect(
      root.querySelector<HTMLInputElement>('input[type="radio"][value="add"]')!
        .checked,
    ).toBeTrue();
    expect(
      root.querySelector<HTMLInputElement>(
        'input[type="radio"][value="remove"]',
      )!.disabled,
    ).toBeTrue();
    expect(findButton(root, 'Next').disabled).toBeTrue();
    expect(root.textContent).toContain('The selected device has no owners.');
  });

  it('retries only retryable failures straight to Review and keeps updated=true', async () => {
    configService.getBatchDeviceConfigState.and.returnValues(
      of({updatableCount: 3, principals: {usages: []}}),
      of({updatableCount: 1, principals: {usages: []}}),
    );
    configService.previewBatchDeviceConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{devices: [DEV_1, DEV_2, DEV_3], addedValues: ['carol']}],
      }),
      of({
        alreadyMatchesCount: 0,
        groups: [{devices: [DEV_2], addedValues: ['carol']}],
      }),
    );
    configService.batchUpdateDeviceConfigs.and.returnValue(
      of({
        updatedCount: 1,
        failures: [
          {
            device: {deviceId: 'd2'},
            error: {code: 'UNKNOWN', message: 'Busy'},
            retryable: true,
          },
          {
            device: DEV_3,
            error: {code: 'PERMISSION_DENIED', message: 'Denied'},
            retryable: false,
          },
        ],
      }),
    );
    const {root, flush, dialogRef} = await openWizard({
      field: 'owners',
      devices: [DEV_1, DEV_2, DEV_3],
    });
    const closed = firstValueFrom(dialogRef.afterClosed());

    typeNames(root, 'carol');
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 3 devices').click();
    await flush();

    expect(root.textContent).toContain('2 devices could not be updated');
    expect(root.textContent).toContain('Host name');
    expect(root.textContent).toContain('Not reported');
    findButton(root, 'Try again with 1 device').click();
    await flush();

    expect(
      configService.previewBatchDeviceConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({
      devices: [DEV_2],
      change: {owners: {add: {principals: ['carol']}}},
    });
    expect(findButton(root, 'Apply to 1 device')).toBeDefined();

    findButton(root, 'Cancel').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('configures host admins, confirms empty-admin hosts, and retries only retryable hosts', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 2,
        principals: {
          usages: [{principal: 'alice', targetCount: 2}],
          unclaimedCount: 1,
        },
      }),
      of({
        updatableCount: 1,
        principals: {usages: [{principal: 'alice', targetCount: 1}]},
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            hostNames: ['h1'],
            removedValues: ['alice'],
            publicAccessChange: 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION',
            sharedHostConfig: true,
            sharedDeviceCount: 3,
          },
          {
            hostNames: ['h2'],
            keptValues: ['bob'],
            removedValues: ['alice'],
          },
        ],
      }),
      of({
        alreadyMatchesCount: 0,
        groups: [
          {hostNames: ['h2'], keptValues: ['bob'], removedValues: ['alice']},
        ],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValue(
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
    );
    const {root, flush} = await openWizard({
      field: 'host_admins',
      hostNames: ['h1', 'h2'],
    });

    expect(configService.getBatchHostConfigState).toHaveBeenCalledOnceWith({
      hostNames: ['h1', 'h2'],
      hostAdmins: {},
    });
    expect(root.textContent).toContain('Configure host admins');
    expect(root.textContent).toContain(
      'Current host admins stay. New devices start with them as owners.',
    );
    const unclaimedRow = root.querySelector<HTMLButtonElement>(
      `button.cpt-row[title="${PLACEHOLDER_OWNER}"]`,
    );
    expect(unclaimedRow?.textContent).toContain('Unclaimed');
    expect(unclaimedRow?.getAttribute('aria-disabled')).toBe('true');

    selectRadio(root, 'Remove host admins');
    await flush();
    expect(
      root
        .querySelector<HTMLButtonElement>(
          `button.cpt-row[title="${PLACEHOLDER_OWNER}"]`,
        )
        ?.getAttribute('aria-disabled'),
    ).toBe('false');
    typeNames(root, 'alice');
    await flush();
    findButton(root, 'Next').click();
    await flush();

    expect(root.textContent).toContain(
      'Shares one configuration with its 3 devices, so their owners change too.',
    );
    findButton(root, 'Apply to 2 hosts').click();
    await flush();

    const confirmDialog = document.querySelector<HTMLElement>(
      'app-bulk-v2-confirm-dialog',
    )!;
    expect(confirmDialog.textContent).toContain(
      'Leave 1 host without host admins?',
    );
    findButton(confirmDialog, 'Leave without host admins').click();
    await flush();

    expect(configService.batchUpdateHostConfigs).toHaveBeenCalledOnceWith({
      hostNames: ['h1', 'h2'],
      change: {hostAdmins: {remove: {principals: ['alice']}}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: true,
    });
    expect(root.textContent).toContain('2 hosts could not be updated');
    expect(root.textContent).not.toContain('Not reported');

    findButton(root, 'Try again with 1 host').click();
    await flush();

    expect(
      configService.previewBatchHostConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({
      hostNames: ['h2'],
      change: {hostAdmins: {remove: {principals: ['alice']}}},
    });
    expect(findButton(root, 'Apply to 1 host')).toBeDefined();
  });

  it('confirms removing caller host admin access and reports success', async () => {
    configService.getBatchHostConfigState.and.returnValue(
      of({
        updatableCount: 1,
        principals: {usages: [{principal: 'alice', targetCount: 1}]},
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {
            hostNames: ['h1'],
            keptValues: ['bob'],
            removedValues: ['alice'],
            removesCallerAccess: true,
          },
        ],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValue(of({updatedCount: 1}));
    const {root, flush, dialogRef} = await openWizard({
      field: 'host_admins',
      hostNames: ['h1'],
    });
    const closed = firstValueFrom(dialogRef.afterClosed());

    selectRadio(root, 'Remove host admins');
    await flush();
    typeNames(root, 'alice');
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 1 host').click();
    await flush();

    const confirmDialog = document.querySelector<HTMLElement>(
      'app-bulk-v2-confirm-dialog',
    )!;
    expect(confirmDialog.textContent).toContain(
      'Remove your own access to 1 host?',
    );
    expect(confirmDialog.textContent).toContain(
      'A host admin can add you back.',
    );
    findButton(confirmDialog, 'Remove my access').click();
    await flush();

    expect(configService.batchUpdateHostConfigs).toHaveBeenCalledOnceWith({
      hostNames: ['h1'],
      change: {hostAdmins: {remove: {principals: ['alice']}}},
      acknowledgesAccessLoss: true,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain('1 host updated');
    expect(root.textContent).toContain(
      'Access changes can take up to 5 minutes.',
    );

    findButton(root, 'Done').click();
    await flush();
    expect(await closed).toEqual({updated: true});
  });

  it('adds host admins across selected hosts', async () => {
    configService.getBatchHostConfigState.and.returnValue(
      of({
        updatableCount: 2,
        principals: {
          usages: [{principal: 'alice', targetCount: 1}],
          candidatePrincipals: [
            {principal: 'zoe', targetCount: 0},
            {principal: 'bob', targetCount: 0},
          ],
        },
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h1', 'h2'], addedValues: ['zoe']}],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValue(of({updatedCount: 2}));
    const {root, flush} = await openWizard({
      field: 'host_admins',
      hostNames: ['h1', 'h2'],
    });

    typeNames(root, 'zoe');
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 2 hosts').click();
    await flush();

    expect(configService.batchUpdateHostConfigs).toHaveBeenCalledOnceWith({
      hostNames: ['h1', 'h2'],
      change: {hostAdmins: {add: {principals: ['zoe']}}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain('2 hosts updated');
  });

  it('replaces all host admins and flags a matching shared list on one host', async () => {
    configService.getBatchHostConfigState.and.returnValue(
      of({
        updatableCount: 1,
        principals: {
          usages: [{principal: 'alice', targetCount: 1}],
          sharedList: {principals: ['alice']},
        },
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValue(
      of({
        alreadyMatchesCount: 0,
        groups: [
          {hostNames: ['h1'], keptValues: ['alice'], addedValues: ['carol']},
        ],
      }),
    );
    configService.batchUpdateHostConfigs.and.returnValue(of({updatedCount: 1}));
    const {root, flush} = await openWizard({
      field: 'host_admins',
      hostNames: ['h1'],
    });

    selectRadio(root, 'Replace all host admins');
    await flush();
    expect(root.textContent).toContain(
      'The selected host already has exactly this host admin.',
    );
    expect(findButton(root, 'Next').disabled).toBeTrue();

    typeNames(root, 'carol');
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 1 host').click();
    await flush();

    expect(configService.batchUpdateHostConfigs).toHaveBeenCalledOnceWith({
      hostNames: ['h1'],
      change: {hostAdmins: {replaceAll: {principals: ['alice', 'carol']}}},
      acknowledgesAccessLoss: false,
      acknowledgesPublicAccess: false,
    });
    expect(root.textContent).toContain('1 host updated');
  });

  it('shows empty Review when retrying an unconfirmed host admin removal that already succeeded', async () => {
    configService.getBatchHostConfigState.and.returnValues(
      of({
        updatableCount: 1,
        principals: {usages: [{principal: 'alice', targetCount: 1}]},
      }),
      of({
        updatableCount: 1,
        principals: {usages: [], emptyCount: 1},
      }),
    );
    configService.previewBatchHostConfigUpdate.and.returnValues(
      of({
        alreadyMatchesCount: 0,
        groups: [{hostNames: ['h1'], removedValues: ['alice']}],
      }),
      of({alreadyMatchesCount: 1, groups: []}),
    );
    configService.batchUpdateHostConfigs.and.returnValue(
      throwError(() => new Error('RPC timeout')),
    );
    const {root, flush} = await openWizard({
      field: 'host_admins',
      hostNames: ['h1'],
    });

    selectRadio(root, 'Remove host admins');
    await flush();
    typeNames(root, 'alice');
    await flush();
    findButton(root, 'Next').click();
    await flush();
    findButton(root, 'Apply to 1 host').click();
    await flush();
    expect(root.textContent).toContain(
      'Couldn\u2019t confirm the update for 1 host',
    );

    findButton(root, 'Try again with 1 host').click();
    await flush();

    expect(
      configService.previewBatchHostConfigUpdate.calls.mostRecent().args[0],
    ).toEqual({
      hostNames: ['h1'],
      change: {hostAdmins: {remove: {principals: ['alice']}}},
    });
    expect(root.textContent).toContain(
      '1 selected host doesn\u2019t have this host admin.',
    );

    findButton(root, 'Back').click();
    await flush();
    expect(
      root.querySelector<HTMLInputElement>('input[type="radio"][value="add"]')!
        .checked,
    ).toBeTrue();
    expect(root.textContent).toContain('The selected host has no host admins.');
  });
});
