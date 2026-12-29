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
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../../core/services/config/config_service';
import {buildDefaultConfigItems} from '../../../../../shared/components/config_common/default_config_table/default_config_table';
import {TemplateChangeStepComponent} from '../../../../../shared/components/config_common/template_change_step/template_change_step';
import {getDeviceKey} from '../../../../../shared/utils/device_target_utils';
import {SingleConfigConfirmDialog} from '../../../../device_detail/components/device_config/single_config_common/single_config_confirm_dialog';
import {
  ApplyHostDefaultsDialog,
  ApplyHostDefaultsDialogData,
  ApplyHostDefaultsDialogResult,
} from './apply_host_defaults_dialog';

describe('ApplyHostDefaultsDialog', () => {
  const items = buildDefaultConfigItems({
    owners: ['bob'],
    executors: ['ci'],
    wifi: {ssid: 'corp', scanSsid: false},
    dimensions: [],
    maxConsecutiveFail: 3,
    maxConsecutiveTest: 10000,
  });
  const ownersItem = items[0];
  const execItem = items[1];
  const wifiItem = items[2];

  let root: HTMLElement;
  let dialogRef: MatDialogRef<
    ApplyHostDefaultsDialog,
    ApplyHostDefaultsDialogResult
  >;
  let configService: jasmine.SpyObj<ConfigService>;
  let dialogOpenSpy: jasmine.Spy;
  let childResult: Subject<boolean>;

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

  function steps(): TemplateChangeStepComponent[] {
    return Array.from(
      root.querySelectorAll('app-template-change-step'),
      (el) => getDebugNode(el)!.componentInstance as TemplateChangeStepComponent,
    );
  }

  async function open(data: ApplyHostDefaultsDialogData): Promise<void> {
    dialogOpenSpy.and.callThrough();
    const fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent<
        ApplyHostDefaultsDialog,
        ApplyHostDefaultsDialogResult
      >(ApplyHostDefaultsDialog, {data, autoFocus: false}),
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
      'getHostDefaultDeviceConfigDrift',
      'applyHostDefaultDeviceConfig',
    ]);
    childResult = new Subject<boolean>();
    await TestBed.configureTestingModule({
      imports: [
        ApplyHostDefaultsDialog,
        MatTestDialogOpenerModule,
        NoopAnimationsModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: configService},
      ],
    }).compileComponents();
    dialogOpenSpy = spyOn(TestBed.inject(MatDialog), 'open');
  });

  it('retries failed load, starts unchecked, omits owners hint, and confirms access loss', async () => {
    configService.getHostDefaultDeviceConfigDrift.and.returnValues(
      throwError(() => new Error('503')),
      of({
        deviceCount: 2,
        volatileIdDeviceCount: 0,
        differingDeviceCount: 2,
        items: [
          {
            item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'},
            differingDeviceCount: 2,
            alreadyMatchesCount: 0,
            groups: [
              {
                devices: [{deviceId: 'd1'}],
                removedValues: ['alice'],
                addedValues: ['bob'],
                removesCallerAccess: true,
              },
            ],
            blockedGroups: [
              {
                reason: 'CONFIG_BLOCKED_REASON_PRINCIPAL_LIMIT',
                devices: [{deviceId: 'd2'}],
              },
            ],
          },
        ],
      }),
    );
    await open({
      hostName: 'host-1',
      changes: [{item: ownersItem}],
      hasBack: true,
    });
    expect(root.textContent).toContain('Couldn\u2019t load the devices.');
    expect(button('Back')).toBeDefined();

    button('Try again')!.click();
    await flush();
    expect(
      configService.getHostDefaultDeviceConfigDrift.calls.mostRecent().args[0],
    ).toEqual({
      hostName: 'host-1',
      items: [{kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'}],
      includeGroups: true,
    });
    const applyBtn = root.querySelector<HTMLButtonElement>('.ahd-apply-btn')!;
    expect(applyBtn.disabled).toBeTrue();
    expect(steps()[0].itemHint()).toBe('');
    expect(root.textContent).toContain('Too many owners and executors');

    steps()[0].selectedDeviceKeys.set(new Set([getDeviceKey({deviceId: 'd1'})]));
    await flush();
    expect(applyBtn.disabled).toBeFalse();
    expect(root.querySelector('.ahd-hold-label')?.textContent?.trim()).toBe(
      'Apply to 1 device',
    );
    expect(root.querySelector('.ahd-hold-sizer')?.textContent?.trim()).toBe(
      'Apply to 2 devices',
    );

    configService.applyHostDefaultDeviceConfig.and.returnValue(
      of({updatedCount: 1}),
    );
    applyBtn.click();
    await flush();
    expect(dialogOpenSpy.calls.mostRecent().args[0]).toBe(
      SingleConfigConfirmDialog,
    );
    childResult.next(true);
    await flush();
    expect(
      configService.applyHostDefaultDeviceConfig.calls.mostRecent().args[0],
    ).toEqual({
      hostName: 'host-1',
      applies: [
        {
          item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'},
          deviceIds: ['d1'],
        },
      ],
      acknowledgesAccessLoss: true,
    });
    expect(root.textContent).toContain('1 device updated');
    expect(root.textContent).toContain(
      'Access changes can take up to 5 minutes.',
    );
    button('Done')!.click();
    expect(dialogRef.close).toHaveBeenCalledWith({applied: true});
  });

  it('restores selection on RPC error and tracks cumulative updatedBy on retryable retry', async () => {
    configService.getHostDefaultDeviceConfigDrift.and.returnValue(
      of({
        deviceCount: 3,
        volatileIdDeviceCount: 0,
        differingDeviceCount: 3,
        items: [
          {
            item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS'},
            differingDeviceCount: 3,
            alreadyMatchesCount: 0,
            groups: [
              {
                devices: [{deviceId: 'd1'}, {deviceId: 'd2'}, {deviceId: 'd3'}],
                addedValues: ['ci'],
              },
            ],
          },
          {
            item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_WIFI'},
            differingDeviceCount: 1,
            alreadyMatchesCount: 2,
            groups: [
              {
                devices: [{deviceId: 'd1'}],
                keptValues: ['corp'],
                addedValues: ['New password'],
              },
            ],
          },
        ],
      }),
    );
    await open({
      hostName: 'host-1',
      changes: [
        {item: execItem, before: []},
        {item: wifiItem, before: ['corp'], wifiPasswordDiff: 'changed'},
      ],
      hasBack: false,
    });
    expect(button('Not now')).toBeDefined();
    expect(root.textContent).toContain('New password');

    steps()[0].selectedDeviceKeys.set(
      new Set(['d1', 'd2', 'd3'].map((id) => getDeviceKey({deviceId: id}))),
    );
    steps()[1].selectedDeviceKeys.set(new Set([getDeviceKey({deviceId: 'd1'})]));
    await flush();

    configService.applyHostDefaultDeviceConfig.and.returnValues(
      throwError(() => new Error('timeout')),
      of({
        updatedCount: 1,
        failures: [
          {
            device: {deviceId: 'd2'},
            error: {code: 'UNKNOWN', message: 'Temporary error'},
            retryable: true,
          },
          {
            device: {deviceId: 'd3'},
            error: {code: 'PERMISSION_DENIED', message: 'Refused'},
            retryable: false,
          },
        ],
      }),
      of({updatedCount: 1}),
    );

    // Whole-request error keeps selection and docks banner.
    root.querySelector<HTMLButtonElement>('.ahd-apply-btn')!.click();
    await flush();
    expect(root.textContent).toContain('Couldn\u2019t confirm the update');
    expect(root.querySelector('.ahd-hold-label')?.textContent?.trim()).toBe(
      'Apply to 3 devices',
    );

    // Partial failure offers retry only for d2 (retryable === true).
    root.querySelector<HTMLButtonElement>('.ahd-apply-btn')!.click();
    await flush();
    expect(root.textContent).toContain('2 devices could not be updated');
    expect(root.textContent).toContain('Updated 1 device.');
    const retry = button('Try again with 1 device')!;
    expect(retry).toBeDefined();

    retry.click();
    await flush();
    expect(
      configService.applyHostDefaultDeviceConfig.calls.mostRecent().args[0]
        .applies,
    ).toEqual([
      {
        item: {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS'},
        deviceIds: ['d2'],
      },
    ]);
    // Cumulative counts: d1 + d2 for Executors, d1 for Wi-Fi.
    expect(root.textContent).toContain('2 devices updated');
    const dds = Array.from(
      root.querySelectorAll('.ahd-results dd'),
      (el) => el.textContent?.trim(),
    );
    expect(dds).toEqual(['2 devices updated', '1 device updated']);
  });
});
