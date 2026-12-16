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
import {getWifiChange, toWifiGroups} from './wifi_groups';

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
  const dialogData: BulkWifiWizardDialogData = {entity: 'host', hostNames};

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
      document.body.querySelectorAll('.bw-cur-table tbody tr.bw-cur-row'),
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

    expect(actionStep().isMixedSelection()).toBeTrue();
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
    expect(rows[2].querySelector('.bw-cur-pick')).toBeNull();
  });

  it('keeps the backend order of the groups but shows hosts without Wi-Fi last', async () => {
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(
      of(
        current([
          {currentWifi: NO_WIFI, hostNames: ['host-1', 'host-2']},
          {currentWifi: LAB_A, hostNames: ['host-3']},
        ]),
      ),
    );
    await open();

    const rows = currentRows();
    expect(rows[0].textContent).toContain('lab-a');
    expect(rows[1].textContent).toContain('2 hosts');
    expect(rows[1].textContent).toContain('No Wi-Fi');
  });

  it('fills the form from a current network on Use and marks its row', async () => {
    await open();

    document.body
      .querySelectorAll<HTMLButtonElement>('.bw-cur-pick')[1]
      .click();
    detectChanges();

    expect(component.normalizedTargetWifi()).toEqual(LAB_B);
    expect(component.canProceed()).toBeTrue();
    const activeRow = document.body.querySelector('.bw-cur-row.is-selected');
    expect(activeRow?.textContent).toContain('lab-b');
    expect(activeRow?.querySelector('.bw-cur-check')).not.toBeNull();
  });

  it('offers the networks used on other hosts and narrows them by a typed SSID', async () => {
    await open();

    expect(wifiForm().options()).toEqual([
      {
        wifi: LAB_A,
        securityText: 'Password protected',
        usageCount: 12,
      },
      {
        wifi: LAB_B,
        securityText: 'Open network, Hidden',
        usageCount: 1,
      },
    ]);

    wifiForm().setSsid('LAB-B');
    expect(
      wifiForm()
        .options()
        .map((option) => option.wifi.ssid),
    ).toEqual(['lab-b']);

    // A picked network is not treated as a filter.
    actionStep().useWifi(LAB_B);
    detectChanges();
    expect(wifiForm().options().length).toBe(2);
  });

  it('keeps the form usable while the current Wi-Fi loads', async () => {
    const current$ = new Subject<BatchGetHostWifiConfigsResponse>();
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(current$);
    startOpening();

    expect(document.body.querySelector('app-wifi-form')).not.toBeNull();
    expect(stepText()).toContain('Checking current Wi-Fi on selected hosts…');
    expect(document.body.querySelector('.bw-cur-table')).toBeNull();
    // Network loading is only reported inside the SSID autocomplete.
    expect(component.suggestionsStatus()).toBe('Loading networks…');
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
    expect(component.suggestionsStatus()).toBe('');
    expect(wifiForm().options().length).toBe(0);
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

    expect(component.normalizedTargetWifi()).toEqual(LAB_A);
    expect(actionStep().isMixedSelection()).toBeFalse();
    expect(document.body.querySelector('.bw-cur-table')).toBeNull();
    expect(component.canProceed()).toBeFalse();
    expect(document.body.querySelector('.bw-hint')?.textContent).toMatch(
      /All 3 selected hosts currently use lab-a\.\s+Edit fields or select another network\./,
    );

    wifiForm().setPsk('new-secret');
    detectChanges();

    expect(component.canProceed()).toBeTrue();
    expect(document.body.querySelector('.bw-hint')?.textContent?.trim()).toBe(
      'All 3 selected hosts currently use lab-a.',
    );
  });

  it('disables Remove when no selected host has Wi-Fi', async () => {
    mockConfigService.batchGetHostWifiConfigs.and.returnValue(
      of(current([{currentWifi: NO_WIFI, hostNames}])),
    );
    await open();

    expect(actionStep().allSelectedUnset()).toBeTrue();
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
    expect(document.body.querySelector('.bw-cur-table')).not.toBeNull();
    expect(document.body.querySelector('.bw-cur-pick')).toBeNull();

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
    expect(component.normalizedTargetWifi()).toEqual(LAB_B);
    expect(document.body.querySelector('app-wifi-form')).not.toBeNull();
  });

  it('toggles the selected host list from the subtitle', async () => {
    await open();
    const drawerToggle = document.body.querySelector(
      '.bw-sel-toggle',
    ) as HTMLButtonElement;
    const drawer = document.body.querySelector('.bw-sel-drawer') as HTMLElement;
    expect(drawerToggle.textContent).toContain('3 selected hosts');
    expect(drawer.hidden).toBeTrue();

    drawerToggle.click();
    detectChanges();

    expect(drawerToggle.getAttribute('aria-expanded')).toBe('true');
    expect(drawer.hidden).toBeFalse();
    expect(
      Array.from(drawer.querySelectorAll('.bw-sel-id-chip'), (el) =>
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
    expect(root.querySelector('[role="alert"]')?.textContent).toContain(
      'Failed to check host Wi-Fi status: Config server unavailable',
    );
    expect(component.targetWifi()).toEqual(LAB_A);
    expect(getButton('Next')?.disabled).toBeFalse();
  });

  it('reviews the hosts that would change, grouped, with every host selected', async () => {
    await open();
    await review(LAB_A, {
      groups: [
        {currentWifi: LAB_B, hostNames: ['host-2']},
        {currentWifi: NO_WIFI, hostNames: ['host-3']},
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
    expect(getText()).toContain('Hosts are grouped by their current Wi-Fi.');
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

  it('shows the password of the target network only on request', async () => {
    await open();
    await review(LAB_A, {groups: [{currentWifi: NO_WIFI, hostNames}]});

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
        {currentWifi: LAB_B, hostNames: ['host-2']},
        {currentWifi: NO_WIFI, hostNames: ['host-3']},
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

  it('tells which network every host uses when all of them were updated', async () => {
    await open();
    await review(LAB_A, {groups: [{currentWifi: NO_WIFI, hostNames}]});

    click('Apply to 3 hosts');
    await settle();

    expect(getText()).toContain('3 hosts updated');
    expect(getText()).toContain('Every updated host now uses lab-a.');
  });

  it('shows the progress while the change is applied and keeps the dialog open', async () => {
    await open();
    await review(LAB_A, {groups: [{currentWifi: NO_WIFI, hostNames}]});
    mockConfigService.batchUpdateHostWifiConfigs.and.returnValue(new Subject());

    click('Apply to 3 hosts');

    expect(component.state()).toBe('applying');
    expect(getText()).toContain('Applying to 3 hosts');
    expect(getText()).toContain('This usually takes a few seconds.');

    component.close();

    expect(mockDialogRef.close).not.toHaveBeenCalled();
  });

  it('applies nothing while no host is selected', async () => {
    await open();
    await review(LAB_A, {groups: [{currentWifi: NO_WIFI, hostNames}]});

    // Deselects all hosts.
    toggle(0);

    expect(getText()).toContain(
      'No hosts are selected, so existing hosts keep their current Wi-Fi.',
    );
    expect(getButton('Apply to 0 hosts')?.disabled).toBeTrue();
  });

  it('reviews a removal', async () => {
    await open();
    mockConfigService.previewBatchHostWifiConfigUpdate.and.returnValue(
      of({
        groups: [
          {currentWifi: LAB_A, hostNames: ['host-1']},
          {currentWifi: LAB_B, hostNames: ['host-2']},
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
    await review(LAB_A, {groups: [{currentWifi: NO_WIFI, hostNames}]});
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
    expect(table.textContent).toContain('PERMISSION_DENIED: Not an owner');

    click('Done');

    expect(mockDialogRef.close).toHaveBeenCalledOnceWith({updated: true});
  });

  it('lists every host when the request failed as a whole', async () => {
    await open();
    await review(LAB_A, {groups: [{currentWifi: NO_WIFI, hostNames}]});
    mockConfigService.batchUpdateHostWifiConfigs.and.returnValue(
      throwError(() => new Error('Config server unavailable')),
    );

    click('Apply to 3 hosts');
    await settle();

    expect(getText()).toContain('3 hosts could not be updated');
    expect(getText()).toContain('Updated 0 hosts.');
    expect(
      root.querySelectorAll('app-apply-failures-table tr[mat-row]').length,
    ).toBe(3);
    expect(getText()).toContain('Config server unavailable');
    expect(getText()).not.toContain('CODE_UNSPECIFIED');

    click('Done');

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

describe('getWifiChange', () => {
  it('tells a removal', () => {
    expect(getWifiChange(LAB_A, undefined)).toEqual({
      kept: [],
      removed: ['lab-a'],
      added: [],
    });
  });

  it('tells a network set on hosts without Wi-Fi', () => {
    expect(getWifiChange(NO_WIFI, LAB_B)).toEqual({
      kept: [],
      removed: [],
      added: ['lab-b', 'Hidden'],
    });
  });

  it('tells a network replaced by another', () => {
    expect(getWifiChange(LAB_B, LAB_A)).toEqual({
      kept: [],
      removed: ['lab-b'],
      added: ['lab-a'],
    });
  });

  it('tells what changes on the same network without showing the password', () => {
    expect(
      getWifiChange(LAB_A, {ssid: 'lab-a', psk: 'other', scanSsid: true}),
    ).toEqual({
      kept: ['lab-a'],
      removed: [],
      added: ['New password', 'Hidden'],
    });
    expect(getWifiChange(LAB_A, {ssid: 'lab-a', psk: ''})).toEqual({
      kept: ['lab-a'],
      removed: ['Password'],
      added: [],
    });
    expect(
      getWifiChange(LAB_B, {ssid: 'lab-b', psk: 'secret', scanSsid: false}),
    ).toEqual({kept: ['lab-b'], removed: ['Hidden'], added: ['Password']});
  });
});

describe('toWifiGroups', () => {
  it('keeps the given order, with the group without Wi-Fi last', () => {
    const groups = toWifiGroups(
      [
        {ids: ['h1', 'h2', 'h3']},
        {currentWifi: LAB_B, ids: ['h4']},
        {currentWifi: {...LAB_A, ssid: ' lab-a '}, ids: ['h5', 'h6']},
      ],
      'host',
    );

    expect(groups.map((g) => g.ids)).toEqual([
      ['h4'],
      ['h5', 'h6'],
      ['h1', 'h2', 'h3'],
    ]);
    expect(groups[1].wifi).toEqual(LAB_A);
    expect(groups[1].countLabel).toBe('2 hosts');
    expect(groups[1].securityText).toBe('Password protected');
    expect(groups[2].isUnset).toBeTrue();
    expect(toWifiGroups([], 'device')).toEqual([]);
  });
});
