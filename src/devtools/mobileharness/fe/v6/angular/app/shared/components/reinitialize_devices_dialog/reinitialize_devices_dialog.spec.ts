import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {ReinitializeDevicesResponse} from '../../../core/models/host_overview';
import {
  HOST_SERVICE,
  HostService,
} from '../../../core/services/host/host_service';
import {SnackBarService} from '../../services/snackbar_service';
import {
  ReinitializeDevicesDialog,
  ReinitializeDevicesDialogData,
  ReinitializeDevicesDialogResult,
} from './reinitialize_devices_dialog';

describe('ReinitializeDevicesDialog', () => {
  let root: HTMLElement;
  let hostServiceSpy: jasmine.SpyObj<HostService>;
  let snackBarSpy: jasmine.SpyObj<SnackBarService>;
  let dialogRef: MatDialogRef<
    ReinitializeDevicesDialog,
    ReinitializeDevicesDialogResult
  >;

  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  function getText(): string {
    return root.textContent ?? '';
  }

  function getButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === label,
    );
  }

  async function openDialog(
    data: ReinitializeDevicesDialogData,
  ): Promise<void> {
    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent<
        ReinitializeDevicesDialog,
        ReinitializeDevicesDialogResult
      >(ReinitializeDevicesDialog, {data, autoFocus: false}),
    );
    opener.detectChanges();
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
    dialogRef = opener.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
  }

  beforeEach(async () => {
    hostServiceSpy = jasmine.createSpyObj<HostService>('HostService', [
      'reinitializeDevices',
    ]);
    snackBarSpy = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showSuccess',
    ]);

    await TestBed.configureTestingModule({
      imports: [
        ReinitializeDevicesDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: HOST_SERVICE, useValue: hostServiceSpy},
        {provide: SnackBarService, useValue: snackBarSpy},
      ],
    }).compileComponents();
  });

  describe('confirm state', () => {
    it('renders single-device copy and focuses the primary button without factory reset warning', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: '35281FDH2000GH', factoryResetOnInitialize: false}],
      });

      expect(getText()).toContain('Reinitialize 35281FDH2000GH?');
      expect(getText()).toContain(
        "The device gets its latest config and initializes again, so new tests can't use it for a few minutes. If it's running a test now, it initializes after the test ends.",
      );
      expect(root.querySelector('.rd-warning-callout')).toBeNull();
      expect(root.querySelector('app-config-selected-targets')).toBeNull();
      const primary = getButton('Reinitialize')!;
      expect(primary.classList.contains('rd-btn-danger-filled')).toBeFalse();
      expect(document.activeElement).toBe(primary);
    });

    it('shows factory reset warning, red primary button, and focuses Cancel for one flagged device', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: '35281FDH2000GH', factoryResetOnInitialize: true}],
      });

      expect(getText()).toContain(
        'This device is factory reset when it initializes, which erases its data and installed apps.',
      );
      const primary = getButton('Reinitialize')!;
      expect(primary.classList.contains('rd-btn-danger-filled')).toBeTrue();
      const cancel = getButton('Cancel')!;
      expect(document.activeElement).toBe(cancel);
    });

    it('hides selected-targets summary when only one device is selected from toolbar', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: 'dev-1', factoryResetOnInitialize: false}],
        selectedDeviceIds: ['dev-1'],
      });

      expect(getText()).toContain('Reinitialize dev-1?');
      expect(root.querySelector('app-config-selected-targets')).toBeNull();
    });

    it('uses one-device title when a multi-row selection leaves one eligible device', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: 'dev-1', factoryResetOnInitialize: false}],
        skippedDevices: [
          {
            id: 'dev-2',
            reason: "The device isn't connected to its lab server.",
          },
        ],
        selectedDeviceIds: ['dev-1', 'dev-2'],
      });

      expect(getText()).toContain('Reinitialize dev-1?');
      expect(getText()).toContain('For');
      expect(getText()).toContain('2 selected devices');
      expect(getText()).toContain('1 selected device will be skipped');
      expect(getText()).toContain('dev-2');
      expect(getText()).toContain(
        "The device isn't connected to its lab server.",
      );
      expect(
        root
          .querySelector('.rd-skipped-table table')
          ?.getAttribute('aria-label'),
      ).toBe('Devices that will be skipped');
      expect(getButton('Reinitialize')).toBeDefined();
    });

    it('renders multi-device copy, all-flagged factory reset warning, and skipped devices table', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [
          {id: 'dev-1', factoryResetOnInitialize: true},
          {id: 'dev-2', factoryResetOnInitialize: true},
        ],
        skippedDevices: [
          {
            id: 'dev-3',
            reason: "The device isn't connected to its lab server.",
          },
          {
            id: 'dev-4',
            reason:
              'The device failed to initialize. The lab server retries it on its own.',
          },
        ],
        selectedDeviceIds: ['dev-1', 'dev-2', 'dev-3', 'dev-4'],
      });

      expect(getText()).toContain('Reinitialize 2 devices?');
      expect(getText()).toContain(
        "Each device gets its latest config and initializes again, so new tests can't use it for a few minutes. Devices running a test now initialize after the test ends.",
      );
      expect(getText()).toContain(
        'These devices are factory reset when they initialize, which erases their data and installed apps.',
      );
      expect(getText()).toContain('2 selected devices will be skipped');
      expect(getButton('Reinitialize 2 devices')).toBeDefined();
    });

    it('renders singular partial factory reset callout count', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [
          {id: 'dev-1', factoryResetOnInitialize: true},
          {id: 'dev-2', factoryResetOnInitialize: false},
        ],
      });

      expect(getText()).toContain(
        '1 of these devices is factory reset when it initializes, which erases its data and installed apps.',
      );
    });

    it('renders plural partial factory reset callout count', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [
          {id: 'dev-1', factoryResetOnInitialize: true},
          {id: 'dev-2', factoryResetOnInitialize: true},
          {id: 'dev-3', factoryResetOnInitialize: false},
        ],
      });

      expect(getText()).toContain(
        '2 of these devices are factory reset when they initialize, which erases their data and installed apps.',
      );
    });

    it('closes without reload on Cancel', async () => {
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: 'dev-1', factoryResetOnInitialize: false}],
      });

      getButton('Cancel')!.click();

      expect(dialogRef.close).toHaveBeenCalledOnceWith(undefined);
    });
  });

  describe('sending and results', () => {
    it('locks buttons, Escape, and backdrop while sending, then closes with snackbar on full success', async () => {
      const response$ = new Subject<ReinitializeDevicesResponse>();
      hostServiceSpy.reinitializeDevices.and.returnValue(response$);
      await openDialog({
        hostName: 'lab-1',
        devices: [
          {id: 'dev-1', factoryResetOnInitialize: false},
          {id: 'dev-2', factoryResetOnInitialize: false},
        ],
        skippedDevices: [
          {
            id: 'dev-3',
            reason: "The device isn't connected to its lab server.",
          },
        ],
        selectedDeviceIds: ['dev-1', 'dev-2', 'dev-3'],
      });

      getButton('Reinitialize 2 devices')!.click();
      detectChanges();

      expect(hostServiceSpy.reinitializeDevices).toHaveBeenCalledOnceWith(
        'lab-1',
        ['dev-1', 'dev-2'],
      );
      expect(getButton('Cancel')?.disabled).toBeTrue();
      expect(getButton('Reinitialize 2 devices')?.disabled).toBeTrue();
      expect(
        root.querySelector<HTMLButtonElement>('.close-button')?.disabled,
      ).toBeTrue();
      expect(root.querySelector('mat-spinner')).not.toBeNull();
      expect(root.querySelector('.adt-body')!.hasAttribute('inert')).toBeTrue();

      document.body.dispatchEvent(
        new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
      );
      document.querySelector<HTMLElement>('.cdk-overlay-backdrop')!.click();
      expect(dialogRef.close).not.toHaveBeenCalled();

      response$.next({
        results: [
          {deviceId: 'dev-1', status: 'ACCEPTED', message: ''},
          {deviceId: 'dev-2', status: 'ACCEPTED', message: ''},
        ],
      });

      expect(snackBarSpy.showSuccess).toHaveBeenCalledOnceWith(
        '2 devices will reinitialize with their latest config.',
      );
      expect(dialogRef.close).toHaveBeenCalledOnceWith('reload');
    });

    it('shows singular snackbar when one device is accepted', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        of({
          results: [
            {deviceId: '35281FDH2000GH', status: 'ACCEPTED', message: ''},
          ],
        }),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: '35281FDH2000GH', factoryResetOnInitialize: false}],
      });

      getButton('Reinitialize')!.click();

      expect(snackBarSpy.showSuccess).toHaveBeenCalledOnceWith(
        '35281FDH2000GH will reinitialize with its latest config.',
      );
      expect(dialogRef.close).toHaveBeenCalledOnceWith('reload');
    });

    it('shows partial result banner and table, and closes with reload on Done', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        of({
          results: [
            {deviceId: 'dev-1', status: 'ACCEPTED', message: ''},
            {
              deviceId: 'dev-2',
              status: 'NOT_FOUND',
              message:
                "The lab server can't find this device. It may be disconnected.",
            },
            {
              deviceId: 'dev-3',
              status: 'SKIPPED',
              message:
                'The device failed to initialize. The lab server retries it on its own.',
            },
          ],
        }),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [
          {id: 'dev-1', factoryResetOnInitialize: false},
          {id: 'dev-2', factoryResetOnInitialize: false},
          {id: 'dev-3', factoryResetOnInitialize: false},
        ],
        skippedDevices: [
          {
            id: 'dev-skipped',
            reason: "The device isn't connected to its lab server.",
          },
        ],
        selectedDeviceIds: ['dev-1', 'dev-2', 'dev-3', 'dev-skipped'],
      });

      getButton('Reinitialize 3 devices')!.click();
      detectChanges();

      expect(dialogRef.close).not.toHaveBeenCalled();
      expect(getText()).toContain("2 devices couldn't be reinitialized");
      expect(getText()).toContain(
        '1 device will reinitialize with its latest config.',
      );
      expect(getText()).toContain('dev-2');
      expect(getText()).toContain('dev-3');
      expect(getText()).not.toContain('dev-skipped');
      expect(root.querySelector('app-apply-failures-table')).not.toBeNull();
      expect(
        root
          .querySelector('app-apply-failures-table table')
          ?.getAttribute('aria-label'),
      ).toBe("Devices that couldn't be reinitialized");
      const doneButton = getButton('Done')!;
      expect(document.activeElement).toBe(doneButton);

      doneButton.click();

      expect(dialogRef.close).toHaveBeenCalledOnceWith('reload');
    });

    it('shows single-device none-accepted banner without a table and closes with reload on Close', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        of({
          results: [
            {
              deviceId: '35281FDH2000GH',
              status: 'NOT_FOUND',
              message:
                "The lab server can't find this device. It may be disconnected.",
            },
          ],
        }),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: '35281FDH2000GH', factoryResetOnInitialize: false}],
      });

      getButton('Reinitialize')!.click();
      detectChanges();

      expect(getText()).toContain("35281FDH2000GH couldn't be reinitialized");
      expect(getText()).toContain(
        "The lab server can't find this device. It may be disconnected.",
      );
      expect(root.querySelector('app-apply-failures-table')).toBeNull();
      const closeButton = getButton('Close')!;
      expect(document.activeElement).toBe(closeButton);

      closeButton.click();

      expect(dialogRef.close).toHaveBeenCalledOnceWith('reload');
    });

    it('shows multi-device none-accepted banner with table and reloads on Escape', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        of({
          results: [
            {
              deviceId: 'dev-1',
              status: 'SKIPPED',
              message:
                "The lab server is draining and can't reinitialize devices now.",
            },
            {
              deviceId: 'dev-2',
              status: 'SKIPPED',
              message:
                "The lab server is draining and can't reinitialize devices now.",
            },
          ],
        }),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [
          {id: 'dev-1', factoryResetOnInitialize: false},
          {id: 'dev-2', factoryResetOnInitialize: false},
        ],
      });

      getButton('Reinitialize 2 devices')!.click();
      detectChanges();

      expect(getText()).toContain('No devices were reinitialized');
      expect(root.querySelector('app-apply-failures-table')).not.toBeNull();
      expect(getButton('Close')).toBeDefined();

      document.body.dispatchEvent(
        new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
      );

      expect(dialogRef.close).toHaveBeenCalledOnceWith('reload');
    });
  });

  describe('request failures', () => {
    it('checks failure before empty proto3 results and allows Try again on LAB_SERVER_UNREACHABLE', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValues(
        of({
          results: [],
          failure: {
            reason: 'LAB_SERVER_UNREACHABLE',
            message:
              "The lab server on lab-1 can't be reached. Make sure it's running, then try again.",
          },
        }),
        of({
          results: [{deviceId: 'dev-1', status: 'ACCEPTED', message: ''}],
        }),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: 'dev-1', factoryResetOnInitialize: false}],
      });

      getButton('Reinitialize')!.click();
      detectChanges();

      expect(getText()).toContain("Couldn't reach the lab server");
      expect(getText()).toContain(
        "The lab server on lab-1 can't be reached. Make sure it's running, then try again.",
      );
      expect(getText()).toContain(
        'The device gets its latest config and initializes again',
      );
      expect(getButton('Cancel')).toBeDefined();
      const tryAgainButton = getButton('Try again')!;
      expect(document.activeElement).toBe(tryAgainButton);

      tryAgainButton.click();
      detectChanges();

      expect(hostServiceSpy.reinitializeDevices).toHaveBeenCalledTimes(2);
      expect(snackBarSpy.showSuccess).toHaveBeenCalledOnceWith(
        'dev-1 will reinitialize with its latest config.',
      );
      expect(dialogRef.close).toHaveBeenCalledOnceWith('reload');
    });

    it('shows Close without reload for LAB_SERVER_OUTDATED', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        of({
          results: [],
          failure: {
            reason: 'LAB_SERVER_OUTDATED',
            message:
              "The lab server on lab-1 doesn't support reinitializing devices. Update it, then try again.",
          },
        }),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: 'dev-1', factoryResetOnInitialize: false}],
      });

      getButton('Reinitialize')!.click();
      detectChanges();

      expect(getText()).toContain('Lab server update needed');
      expect(getText()).toContain(
        "The lab server on lab-1 doesn't support reinitializing devices. Update it, then try again.",
      );
      expect(getButton('Try again')).toBeUndefined();
      const closeButton = getButton('Close')!;
      expect(document.activeElement).toBe(closeButton);

      closeButton.click();

      expect(dialogRef.close).toHaveBeenCalledOnceWith(undefined);
    });

    it('shows Close without reload for LAB_SERVER_NO_DEVICE_CONFIG', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        of({
          results: [],
          failure: {
            reason: 'LAB_SERVER_NO_DEVICE_CONFIG',
            message:
              "The lab server on lab-1 was started without device config, so it can't reinitialize devices.",
          },
        }),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: 'dev-1', factoryResetOnInitialize: false}],
      });

      getButton('Reinitialize')!.click();
      detectChanges();

      expect(getText()).toContain("Lab server doesn't load device config");
      expect(getText()).toContain(
        "The lab server on lab-1 was started without device config, so it can't reinitialize devices.",
      );
      expect(getButton('Try again')).toBeUndefined();
      const closeButton = getButton('Close')!;
      expect(document.activeElement).toBe(closeButton);

      closeButton.click();

      expect(dialogRef.close).toHaveBeenCalledOnceWith(undefined);
    });

    it('shows HTTP error banner with Cancel and Try again for a single device', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        throwError(() => ({error: {message: 'Upstream 503'}})),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [{id: 'dev-1', factoryResetOnInitialize: false}],
      });

      getButton('Reinitialize')!.click();
      detectChanges();

      expect(getText()).toContain("Couldn't reinitialize dev-1");
      expect(getText()).toContain('Upstream 503');
      expect(getButton('Cancel')).toBeDefined();
      expect(getButton('Try again')).toBeDefined();

      getButton('Cancel')!.click();
      expect(dialogRef.close).toHaveBeenCalledOnceWith(undefined);
    });

    it('shows HTTP error banner with Cancel and Try again for multiple devices', async () => {
      hostServiceSpy.reinitializeDevices.and.returnValue(
        throwError(() => ({error: {message: 'Upstream 503'}})),
      );
      await openDialog({
        hostName: 'lab-1',
        devices: [
          {id: 'dev-1', factoryResetOnInitialize: false},
          {id: 'dev-2', factoryResetOnInitialize: false},
        ],
      });

      getButton('Reinitialize 2 devices')!.click();
      detectChanges();

      expect(getText()).toContain("Couldn't reinitialize devices");
      expect(getText()).toContain('Upstream 503');
    });
  });
});
