import {
  ApplicationRef,
  DebugElement,
  getDebugNode,
  provideZonelessChangeDetection,
} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {
  BatchGetHostWifiConfigsResponse,
  DeviceWifi,
  HostWifiGroup,
  PreviewBatchHostWifiConfigUpdateResponse,
} from '../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../core/services/config/config_service';
import {WifiFormComponent} from '../../../shared/components/config_common/wifi_form/wifi_form';
import {BulkWifiWizardDialogData} from '../models/bulk_config_models';

import {BulkWifiActionStep} from './bulk_wifi_action_step';
import {BulkWifiWizardDialog} from './bulk_wifi_wizard_dialog';

const LAB_A: DeviceWifi = {ssid: 'lab-a', psk: 'secret', scanSsid: false};
const LAB_B: DeviceWifi = {ssid: 'lab-b', psk: '', scanSsid: true};
const NO_WIFI: DeviceWifi = {ssid: ''};

describe('BulkWifiWizardDialog', () => {
  /** The container element of the opened dialog. */
  let root: HTMLElement;
  let component: BulkWifiWizardDialog;
  let mockConfigService: jasmine.SpyObj<ConfigService>;
  let mockDialogRef: MatDialogRef<BulkWifiWizardDialog, unknown>;

  const hostNames = ['host-1', 'host-2', 'host-3'];
  const dialogData: BulkWifiWizardDialogData = {hostNames};

  /** A backend response with the given groups and the two networks used elsewhere. */
  function current(
    groups: HostWifiGroup[],
    extra: Partial<BatchGetHostWifiConfigsResponse> = {},
  ): BatchGetHostWifiConfigsResponse {
    return {
      groups,
      candidateWifis: [
        {wifi: LAB_A, usedOnOtherHostsCount: 12},
        {wifi: LAB_B, usedOnOtherHostsCount: 1},
      ],
      ...extra,
    };
  }

  const MIXED = current([
    {currentWifi: LAB_A, hostNames: ['host-1']},
    {currentWifi: LAB_B, hostNames: ['host-2']},
    {currentWifi: NO_WIFI, hostNames: ['host-3']},
  ]);
  const ALL_ON_LAB_A = current([{currentWifi: LAB_A, hostNames}]);

  /** Runs change detection on the opened dialog, which lives in an overlay. */
  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  /** Waits for the data the dialog loads, then renders it. */
  async function settle(): Promise<void> {
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
  }

  /** Opens the dialog without waiting for the Wi-Fi it loads. */
  function startOpening(): void {
    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent(BulkWifiWizardDialog, {
        autoFocus: false,
        data: dialogData,
      }),
    );
    opener.detectChanges();
    mockDialogRef = opener.componentInstance.dialogRef;
    component = mockDialogRef.componentInstance;
    spyOn(mockDialogRef, 'close');
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    detectChanges();
  }

  /** Opens the dialog and waits for the Wi-Fi it loads. */
  async function open(): Promise<void> {
    startOpening();
    await settle();
  }

  function getText(): string {
    return (root.textContent ?? '').replace(/\s+/g, ' ');
  }

  function getButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === label,
    );
  }

  function click(label: string): void {
    getButton(label)!.click();
    detectChanges();
  }

  /** Enters the network on Choose action and goes to Review. */
  async function review(
    wifi: DeviceWifi,
    preview: PreviewBatchHostWifiConfigUpdateResponse,
  ): Promise<void> {
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(
      of(preview),
    );
    actionStep().useWifi(wifi);
    detectChanges();
    click('Next');
    await settle();
  }

  /** Returns the text of each row of the hosts to update, without the header. */
  function getGroupRows(): string[] {
    return Array.from(
      root.querySelectorAll('.sgt-row:not(.sgt-head-row)'),
      (row) => (row.textContent ?? '').replace(/\s+/g, ' ').trim(),
    );
  }

  /**
   * Clicks a checkbox of the hosts to update: the first one is for all hosts,
   * the others are for one group each.
   */
  function toggle(checkboxIndex: number): void {
    root
      .querySelectorAll<HTMLInputElement>('.sgt-row .sgt-check input')
      [checkboxIndex].click();
    detectChanges();
  }

  function actionStep(): BulkWifiActionStep {
    const el = document.body.querySelector('app-bulk-wifi-action-step')!;
    return (getDebugNode(el) as DebugElement)
      .componentInstance as BulkWifiActionStep;
  }

  function wifiForm(): WifiFormComponent {
    const el = document.body.querySelector('app-wifi-form')!;
    return (getDebugNode(el) as DebugElement)
      .componentInstance as WifiFormComponent;
  }

  function stepText(): string {
    return (
      document.body.querySelector('app-bulk-wifi-action-step')?.textContent ??
      ''
    );
  }

  function currentRows(): Element[] {
    return Array.from(
      document.body.querySelectorAll('.cgt-table tbody tr.cgt-row'),
    );
  }

  function removeRadioInput(): HTMLInputElement {
    return document.body.querySelector<HTMLInputElement>(
      'mat-radio-button[value="remove"] input[type="radio"]',
    )!;
  }

  beforeEach(async () => {
    mockConfigService = jasmine.createSpyObj('ConfigService', [
      'batchGetHostWifiConfigs',
      'previewBatchHostWifiConfigUpdate',
      'batchUpdateHostWifiConfigs',
    ]);
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(of(MIXED));
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(
      of({groups: [], alreadyMatchesCount: 0}),
    );
    mockConfigService.batchUpdateHostWifiConfigs.and.callFake((request) =>
      of({updatedHostNames: request.hostNames, errors: {}}),
    );

    await TestBed.configureTestingModule({
      imports: [
        BulkWifiWizardDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: mockConfigService},
      ],
    }).compileComponents();
  });

  it('opens on Choose action and shows the groups returned by the backend', async () => {
    await open();

    expect(component.state()).toBe('action');
    expect(
      Array.from(root.querySelectorAll('.csb-step-name'), (step) =>
        step.textContent?.trim(),
      ),
    ).toEqual(['Choose action', 'Review']);
    expect(getButton('Next')?.disabled).toBeTrue();
    expect(mockConfigService.batchGetHostWifiConfigs).toHaveBeenCalledOnceWith({
      hostNames,
    });

    expect(document.body.querySelector('.cgt-table')).not.toBeNull();
    expect(component.targetWifi().ssid).toBe('');
    expect(component.canProceed()).toBeFalse();
    expect(removeRadioInput().disabled).toBeFalse();

    const rows = currentRows();
    expect(rows.length).toBe(3);
    expect(rows[0].textContent).toContain('host-1');
    expect(rows[0].textContent).toContain('lab-a');
    expect(rows[0].textContent).toContain('Password protected');
    expect(rows[1].textContent).toContain('lab-b');
    expect(rows[1].textContent).toContain('Open network, Hidden');
    expect(rows[2].textContent).toContain('No Wi-Fi');
    expect(rows[2].querySelector('.cgt-pick')).toBeNull();
  });

  it('shows the groups in the order of the backend', async () => {
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(
      of(
        current([
          {currentWifi: LAB_B, hostNames: ['host-3']},
          {currentWifi: NO_WIFI, hostNames: ['host-1', 'host-2']},
        ]),
      ),
    );
    await open();

    const rows = currentRows();
    expect(rows[0].textContent).toContain('lab-b');
    expect(rows[0].textContent).toContain('Open network, Hidden');
    expect(rows[1].textContent).toContain('2 hosts');
    expect(rows[1].textContent).toContain('No Wi-Fi');
  });

  it('fills the form from a current network on Use and marks its row', async () => {
    await open();

    document.body.querySelectorAll<HTMLButtonElement>('.cgt-pick')[1].click();
    detectChanges();

    expect(component.targetWifi()).toEqual(LAB_B);
    expect(component.canProceed()).toBeTrue();
    const activeRow = document.body.querySelector('.cgt-row.is-selected');
    expect(activeRow?.textContent).toContain('lab-b');
    expect(activeRow?.querySelector('.cgt-check')).not.toBeNull();
  });

  it('offers the networks used on other hosts and narrows them by a typed SSID', async () => {
    await open();

    expect(wifiForm().options()).toEqual([
      {
        wifi: LAB_A,
        securityText: 'Password protected',
        usedOnOtherHostsCount: 12,
      },
      {
        wifi: LAB_B,
        securityText: 'Open network, Hidden',
        usedOnOtherHostsCount: 1,
      },
    ]);

    wifiForm().setSsid('LAB-B');
    expect(
      wifiForm()
        .options()
        .map((option) => option.wifi.ssid),
    ).toEqual(['lab-b']);

    // Even an exact match must stop filtering when Use fills the other fields.
    wifiForm().setSsid('lab-b');
    detectChanges();
    actionStep().useWifi(LAB_B);
    detectChanges();
    expect(
      wifiForm()
        .options()
        .map((option) => option.wifi.ssid),
    ).toEqual(['lab-a']);
  });

  it('keeps the form usable while the current Wi-Fi loads', async () => {
    const current$ = new Subject<BatchGetHostWifiConfigsResponse>();
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(current$);
    startOpening();

    expect(document.body.querySelector('app-wifi-form')).not.toBeNull();
    expect(stepText()).toContain('Checking current Wi-Fi on selected hosts…');
    expect(document.body.querySelector('.cgt-table')).toBeNull();
    // Network loading is only reported inside the SSID autocomplete.
    expect(wifiForm().suggestionsStatus()).toBe('Loading networks…');
    expect(stepText()).not.toContain('Loading networks…');
    // Remove needs the current Wi-Fi, so it waits for it.
    expect(removeRadioInput().disabled).toBeTrue();

    // A network can be entered, and taken to Review, without waiting.
    wifiForm().setSsid('typed-early');
    expect(component.canProceed()).toBeTrue();

    // The shared network arriving later does not overwrite the form.
    current$.next(ALL_ON_LAB_A);
    current$.complete();
    await settle();

    expect(component.targetWifi().ssid).toBe('typed-early');
    expect(stepText()).toContain('All 3 selected hosts currently use lab-a.');
    expect(wifiForm().suggestionsStatus()).toBe('');
    expect(wifiForm().options().length).toBe(0);
  });

  it('preserves Clear fields across a late prefill', async () => {
    const current = new Subject<BatchGetHostWifiConfigsResponse>();
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(current);
    startOpening();
    wifiForm().setSsid('typed-early');
    detectChanges();
    wifiForm().clear();
    current.next(ALL_ON_LAB_A);
    current.complete();
    await settle();

    expect(component.targetWifi()).toEqual({
      ssid: '',
      psk: '',
      scanSsid: false,
    });
    expect(getButton('Next')?.disabled).toBeTrue();
    expect(removeRadioInput().disabled).toBeFalse();
  });

  it('reports a failed load and still lets a typed network go to Review', async () => {
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );
    await open();

    expect(component.currentWifiStatus.error()).toBe(
      'Config server unavailable',
    );
    expect(stepText()).toContain('Config server unavailable');
    expect(removeRadioInput().disabled).toBeTrue();

    wifiForm().setSsid('lab-a');
    expect(component.canProceed()).toBeTrue();
  });

  it('prefills the shared network and enables Next only once it is changed', async () => {
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(of(ALL_ON_LAB_A));
    await open();

    expect(component.targetWifi()).toEqual(LAB_A);
    expect(document.body.querySelector('.cgt-table')).toBeNull();
    expect(component.canProceed()).toBeFalse();
    expect(document.body.querySelector('.bw-hint')?.textContent).toMatch(
      /All 3 selected hosts currently use lab-a\.\s+Edit fields or select another network\./,
    );

    wifiForm().patch({psk: 'new-secret'});
    detectChanges();

    expect(component.canProceed()).toBeTrue();
    expect(document.body.querySelector('.bw-hint')?.textContent?.trim()).toBe(
      'All 3 selected hosts currently use lab-a.',
    );
  });

  it('lets a network go to Review when the hosts have its name with spaces around it', async () => {
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(
      of(current([{currentWifi: {...LAB_A, ssid: ' lab-a '}, hostNames}])),
    );
    await open();

    // The backend compares the names as they are stored, and trims only the
    // name to set, so the prefilled network is a change.
    expect(component.targetPayload()).toEqual({
      wifi: {...LAB_A, ssid: ' lab-a '},
    });
    expect(component.canProceed()).toBeTrue();
    expect(getButton('Next')?.disabled).toBeFalse();
  });

  it('disables Remove when no selected host has Wi-Fi', async () => {
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(
      of(current([{currentWifi: NO_WIFI, hostNames}])),
    );
    await open();

    expect(actionStep().sharedGroup()?.isUnset).toBeTrue();
    expect(removeRadioInput().disabled).toBeTrue();
    expect(stepText()).toContain(
      'No Wi-Fi is currently set on any of the 3 selected hosts.',
    );
    expect(component.canProceed()).toBeFalse();
  });

  it('switches to Remove, keeping the form and the current networks as a read-only reference', async () => {
    await open();
    actionStep().useWifi(LAB_B);

    removeRadioInput().click();
    detectChanges();

    expect(component.isRemove()).toBeTrue();
    expect(component.canProceed()).toBeTrue();
    expect(component.targetPayload()).toEqual({clearWifi: {}});
    expect(document.body.querySelector('app-wifi-form')).toBeNull();
    expect(stepText()).toContain(
      'Clear the configured Wi-Fi network from selected hosts.',
    );
    expect(document.body.querySelector('.cgt-table')).not.toBeNull();
    expect(document.body.querySelector('.cgt-pick')).toBeNull();

    // Returning from Review keeps Remove selected.
    click('Next');
    await settle();
    expect(component.state()).toBe('review');
    expect(
      mockConfigService.previewBatchHostWifiConfigUpdate,
    ).toHaveBeenCalledOnceWith({hostNames, target: {clearWifi: {}}});
    click('Back');
    expect(component.state()).toBe('action');
    expect(component.isRemove()).toBeTrue();

    document.body
      .querySelector<HTMLInputElement>(
        'mat-radio-button[value="set"] input[type="radio"]',
      )!
      .click();
    detectChanges();
    expect(component.targetWifi()).toEqual(LAB_B);
    expect(document.body.querySelector('app-wifi-form')).not.toBeNull();
  });

  it('toggles the selected host list from the subtitle', async () => {
    await open();
    const drawerToggle = document.body.querySelector(
      '.cst-toggle',
    ) as HTMLButtonElement;
    const drawer = document.body.querySelector('.cst-drawer') as HTMLElement;
    expect(drawerToggle.textContent).toContain('3 selected hosts');
    expect(drawer.hidden).toBeTrue();

    drawerToggle.click();
    detectChanges();

    expect(drawerToggle.getAttribute('aria-expanded')).toBe('true');
    expect(drawer.hidden).toBeFalse();
    expect(
      Array.from(drawer.querySelectorAll('.cst-chip'), (el) =>
        el.textContent?.trim(),
      ),
    ).toEqual(hostNames);
  });

  it('stays on Choose action and says why when the preview fails', async () => {
    await open();
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );
    actionStep().useWifi(LAB_A);
    detectChanges();

    click('Next');
    await settle();

    expect(component.state()).toBe('action');
    expect(root.querySelector('app-bulk-wifi-action-step[inert]')).toBeNull();
    expect(root.querySelector('[role="alert"]')?.textContent).toContain(
      'Failed to check host Wi-Fi status: Config server unavailable',
    );
    expect(component.targetWifi()).toEqual(LAB_A);
    expect(getButton('Next')?.disabled).toBeFalse();
  });

  it('asks for the same change again after a failed preview, and goes back from Review', async () => {
    await open();
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );
    actionStep().useWifi(LAB_A);
    detectChanges();
    click('Next');
    await settle();
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(
      of({groups: [{addedValues: ['lab-a'], hostNames}]}),
    );

    click('Next');
    await settle();

    expect(
      mockConfigService.previewBatchHostWifiConfigUpdate,
    ).toHaveBeenCalledTimes(2);
    expect(component.state()).toBe('review');
    expect(root.querySelector('[role="alert"]')).toBeNull();

    click('Back');
    await settle();

    expect(component.state()).toBe('action');
    expect(component.targetWifi()).toEqual(LAB_A);
    expect(root.querySelector('[role="alert"]')).toBeNull();
  });

  it('reviews the hosts that would change, grouped, with every host selected', async () => {
    await open();
    await review(LAB_A, {
      groups: [
        {
          removedValues: ['lab-b'],
          addedValues: ['lab-a'],
          hostNames: ['host-2'],
        },
        {addedValues: ['lab-a'], hostNames: ['host-3']},
      ],
      alreadyMatchesCount: 1,
    });

    expect(
      mockConfigService.previewBatchHostWifiConfigUpdate,
    ).toHaveBeenCalledOnceWith({hostNames, target: {wifi: LAB_A}});
    expect(component.state()).toBe('review');
    expect(root.querySelector('.bw-target')?.textContent).toContain('lab-a');
    expect(root.querySelector('.bw-target')?.textContent).toContain(
      'Password protected',
    );
    expect(getText()).toContain('Hosts are grouped by what changes.');
    expect(root.querySelector('.sgt-head-row')?.textContent).toContain(
      'Changes to current Wi-Fi',
    );
    expect(getGroupRows()).toEqual(['host-2−lab-b+lab-a', 'host-3+lab-a']);
    expect([...component.selectedHostNames()]).toEqual(['host-2', 'host-3']);
    // Hosts that already match come as a count, not as rows.
    expect(getText()).toContain(
      '1 selected host already uses this Wi-Fi network.',
    );
    expect(getButton('Apply to 2 hosts')?.disabled).toBeFalse();
  });

  it('reviews and applies the network that was previewed, not a later edit of the form', async () => {
    await open();
    const preview = new Subject<PreviewBatchHostWifiConfigUpdateResponse>();
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(preview);
    actionStep().useWifi(LAB_A);
    detectChanges();
    click('Next');

    expect(
      root.querySelector('app-bulk-wifi-action-step[inert]'),
    ).not.toBeNull();
    const close = root.querySelector<HTMLButtonElement>(
      'button[aria-label="Close dialog"]',
    );
    expect(close?.disabled).toBeFalse();
    expect(getButton('Next')?.disabled).toBeTrue();
    expect(getButton('Cancel')?.disabled).toBeFalse();
    // Even a programmatic change must not affect the pending snapshot.
    wifiForm().patch({ssid: 'lab-edited'});
    detectChanges();
    preview.next({groups: [{addedValues: ['lab-a'], hostNames}]});
    preview.complete();
    await settle();

    expect(root.querySelector('.bw-target-name')?.textContent).toBe('lab-a');

    click('Apply to 3 hosts');
    await settle();

    expect(
      mockConfigService.batchUpdateHostWifiConfigs,
    ).toHaveBeenCalledOnceWith({hostNames, target: {wifi: LAB_A}});
    expect(getText()).toContain('Every updated host now uses lab-a.');
  });

  it('shows the password of the target network only on request', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});

    expect(root.querySelector('.bw-target')?.textContent).not.toContain(
      'secret',
    );

    click('Show password');

    expect(root.querySelector('.bw-target-psk')?.textContent).toBe('secret');

    click('Hide password');

    expect(root.querySelector('.bw-target-psk')).toBeNull();
  });

  it('applies to the selected hosts only and tells what happened', async () => {
    await open();
    await review(LAB_A, {
      groups: [
        {
          removedValues: ['lab-b'],
          addedValues: ['lab-a'],
          hostNames: ['host-2'],
        },
        {addedValues: ['lab-a'], hostNames: ['host-3']},
      ],
      alreadyMatchesCount: 1,
    });

    // Leaves out the group of host-3.
    toggle(2);

    click('Apply to 1 host');
    await settle();

    expect(
      mockConfigService.batchUpdateHostWifiConfigs,
    ).toHaveBeenCalledOnceWith({hostNames: ['host-2'], target: {wifi: LAB_A}});
    expect(component.state()).toBe('done');
    expect(getText()).toContain('1 host updated');
    expect(getText()).toContain('1 host already matched.');
    expect(getText()).toContain('1 host was excluded.');

    click('Done');

    expect(mockDialogRef.close).toHaveBeenCalledOnceWith({updated: true});
  });

  it('applies in the order of the preview after a host is selected again', async () => {
    await open();
    await review(LAB_A, {
      groups: [
        {addedValues: ['lab-a'], hostNames: ['host-2']},
        {addedValues: ['lab-a'], hostNames: ['host-3']},
      ],
    });

    // Deselects, then selects again, the group of host-2.
    toggle(1);
    toggle(1);

    click('Apply to 2 hosts');
    await settle();

    expect(
      mockConfigService.batchUpdateHostWifiConfigs,
    ).toHaveBeenCalledOnceWith({
      hostNames: ['host-2', 'host-3'],
      target: {wifi: LAB_A},
    });
  });

  it('tells which network every host uses when all of them were updated', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});

    click('Apply to 3 hosts');
    await settle();

    expect(getText()).toContain('3 hosts updated');
    expect(getText()).toContain('Every updated host now uses lab-a.');
  });

  it('shows the progress while the change is applied and keeps the dialog open', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});
    mockConfigService.batchUpdateHostWifiConfigs.and.returnValue(new Subject());

    click('Apply to 3 hosts');

    expect(component.state()).toBe('applying');
    component.apply();
    expect(mockConfigService.batchUpdateHostWifiConfigs).toHaveBeenCalledTimes(
      1,
    );
    expect(getText()).toContain('Applying to 3 hosts');
    expect(getText()).toContain('This usually takes a few seconds.');

    component.close();

    expect(mockDialogRef.close).not.toHaveBeenCalled();
  });

  it('applies nothing while no host is selected', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});

    // Deselects all hosts.
    toggle(0);

    expect(getText()).toContain(
      'No hosts are selected, so existing hosts keep their current Wi-Fi.',
    );
    expect(getButton('Apply to 0 hosts')?.disabled).toBeTrue();
    component.apply();
    expect(mockConfigService.batchUpdateHostWifiConfigs).not.toHaveBeenCalled();
  });

  it('reviews a removal', async () => {
    await open();
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(
      of({
        groups: [
          {removedValues: ['lab-a'], hostNames: ['host-1']},
          {removedValues: ['lab-b'], hostNames: ['host-2']},
        ],
        alreadyMatchesCount: 1,
      }),
    );
    removeRadioInput().click();
    detectChanges();
    click('Next');
    await settle();

    expect(root.querySelector('.bw-target')?.textContent).toContain(
      'Not set (removed)',
    );
    expect(getGroupRows()).toEqual(['host-1−lab-a', 'host-2−lab-b']);
    expect(getText()).toContain('1 selected host already has Wi-Fi unset.');

    click('Apply to 2 hosts');
    await settle();

    expect(
      mockConfigService.batchUpdateHostWifiConfigs,
    ).toHaveBeenCalledOnceWith({
      hostNames: ['host-1', 'host-2'],
      target: {clearWifi: {}},
    });
    expect(getText()).toContain('1 host already matched.');
  });

  it('uses singular wording when one host already matches', async () => {
    await open();
    await review(LAB_A, {groups: [], alreadyMatchesCount: 1});
    expect(getText()).toContain(
      'The selected host already uses this Wi-Fi network.',
    );
  });

  it('offers only to close when no host would change', async () => {
    await open();
    await review(LAB_A, {groups: [], alreadyMatchesCount: 3});

    expect(getText()).toContain(
      'All 3 selected hosts already use this Wi-Fi network.',
    );
    expect(root.querySelector('app-selectable-groups-table')).toBeNull();

    click('Close');

    expect(mockDialogRef.close).toHaveBeenCalledOnceWith(undefined);
  });

  it('lists the hosts that could not be updated', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});
    mockConfigService.batchUpdateHostWifiConfigs.and.returnValue(
      of({
        updatedHostNames: ['host-1', 'host-2'],
        errors: {
          'host-3': {code: 'PERMISSION_DENIED', message: 'Not an owner'},
        },
      }),
    );

    click('Apply to 3 hosts');
    await settle();

    expect(getText()).toContain('1 host could not be updated');
    expect(getText()).toContain('Updated 2 hosts.');
    const table = root.querySelector('app-apply-failures-table')!;
    expect(table.textContent).toContain('Host Name');
    expect(table.textContent).toContain('host-3');
    expect(table.textContent).toContain('Not an owner');
    expect(table.textContent).not.toContain('PERMISSION_DENIED');

    click('Done');

    expect(mockDialogRef.close).toHaveBeenCalledOnceWith({updated: true});
  });

  it('shows a reason for errors without messages', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});
    mockConfigService.batchUpdateHostWifiConfigs.and.returnValue(
      of({
        updatedHostNames: ['host-1'],
        errors: {
          'host-2': {code: 'PERMISSION_DENIED'},
          'host-3': {code: 'UNKNOWN', message: '  '},
        },
      }),
    );
    click('Apply to 3 hosts');
    await settle();
    expect(getText()).toContain('Permission denied to update host Wi-Fi.');
    expect(getText()).toContain('Could not update host Wi-Fi.');
  });

  it('stays on Review and says why when the request failed as a whole', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});
    mockConfigService.batchUpdateHostWifiConfigs.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );

    click('Apply to 3 hosts');
    await settle();

    expect(component.state()).toBe('review');
    expect(root.querySelector('app-config-error-banner')?.textContent).toMatch(
      /Couldn't apply the change\s+Config server unavailable/,
    );
    expect(root.querySelector('app-apply-failures-table')).toBeNull();
    // The selection is kept for another try.
    expect(getButton('Apply to 3 hosts')?.disabled).toBeFalse();

    mockConfigService.batchUpdateHostWifiConfigs.and.returnValue(
      of({updatedHostNames: hostNames, errors: {}}),
    );
    click('Apply to 3 hosts');
    await settle();

    expect(component.state()).toBe('done');
    expect(getText()).toContain('3 hosts updated');
  });

  it('stays open on Escape once a network is entered, and closes on Cancel', async () => {
    await open();
    actionStep().useWifi({ssid: 'entered-network', psk: '', scanSsid: false});
    detectChanges();

    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    expect(mockDialogRef.close).not.toHaveBeenCalled();

    click('Cancel');
    expect(mockDialogRef.close).toHaveBeenCalledOnceWith(undefined);
  });

  it('stays open on Escape on the Review of a change, and closes on Cancel', async () => {
    await open();
    await review(LAB_A, {groups: [{addedValues: ['lab-a'], hostNames}]});

    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    expect(mockDialogRef.close).not.toHaveBeenCalled();

    click('Cancel');
    expect(mockDialogRef.close).toHaveBeenCalledOnceWith(undefined);
  });

  it('closes on Escape', async () => {
    await open();

    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );

    expect(mockDialogRef.close).toHaveBeenCalledOnceWith(undefined);
  });
});
