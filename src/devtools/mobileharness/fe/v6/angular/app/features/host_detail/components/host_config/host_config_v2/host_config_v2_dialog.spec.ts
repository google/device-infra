import {
  ApplicationRef,
  ErrorHandler,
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
import {EMPTY, NEVER, Observable, of, Subject, throwError} from 'rxjs';

import {
  GetHostConfigResult,
  HostConfigUiStatus,
  SwitchHostToPerDeviceConfigResponse,
} from '../../../../../core/models/host_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../../core/services/config/config_service';
import {ConfigPrincipalInputComponent} from '../../../../../shared/components/config_common/principal_input/principal_input';
import {ConfigPropertyFormComponent} from '../../../../../shared/components/config_common/property_form/property_form';
import {SnackBarService} from '../../../../../shared/services/snackbar_service';
import {
  CopyConfigDialog,
  CopyConfigDialogData,
} from '../../../../device_detail/components/device_config/single_config_common/copy_config_dialog';
import {SingleConfigConfirmDialog} from '../../../../device_detail/components/device_config/single_config_common/single_config_confirm_dialog';
import {SingleConfigConfirmSpec} from '../../../../device_detail/components/device_config/single_config_common/single_config_utils';
import {
  ApplyHostDefaultsDialog,
  ApplyHostDefaultsDialogData,
} from './apply_host_defaults_dialog';
import {HostConfigV2Dialog} from './host_config_v2_dialog';
import {
  HostConfigV2DialogData,
  HostConfigV2DialogResult,
} from './host_config_v2_models';
import {HostDefaultsSectionComponent} from './host_defaults_section';
import {SwitchToPerDeviceDialog} from './switch_to_per_device_dialog';

const EMPTY_UI_STATUS: HostConfigUiStatus = {
  hostAdmins: {},
  deviceConfigMode: {},
  deviceConfig: {sectionStatus: {}, subSections: {}},
  hostProperties: {sectionStatus: {}},
  deviceDiscovery: {},
};

const EMPTY_DRIFT = {
  deviceCount: 4,
  volatileIdDeviceCount: 0,
  differingDeviceCount: 0,
  items: [],
};

const SWITCH_PREVIEW: SwitchHostToPerDeviceConfigResponse = {
  switched: false,
  deviceCount: 3,
  volatileIdDeviceCount: 0,
  copyTargetCount: 3,
  copiedDeviceCount: 0,
};

function makeResult(
  overrides: Partial<GetHostConfigResult> = {},
): GetHostConfigResult {
  return {
    hostConfig: {
      permissions: {hostAdmins: ['alice']},
      deviceConfigMode: 'PER_DEVICE',
      deviceConfig: {
        permissions: {owners: ['alice'], executors: ['ci']},
        wifi: {type: 'custom', ssid: 'LabNet', psk: 'pw-1', scanSsid: false},
        dimensions: {supported: [{name: 'label', value: 'v1'}], required: []},
        settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 10000},
      },
      hostProperties: [{key: 'rack', value: 'r1'}],
      deviceDiscovery: {
        monitoredDeviceUuids: [],
        testbedUuids: [],
        miscDeviceUuids: [],
        overTcpIps: [],
        overSshDevices: [],
        manekiSpecs: [],
      },
    },
    uiStatus: EMPTY_UI_STATUS,
    editAccess: {editable: true},
    ...overrides,
  };
}

describe('HostConfigV2Dialog', () => {
  let root: HTMLElement;
  let dialogRef: MatDialogRef<
    HostConfigV2Dialog,
    HostConfigV2DialogResult | undefined
  >;
  let configService: jasmine.SpyObj<ConfigService>;
  let snackBar: jasmine.SpyObj<SnackBarService>;
  let dialogOpenSpy: jasmine.Spy;
  let childSubjects: Array<Subject<unknown>>;

  async function flush(): Promise<void> {
    const appRef = TestBed.inject(ApplicationRef);
    appRef.tick();
    await appRef.whenStable();
    appRef.tick();
  }

  function button(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (btn) => btn.textContent?.trim() === label,
    );
  }

  function selectSection(id: string): void {
    root.querySelector<HTMLButtonElement>(`[data-section="${id}"]`)!.click();
  }

  function comp(selector: string): unknown {
    return getDebugNode(root.querySelector(selector)!)!.componentInstance;
  }

  function closeChild(index: number, value: unknown): void {
    childSubjects[index].next(value);
    childSubjects[index].complete();
  }

  async function open(
    data: HostConfigV2DialogData = {hostName: 'host-1'},
  ): Promise<void> {
    dialogOpenSpy.and.callThrough();
    const fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent<
        HostConfigV2Dialog,
        HostConfigV2DialogResult | undefined
      >(HostConfigV2Dialog, {data, autoFocus: false}),
    );
    fixture.detectChanges();
    await fixture.whenStable();
    dialogRef = fixture.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    childSubjects = [];
    dialogOpenSpy.calls.reset();
    dialogOpenSpy.and.callFake(() => {
      const subject = new Subject<unknown>();
      childSubjects.push(subject);
      return {afterClosed: () => subject};
    });
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    await flush();
  }

  beforeEach(async () => {
    configService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getHostConfig',
      'getWifiSuggestions',
      'updateHostConfig',
      'unlockHostProperties',
      'getHostDefaultDeviceConfigDrift',
      'switchHostToPerDeviceConfig',
      'getDimensionValueSuggestions',
    ]);
    configService.getWifiSuggestions.and.returnValue(of({candidateWifis: []}));
    configService.getHostDefaultDeviceConfigDrift.and.returnValue(
      of(EMPTY_DRIFT),
    );
    configService.getDimensionValueSuggestions.and.returnValue(
      of({candidateValues: []}),
    );
    snackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showInfo',
      'showSuccess',
    ]);

    await TestBed.configureTestingModule({
      imports: [
        HostConfigV2Dialog,
        MatTestDialogOpenerModule,
        NoopAnimationsModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: configService},
        {provide: SnackBarService, useValue: snackBar},
      ],
    }).compileComponents();
    dialogOpenSpy = spyOn(TestBed.inject(MatDialog), 'open');
  });

  it('shows loading, retries LOAD_FAILED, and renders 4 sections in order', async () => {
    configService.getHostConfig.and.returnValue(NEVER);
    await open();
    expect(root.textContent).toContain('Loading configuration\u2026');
    expect(root.querySelector('.sc-foot')).toBeNull();

    configService.getHostConfig.and.returnValue(
      of(
        makeResult({
          editAccess: {
            editable: false,
            reason: 'CONFIG_BLOCKED_REASON_LOAD_FAILED',
          },
        }),
      ),
    );
    dialogRef.componentInstance.load();
    await flush();
    expect(root.textContent).toContain(
      'Couldn\u2019t load this host\u2019s configuration.',
    );

    configService.getHostConfig.and.returnValue(of(makeResult()));
    button('Try again')!.click();
    await flush();

    const labels = Array.from(
      root.querySelectorAll('.csl-rail-label'),
      (el) => el.textContent?.trim(),
    );
    expect(labels).toEqual([
      'Host admins',
      'Default device config',
      'Device discovery',
      'Host properties',
    ]);
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).toHaveBeenCalledOnceWith({hostName: 'host-1'});
    button('Cancel')!.click();
    expect(dialogRef.close).toHaveBeenCalledWith({changed: false});
  });

  it('renders read-only view with reason and hides Copy and Edit', async () => {
    configService.getHostConfig.and.returnValue(
      of(
        makeResult({
          editAccess: {
            editable: false,
            reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
            contacts: ['alice'],
          },
        }),
      ),
    );
    await open({hostName: 'host-1', initialSection: 'defaults'});
    expect(root.textContent).toContain('Its host admin is alice.');
    expect(
      root.querySelector('[aria-label="Copy from another host"]'),
    ).toBeNull();
    expect(
      root.querySelector('[aria-label="Edit default device config"]'),
    ).toBeNull();
    expect(button('Close')).toBeDefined();
  });

  it('locks DEFAULT Config Pusher sections and unlocks via Stop using Config Pusher', async () => {
    configService.getHostConfig.and.returnValue(
      of(
        makeResult({
          configPusherScope: 'CONFIG_PUSHER_SCOPE_DEFAULT',
          configSourceUrl: 'https://example.com/files',
        }),
      ),
    );
    await open({hostName: 'host-1', initialSection: 'defaults'});
    expect(
      root.querySelector('[aria-label="Copy from another host"]'),
    ).toBeNull();
    expect(
      root.querySelector('[aria-label="Edit default device config"]'),
    ).toBeNull();
    expect(
      root.querySelectorAll('app-config-default-config-table thead th').length,
    ).toBe(2);
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).not.toHaveBeenCalled();

    configService.unlockHostProperties.and.returnValue(of({success: true}));
    configService.getHostConfig.and.returnValue(of(makeResult()));
    button('Stop using Config Pusher')!.click();
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(
      SingleConfigConfirmDialog,
    );
    closeChild(0, true);
    await flush();

    expect(configService.unlockHostProperties).toHaveBeenCalledOnceWith(
      'host-1',
    );
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Stopped using Config Pusher for this host',
    );
    expect(
      root.querySelector('[aria-label="Edit default device config"]'),
    ).not.toBeNull();
    dialogRef.componentInstance.requestClose();
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});
  });

  it('handles INVALID_MODE Use the standard setting and docks failure', async () => {
    configService.getHostConfig.and.returnValue(
      of(makeResult({configPusherScope: 'CONFIG_PUSHER_SCOPE_INVALID_MODE'})),
    );
    await open();

    configService.updateHostConfig.and.returnValue(
      throwError(() => new Error('')),
    );
    button('Use the standard setting')!.click();
    await flush();
    expect(root.textContent).toContain('Couldn\u2019t save this host');
    expect(root.textContent).toContain(
      'The service didn\u2019t answer. Your edits are still here.',
    );

    configService.updateHostConfig.and.returnValue(of({success: true}));
    configService.getHostConfig.and.returnValue(
      of(makeResult({configPusherScope: 'CONFIG_PUSHER_SCOPE_DEFAULT'})),
    );
    button('Use the standard setting')!.click();
    await flush();
    const req = configService.updateHostConfig.calls.mostRecent().args[0];
    expect(req.scope?.updateMask?.paths).toEqual(['host_properties']);
    expect(req.config.hostProperties).toContain({
      key: 'config_pusher_mode',
      value: 'DEFAULT',
    });
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Config Pusher uses its standard setting again',
    );
  });

  it('toggles inline Edit/Back heading, jumps to Host admins, and confirms discard', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open({hostName: 'host-1', initialSection: 'defaults'});
    expect(root.querySelector('.csl-pane-title')?.textContent?.trim()).toBe(
      'Default device config',
    );

    root
      .querySelector<HTMLButtonElement>(
        '[aria-label="Edit default device config"]',
      )!
      .click();
    await flush();
    expect(root.querySelector('.csl-pane-title')?.textContent?.trim()).toBe(
      'Edit default device config',
    );

    root
      .querySelector<HTMLButtonElement>(
        '[aria-label="Back to default device config"]',
      )!
      .click();
    await flush();
    expect(root.querySelector('.csl-pane-title')?.textContent?.trim()).toBe(
      'Default device config',
    );

    root
      .querySelector<HTMLButtonElement>(
        '[aria-label="Edit default device config"]',
      )!
      .click();
    await flush();
    button('Edit host admins')!.click();
    await flush();
    expect(root.querySelector('.csl-pane-title')?.textContent?.trim()).toBe(
      'Host admins',
    );

    const admins = comp(
      'app-config-principal-input',
    ) as ConfigPrincipalInputComponent;
    admins.setValues(['alice', 'bob']);
    await flush();
    dialogRef.componentInstance.requestClose();
    expect(dialogRef.close).not.toHaveBeenCalled();
    closeChild(0, true);
    expect(dialogRef.close).toHaveBeenCalledWith({changed: false});
  });

  it('hides overlay for ApplyHostDefaultsDialog, preserves edits, and reloads drift when applied', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    configService.getHostDefaultDeviceConfigDrift.and.returnValue(
      of({
        deviceCount: 4,
        volatileIdDeviceCount: 0,
        differingDeviceCount: 2,
        items: [
          {
            item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS'},
            differingDeviceCount: 2,
            alreadyMatchesCount: 2,
          },
        ],
      }),
    );
    await open();
    const admins = comp(
      'app-config-principal-input',
    ) as ConfigPrincipalInputComponent;
    admins.setValues(['alice', 'bob']);
    selectSection('defaults');
    await flush();

    const pane = root.closest<HTMLElement>('.cdk-overlay-pane')!;
    const defaults = comp(
      'app-host-defaults-section',
    ) as HostDefaultsSectionComponent;
    const execItem = defaults.items().find((i) => i.key === 'executors')!;
    defaults.openItem.emit(execItem);
    await flush();

    expect(pane.style.visibility).toBe('hidden');
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(
      ApplyHostDefaultsDialog,
    );
    const openedData = dialogOpenSpy.calls.mostRecent().args[1]
      .data as ApplyHostDefaultsDialogData;
    expect(openedData.hasBack).toBeTrue();

    configService.getHostDefaultDeviceConfigDrift.calls.reset();
    closeChild(0, {applied: true});
    await flush();
    expect(pane.style.visibility).toBe('');
    expect(admins.values()).toEqual(['alice', 'bob']);
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).toHaveBeenCalledOnceWith({hostName: 'host-1'});
  });

  it('copies unlocked sections from another host and skips omitted-PSK Wi-Fi', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open();
    root
      .querySelector<HTMLButtonElement>('[aria-label="Copy from another host"]')!
      .click();
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(CopyConfigDialog);
    const data = dialogOpenSpy.calls.mostRecent().args[1]
      .data as CopyConfigDialogData;
    expect(data.parts.map((p) => p.key)).toEqual([
      'admins',
      'defaults',
      'properties',
    ]);

    configService.getHostConfig.and.returnValue(
      of(
        makeResult({
          hostConfig: {
            ...makeResult().hostConfig!,
            permissions: {hostAdmins: ['carol']},
            deviceConfig: {
              permissions: {owners: ['carol'], executors: ['qa']},
              wifi: {
                type: 'custom',
                ssid: 'OtherNet',
                psk: '',
                hasPsk: true,
                scanSsid: false,
              },
              dimensions: {supported: [], required: []},
              settings: {maxConsecutiveFail: 3, maxConsecutiveTest: 500},
            },
            hostProperties: [{key: 'rack', value: 'r9'}],
          },
        }),
      ),
    );
    const msg = await data.apply(
      'host-2',
      new Set(['admins', 'defaults', 'properties']),
    );
    await flush();
    expect(msg).toBe(
      'Copied from host-2. Wi-Fi was left out, because you can\u2019t see its password.',
    );
    const defaults = comp(
      'app-host-defaults-section',
    ) as HostDefaultsSectionComponent;
    expect(defaults.wifi().ssid).toBe('LabNet');
    expect(defaults.executors()).toEqual(['qa']);
    const props = comp(
      'app-config-property-form',
    ) as ConfigPropertyFormComponent;
    expect(props.draft()).toEqual([{key: 'rack', value: 'r9'}]);
    closeChild(0, msg);
    expect(snackBar.showInfo).toHaveBeenCalledWith(msg);
  });

  it('handles CONFIRMATION_REQUIRED and skips post-save offer when clearing admins', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open();
    const admins = comp(
      'app-config-principal-input',
    ) as ConfigPrincipalInputComponent;
    admins.setValues([]);
    await flush();

    configService.updateHostConfig.and.returnValues(
      of({
        success: false,
        error: {code: 'CONFIRMATION_REQUIRED', message: 'confirm'},
      }),
      of({success: true}),
    );
    configService.getHostDefaultDeviceConfigDrift.calls.reset();
    dialogRef.componentInstance.save();
    await flush();

    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(
      SingleConfigConfirmDialog,
    );
    closeChild(0, true);
    await flush();

    const retryReq = configService.updateHostConfig.calls.mostRecent().args[0];
    expect(retryReq.options).toEqual({
      checkPublicAccess: true,
      overrideSelfLockout: true,
      overridePublicAccess: true,
    });
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).not.toHaveBeenCalled();
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Saved. Access changes can take up to 5 minutes.',
    );
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});
  });

  it('offers Update existing devices too? after saving differing default edits', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open();
    const admins = comp(
      'app-config-principal-input',
    ) as ConfigPrincipalInputComponent;
    admins.setValues(['alice', 'bob']);
    const defaults = comp(
      'app-host-defaults-section',
    ) as HostDefaultsSectionComponent;
    defaults.executors.set(['ci', 'qa']);
    await flush();

    configService.updateHostConfig.and.returnValue(of({success: true}));
    configService.getHostDefaultDeviceConfigDrift.and.returnValue(
      of({
        deviceCount: 4,
        volatileIdDeviceCount: 0,
        differingDeviceCount: 2,
        items: [
          {
            item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'},
            differingDeviceCount: 2,
            alreadyMatchesCount: 2,
          },
          {
            item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS'},
            differingDeviceCount: 0,
            alreadyMatchesCount: 4,
          },
        ],
      }),
    );
    dialogRef.componentInstance.save();
    await flush();

    const req = configService.updateHostConfig.calls.mostRecent().args[0];
    expect(req.scope?.updateMask?.paths).toEqual([
      'permissions',
      'device_config.permissions.executors',
    ]);
    expect(req.config.deviceConfig?.permissions).toEqual({
      owners: ['alice', 'bob'],
      executors: ['ci', 'qa'],
    });
    const pane = root.closest<HTMLElement>('.cdk-overlay-pane')!;
    expect(pane.style.visibility).toBe('hidden');
    const spec = dialogOpenSpy.calls.mostRecent().args[1]
      .data as SingleConfigConfirmSpec;
    expect(spec.title).toBe('Update existing devices too?');
    expect(spec.primary).toBe('Review devices');

    closeChild(0, true);
    await flush();
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(
      ApplyHostDefaultsDialog,
    );
    const applyData = dialogOpenSpy.calls.mostRecent().args[1]
      .data as ApplyHostDefaultsDialogData;
    expect(applyData.hasBack).toBeFalse();
    expect(applyData.changes.map((c) => c.item.key)).toEqual(['owners']);

    closeChild(1, {applied: true});
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});
  });

  it('saves dirty edits before switching a shared host to per-device config', async () => {
    const shared = makeResult({
      hostConfig: {...makeResult().hostConfig!, deviceConfigMode: 'SHARED'},
    });
    configService.getHostConfig.and.returnValue(of(shared));
    configService.switchHostToPerDeviceConfig.and.returnValue(
      of(SWITCH_PREVIEW),
    );
    await open({hostName: 'host-1', initialSection: 'defaults'});

    expect(configService.switchHostToPerDeviceConfig).toHaveBeenCalledOnceWith({
      hostName: 'host-1',
      validateOnly: true,
    });
    expect(root.querySelector('.csl-pane-title')?.textContent?.trim()).toBe(
      'Shared device config',
    );

    const admins = comp(
      'app-config-principal-input',
    ) as ConfigPrincipalInputComponent;
    admins.setValues(['alice', 'bob']);
    await flush();

    button('Switch to per-device config')!.click();
    const saveSpec = dialogOpenSpy.calls.mostRecent().args[1]
      .data as SingleConfigConfirmSpec;
    expect(saveSpec.title).toBe('Save your changes first?');
    expect(saveSpec.primary).toBe('Save and continue');

    configService.updateHostConfig.and.returnValue(of({success: true}));
    closeChild(0, true);
    await flush();
    expect(configService.updateHostConfig).toHaveBeenCalledTimes(1);
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(
      SwitchToPerDeviceDialog,
    );

    configService.getHostConfig.and.returnValue(of(makeResult()));
    closeChild(1, true);
    await flush();
    expect(root.querySelector('.csl-pane-title')?.textContent?.trim()).toBe(
      'Default device config',
    );
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Each device now has its own config',
    );
  });

  it('rejects copyFromHost without hostConfig, copies open/none Wi-Fi, and cancels on destroy', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open();
    root
      .querySelector<HTMLButtonElement>('[aria-label="Copy from another host"]')!
      .click();
    const data = dialogOpenSpy.calls.mostRecent().args[1]
      .data as CopyConfigDialogData;
    const admins = comp(
      'app-config-principal-input',
    ) as ConfigPrincipalInputComponent;
    const defaults = comp(
      'app-host-defaults-section',
    ) as HostDefaultsSectionComponent;
    const props = comp(
      'app-config-property-form',
    ) as ConfigPropertyFormComponent;

    configService.getHostConfig.and.returnValue(
      of(makeResult({hostConfig: undefined})),
    );
    await expectAsync(
      data.apply('typo-host', new Set(['admins', 'defaults', 'properties'])),
    ).toBeRejectedWithError('Failed to load source host configuration.');
    expect(admins.values()).toEqual(['alice']);
    expect(defaults.wifi().ssid).toBe('LabNet');
    expect(props.draft()).toEqual([{key: 'rack', value: 'r1'}]);

    configService.getHostConfig.and.returnValue(
      of(
        makeResult({
          hostConfig: {
            ...makeResult().hostConfig!,
            deviceConfig: {
              ...makeResult().hostConfig!.deviceConfig,
              wifi: {
                type: 'custom',
                ssid: 'OpenNet',
                psk: '',
                hasPsk: false,
                scanSsid: false,
              },
            },
          },
        }),
      ),
    );
    expect(await data.apply('host-open', new Set(['defaults']))).toBe(
      'Copied from host-open. Save to apply.',
    );
    expect(defaults.wifi().ssid).toBe('OpenNet');

    configService.getHostConfig.and.returnValue(
      of(
        makeResult({
          hostConfig: {
            ...makeResult().hostConfig!,
            deviceConfig: {
              ...makeResult().hostConfig!.deviceConfig,
              wifi: {
                type: 'none',
                ssid: 'GoogleGuest',
                psk: '',
                scanSsid: false,
              },
            },
          },
        }),
      ),
    );
    expect(await data.apply('host-none', new Set(['defaults']))).toBe(
      'Copied from host-none. Save to apply.',
    );
    expect(defaults.wifi().ssid).toBe('');

    let unsubscribed = false;
    configService.getHostConfig.and.returnValue(
      new Observable<GetHostConfigResult>(() => () => {
        unsubscribed = true;
      }),
    );
    const pending = data.apply('host-slow', new Set(['admins']));
    (dialogRef.close as jasmine.Spy).and.callThrough();
    dialogRef.close();
    await flush();
    expect(unsubscribed).toBeTrue();
    expect(await pending).toBe('');
  });

  it('skips post-save drift offer after SELF_LOCKOUT_DETECTED with remaining admins', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open();
    (
      comp('app-config-principal-input') as ConfigPrincipalInputComponent
    ).setValues(['bob']);
    await flush();

    configService.updateHostConfig.and.returnValues(
      of({
        success: false,
        error: {code: 'SELF_LOCKOUT_DETECTED', message: 'lockout'},
      }),
      of({success: true}),
    );
    configService.getHostDefaultDeviceConfigDrift.calls.reset();
    dialogRef.componentInstance.save();
    await flush();

    const spec = dialogOpenSpy.calls.mostRecent().args[1]
      .data as SingleConfigConfirmSpec;
    expect(spec.title).toBe('Remove your own access to this host?');
    closeChild(0, true);
    await flush();

    expect(
      configService.updateHostConfig.calls.mostRecent().args[0].options,
    ).toEqual({checkPublicAccess: true, overrideSelfLockout: true});
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).not.toHaveBeenCalled();
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Saved. Access changes can take up to 5 minutes.',
    );
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});
  });

  it('handles PUBLIC_ACCESS_DETECTED when clearing the last executor on an adminless host', async () => {
    configService.getHostConfig.and.returnValue(
      of(
        makeResult({
          hostConfig: {
            ...makeResult().hostConfig!,
            permissions: {hostAdmins: []},
          },
        }),
      ),
    );
    await open();
    (
      comp('app-host-defaults-section') as HostDefaultsSectionComponent
    ).executors.set([]);
    await flush();

    configService.updateHostConfig.and.returnValues(
      of({
        success: false,
        error: {code: 'PUBLIC_ACCESS_DETECTED', message: 'public'},
      }),
      of({success: true}),
    );
    configService.getHostDefaultDeviceConfigDrift.calls.reset();
    dialogRef.componentInstance.save();
    await flush();

    const spec = dialogOpenSpy.calls.mostRecent().args[1]
      .data as SingleConfigConfirmSpec;
    expect(spec.title).toBe('Remove all default executors?');
    closeChild(0, true);
    await flush();

    expect(
      configService.updateHostConfig.calls.mostRecent().args[0].options,
    ).toEqual({checkPublicAccess: true, overridePublicAccess: true});
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).not.toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});
  });

  it('trims whitespace-only Wi-Fi to clear it without a post-save drift offer', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open();
    (
      comp('app-host-defaults-section') as HostDefaultsSectionComponent
    ).wifi.set({ssid: '   ', psk: '', scanSsid: false});
    await flush();

    configService.updateHostConfig.and.returnValue(of({success: true}));
    configService.getHostDefaultDeviceConfigDrift.calls.reset();
    dialogRef.componentInstance.save();
    await flush();

    const req = configService.updateHostConfig.calls.mostRecent().args[0];
    expect(req.scope?.updateMask?.paths).toEqual(['device_config.wifi']);
    expect(req.config.deviceConfig?.wifi).toBeUndefined();
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).not.toHaveBeenCalled();
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Saved configuration for host-1',
    );
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});
  });

  it('closes on post-save Not now and falls back to toast on drift error', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open();
    const defaults = comp(
      'app-host-defaults-section',
    ) as HostDefaultsSectionComponent;
    defaults.executors.set(['ci', 'qa']);
    await flush();

    configService.updateHostConfig.and.returnValue(of({success: true}));
    configService.getHostDefaultDeviceConfigDrift.and.returnValue(
      of({
        deviceCount: 2,
        volatileIdDeviceCount: 0,
        differingDeviceCount: 1,
        items: [
          {
            item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS'},
            differingDeviceCount: 1,
            alreadyMatchesCount: 1,
          },
        ],
      }),
    );
    dialogRef.componentInstance.save();
    await flush();
    closeChild(0, false);
    await flush();
    expect(dialogOpenSpy).toHaveBeenCalledTimes(1);
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});

    (dialogRef.close as jasmine.Spy).calls.reset();
    configService.getHostDefaultDeviceConfigDrift.and.returnValue(
      throwError(() => new Error('unavailable')),
    );
    dialogRef.componentInstance.save();
    await flush();
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Saved configuration for host-1',
    );
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});
  });

  it('restores overlay visibility when openDefaultItem cancels, throws, completes empty, or destroys', async () => {
    configService.getHostConfig.and.returnValue(of(makeResult()));
    await open({hostName: 'host-1', initialSection: 'defaults'});
    const pane = root.closest<HTMLElement>('.cdk-overlay-pane')!;
    const defaults = comp(
      'app-host-defaults-section',
    ) as HostDefaultsSectionComponent;
    const execItem = defaults.items().find((i) => i.key === 'executors')!;
    configService.getHostDefaultDeviceConfigDrift.calls.reset();

    defaults.openItem.emit(execItem);
    expect(pane.style.visibility).toBe('hidden');
    closeChild(0, {applied: false});
    await flush();
    expect(pane.style.visibility).toBe('');
    expect(
      configService.getHostDefaultDeviceConfigDrift,
    ).not.toHaveBeenCalled();

    dialogOpenSpy.and.returnValue({afterClosed: () => EMPTY});
    defaults.openItem.emit(execItem);
    await flush();
    expect(pane.style.visibility).toBe('');

    const handleErrorSpy = spyOn(TestBed.inject(ErrorHandler), 'handleError');
    const openError = new Error('boom');
    dialogOpenSpy.and.throwError(openError);
    defaults.openItem.emit(execItem);
    expect(handleErrorSpy).toHaveBeenCalledWith(openError);
    expect(pane.style.visibility).toBe('');

    dialogOpenSpy.and.returnValue({afterClosed: () => new Subject<unknown>()});
    defaults.openItem.emit(execItem);
    expect(pane.style.visibility).toBe('hidden');
    (dialogRef.close as jasmine.Spy).and.callThrough();
    dialogRef.close();
    await flush();
    expect(pane.style.visibility).toBe('');
  });

  it('shows mutation-success snackbars even when the follow-up reload fails', async () => {
    configService.getHostConfig.and.returnValue(
      of(makeResult({configPusherScope: 'CONFIG_PUSHER_SCOPE_DEFAULT'})),
    );
    await open();
    configService.unlockHostProperties.and.returnValue(of({success: true}));
    configService.getHostConfig.and.returnValue(
      throwError(() => new Error('reload failed')),
    );
    button('Stop using Config Pusher')!.click();
    closeChild(0, true);
    await flush();
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Stopped using Config Pusher for this host',
    );
    expect(root.textContent).toContain(
      'Couldn\u2019t load this host\u2019s configuration.',
    );
    button('Close')!.click();
    expect(dialogRef.close).toHaveBeenCalledWith({changed: true});

    const shared = makeResult({
      hostConfig: {...makeResult().hostConfig!, deviceConfigMode: 'SHARED'},
    });
    configService.getHostConfig.and.returnValue(of(shared));
    configService.switchHostToPerDeviceConfig.and.returnValue(
      of(SWITCH_PREVIEW),
    );
    dialogRef.componentInstance.load();
    await flush();
    selectSection('defaults');
    await flush();

    button('Switch to per-device config')!.click();
    configService.getHostConfig.and.returnValue(
      throwError(() => new Error('reload failed')),
    );
    closeChild(1, true);
    await flush();
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Each device now has its own config',
    );
    expect(root.textContent).toContain(
      'Couldn\u2019t load this host\u2019s configuration.',
    );
  });

  it('commits pending drafts before checking dirty state in switchToPerDevice', async () => {
    const shared = makeResult({
      hostConfig: {...makeResult().hostConfig!, deviceConfigMode: 'SHARED'},
    });
    configService.getHostConfig.and.returnValue(of(shared));
    configService.switchHostToPerDeviceConfig.and.returnValue(
      of(SWITCH_PREVIEW),
    );
    await open({hostName: 'host-1', initialSection: 'defaults'});

    const admins = comp(
      'app-config-principal-input',
    ) as ConfigPrincipalInputComponent;
    admins.pendingText.set('bob');
    button('Switch to per-device config')!.click();
    await flush();

    expect(admins.values()).toEqual(['alice', 'bob']);
    const spec = dialogOpenSpy.calls.mostRecent().args[1]
      .data as SingleConfigConfirmSpec;
    expect(spec.title).toBe('Save your changes first?');
  });
});
