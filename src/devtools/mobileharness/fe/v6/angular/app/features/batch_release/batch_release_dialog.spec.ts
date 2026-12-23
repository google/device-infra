import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {
  BatchPreflightLabServerReleaseResponse,
  BatchReleaseLabServersResponse,
  DeployableVersion,
  HostReleasePreflightItem,
} from '../../core/models/host_action';
import {HOST_SERVICE, HostService} from '../../core/services/host/host_service';
import {ClipboardService} from '../../shared/services/clipboard_service';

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
      >(BatchReleaseDialog, {data, autoFocus: false}),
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

    await TestBed.configureTestingModule({
      imports: [
        BatchReleaseDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: HOST_SERVICE, useValue: mockHostService},
        {provide: ClipboardService, useValue: mockClipboardService},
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
      'Neither selected host is eligible for release.',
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
    expect(normalizeText(toggle)).toBe('Show details');
    expect(root.querySelector('#br-ineligible-panel')).toBeNull();

    toggle.click();
    await settle();

    expect(toggle.getAttribute('aria-expanded')).toBe('true');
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

  it('shows the Legislator pacing note and search-only row when 101 hosts will deploy', async () => {
    const hosts = Array.from({length: 101}, (_, i) =>
      makeHost({
        hostName: `sat-${i + 1}.example.com`,
        currentVersion: '4.394.0',
      }),
    );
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
    expect(normalizeText(root.querySelector('app-apply-status'))).toContain(
      'Rollout started for 2 hosts',
    );
    expect(normalizeText(root.querySelector('app-apply-status'))).toContain(
      'Legislator is deploying Lab Server 4.395.0. You can close this dialog while it runs.',
    );
    expect(urlField?.textContent?.trim()).toBe(trackingUrl);
    expect(openLink?.getAttribute('href')).toBe(trackingUrl);
    expect(openLink?.getAttribute('rel')).toBe('noopener noreferrer');

    getButton('Done')!.click();
    await settle();

    expect(closeSpy).toHaveBeenCalledOnceWith({started: true});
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

      getButton('Copy link')!.click();
      detectChanges();
      opener.destroy();
      jasmine.clock().tick(1800);
      expect(mockClipboardService.copyToClipboard).toHaveBeenCalledTimes(2);
    } finally {
      jasmine.clock().uninstall();
    }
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
    expect(getStepHeaders()[1].getAttribute('aria-selected')).toBe('true');

    recheck$.next({
      enabled: true,
      releaseConfigs: DEFAULT_CONFIGS,
      hosts: [
        makeHost({hostName: 'sat-1.example.com', currentVersion: '4.394.0'}),
        makeHost({hostName: 'sat-same.example.com', currentVersion: '4.395.0'}),
        makeHost({
          hostName: 'sat-err.example.com',
          labServerReleaseState: 'LAB_SERVER_RELEASE_STATE_DRAINING',
          eligibilityStatus:
            'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS',
        }),
      ],
    });
    recheck$.complete();
    await settle();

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
      'Skipped (1)',
    ]);
    expect(getButton('Deploy to 1 host')).toBeDefined();
    expect(getButton('Try again')).toBeUndefined();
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
      'The 1 eligible host already runs 4.395.0. Nothing will be deployed.',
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
        hosts: [
          makeHost({
            hostName: 'sat-1.example.com',
            eligibilityStatus:
              'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_DAEMON_NOT_RUNNING',
          }),
        ],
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
      "The selected host isn't eligible for release.",
    );
    expect(getButton('Close')?.hasAttribute('mat-flat-button')).toBeTrue();
  });

  it('keeps Review open with Try again when FAILED_PRECONDITION recheck fails', async () => {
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
  });
});
