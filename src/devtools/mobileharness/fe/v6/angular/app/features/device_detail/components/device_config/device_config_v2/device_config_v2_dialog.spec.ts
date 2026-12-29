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
import {NEVER, Observable, of, Subject, throwError} from 'rxjs';

import {
  ConfigSection,
  DimensionList,
  GetDeviceConfigResult,
} from '../../../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../../core/services/config/config_service';
import {DimensionFormComponent} from '../../../../../shared/components/config_common/dimension_form/dimension_form';
import {ConfigLimitFieldComponent} from '../../../../../shared/components/config_common/limit_field/limit_field';
import {ConfigPrincipalInputComponent} from '../../../../../shared/components/config_common/principal_input/principal_input';
import {WifiFormComponent} from '../../../../../shared/components/config_common/wifi_form/wifi_form';
import {SnackBarService} from '../../../../../shared/services/snackbar_service';
import {
  CopyConfigDialog,
  CopyConfigDialogData,
} from '../single_config_common/copy_config_dialog';
import {SingleConfigConfirmDialog} from '../single_config_common/single_config_confirm_dialog';
import {DeviceConfigV2Dialog} from './device_config_v2_dialog';
import {
  DeviceConfigV2DialogData,
  DeviceConfigV2DialogResult,
} from './device_config_v2_models';

function makeResult(
  overrides: Partial<GetDeviceConfigResult> = {},
): GetDeviceConfigResult {
  return {
    deviceConfig: {
      permissions: {owners: ['alice'], executors: ['ci']},
      wifi: {type: 'none', ssid: 'GoogleGuest', psk: '', scanSsid: false},
      dimensions: {supported: [{name: 'label', value: 'v1'}], required: []},
      settings: {maxConsecutiveFail: 5, maxConsecutiveTest: 10000},
    },
    isHostManaged: false,
    hostName: 'host-1',
    editAccess: {editable: true},
    origin: 'DEVICE_CONFIG_ORIGIN_STORED',
    ...overrides,
  };
}

describe('DeviceConfigV2Dialog', () => {
  let root: HTMLElement;
  let dialogRef: MatDialogRef<
    DeviceConfigV2Dialog,
    DeviceConfigV2DialogResult | undefined
  >;
  let configService: jasmine.SpyObj<ConfigService>;
  let snackBar: jasmine.SpyObj<SnackBarService>;
  let dialogOpenSpy: jasmine.Spy;
  let childResult: Subject<unknown>;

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

  async function open(
    data: DeviceConfigV2DialogData = {deviceId: 'dev-1', hostName: 'host-1'},
  ): Promise<void> {
    dialogOpenSpy.and.callThrough();
    const fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent<
        DeviceConfigV2Dialog,
        DeviceConfigV2DialogResult | undefined
      >(DeviceConfigV2Dialog, {data, autoFocus: false}),
    );
    fixture.detectChanges();
    await fixture.whenStable();
    dialogRef = fixture.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    dialogOpenSpy.calls.reset();
    dialogOpenSpy.and.callFake(() => ({afterClosed: () => childResult}));
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    await flush();
  }

  beforeEach(async () => {
    configService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getDeviceConfig',
      'getWifiSuggestions',
      'updateDeviceConfig',
      'getDimensionValueSuggestions',
    ]);
    configService.getWifiSuggestions.and.returnValue(of({candidateWifis: []}));
    configService.getDimensionValueSuggestions.and.returnValue(
      of({candidateValues: []}),
    );
    snackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showInfo',
      'showSuccess',
    ]);
    childResult = new Subject<unknown>();

    await TestBed.configureTestingModule({
      imports: [
        DeviceConfigV2Dialog,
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

  it('shows loading, then retries after LOAD_FAILED or RPC error', async () => {
    configService.getDeviceConfig.and.returnValue(NEVER);
    await open();
    expect(root.textContent).toContain('Loading configuration\u2026');
    expect(root.querySelector('.sc-foot')).toBeNull();

    configService.getDeviceConfig.and.returnValue(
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
      'Couldn\u2019t load this device\u2019s configuration.',
    );

    configService.getDeviceConfig.and.returnValue(of(makeResult()));
    button('Try again')!.click();
    await flush();
    expect(root.querySelector('.sc-sub')?.textContent?.trim()).toBe(
      'dev-1 on host-1',
    );
  });

  it('renders shared-host devices read-only with Open host and limit names', async () => {
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          isHostManaged: true,
          origin: 'DEVICE_CONFIG_ORIGIN_HOST_SHARED',
          editAccess: {
            editable: false,
            reason: 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
          },
        }),
      ),
    );
    await open();
    expect(
      root.querySelector('button[aria-label="Copy from another device"]'),
    ).toBeNull();
    expect(root.querySelector<HTMLAnchorElement>('a.sc-link')?.href).toContain(
      '/hosts/host-1?open_config=shared',
    );
    expect(button('Close')).toBeDefined();
    expect(button('Save')).toBeUndefined();
    selectSection('stability');
    await flush();
    expect(root.textContent).toContain('max_consecutive_fail');
    expect(root.textContent).toContain('max_consecutive_test');
  });

  it('handles new_device (omitting stored-password Wi-Fi) and unclaimed', async () => {
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          origin: 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT',
          deviceConfig: {
            permissions: {owners: ['alice']},
            wifi: {
              type: 'custom',
              ssid: 'host-net',
              psk: '',
              hasPsk: true,
              scanSsid: false,
            },
          },
        }),
      ),
    );
    configService.updateDeviceConfig.and.returnValue(of({success: true}));
    await open();
    expect(root.textContent).toContain('Not saved yet');
    expect(button('Save')?.disabled).toBeFalse();

    // Closes without discard confirm when unedited.
    button('Cancel')!.click();
    expect(dialogOpenSpy).not.toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledWith(undefined);

    button('Save')!.click();
    await flush();
    expect(
      configService.updateDeviceConfig.calls.mostRecent().args[0].sections,
    ).toEqual([
      ConfigSection.PERMISSIONS,
      ConfigSection.DIMENSIONS,
      ConfigSection.STABILITY,
    ]);
  });

  it('keeps Save disabled on unclaimed devices and handles host Wi-Fi states', async () => {
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          origin: 'DEVICE_CONFIG_ORIGIN_NOT_STORED',
          deviceConfig: {permissions: {owners: [], executors: []}},
          hostDefaultWifi: {ssid: 'corp', hasPsk: true, psk: '', scanSsid: true},
        }),
      ),
    );
    await open({deviceId: 'dev-1', hostName: 'host-1', initialSection: 'wifi'});
    expect(button('Save')?.disabled).toBeTrue();

    // Use <SSID> with an omitted password requires entering a password.
    button('Use corp')!.click();
    await flush();
    const wifiForm = comp('app-wifi-form') as WifiFormComponent;
    expect(wifiForm.passwordRequired()).toBeTrue();
    expect(root.textContent).toContain('Fix 1 problem in Wi-Fi');
    expect(button('Save')?.disabled).toBeTrue();

    // A host-level Wi-Fi override shows the note and hides the context line.
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          hostDefaultWifi: {ssid: 'forced', overridesDevice: true},
        }),
      ),
    );
    dialogRef.componentInstance.load();
    await flush();
    expect(root.textContent).toContain(
      'This host sets one network for all its devices, forced. The network below isn\u2019t used.',
    );
    expect(root.querySelector('.wf-context-line')).toBeNull();

    // Stored password stays preserved; toggling hidden requires a password; Undo restores.
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          origin: 'DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT',
          deviceConfig: {
            permissions: {owners: ['alice']},
            wifi: {
              type: 'custom',
              ssid: 'corp',
              psk: '',
              hasPsk: true,
              scanSsid: false,
            },
          },
        }),
      ),
    );
    dialogRef.componentInstance.load();
    await flush();
    const wf = comp('app-wifi-form') as WifiFormComponent;
    expect(wf.hasStoredPassword()).toBeTrue();
    wf.patch({scanSsid: true});
    await flush();
    expect(wf.hasStoredPassword()).toBeFalse();
    expect(wf.passwordRequired()).toBeTrue();
    wf.patch({scanSsid: false});
    await flush();
    expect(wf.hasStoredPassword()).toBeTrue();
    expect(wf.passwordRequired()).toBeFalse();
    wf.clear();
    await flush();
    expect(wf.hasStoredPassword()).toBeFalse();
    root.querySelector<HTMLButtonElement>('.csl-undo')!.click();
    await flush();
    expect(wf.hasStoredPassword()).toBeTrue();
    expect(document.activeElement).toBe(root.querySelector('.csl-pane-title'));
  });

  it('sends copyHostDefaultWifi when readable host default is applied untouched', async () => {
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          hostDefaultWifi: {ssid: 'corp', hasPsk: true, psk: 'pw'},
        }),
      ),
    );
    configService.updateDeviceConfig.and.returnValue(of({success: true}));
    await open({deviceId: 'dev-1', hostName: 'host-1', initialSection: 'wifi'});
    button('Use corp')!.click();
    await flush();
    button('Save')!.click();
    await flush();
    const req = configService.updateDeviceConfig.calls.mostRecent().args[0];
    expect(req.copyHostDefaultWifi).toBeTrue();
    expect(req.options).toEqual({checkPublicAccess: true});
  });

  it('latches dimension filter above 10 rows, clears on Escape/Fix, and copies safely', async () => {
    const dims = Array.from({length: 11}, (unused, i) => ({
      name: `k${i}`,
      value: 'v',
    }));
    configService.getDeviceConfig.and.returnValue(
      of(makeResult({deviceConfig: {dimensions: {supported: dims}}})),
    );
    await open({
      deviceId: 'dev-1',
      hostName: 'host-1',
      initialSection: 'dimensions',
    });
    const filterInput = root.querySelector<HTMLInputElement>(
      'app-config-filter-field input',
    )!;
    filterInput.value = 'k0';
    filterInput.dispatchEvent(new Event('input', {bubbles: true}));
    await flush();
    filterInput.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    await flush();
    expect(filterInput.value).toBe('');
    expect(dialogRef.close).not.toHaveBeenCalled();

    // Copy from another device: skips Wi-Fi only when hasPsk && !psk, keeps filter.
    root
      .querySelector<HTMLButtonElement>(
        'button[aria-label="Copy from another device"]',
      )!
      .click();
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(CopyConfigDialog);
    const copyData = dialogOpenSpy.calls.mostRecent().args[1]
      .data as CopyConfigDialogData;
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          editAccess: {
            editable: false,
            reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          },
          deviceConfig: {
            wifi: {
              type: 'custom',
              ssid: 'locked',
              psk: '',
              hasPsk: true,
              scanSsid: false,
            },
            dimensions: {supported: [{name: 'only', value: '1'}]},
          },
        }),
      ),
    );
    expect(
      await copyData.apply('dev-2', new Set(['wifi', 'dimensions'])),
    ).toBe(
      'Copied from dev-2. Wi-Fi was left out, because you can\u2019t see its password.',
    );
    expect(await copyData.apply('dev-2', new Set(['wifi']))).toBe(
      'Nothing was copied from dev-2, because you can\u2019t see its Wi-Fi password.',
    );
    configService.getDeviceConfig.and.returnValue(
      of(
        makeResult({
          deviceConfig: null,
          origin: 'DEVICE_CONFIG_ORIGIN_NOT_STORED',
        }),
      ),
    );
    await expectAsync(
      copyData.apply('dev-missing', new Set(['dimensions'])),
    ).toBeRejectedWithError('Failed to load source device configuration.');
    expect(
      (comp('app-dimension-form') as DimensionFormComponent).draft(),
    ).toEqual([
      {
        name: 'only',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        values: ['1'],
      },
    ]);
    childResult.next('Copied from dev-2. Save to apply.');
    await flush();
    expect(root.querySelector('app-config-filter-field')).not.toBeNull();
    expect(snackBar.showInfo).toHaveBeenCalledWith(
      'Copied from dev-2. Save to apply.',
    );

    // Fix problem clears active filter.
    (comp('app-dimension-form') as DimensionFormComponent).fill([
      {
        name: 'empty',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        values: [],
      },
    ]);
    filterInput.value = 'nomatch';
    filterInput.dispatchEvent(new Event('input', {bubbles: true}));
    await flush();
    root.querySelector<HTMLButtonElement>('.csl-fix-btn')!.click();
    await flush();
    expect(filterInput.value).toBe('');
  });

  it('cycles limit problems, confirms discard, confirms save overrides, and docks errors', async () => {
    configService.getDeviceConfig.and.returnValue(of(makeResult()));
    await open({
      deviceId: 'dev-1',
      hostName: 'host-1',
      initialSection: 'stability',
    });
    const limits = Array.from(
      root.querySelectorAll('app-config-limit-field'),
      (el) => getDebugNode(el)!.componentInstance as ConfigLimitFieldComponent,
    );
    const limitInputs = root.querySelectorAll<HTMLInputElement>(
      'app-config-limit-field input',
    );
    limits[0].set(null);
    limits[1].set(null);
    await flush();
    root.querySelector<HTMLButtonElement>('.csl-fix-btn')!.click();
    await flush();
    expect(document.activeElement).toBe(limitInputs[0]);
    root.querySelector<HTMLButtonElement>('.csl-fix-btn')!.click();
    await flush();
    expect(document.activeElement).toBe(limitInputs[1]);

    // Dirty close prompts Discard changes?.
    button('Cancel')!.click();
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(
      SingleConfigConfirmDialog,
    );
    childResult.next(false);
    await flush();
    expect(dialogRef.close).not.toHaveBeenCalled();

    // Restore limits, clear owners, verify CONFIRMATION_REQUIRED retry and error dock.
    limits[0].set(5);
    limits[1].set(10000);
    (
      comp('app-config-principal-input') as ConfigPrincipalInputComponent
    ).setValues([]);
    await flush();
    configService.updateDeviceConfig.and.returnValues(
      throwError(() => ({})),
      of({success: false, error: {code: 'CONFIRMATION_REQUIRED'}}),
      of({success: true}),
    );
    button('Save')!.click();
    await flush();
    expect(root.querySelector('app-config-error-banner')?.textContent).toContain(
      'The service didn\u2019t answer. Your edits are still here.',
    );

    childResult = new Subject<unknown>();
    button('Save')!.click();
    await flush();
    expect(dialogOpenSpy.calls.mostRecent().args[1].data.title).toBe(
      'Leave this device without owners?',
    );
    childResult.next(true);
    await flush();
    expect(
      configService.updateDeviceConfig.calls.mostRecent().args[0].options,
    ).toEqual({
      checkPublicAccess: true,
      overrideSelfLockout: true,
      overridePublicAccess: true,
    });
    expect(snackBar.showSuccess).toHaveBeenCalledWith(
      'Saved. Access changes can take up to 5 minutes.',
    );
    expect(dialogRef.close).toHaveBeenCalledWith('saved');
  });

  it('cancels an in-flight copy when destroyed', async () => {
    configService.getDeviceConfig.and.returnValue(of(makeResult()));
    await open();
    root
      .querySelector<HTMLButtonElement>(
        'button[aria-label="Copy from another device"]',
      )!
      .click();
    const copyData = dialogOpenSpy.calls.mostRecent().args[1]
      .data as CopyConfigDialogData;
    let subscribed = false;
    let unsubscribed = false;
    configService.getDeviceConfig.and.returnValue(
      new Observable<GetDeviceConfigResult>(() => {
        subscribed = true;
        return () => {
          unsubscribed = true;
        };
      }),
    );

    const pending = copyData.apply('dev-3', new Set(['permissions']));
    expect(subscribed).toBeTrue();
    expect(unsubscribed).toBeFalse();

    (dialogRef.close as jasmine.Spy).and.callThrough();
    dialogRef.close();
    await flush();

    expect(unsubscribed).toBeTrue();
    expect(await pending).toBe('');
  });
});
