import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {provideNoopAnimations} from '@angular/platform-browser/animations';
import {firstValueFrom, of, Subject, throwError} from 'rxjs';

import {
  BatchPreflightLabServerReleaseResponse,
  BatchReleaseLabServersResponse,
  DeployableVersion,
  HostReleasePreflightItem,
} from '../../core/models/host_action';
import {HOST_SERVICE, HostService} from '../../core/services/host/host_service';
import {ClipboardService} from '../../shared/services/clipboard_service';
import {SnackBarService} from '../../shared/services/snackbar_service';

import {BatchReleaseDialog} from './batch_release_dialog';
import {
  BatchReleaseDialogData,
  BatchReleaseDialogResult,
} from './batch_release_utils';

const DEFAULT_CONFIGS: DeployableVersion[] = [
  {
    name: '[RELEASE] 4.395.0 mobileharness_lab_server',
    version: '4.395.0',
    status: 'LATEST',
    buildTime: '',
    releaseName: 'mobileharness_lab_server',
  },
  {
    name: '[RELEASE] 4.394.0 mobileharness_lab_server',
    version: '4.394.0',
    status: 'VERSION_STATUS_UNSPECIFIED',
    buildTime: '',
    releaseName: 'mobileharness_lab_server',
  },
  {
    name: '[RELEASE] 4.393.0 mobileharness_lab_server',
    version: '4.393.0',
    status: 'VERSION_STATUS_UNSPECIFIED',
    buildTime: '',
    releaseName: 'mobileharness_lab_server',
  },
  {
    name: '[INTEGRATION] 9.99.9 mobileharness_lab_server',
    version: '9.99.9',
    status: 'VERSION_STATUS_UNSPECIFIED',
    buildTime: '',
    releaseName: 'mobileharness_lab_server',
  },
];

const MIXED_HOST_NAMES = [
  'sat-1.example.com',
  'sat-err.example.com',
  'sat-same.example.com',
  'core-1.example.com',
];

function makeHost(
  overrides: Partial<HostReleasePreflightItem> = {},
): HostReleasePreflightItem {
  return {
    hostName: 'sat-1.example.com',
    labType: 'Satellite',
    currentVersion: '4.394.0',
    labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_RUNNING',
    eligibilityStatus: 'HOST_RELEASE_ELIGIBILITY_STATUS_ELIGIBLE',
    ...overrides,
  };
}

function makeMixedResponse(): BatchPreflightLabServerReleaseResponse {
  return {
    enabled: true,
    releaseConfigs: DEFAULT_CONFIGS,
    hosts: [
      makeHost({hostName: 'sat-1.example.com', currentVersion: '4.394.0'}),
      makeHost({
        hostName: 'sat-err.example.com',
        currentVersion: '4.395.0',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_ERROR',
      }),
      makeHost({hostName: 'sat-same.example.com', currentVersion: '4.395.0'}),
      makeHost({
        hostName: 'core-1.example.com',
        labType: 'Core',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
        ineligibilityReason: 'Core Lab hosts are managed centrally.',
      }),
    ],
  };
}

function makeFailedPrecondition(message: string) {
  return {
    status: 400,
    error: {error: {status: 'FAILED_PRECONDITION', message}},
  };
}

describe('BatchReleaseDialog', () => {
  let root: HTMLElement;
  let opener: ComponentFixture<
    MatTestDialogOpener<BatchReleaseDialog, BatchReleaseDialogResult>
  >;
  let dialogRef: MatDialogRef<BatchReleaseDialog, BatchReleaseDialogResult>;
  let closeSpy: jasmine.Spy<(dialogResult?: BatchReleaseDialogResult) => void>;
  let mockHostService: jasmine.SpyObj<HostService>;
  let mockClipboardService: jasmine.SpyObj<ClipboardService>;
  let mockSnackBarService: jasmine.SpyObj<SnackBarService>;

  function normalizeText(el: Element | null | undefined): string {
    return (el?.textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  function getText(): string {
    return normalizeText(root);
  }

  function getButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => {
        const text = normalizeText(button);
        return text === label || text.endsWith(` ${label}`);
      },
    );
  }

  function getRadioCards(): HTMLElement[] {
    return Array.from(root.querySelectorAll<HTMLElement>('[role="radio"]'));
  }

  function getStepHeaders(): HTMLElement[] {
    return Array.from(
      root.querySelectorAll<HTMLElement>('app-config-step-bar mat-step-header'),
    );
  }

  function getBucketTabs(): HTMLButtonElement[] {
    return Array.from(
      root.querySelectorAll<HTMLButtonElement>(
        '[aria-label="Host groups"] [role="tab"]',
      ),
    );
  }

  function getBucketTabLabels(): string[] {
    return getBucketTabs().map((tab) =>
      normalizeText(tab.querySelector('.br-seg-label')),
    );
  }

  function getTableHostNames(): string[] {
    return Array.from(
      root.querySelectorAll<HTMLElement>(
        '#br-review-tabpanel tbody tr td.br-cell-host',
      ),
      (cell) => (cell.textContent ?? '').trim(),
    );
  }

  function getSkippedHostNames(containerSelector: string): string[] {
    return Array.from(
      root.querySelectorAll<HTMLElement>(
        `${containerSelector} .br-nu-item-id`,
      ),
      (el) => (el.textContent ?? '').trim(),
    );
  }

  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  async function settle(): Promise<void> {
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
    await TestBed.inject(ApplicationRef).whenStable();
  }

  function startOpening(data: BatchReleaseDialogData): void {
    opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent<
        BatchReleaseDialog,
        BatchReleaseDialogResult
      >(BatchReleaseDialog, {
        data,
        autoFocus: false,
        enterAnimationDuration: '0ms',
        exitAnimationDuration: '0ms',
      }),
    );
    opener.detectChanges();
    dialogRef = opener.componentInstance.dialogRef;
    closeSpy = spyOn(dialogRef, 'close').and.callThrough();
    const dialogs = document.querySelectorAll<HTMLElement>(
      'app-batch-release-dialog',
    );
    root = dialogs[dialogs.length - 1];
    detectChanges();
  }

  async function openWith(
    data: BatchReleaseDialogData,
    response?: BatchPreflightLabServerReleaseResponse,
  ): Promise<void> {
    if (response) {
      mockHostService.batchPreflightLabServerRelease.and.returnValue(
        of(response),
      );
    }
    startOpening(data);
    await settle();
  }

  beforeEach(async () => {
    mockHostService = jasmine.createSpyObj<HostService>('HostService', [
      'batchPreflightLabServerRelease',
      'batchReleaseLabServers',
    ]);
    mockClipboardService = jasmine.createSpyObj<ClipboardService>(
      'ClipboardService',
      ['copyToClipboard'],
    );
    mockClipboardService.copyToClipboard.and.returnValue(true);
    mockSnackBarService = jasmine.createSpyObj<SnackBarService>(
      'SnackBarService',
      ['showError'],
    );

    await TestBed.configureTestingModule({
      imports: [BatchReleaseDialog, MatTestDialogOpenerModule],
      providers: [
        provideNoopAnimations(),
        provideZonelessChangeDetection(),
        {provide: HOST_SERVICE, useValue: mockHostService},
        {provide: ClipboardService, useValue: mockClipboardService},
        {provide: SnackBarService, useValue: mockSnackBarService},
      ],
    }).compileComponents();
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
  });

  it('shows a loading state with selected targets and only Cancel while preflight is in flight', () => {
    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      new Subject(),
    );

    startOpening({hostNames: ['sat-1.example.com']});

    expect(normalizeText(root.querySelector('.config-title'))).toBe(
      'Release Lab Server',
    );
    expect(root.querySelector('app-config-selected-targets')).not.toBeNull();
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(getText()).toContain('Checking 1 host');
    expect(getButton('Cancel')).toBeDefined();
    expect(getButton('Next')).toBeUndefined();
  });

  it('shows preflight error banner and reloads on Try again', async () => {
    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      throwError(() => ({error: {error: {message: 'Release Server down'}}})),
    );
    await openWith({hostNames: ['sat-1.example.com']});

    const banner = root.querySelector('app-config-error-banner');
    expect(banner?.getAttribute('role')).toBe('alert');
    expect(normalizeText(banner)).toContain("Couldn't check these hosts");
    expect(normalizeText(banner)).toContain('Release Server down');

    mockHostService.batchPreflightLabServerRelease.calls.reset();
    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of(makeMixedResponse()),
    );
    getButton('Try again')!.click();
    await settle();

    expect(
      mockHostService.batchPreflightLabServerRelease,
    ).toHaveBeenCalledOnceWith({hostNames: ['sat-1.example.com']});
    expect(getRadioCards().length).toBe(4);
  });

  it('shows the disabled notice without selected targets when preflight returns enabled false', async () => {
    await openWith(
      {hostNames: ['sat-1.example.com']},
      {enabled: false, releaseConfigs: [], hosts: []},
    );

    expect(root.querySelector('app-config-selected-targets')).toBeNull();
    expect(normalizeText(root.querySelector('.br-subtitle'))).toBe(
      'Unavailable in this fleet',
    );
    expect(getText()).toContain(
      'Batch Lab Server release is only supported in the Google Internal 1P fleet.',
    );
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
  });

  it('skips preflight and hides the targets drawer when opened with no hosts', async () => {
    await openWith({hostNames: []});

    expect(mockHostService.batchPreflightLabServerRelease).not.toHaveBeenCalled();
    expect(root.querySelector('app-config-selected-targets')).toBeNull();
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(normalizeText(root.querySelector('.br-zero-lead'))).toBe(
      'No hosts were selected.',
    );
    expect(root.querySelector('.br-nu-frame')).toBeNull();
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
  });

  it('renders grouped skipped reasons without a banner when zero hosts qualify', async () => {
    await openWith(
      {hostNames: ['core-1.example.com', 'denied-1.example.com']},
      {
        enabled: true,
        releaseConfigs: DEFAULT_CONFIGS,
        hosts: [
          makeHost({
            hostName: 'core-1.example.com',
            labType: 'Core',
            eligibilityStatus:
              'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
          }),
          makeHost({
            hostName: 'denied-1.example.com',
            labType: '',
            currentVersion: '',
            labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_UNSPECIFIED',
            eligibilityStatus:
              'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED',
          }),
        ],
      },
    );

    expect(normalizeText(root.querySelector('.br-zero-lead'))).toBe(
      'Neither selected host can be released.',
    );
    expect(getSkippedHostNames('.br-nu-frame')).toEqual([
      'denied-1.example.com',
      'core-1.example.com',
    ]);
    expect(getText()).toContain('Missing release permission (1)');
    expect(getText()).toContain('Core Lab hosts are managed centrally (1)');
    expect(root.querySelector('app-config-error-banner')).toBeNull();
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(getButton('Next')).toBeUndefined();
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
  });

  it('shows an empty catalog error banner and reloads on Try again', async () => {
    await openWith(
      {hostNames: ['sat-1.example.com']},
      {enabled: true, releaseConfigs: [], hosts: [makeHost()]},
    );
    const banner = root.querySelector('app-config-error-banner');
    expect(normalizeText(banner)).toContain('No versions available');
    expect(normalizeText(banner)).toContain(
      'No supported Lab Server versions were returned by Release Server.',
    );

    mockHostService.batchPreflightLabServerRelease.calls.reset();
    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of(makeMixedResponse()),
    );
    getButton('Try again')!.click();
    await settle();

    expect(
      mockHostService.batchPreflightLabServerRelease,
    ).toHaveBeenCalledTimes(1);
    expect(getRadioCards().length).toBe(4);
  });

  it('renders the selected-targets drawer and expands the Step 1 skipped-host footnote', async () => {
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());

    const targetsToggle = root.querySelector<HTMLButtonElement>(
      'app-config-selected-targets button',
    )!;
    expect(normalizeText(targetsToggle)).toContain('4 selected hosts');
    expect(targetsToggle.getAttribute('aria-expanded')).toBe('false');
    targetsToggle.click();
    await settle();
    expect(targetsToggle.getAttribute('aria-expanded')).toBe('true');
    const drawer = root.querySelector<HTMLElement>(
      '[aria-label="Selected hosts"]',
    )!;
    expect(drawer.hidden).toBeFalse();
    expect(
      Array.from(drawer.querySelectorAll('[role="listitem"]'), (el) =>
        normalizeText(el),
      ),
    ).toEqual(MIXED_HOST_NAMES);

    const summary = root.querySelector('.br-nu-summary')!;
    const toggle = root.querySelector<HTMLButtonElement>(
      '#br-ineligible-toggle',
    )!;
    expect(normalizeText(summary)).toContain(
      "1 selected host can't be released.",
    );
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect(toggle.hasAttribute('aria-controls')).toBeFalse();
    expect(normalizeText(toggle)).toBe('Show details');
    expect(root.querySelector('#br-ineligible-panel')).toBeNull();

    toggle.click();
    await settle();

    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    expect(toggle.getAttribute('aria-controls')).toBe('br-ineligible-panel');
    expect(normalizeText(toggle)).toBe('Hide details');
    expect(getSkippedHostNames('#br-ineligible-panel')).toEqual([
      'core-1.example.com',
    ]);
    expect(normalizeText(root.querySelector('#br-ineligible-panel'))).toContain(
      'Core Lab hosts are managed centrally (1)',
    );

    toggle.click();
    await settle();

    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect(root.querySelector('#br-ineligible-panel')).toBeNull();
  });

  it('supports keyboard version selection, step-bar navigation, and Step 2 integration caution', async () => {
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    const cards = getRadioCards();
    expect(cards[0].getAttribute('aria-checked')).toBe('true');
    expect(normalizeText(cards[0])).toContain('Latest stable');
    expect(normalizeText(cards[0])).toContain('2 hosts to deploy');
    expect(normalizeText(cards[0])).toContain('1 host already running');
    expect(getStepHeaders()[0].getAttribute('aria-selected')).toBe('true');
    expect(getStepHeaders()[1].getAttribute('aria-selected')).toBe('false');

    cards[0].dispatchEvent(
      new KeyboardEvent('keydown', {key: 'ArrowUp', bubbles: true}),
    );
    await settle();

    expect(cards[3].getAttribute('aria-checked')).toBe('true');
    expect(root.querySelector('.br-notice-caution')).toBeNull();

    getButton('Next')!.click();
    await settle();

    const stepHeaders = getStepHeaders();
    expect(
      normalizeText(stepHeaders[0].querySelector('.mat-step-icon-content')),
    ).toBe('check');
    expect(stepHeaders[1].getAttribute('aria-selected')).toBe('true');
    expect(normalizeText(root.querySelector('.br-target-name'))).toBe(
      'Lab Server 9.99.9',
    );
    expect(normalizeText(root.querySelector('.br-notice-caution'))).toContain(
      'Integration builds are meant for test and validation labs.',
    );
    expect(getBucketTabLabels()).toEqual(['To deploy (3)', 'Skipped (1)']);
    expect(getButton('Back')).toBeDefined();
    expect(getButton('Cancel')).toBeDefined();
    expect(getButton('Deploy to 3 hosts')).toBeDefined();

    stepHeaders[0].click();
    await settle();

    expect(getRadioCards().length).toBe(4);
    expect(getRadioCards()[3].getAttribute('aria-checked')).toBe('true');
    expect(getStepHeaders()[0].getAttribute('aria-selected')).toBe('true');
  });

  it('renders status dots and Daemon tooltip in the Release status column on Step 2 To deploy', async () => {
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    expect(
      Array.from(root.querySelectorAll('thead th'), (th) => normalizeText(th)),
    ).toEqual(['Host', 'Current version', 'Release status', 'Change']);
    expect(
      Array.from(root.querySelectorAll('.br-cur-ver-num'), (el) =>
        normalizeText(el),
      ),
    ).toEqual(['4.395.0', '4.394.0']);

    const statuses = Array.from(
      root.querySelectorAll<HTMLElement>('.br-release-status'),
    );
    expect(statuses.map((el) => normalizeText(el))).toEqual([
      'Error',
      'Running',
    ]);
    expect(statuses[0].querySelector('.br-status-dot-error')).not.toBeNull();
    expect(statuses[0].getAttribute('tabindex')).toBe('0');
    expect(statuses[1].querySelector('.br-status-dot-running')).not.toBeNull();
    expect(statuses[1].hasAttribute('tabindex')).toBeFalse();

    const describedBy = statuses[0].getAttribute('aria-describedby') ?? '';
    const tooltipMessage = describedBy
      .split(/\s+/)
      .map((id) => document.getElementById(id)?.textContent?.trim() ?? '')
      .filter(Boolean)
      .join(' ');
    expect(tooltipMessage).toContain(
      'Daemon Server reported a Lab Server release error',
    );
  });

  it('hides Step 2 search at 10 hosts and supports match-only counts, clear button, and Escape above 10 hosts', async () => {
    const tenHosts = Array.from({length: 10}, (_, i) =>
      makeHost({
        hostName: `sat-${i + 1}.example.com`,
        currentVersion: i < 8 ? '4.394.0' : '4.395.0',
      }),
    );
    await openWith(
      {hostNames: tenHosts.map((host) => host.hostName)},
      {enabled: true, releaseConfigs: DEFAULT_CONFIGS, hosts: tenHosts},
    );
    getButton('Next')!.click();
    await settle();
    expect(root.querySelector('input[aria-label="Search hosts"]')).toBeNull();
    TestBed.inject(MatDialog).closeAll();

    const elevenHosts = [
      ...tenHosts,
      makeHost({hostName: 'sat-11.example.com', currentVersion: '4.395.0'}),
    ];
    await openWith(
      {hostNames: elevenHosts.map((host) => host.hostName)},
      {enabled: true, releaseConfigs: DEFAULT_CONFIGS, hosts: elevenHosts},
    );
    getButton('Next')!.click();
    await settle();

    const searchInput = root.querySelector<HTMLInputElement>(
      'input[aria-label="Search hosts"]',
    )!;
    const slot = root.querySelector<HTMLElement>('.br-bucket-slot')!;
    const scroller = root.querySelector<HTMLElement>('#br-review-tabpanel')!;
    // 48px header + 8 * 44px rows + 2px frame border.
    expect(slot.style.flexBasis).toBe('402px');
    expect(getBucketTabLabels()).toEqual([
      'To deploy (8)',
      'Already running (3)',
    ]);
    expect(root.querySelector('button[aria-label="Clear search"]')).toBeNull();

    const [firstTab, secondTab] = getBucketTabs();
    expect(scroller.getAttribute('role')).toBe('tabpanel');
    expect(scroller.getAttribute('aria-labelledby')).toBe('br-tab-will_deploy');
    expect(firstTab.getAttribute('aria-controls')).toBe('br-review-tabpanel');
    expect(secondTab.getAttribute('aria-controls')).toBe('br-review-tabpanel');

    firstTab.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'ArrowRight', bubbles: true}),
    );
    await settle();
    expect(scroller.getAttribute('aria-labelledby')).toBe(
      'br-tab-already_running',
    );
    expect(
      Array.from(root.querySelectorAll('thead th'), (th) => normalizeText(th)),
    ).toEqual(['Host', 'Current version']);
    expect(getTableHostNames()).toEqual([
      'sat-9.example.com',
      'sat-10.example.com',
      'sat-11.example.com',
    ]);

    secondTab.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Home', bubbles: true}),
    );
    await settle();
    expect(scroller.getAttribute('aria-labelledby')).toBe('br-tab-will_deploy');
    expect(getTableHostNames().length).toBe(8);

    firstTab.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'End', bubbles: true}),
    );
    await settle();
    expect(scroller.getAttribute('aria-labelledby')).toBe(
      'br-tab-already_running',
    );

    searchInput.value = 'sat-1';
    searchInput.dispatchEvent(new Event('input'));
    await settle();
    expect(getBucketTabLabels()).toEqual([
      'To deploy (1)',
      'Already running (2)',
    ]);
    expect(getTableHostNames()).toEqual([
      'sat-10.example.com',
      'sat-11.example.com',
    ]);

    searchInput.value = 'sat-2';
    searchInput.dispatchEvent(new Event('input'));
    await settle();
    expect(
      root
        .querySelector('.br-table-frame')
        ?.classList.contains('br-table-frame-empty'),
    ).toBeTrue();
    expect(
      Array.from(root.querySelectorAll('thead th'), (th) => normalizeText(th)),
    ).toEqual(['Host', 'Current version']);
    expect(normalizeText(root.querySelector('.br-empty-box'))).toBe(
      'No matching hosts already running. 1 match in To deploy.',
    );

    getButton('To deploy')!.click();
    await settle();
    expect(getTableHostNames()).toEqual(['sat-2.example.com']);

    // Clear button resets the query and returns focus to the input.
    root
      .querySelector<HTMLButtonElement>('button[aria-label="Clear search"]')!
      .click();
    await settle();
    expect(searchInput.value).toBe('');
    expect(document.activeElement).toBe(searchInput);
    expect(getTableHostNames().length).toBe(8);

    // Escape clears a non-empty search without closing the dialog.
    searchInput.value = 'no-such-host';
    searchInput.dispatchEvent(new Event('input'));
    await settle();
    expect(normalizeText(root.querySelector('.br-empty-box'))).toBe(
      'No matching hosts to deploy.',
    );
    searchInput.dispatchEvent(
      new KeyboardEvent('keydown', {
        key: 'Escape',
        bubbles: true,
        cancelable: true,
      }),
    );
    await settle();
    expect(searchInput.value).toBe('');
    expect(getTableHostNames().length).toBe(8);
    expect(closeSpy).not.toHaveBeenCalled();

    // Escape on an empty search closes the dialog normally.
    searchInput.dispatchEvent(
      new KeyboardEvent('keydown', {
        key: 'Escape',
        bubbles: true,
        cancelable: true,
      }),
    );
    await settle();
    expect(closeSpy).toHaveBeenCalledOnceWith({started: false});
  });

  it('reserves the skipped-group probe height on Step 2 and renders the Skipped segment', async () => {
    const hosts = [
      makeHost({hostName: 'sat-1.example.com', currentVersion: '4.394.0'}),
      makeHost({
        hostName: 'denied-1.example.com',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED',
      }),
      makeHost({
        hostName: 'daemon-1.example.com',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_DAEMON_NOT_RUNNING',
      }),
      makeHost({
        hostName: 'drain-1.example.com',
        labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_DRAINING',
        eligibilityStatus:
          'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS',
      }),
    ];
    await openWith(
      {hostNames: hosts.map((host) => host.hostName)},
      {enabled: true, releaseConfigs: DEFAULT_CONFIGS, hosts},
    );

    getButton('Next')!.click();
    await settle();

    const probe = root.querySelector<HTMLElement>('.br-skipped-probe')!;
    const slot = root.querySelector<HTMLElement>('.br-bucket-slot')!;
    expect(probe.getAttribute('aria-hidden')).toBe('true');
    expect(probe.hasAttribute('inert')).toBeTrue();
    // 1 deploy row is 48px header + 44px row = 92px; 3 skipped groups exceed it.
    expect(probe.offsetHeight).toBeGreaterThan(92);
    const expectedBasis = `${probe.offsetHeight + 2}px`;
    expect(slot.style.flexBasis).toBe(expectedBasis);

    getBucketTabs()[1].click();
    await settle();

    expect(slot.style.flexBasis).toBe(expectedBasis);
    expect(getSkippedHostNames('#br-review-tabpanel')).toEqual([
      'denied-1.example.com',
      'daemon-1.example.com',
      'drain-1.example.com',
    ]);
    expect(normalizeText(root.querySelector('#br-review-tabpanel'))).toContain(
      'Wait for the current rollout to finish, then try again.',
    );
  });

  it('hides the Legislator pacing note at 100 hosts and shows it with a search-only row at 101 hosts', async () => {
    const hundredHosts = Array.from({length: 100}, (_, i) =>
      makeHost({
        hostName: `sat-${i + 1}.example.com`,
        currentVersion: '4.394.0',
      }),
    );
    await openWith(
      {hostNames: hundredHosts.map((host) => host.hostName)},
      {enabled: true, releaseConfigs: DEFAULT_CONFIGS, hosts: hundredHosts},
    );
    getButton('Next')!.click();
    await settle();
    expect(getText()).not.toContain(
      'Legislator works through up to 100 hosts at a time, starting with 3.',
    );
    expect(getButton('Deploy to 100 hosts')).toBeDefined();
    TestBed.inject(MatDialog).closeAll();

    const hosts = [
      ...hundredHosts,
      makeHost({hostName: 'sat-101.example.com', currentVersion: '4.394.0'}),
    ];
    await openWith(
      {hostNames: hosts.map((host) => host.hostName)},
      {enabled: true, releaseConfigs: DEFAULT_CONFIGS, hosts},
    );

    getButton('Next')!.click();
    await settle();

    expect(getText()).toContain(
      'Legislator works through up to 100 hosts at a time, starting with 3.',
    );
    expect(root.querySelector('.br-seg-group')).toBeNull();
    expect(
      root.querySelector('#br-review-tabpanel')?.hasAttribute('role'),
    ).toBeFalse();
    expect(
      root.querySelector('input[aria-label="Search hosts"]'),
    ).not.toBeNull();
    expect(getButton('Deploy to 101 hosts')).toBeDefined();
  });

  it('hides the switcher and shows Back plus filled Close without Cancel when all hosts already run the target', async () => {
    await openWith(
      {hostNames: ['sat-1.example.com']},
      {
        enabled: true,
        releaseConfigs: DEFAULT_CONFIGS,
        hosts: [makeHost({currentVersion: '4.395.0'})],
      },
    );

    getButton('Next')!.click();
    await settle();

    expect(normalizeText(root.querySelector('.br-hint'))).toBe(
      'The selected host already runs 4.395.0. Nothing will be deployed.',
    );
    expect(root.querySelector('.br-target-meta')).toBeNull();
    expect(root.querySelector('.br-switcher-row')).toBeNull();
    expect(
      Array.from(root.querySelectorAll('thead th'), (th) => normalizeText(th)),
    ).toEqual(['Host', 'Current version']);
    expect(normalizeText(root.querySelector('.br-cur-ver-num'))).toBe(
      '4.395.0',
    );
    expect(getButton('Back')).toBeDefined();
    expect(getButton('Cancel')).toBeUndefined();
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
  });

  it('locks close while submitting, submits only deployable hosts, and closes with started true on Done', async () => {
    const release$ = new Subject<BatchReleaseLabServersResponse>();
    mockHostService.batchReleaseLabServers.and.returnValue(release$);
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    getButton('Deploy to 2 hosts')!.click();
    await settle();
    dialogRef.componentInstance.close();
    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );

    expect(mockHostService.batchReleaseLabServers).toHaveBeenCalledOnceWith({
      hostNames: ['sat-err.example.com', 'sat-1.example.com'],
      version: '4.395.0',
      releaseName: 'mobileharness_lab_server',
    });
    expect(closeSpy).not.toHaveBeenCalled();
    expect(root.querySelector('app-config-selected-targets')).toBeNull();
    const stepBar = root.querySelector<HTMLElement>('app-config-step-bar')!;
    expect(getComputedStyle(stepBar).display).toBe('none');
    expect(normalizeText(root.querySelector('app-apply-status'))).toContain(
      'Starting rollout for 2 hosts',
    );
    expect(normalizeText(root.querySelector('app-apply-status'))).toContain(
      'This usually takes a few seconds.',
    );
    expect(root.querySelector('footer')).toBeNull();

    const trackingUrl =
      'https://rollouts.corp.example.com/rollouts/prodchange-rollout/op%252F1';
    release$.next({trackingUrl});
    release$.complete();
    await settle();

    const urlField = root.querySelector<HTMLElement>('.br-rollout-url');
    const openLink = root.querySelector<HTMLAnchorElement>('a[mat-button]');
    expect(normalizeText(root.querySelector('.config-title'))).toBe(
      'Release Lab Server',
    );
    expect(root.querySelector('app-config-selected-targets')).toBeNull();
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    const successStatus = root.querySelector('app-apply-status');
    expect(successStatus?.getAttribute('role')).toBe('status');
    expect(successStatus?.getAttribute('aria-live')).toBe('polite');
    expect(normalizeText(successStatus)).toContain(
      'Rollout started for 2 hosts',
    );
    expect(normalizeText(successStatus)).toContain(
      'Legislator is deploying Lab Server 4.395.0. You can close this dialog while it runs.',
    );
    expect(urlField?.textContent?.trim()).toBe(trackingUrl);
    expect(openLink?.getAttribute('href')).toBe(trackingUrl);
    expect(openLink?.getAttribute('rel')).toBe('noopener noreferrer');

    getButton('Done')!.click();
    await settle();

    expect(closeSpy).toHaveBeenCalledOnceWith({started: true});
  });

  it('falls back to the default release name when target.releaseName is omitted', async () => {
    mockHostService.batchReleaseLabServers.and.returnValue(
      of({trackingUrl: 'https://rollouts.corp.example.com/op-1'}),
    );
    await openWith(
      {hostNames: ['sat-1.example.com']},
      {
        enabled: true,
        releaseConfigs: [{...DEFAULT_CONFIGS[0], releaseName: ''}],
        hosts: [makeHost()],
      },
    );
    getButton('Next')!.click();
    await settle();

    getButton('Deploy to 1 host')!.click();
    await settle();

    expect(mockHostService.batchReleaseLabServers).toHaveBeenCalledOnceWith({
      hostNames: ['sat-1.example.com'],
      version: '4.395.0',
      releaseName: 'mobileharness_lab_server',
    });
  });

  it('returns started true when pressing Escape after rollout starts', async () => {
    mockHostService.batchReleaseLabServers.and.returnValue(
      of({trackingUrl: 'https://rollouts.corp.example.com/op-1'}),
    );
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    root.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    await settle();

    expect(closeSpy).toHaveBeenCalledOnceWith({started: true});
  });

  it('hides link actions and shows the missing-link message for non-HTTP tracking URLs', async () => {
    mockHostService.batchReleaseLabServers.and.returnValue(
      of({trackingUrl: 'javascript:alert(1)'}),
    );
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    getButton('Deploy to 2 hosts')!.click();
    await settle();

    expect(root.querySelector('.br-rollout-url')).toBeNull();
    expect(normalizeText(root.querySelector('.br-link-missing'))).toBe(
      "Legislator didn't return a tracking link in this environment.",
    );
    expect(getButton('Copy link')).toBeUndefined();
    expect(root.querySelector('a[mat-button]')).toBeNull();
  });

  it('copies the tracking URL with temporary feedback and clears the timer on destroy', async () => {
    const trackingUrl = 'https://rollouts.corp.example.com/op-1';
    mockHostService.batchReleaseLabServers.and.returnValue(of({trackingUrl}));
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    jasmine.clock().install();
    try {
      getButton('Copy link')!.click();
      detectChanges();

      expect(mockClipboardService.copyToClipboard).toHaveBeenCalledOnceWith(
        trackingUrl,
      );
      expect(getButton('Copied')).toBeDefined();

      jasmine.clock().tick(1800);
      detectChanges();
      expect(getButton('Copy link')).toBeDefined();
    } finally {
      jasmine.clock().uninstall();
    }

    // Spy on the real timers after uninstalling jasmine.clock() so Jasmine's
    // spy teardown does not restore the uninstalled mock scheduler.
    const setTimeoutSpy = spyOn(window, 'setTimeout').and.callThrough();
    const clearTimeoutSpy = spyOn(window, 'clearTimeout').and.callThrough();

    getButton('Copy link')!.click();
    const timerCall = setTimeoutSpy.calls
      .all()
      .find((call) => call.args[1] === 1800);
    expect(timerCall).toBeDefined();
    detectChanges();

    clearTimeoutSpy.calls.reset();
    const closed = firstValueFrom(dialogRef.afterClosed());
    dialogRef.close({started: true});
    await closed;
    await settle();

    expect(clearTimeoutSpy).toHaveBeenCalledWith(timerCall!.returnValue);
    expect(document.querySelector('app-batch-release-dialog')).toBeNull();
    expect(mockClipboardService.copyToClipboard).toHaveBeenCalledTimes(2);
  });

  it('keeps Copy link and shows an error snackbar when clipboard copy fails', async () => {
    mockClipboardService.copyToClipboard.and.returnValue(false);
    mockHostService.batchReleaseLabServers.and.returnValue(
      of({trackingUrl: 'https://rollouts.corp.example.com/op-1'}),
    );
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    getButton('Copy link')!.click();
    await settle();

    expect(getButton('Copy link')).toBeDefined();
    expect(getButton('Copied')).toBeUndefined();
    expect(mockSnackBarService.showError).toHaveBeenCalledOnceWith(
      'Failed to copy to clipboard.',
    );
  });

  it('keeps transient rollout errors inline on Review with Step 2 active and supports retrying', async () => {
    const release$ = new Subject<BatchReleaseLabServersResponse>();
    mockHostService.batchReleaseLabServers.and.returnValue(release$);
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    getButton('Deploy to 2 hosts')!.click();
    await settle();
    expect(
      getComputedStyle(root.querySelector<HTMLElement>('app-config-step-bar')!)
        .display,
    ).toBe('none');

    release$.error({
      status: 500,
      error: {error: {status: 'INTERNAL', message: 'Legislator unavailable'}},
    });
    await settle();

    const stepBar = root.querySelector<HTMLElement>('app-config-step-bar')!;
    expect(getComputedStyle(stepBar).display).not.toBe('none');
    const stepHeaders = getStepHeaders();
    expect(
      normalizeText(stepHeaders[0].querySelector('.mat-step-icon-content')),
    ).toBe('check');
    expect(stepHeaders[1].getAttribute('aria-selected')).toBe('true');

    const banner = root.querySelector('app-config-error-banner');
    expect(normalizeText(banner)).toContain("Couldn't start the rollout");
    expect(normalizeText(banner)).toContain('Legislator unavailable');
    expect(getText()).not.toContain('No hosts were changed');
    expect(getButton('Back')?.hasAttribute('mat-button')).toBeTrue();
    expect(getButton('Cancel')?.hasAttribute('mat-button')).toBeTrue();
    expect(getButton('Try again')?.hasAttribute('mat-flat-button')).toBeTrue();

    mockHostService.batchReleaseLabServers.calls.reset();
    mockHostService.batchReleaseLabServers.and.returnValue(
      of({trackingUrl: 'https://rollouts.corp.example.com/op-2'}),
    );
    getButton('Try again')!.click();
    await settle();

    expect(mockHostService.batchReleaseLabServers).toHaveBeenCalledTimes(1);
    expect(normalizeText(root.querySelector('app-apply-status'))).toContain(
      'Rollout started for 2 hosts',
    );
  });

  it('auto-refetches preflight on FAILED_PRECONDITION and preserves the chosen version', async () => {
    const release$ = new Subject<BatchReleaseLabServersResponse>();
    const recheck$ = new Subject<BatchPreflightLabServerReleaseResponse>();
    mockHostService.batchReleaseLabServers.and.returnValue(release$);
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getRadioCards()[1].click();
    await settle();
    getButton('Next')!.click();
    await settle();

    mockHostService.batchPreflightLabServerRelease.calls.reset();
    mockHostService.batchPreflightLabServerRelease.and.returnValue(recheck$);
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    release$.error(makeFailedPrecondition('sat-err.example.com is draining.'));
    // Flush effects without whenStable() because rxResource holds a pending
    // task until recheck$ emits.
    detectChanges();
    await Promise.resolve();
    detectChanges();

    expect(
      mockHostService.batchPreflightLabServerRelease,
    ).toHaveBeenCalledOnceWith({hostNames: MIXED_HOST_NAMES});
    expect(getText()).toContain('Rechecking 4 hosts');
    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain('sat-err.example.com is draining.');
    const recheckStepBar = root.querySelector<HTMLElement>(
      'app-config-step-bar',
    )!;
    expect(recheckStepBar.hasAttribute('inert')).toBeTrue();
    expect(getStepHeaders()[1].getAttribute('aria-selected')).toBe('true');

    recheck$.next({
      enabled: true,
      releaseConfigs: DEFAULT_CONFIGS,
      hosts: [
        makeHost({hostName: 'sat-1.example.com', currentVersion: '4.394.0'}),
        makeHost({
          hostName: 'sat-err.example.com',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_DRAINING',
          eligibilityStatus:
            'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS',
        }),
        makeHost({hostName: 'sat-same.example.com', currentVersion: '4.395.0'}),
        makeHost({
          hostName: 'core-1.example.com',
          labType: 'Core',
          eligibilityStatus:
            'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
        }),
      ],
    });
    recheck$.complete();
    await settle();

    expect(recheckStepBar.hasAttribute('inert')).toBeFalse();
    expect(normalizeText(root.querySelector('.br-target-name'))).toBe(
      'Lab Server 4.394.0',
    );
    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain(
      'sat-err.example.com is draining. Host eligibility was rechecked. The lists below are up to date.',
    );
    expect(getBucketTabLabels()).toEqual([
      'To deploy (1)',
      'Already running (1)',
      'Skipped (2)',
    ]);
    expect(getButton('Deploy to 1 host')).toBeDefined();
    expect(getButton('Try again')).toBeUndefined();
  });

  it('ignores Step 1 navigation while a FAILED_PRECONDITION recheck is in flight', async () => {
    const release$ = new Subject<BatchReleaseLabServersResponse>();
    const recheck$ = new Subject<BatchPreflightLabServerReleaseResponse>();
    mockHostService.batchReleaseLabServers.and.returnValue(release$);
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    mockHostService.batchPreflightLabServerRelease.and.returnValue(recheck$);
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    release$.error(makeFailedPrecondition('Host changed state.'));
    detectChanges();
    await Promise.resolve();
    detectChanges();

    expect(
      root.querySelector('app-config-step-bar')?.hasAttribute('inert'),
    ).toBeTrue();
    getStepHeaders()[0].click();
    detectChanges();
    await Promise.resolve();
    detectChanges();

    expect(root.querySelector('app-config-step-bar')).not.toBeNull();
    expect(getText()).toContain('Rechecking 4 hosts');

    recheck$.error(new Error('Preflight timeout'));
    await settle();

    expect(normalizeText(root.querySelector('.br-target-name'))).toBe(
      'Lab Server 4.395.0',
    );
    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain(
      "Host changed state. Host eligibility couldn't be rechecked. Try again.",
    );
    expect(getRadioCards().length).toBe(0);
  });

  it('returns to Step 1 with an error banner when FAILED_PRECONDITION recheck drops the chosen version', async () => {
    mockHostService.batchReleaseLabServers.and.returnValue(
      throwError(() => makeFailedPrecondition('Version is no longer active.')),
    );
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getRadioCards()[1].click();
    await settle();
    getButton('Next')!.click();
    await settle();

    const refreshedConfigs = DEFAULT_CONFIGS.filter(
      (cfg) => cfg.version !== '4.394.0',
    );
    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of({...makeMixedResponse(), releaseConfigs: refreshedConfigs}),
    );
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    const cards = getRadioCards();
    expect(cards.length).toBe(3);
    expect(cards[0].getAttribute('aria-checked')).toBe('true');
    expect(normalizeText(cards[0])).toContain('4.395.0');
    expect(getStepHeaders()[0].getAttribute('aria-selected')).toBe('true');
    expect(getStepHeaders()[1].getAttribute('aria-selected')).toBe('false');
    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain(
      "Version is no longer active. Lab Server 4.394.0 isn't available. Choose another version.",
    );
    expect(getButton('Next')).toBeDefined();

    getButton('Next')!.click();
    await settle();

    expect(root.querySelector('app-config-error-banner')).toBeNull();
    expect(normalizeText(root.querySelector('.br-target-name'))).toBe(
      'Lab Server 4.395.0',
    );
  });

  it('shows empty catalog or disabled state when FAILED_PRECONDITION recheck clears versions or disables the feature', async () => {
    mockHostService.batchReleaseLabServers.and.returnValue(
      throwError(() => makeFailedPrecondition('Catalog changed.')),
    );
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of({...makeMixedResponse(), releaseConfigs: []}),
    );
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain('No versions available');
    expect(root.querySelector('app-config-step-bar')).toBeNull();
    expect(getButton('Try again')).toBeDefined();
    TestBed.inject(MatDialog).closeAll();

    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of({enabled: false, releaseConfigs: [], hosts: []}),
    );
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    expect(normalizeText(root.querySelector('.br-subtitle'))).toBe(
      'Unavailable in this fleet',
    );
    expect(root.querySelector('app-config-error-banner')).toBeNull();
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
  });

  it('switches to Close when FAILED_PRECONDITION recheck leaves zero deployable or zero eligible hosts', async () => {
    mockHostService.batchReleaseLabServers.and.returnValue(
      throwError(() => makeFailedPrecondition('Hosts changed state.')),
    );
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();

    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of({
        enabled: true,
        releaseConfigs: DEFAULT_CONFIGS,
        hosts: [
          makeHost({hostName: 'sat-1.example.com', currentVersion: '4.395.0'}),
          makeHost({
            hostName: 'sat-err.example.com',
            labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_DRAINING',
            eligibilityStatus:
              'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS',
          }),
          makeHost({
            hostName: 'sat-same.example.com',
            currentVersion: '4.395.0',
          }),
          makeHost({
            hostName: 'core-1.example.com',
            eligibilityStatus:
              'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB',
          }),
        ],
      }),
    );
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    expect(normalizeText(root.querySelector('.br-hint'))).toBe(
      "2 selected hosts already run 4.395.0, and 2 can't be released. Nothing will be deployed.",
    );
    expect(getButton('Back')).toBeDefined();
    expect(getButton('Cancel')).toBeUndefined();
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
    TestBed.inject(MatDialog).closeAll();

    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getButton('Next')!.click();
    await settle();
    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of({
        enabled: true,
        releaseConfigs: DEFAULT_CONFIGS,
        hosts: MIXED_HOST_NAMES.map((hostName) =>
          makeHost({
            hostName,
            eligibilityStatus:
              'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_DAEMON_NOT_RUNNING',
          }),
        ),
      }),
    );
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain(
      'Hosts changed state. Host eligibility was rechecked. The lists below are up to date.',
    );
    expect(normalizeText(root.querySelector('.br-zero-lead'))).toBe(
      'None of the 4 selected hosts can be released.',
    );
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
  });

  it('retries preflight on Try again and reloads on Back when FAILED_PRECONDITION recheck fails', async () => {
    mockHostService.batchReleaseLabServers.and.returnValue(
      throwError(() => makeFailedPrecondition('Host is no longer eligible')),
    );
    await openWith({hostNames: MIXED_HOST_NAMES}, makeMixedResponse());
    getRadioCards()[1].click();
    await settle();
    getButton('Next')!.click();
    await settle();

    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      throwError(() => new Error('Preflight timeout')),
    );
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    expect(normalizeText(root.querySelector('.br-target-name'))).toBe(
      'Lab Server 4.394.0',
    );
    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain(
      "Host is no longer eligible. Host eligibility couldn't be rechecked. Try again.",
    );
    expect(getButton('Try again')?.hasAttribute('mat-flat-button')).toBeTrue();
    expect(getTableHostNames().length).toBe(2);

    mockHostService.batchReleaseLabServers.calls.reset();
    mockHostService.batchPreflightLabServerRelease.calls.reset();
    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      of(makeMixedResponse()),
    );
    getButton('Try again')!.click();
    await settle();

    expect(mockHostService.batchReleaseLabServers).not.toHaveBeenCalled();
    expect(
      mockHostService.batchPreflightLabServerRelease,
    ).toHaveBeenCalledOnceWith({hostNames: MIXED_HOST_NAMES});
    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain(
      'Host is no longer eligible. Host eligibility was rechecked. The lists below are up to date.',
    );
    expect(getButton('Deploy to 2 hosts')).toBeDefined();

    mockHostService.batchPreflightLabServerRelease.and.returnValue(
      throwError(() => new Error('Preflight timeout again')),
    );
    getButton('Deploy to 2 hosts')!.click();
    await settle();

    mockHostService.batchPreflightLabServerRelease.calls.reset();
    getButton('Back')!.click();
    await settle();

    expect(
      mockHostService.batchPreflightLabServerRelease,
    ).toHaveBeenCalledOnceWith({hostNames: MIXED_HOST_NAMES});
    expect(
      normalizeText(root.querySelector('app-config-error-banner')),
    ).toContain("Couldn't check these hosts");
    expect(getRadioCards().length).toBe(0);
  });
});
