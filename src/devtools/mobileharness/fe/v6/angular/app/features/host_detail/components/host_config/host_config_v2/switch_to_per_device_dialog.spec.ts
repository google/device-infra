import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {SwitchHostToPerDeviceConfigResponse} from '../../../../../core/models/host_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../../core/services/config/config_service';
import {
  SwitchToPerDeviceDialog,
  SwitchToPerDeviceDialogData,
} from './switch_to_per_device_dialog';

describe('SwitchToPerDeviceDialog', () => {
  let root: HTMLElement;
  let dialogRef: MatDialogRef<SwitchToPerDeviceDialog, boolean>;
  let configService: jasmine.SpyObj<ConfigService>;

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

  async function open(data: SwitchToPerDeviceDialogData): Promise<void> {
    const fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent<SwitchToPerDeviceDialog, boolean>(
        SwitchToPerDeviceDialog,
        {data, autoFocus: false},
      ),
    );
    fixture.detectChanges();
    await fixture.whenStable();
    dialogRef = fixture.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    await flush();
  }

  beforeEach(async () => {
    configService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'switchHostToPerDeviceConfig',
    ]);
    await TestBed.configureTestingModule({
      imports: [
        SwitchToPerDeviceDialog,
        MatTestDialogOpenerModule,
        NoopAnimationsModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: configService},
      ],
    }).compileComponents();
  });

  it('shows owned-by-others rows, busy footer, failure cap, host failure, and retry success', async () => {
    const pending$ = new Subject<SwitchHostToPerDeviceConfigResponse>();
    configService.switchHostToPerDeviceConfig.and.returnValues(
      pending$.asObservable(),
      throwError(() => new Error('timeout')),
      of({
        switched: false,
        deviceCount: 8,
        volatileIdDeviceCount: 0,
        copyTargetCount: 7,
        copiedDeviceCount: 7,
        hostUpdateFailed: true,
      }),
      of({
        switched: true,
        deviceCount: 8,
        volatileIdDeviceCount: 0,
        copyTargetCount: 7,
        copiedDeviceCount: 7,
      }),
    );

    await open({
      hostName: 'host-1',
      preview: {
        switched: false,
        deviceCount: 8,
        volatileIdDeviceCount: 0,
        copyTargetCount: 7,
        copiedDeviceCount: 0,
        ownedByOthersGroups: [
          {
            reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
            contacts: ['bob'],
            devices: [{deviceId: 'd-other'}],
          },
        ],
      },
    });
    expect(root.querySelector('.sc-close')).toBeNull();
    expect(root.textContent).toContain('7 of 8 devices keep the values');
    expect(root.textContent).toContain('d-other');

    button('Switch')!.click();
    await flush();
    expect(root.querySelector('[role="status"]')?.textContent?.trim()).toBe(
      'Copying the config\u2026',
    );
    expect(button('Cancel')?.disabled).toBeTrue();
    expect(root.querySelector('.sw-switching')).not.toBeNull();

    pending$.next({
      switched: false,
      deviceCount: 8,
      volatileIdDeviceCount: 0,
      copyTargetCount: 7,
      copiedDeviceCount: 0,
      failures: Array.from({length: 7}, (unused, i) => ({
        device: {deviceId: `d${i}`},
        error: {code: 'UNKNOWN', message: 'Failed'},
      })),
    });
    pending$.complete();
    await flush();
    expect(root.querySelectorAll('.sw-results dt').length).toBe(5);
    expect(root.textContent).toContain('And 2 more.');
    expect(root.textContent).toContain('Copy 7 device IDs');
    expect(button('Close')).toBeDefined();
    expect(document.activeElement).toBe(button('Try again')!);

    // Unanswered RPC.
    button('Try again')!.click();
    await flush();
    expect(root.textContent).toContain('Couldn\u2019t confirm the switch');

    // Final host-update failure.
    button('Try again')!.click();
    await flush();
    expect(root.textContent).toContain(
      'Every device has its copy, but the last step failed.',
    );

    // Retry succeeds.
    button('Try again')!.click();
    await flush();
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('shows Switching… when copyTargetCount is 0 and closes false on Cancel', async () => {
    const pending$ = new Subject<SwitchHostToPerDeviceConfigResponse>();
    configService.switchHostToPerDeviceConfig.and.returnValue(pending$);
    await open({
      hostName: 'host-1',
      preview: {
        switched: false,
        deviceCount: 0,
        volatileIdDeviceCount: 0,
        copyTargetCount: 0,
        copiedDeviceCount: 0,
      },
    });
    button('Cancel')!.click();
    expect(dialogRef.close).toHaveBeenCalledWith(false);

    button('Switch')!.click();
    await flush();
    expect(root.querySelector('[role="status"]')?.textContent?.trim()).toBe(
      'Switching\u2026',
    );
  });
});
