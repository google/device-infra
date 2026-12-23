import {
  ApplicationRef,
  DebugElement,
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
  DeviceWifi,
  GetHostWifiConfigResponse,
  UpdateHostWifiConfigResponse,
} from '../../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../core/services/config/config_service';
import {WifiFormComponent} from '../../../../shared/components/config_common/wifi_form/wifi_form';
import {ConfirmDialog} from '../../../../shared/components/confirm_dialog/confirm_dialog';
import {HostWifiDialog} from './host_wifi_dialog';

const LAB_A: DeviceWifi = {ssid: 'lab-a', psk: 'secret', scanSsid: false};
const LAB_B: DeviceWifi = {ssid: 'lab-b', psk: '', scanSsid: true};

describe('HostWifiDialog', () => {
  /** The container element of the opened dialog. */
  let root: HTMLElement;
  let mockConfigService: jasmine.SpyObj<ConfigService>;
  let dialogRef: MatDialogRef<HostWifiDialog>;
  let dialogOpenSpy: jasmine.Spy;
  let confirmResult: Subject<string>;

  const WITHOUT_WIFI: GetHostWifiConfigResponse = {
    hostName: 'host-a',
    currentWifi: {ssid: '', psk: '', scanSsid: false},
    candidateWifis: [{wifi: LAB_B, usedOnOtherHostsCount: 3}],
  };
  const WITH_WIFI: GetHostWifiConfigResponse = {
    ...WITHOUT_WIFI,
    currentWifi: LAB_A,
  };

  function getText(): string {
    return (root.textContent ?? '').replace(/\s+/g, ' ');
  }

  function getButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === label,
    );
  }

  function getForm(): WifiFormComponent {
    const form = root.querySelector('app-wifi-form')!;
    return (getDebugNode(form) as DebugElement)
      .componentInstance as WifiFormComponent;
  }

  /** Runs change detection on the opened dialog, which lives in an overlay. */
  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  /** Waits for the data the dialog loads, then renders it. */
  async function settle(): Promise<void> {
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
  }

  /** Opens the dialog; from then on, the dialogs it opens are spied on. */
  async function open(
    response: GetHostWifiConfigResponse = WITHOUT_WIFI,
  ): Promise<void> {
    mockConfigService.getHostWifiConfig.and.returnValue(of(response));
    await openDialog();
  }

  async function openDialog(): Promise<void> {
    startOpening();
    await settle();
  }

  /** Opens the dialog without waiting for the Wi-Fi it loads. */
  function startOpening(): void {
    dialogOpenSpy.and.callThrough();
    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent<HostWifiDialog>(HostWifiDialog, {
        data: {hostName: 'host-a'},
        autoFocus: false,
      }),
    );
    opener.detectChanges();
    dialogOpenSpy.calls.reset();
    const confirmDialogRef = jasmine.createSpyObj<MatDialogRef<ConfirmDialog>>(
      'MatDialogRef',
      ['afterClosed'],
    );
    confirmDialogRef.afterClosed.and.returnValue(confirmResult);
    dialogOpenSpy.and.returnValue(confirmDialogRef);
    dialogRef = opener.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    const containers = document.querySelectorAll<HTMLElement>(
      'mat-dialog-container',
    );
    root = containers[containers.length - 1];
    detectChanges();
  }

  beforeEach(async () => {
    mockConfigService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getHostWifiConfig',
      'updateHostWifiConfig',
    ]);
    mockConfigService.updateHostWifiConfig.and.callFake(({target}) =>
      of({currentWifi: target.wifi ?? {ssid: ''}}),
    );
    confirmResult = new Subject<string>();

    await TestBed.configureTestingModule({
      imports: [
        HostWifiDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: mockConfigService},
      ],
    }).compileComponents();
    dialogOpenSpy = spyOn(TestBed.inject(MatDialog), 'open');
  });

  it('loads the Wi-Fi of the host and tells which devices join it', async () => {
    await open();

    expect(mockConfigService.getHostWifiConfig).toHaveBeenCalledOnceWith({
      hostName: 'host-a',
    });
    expect(getText()).toContain('Configure Wi-Fi');
    expect(getText()).toContain(
      'Devices connected to host-a join this Wi-Fi network automatically.',
    );
  });

  it('says that a host has no Wi-Fi, with an empty form and no way to remove', async () => {
    await open();

    expect(getText()).toContain('No Wi-Fi network is set on this host.');
    expect(getForm().wifi()).toEqual({ssid: '', psk: '', scanSsid: false});
    expect(getButton('Remove Wi-Fi')).toBeUndefined();
    expect(getButton('Save')?.disabled).toBeTrue();
  });

  it('shows the saved network and offers the networks of other hosts', async () => {
    await open(WITH_WIFI);

    expect(getText()).not.toContain('No Wi-Fi network is set on this host.');
    expect(getForm().wifi()).toEqual(LAB_A);
    expect(getForm().suggestions()).toEqual([
      {wifi: LAB_B, usedOnOtherHostsCount: 3},
    ]);
    expect(getForm().variant()).toBe('dialog');
    expect(getButton('Remove Wi-Fi')).toBeDefined();
    // Nothing changed yet.
    expect(getButton('Save')?.disabled).toBeTrue();
  });

  it('offers only to close while the Wi-Fi loads', () => {
    mockConfigService.getHostWifiConfig.and.returnValue(new Subject());

    startOpening();

    expect(getText()).toContain('Loading');
    expect(getButton('Close')).toBeDefined();
    expect(getButton('Save')).toBeUndefined();
  });

  it('shows a host configuration that failed to load as an error, not as a host without Wi-Fi', async () => {
    mockConfigService.getHostWifiConfig.and.returnValue(
      throwError(() => ({
        error: {
          code: 13,
          message: 'Failed to load host configuration',
          details: [],
        },
      })),
    );

    await openDialog();

    expect(getText()).toContain(
      "Couldn't load host Wi-Fi. Failed to load host configuration",
    );
    expect(document.body.querySelector('app-wifi-form')).toBeNull();
    expect(getButton('Save')).toBeUndefined();
    expect(getButton('Close')).toBeDefined();
  });

  it('shows why the Wi-Fi could not be loaded', async () => {
    mockConfigService.getHostWifiConfig.and.returnValue(
      throwError(() => ({error: {message: 'Host not found: host-a'}})),
    );

    await openDialog();

    expect(getText()).toContain(
      "Couldn't load host Wi-Fi. Host not found: host-a",
    );
    expect(getButton('Save')).toBeUndefined();

    getButton('Close')!.click();

    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  it('preserves a stored name until the user removes its spaces', async () => {
    const stored = {...LAB_A, ssid: ' lab-a ', psk: ' pw '};
    await open({currentWifi: stored});
    expect(getForm().wifi()).toEqual(stored);
    expect(getButton('Save')?.disabled).toBeTrue();

    getForm().patch({ssid: 'lab-a'});
    detectChanges();
    getButton('Save')!.click();
    expect(mockConfigService.updateHostWifiConfig).toHaveBeenCalledOnceWith({
      hostName: 'host-a',
      target: {wifi: {...stored, ssid: 'lab-a'}},
    });
  });

  it('reports the SSID returned by the server', async () => {
    await open();
    mockConfigService.updateHostWifiConfig.and.returnValue(
      of({currentWifi: {...LAB_B, psk: 'pw'}}),
    );
    getForm().wifi.set({ssid: ' entered ', psk: 'pw', scanSsid: true});
    detectChanges();
    expect(getText()).not.toContain('No Wi-Fi network is set on this host.');

    getButton('Save')!.click();

    expect(mockConfigService.updateHostWifiConfig).toHaveBeenCalledOnceWith({
      hostName: 'host-a',
      target: {wifi: {ssid: ' entered ', psk: 'pw', scanSsid: true}},
    });
    expect(dialogRef.close).toHaveBeenCalledOnceWith({
      kind: 'saved',
      ssid: 'lab-b',
    });
  });

  it('does not report a missing saved network as a removal', async () => {
    await open(WITH_WIFI);
    mockConfigService.updateHostWifiConfig.and.returnValue(of({}));
    getForm().wifi.set(LAB_B);
    detectChanges();
    getButton('Save')!.click();
    detectChanges();

    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(getText()).toContain('Could not confirm the saved Wi-Fi');
    expect(getForm().wifi()).toEqual(LAB_B);
    expect(getButton('Save')?.disabled).toBeFalse();
  });

  it('does not save a network without a name', async () => {
    await open(WITH_WIFI);
    getForm().wifi.set({ssid: '  ', psk: 'secret', scanSsid: false});
    detectChanges();

    expect(getButton('Save')?.disabled).toBeTrue();
  });

  it('locks the dialog while it saves', async () => {
    await open(WITH_WIFI);
    mockConfigService.updateHostWifiConfig.and.returnValue(
      new Subject<UpdateHostWifiConfigResponse>(),
    );
    getForm().wifi.set(LAB_B);
    detectChanges();

    getButton('Save')!.click();
    detectChanges();

    expect(getButton('Save')?.disabled).toBeTrue();
    expect(getButton('Cancel')?.disabled).toBeTrue();
    expect(getButton('Remove Wi-Fi')?.disabled).toBeTrue();
    expect(root.querySelector('.adt-body')?.hasAttribute('inert')).toBeTrue();
    expect(getButton('Save')!.querySelector('mat-spinner')).not.toBeNull();
    expect(getButton('Remove Wi-Fi')!.querySelector('mat-spinner')).toBeNull();
  });

  it('shows progress only on Remove Wi-Fi during removal', async () => {
    await open(WITH_WIFI);
    mockConfigService.updateHostWifiConfig.and.returnValue(
      new Subject<UpdateHostWifiConfigResponse>(),
    );

    getButton('Remove Wi-Fi')!.click();
    confirmResult.next('primary');
    detectChanges();

    expect(
      getButton('Remove Wi-Fi')!.querySelector('mat-spinner'),
    ).not.toBeNull();
    expect(getButton('Save')!.querySelector('mat-spinner')).toBeNull();
  });

  it('shows why saving failed and keeps the edits', async () => {
    await open(WITH_WIFI);
    mockConfigService.updateHostWifiConfig.and.returnValue(
      throwError(() => ({
        error: {message: 'Failed to load host configuration'},
      })),
    );
    getForm().wifi.set(LAB_B);
    detectChanges();

    getButton('Save')!.click();
    detectChanges();

    expect(root.querySelector('app-config-error-banner')?.textContent).toMatch(
      /Couldn't save host Wi-Fi\s+Failed to load host configuration/,
    );
    expect(getForm().wifi()).toEqual(LAB_B);
    expect(getButton('Save')?.disabled).toBeFalse();
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('removes the Wi-Fi after confirmation', async () => {
    await open(WITH_WIFI);

    getButton('Remove Wi-Fi')!.click();

    expect(dialogOpenSpy).toHaveBeenCalledOnceWith(
      ConfirmDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({
          title: 'Remove Wi-Fi from host-a?',
          content:
            'Removes the host Wi-Fi setting (lab-a). Connected devices stay on their current network.',
          primaryButtonLabel: 'Remove Wi-Fi',
        }),
      }),
    );
    expect(mockConfigService.updateHostWifiConfig).not.toHaveBeenCalled();

    confirmResult.next('primary');

    expect(mockConfigService.updateHostWifiConfig).toHaveBeenCalledOnceWith({
      hostName: 'host-a',
      target: {clearWifi: {}},
    });
    expect(dialogRef.close).toHaveBeenCalledOnceWith({kind: 'removed'});
  });

  it('shows why removing failed', async () => {
    await open(WITH_WIFI);
    mockConfigService.updateHostWifiConfig.and.returnValue(
      throwError(() => ({error: {message: 'Config server unavailable'}})),
    );

    getButton('Remove Wi-Fi')!.click();
    confirmResult.next('primary');
    detectChanges();

    expect(root.querySelector('app-config-error-banner')?.textContent).toMatch(
      /Couldn't remove host Wi-Fi\s+Config server unavailable/,
    );
    expect(getButton('Remove Wi-Fi')?.disabled).toBeFalse();
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('saves on Enter in the form', async () => {
    await open();
    getForm().wifi.set(LAB_B);
    detectChanges();

    getForm().submitted.emit();

    expect(mockConfigService.updateHostWifiConfig).toHaveBeenCalledOnceWith({
      hostName: 'host-a',
      target: {wifi: LAB_B},
    });
  });

  it('keeps the Wi-Fi when the removal is not confirmed', async () => {
    await open(WITH_WIFI);

    getButton('Remove Wi-Fi')!.click();
    confirmResult.next('secondary');

    expect(mockConfigService.updateHostWifiConfig).not.toHaveBeenCalled();
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('asks before dropping a password that was entered without a name', async () => {
    await open();

    getForm().wifi.set({ssid: '', psk: 'secret', scanSsid: false});
    detectChanges();
    getButton('Cancel')!.click();

    expect(dialogOpenSpy).toHaveBeenCalledOnceWith(
      ConfirmDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({title: 'Discard changes?'}),
      }),
    );
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('closes at once without edits and asks before dropping edits', async () => {
    await open(WITH_WIFI);

    getButton('Cancel')!.click();

    expect(dialogOpenSpy).not.toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledTimes(1);

    getForm().wifi.set(LAB_B);
    detectChanges();
    getButton('Cancel')!.click();

    expect(dialogOpenSpy).toHaveBeenCalledOnceWith(
      ConfirmDialog,
      jasmine.objectContaining({
        data: jasmine.objectContaining({title: 'Discard changes?'}),
      }),
    );
    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });
});
