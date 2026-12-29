import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigBlockedGroup} from '../../../../core/models/device_config_models';
import {CommonParamsService} from '../../../../core/services/common_params_service';
import {ClipboardService} from '../../../services/clipboard_service';
import {SnackBarService} from '../../../services/snackbar_service';
import {
  ConfigBlockedTargetsComponent,
  countBlockedTargets,
} from './blocked_targets';

describe('ConfigBlockedTargetsComponent', () => {
  let mockClipboard: jasmine.SpyObj<ClipboardService>;
  let mockSnackBar: jasmine.SpyObj<SnackBarService>;

  function render(
    groups: readonly ConfigBlockedGroup[],
    options: {
      noun?: 'device' | 'host';
      selectedCount?: number;
      variant?: 'disclosure' | 'all-blocked' | 'rows';
      canRetry?: boolean;
      open?: boolean;
    } = {},
  ): ComponentFixture<ConfigBlockedTargetsComponent> {
    const fixture = TestBed.createComponent(ConfigBlockedTargetsComponent);
    fixture.componentRef.setInput('groups', groups);
    if (options.noun) fixture.componentRef.setInput('noun', options.noun);
    if (options.selectedCount !== undefined) {
      fixture.componentRef.setInput('selectedCount', options.selectedCount);
    }
    if (options.variant) {
      fixture.componentRef.setInput('variant', options.variant);
    }
    if (options.canRetry !== undefined) {
      fixture.componentRef.setInput('canRetry', options.canRetry);
    }
    if (options.open !== undefined) {
      fixture.componentRef.setInput('open', options.open);
    }
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(async () => {
    mockClipboard = jasmine.createSpyObj<ClipboardService>('ClipboardService', [
      'copyToClipboard',
    ]);
    mockClipboard.copyToClipboard.and.returnValue(true);
    mockSnackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showSuccess',
      'showError',
    ]);
    await TestBed.configureTestingModule({
      imports: [ConfigBlockedTargetsComponent],
      providers: [
        {provide: ClipboardService, useValue: mockClipboard},
        {provide: SnackBarService, useValue: mockSnackBar},
      ],
    }).compileComponents();
  });

  it('hides when empty and assigns unique aria-controls IDs across instances', () => {
    const empty = render([]);
    expect((empty.nativeElement as HTMLElement).hidden).toBeTrue();
    expect(countBlockedTargets([])).toBe(0);

    const group: ConfigBlockedGroup = {
      reason: 'CONFIG_BLOCKED_REASON_NOT_REPORTED',
      devices: [{deviceId: 'd1'}],
    };
    const first = render([group], {selectedCount: 3});
    const second = render([group], {selectedCount: 3});
    const firstBtn = first.nativeElement.querySelector(
      '.cbt-head',
    ) as HTMLButtonElement;
    const secondBtn = second.nativeElement.querySelector(
      '.cbt-head',
    ) as HTMLButtonElement;

    expect(firstBtn.getAttribute('aria-controls')).not.toBe(
      secondBtn.getAttribute('aria-controls'),
    );
    expect(firstBtn.getAttribute('aria-expanded')).toBe('false');
    expect(firstBtn.textContent).toContain(
      '1 of 3 selected devices can\u2019t be updated',
    );

    firstBtn.click();
    first.detectChanges();
    expect(firstBtn.getAttribute('aria-expanded')).toBe('true');
  });

  it('merges same-reason groups, sorts rows largest first, and copies IDs', () => {
    const fixture = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['zoe'],
          devices: [{deviceId: 'd1'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['bob', 'alice', 'carol', 'dan'],
          devices: [{deviceId: 'd2'}, {deviceId: 'd3'}, {deviceId: 'd4'}],
        },
      ],
      {selectedCount: 10, open: true},
    );
    const root = fixture.nativeElement as HTMLElement;
    const leads = Array.from(root.querySelectorAll('.cbt-lead'));
    const ids = Array.from(root.querySelectorAll('.cbt-ids'));

    expect(root.querySelectorAll('section.cbt-group').length).toBe(1);
    expect(leads.map((el) => el.textContent?.trim())).toEqual([
      'Owned by alice, bob, carol and 1 more',
      'Owned by zoe',
    ]);
    expect(leads[0].getAttribute('title')).toBe('alice, bob, carol, dan');
    expect(ids[0].textContent?.trim()).toBe('d2, d3 and 1 more');

    const copyBtn = root.querySelector<HTMLButtonElement>(
      'button[aria-label="Copy 3 device IDs owned by alice, bob, carol and 1 more"]',
    )!;
    copyBtn.click();
    expect(mockClipboard.copyToClipboard).toHaveBeenCalledOnceWith(
      'd2\nd3\nd4',
    );
  });

  it('renders Open host with sticky params and safe Open files links', () => {
    TestBed.inject(CommonParamsService).commonParams.set({
      'force_ready': '1p_config_v2',
    });
    const deviceFixture = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
          managingHostName: 'lab/host-1',
          devices: [{deviceId: 'd1'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_SAME_ID_ON_OTHER_HOST',
          managingHostName: 'host-4',
          devices: [{deviceId: 'd4'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
          managingHostName: 'host-2',
          configSourceUrl: 'https://example.com/host-2',
          devices: [{deviceId: 'd2'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
          managingHostName: 'host-3',
          configSourceUrl: 'javascript:void(0)',
          devices: [{deviceId: 'd3'}],
        },
      ],
      {selectedCount: 4, open: true},
    );
    const links = Array.from(
      (
        deviceFixture.nativeElement as HTMLElement
      ).querySelectorAll<HTMLAnchorElement>('a.cbt-link'),
    );
    expect(links.map((a) => a.getAttribute('href'))).toEqual([
      '/hosts/lab%2Fhost-1?force_ready=1p_config_v2&open_config=shared',
      '/hosts/host-4?force_ready=1p_config_v2&open_config=auto',
      'https://example.com/host-2',
    ]);
    expect(links.map((a) => a.getAttribute('rel'))).toEqual([
      'noopener noreferrer',
      'noopener noreferrer',
      'noopener noreferrer',
    ]);
    expect(
      deviceFixture.nativeElement.querySelector(
        'button[aria-label="Copy 1 device ID on host-2"]',
      ),
    ).not.toBeNull();

    const hostFixture = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
          configSourceUrl: 'https://example.com/host-a',
          devices: [],
          hostNames: ['host-a'],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['alice'],
          devices: [],
          hostNames: ['host-b'],
        },
      ],
      {noun: 'host', selectedCount: 2, open: true},
    );
    const hostRoot = hostFixture.nativeElement as HTMLElement;
    const cpRow = hostRoot.querySelectorAll('.cbt-row')[0];
    expect(cpRow.querySelector('a.cbt-link')?.textContent).toContain(
      'Open files',
    );
    expect(cpRow.querySelector('app-config-copy-list-button')).toBeNull();
    expect(
      hostRoot.querySelector(
        'button[aria-label="Copy 1 host name with admins alice"]',
      )?.textContent,
    ).toContain('Copy names');
  });

  it('pages rows past 5, shows Copy all above 10, and supports all-blocked retry and rows mode', () => {
    const groups: ConfigBlockedGroup[] = Array.from({length: 12}, (_, i) => ({
      reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
      contacts: [`owner-${i}`],
      devices: [{deviceId: `d-${i}`}],
    }));
    const paged = render(groups, {selectedCount: 12, open: true});
    const pagedRoot = paged.nativeElement as HTMLElement;
    expect(pagedRoot.querySelectorAll('.cbt-row').length).toBe(5);
    expect(pagedRoot.textContent).toContain('Copy all 12 device IDs');
    expect(pagedRoot.textContent).toContain('Show 7 more');

    const loadFailed = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_LOAD_FAILED',
          devices: [{deviceId: 'd1'}, {deviceId: 'd2'}],
        },
      ],
      {selectedCount: 2, variant: 'all-blocked', canRetry: true},
    );
    const retried = jasmine.createSpy<() => void>('retried');
    loadFailed.componentInstance.retry.subscribe(retried);
    const failedRoot = loadFailed.nativeElement as HTMLElement;
    expect(failedRoot.querySelector('.cbt-all-title')?.textContent).toBe(
      'Couldn\u2019t check the 2 selected devices.',
    );
    Array.from(failedRoot.querySelectorAll<HTMLButtonElement>('button'))
      .find((btn) => btn.textContent?.trim() === 'Try again')!
      .click();
    expect(retried).toHaveBeenCalledTimes(1);

    const rowsOnly = render([groups[0]], {variant: 'rows'});
    expect(rowsOnly.nativeElement.querySelector('h4')).toBeNull();
    expect(rowsOnly.nativeElement.querySelectorAll('.cbt-row').length).toBe(1);
  });

  it('orders volatile-ID devices after Config Pusher and shared hosts', () => {
    TestBed.inject(CommonParamsService).commonParams.set({
      'force_ready': '1p_config_v2',
    });
    const fixture = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_VOLATILE_DEVICE_ID',
          managingHostName: 'host-v',
          devices: [{deviceId: 'v1'}, {deviceId: 'v2'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_CONFIG_PUSHER',
          managingHostName: 'host-cp',
          devices: [{deviceId: 'c1'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: ['alice'],
          devices: [{deviceId: 'p1'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG',
          managingHostName: 'host-s',
          devices: [{deviceId: 's1'}],
        },
      ],
      {selectedCount: 5, open: true},
    );
    const root = fixture.nativeElement as HTMLElement;
    const sections = Array.from(root.querySelectorAll('section.cbt-group'));
    expect(
      sections.map((el) => el.querySelector('h4')?.textContent?.trim()),
    ).toEqual([
      'Managed by Config Pusher',
      'You aren\u2019t an owner',
      'Configured on the host',
      'Device ID can change',
    ]);

    const volatileSection = sections[3];
    expect(
      volatileSection.querySelector('p.cbt-guide')?.textContent?.trim(),
    ).toBe(
      'These devices use their host\u2019s default device config. Change it there.',
    );
    expect(
      volatileSection.querySelector('a.cbt-link')?.getAttribute('href'),
    ).toBe('/hosts/host-v?force_ready=1p_config_v2&open_config=defaults');

    volatileSection
      .querySelector<HTMLButtonElement>(
        'button[aria-label="Copy 2 device IDs on host-v"]',
      )!
      .click();
    expect(mockClipboard.copyToClipboard).toHaveBeenCalledOnceWith('v1\nv2');
  });

  it('renders NO_HOST_PERMISSION rows with host admins and empty fallback', () => {
    const fixture = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_HOST_PERMISSION',
          contacts: ['bob', 'alice'],
          devices: [{deviceId: 'd1'}, {deviceId: 'd2'}],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_HOST_PERMISSION',
          contacts: [],
          devices: [{deviceId: 'd3'}],
        },
      ],
      {selectedCount: 3, open: true},
    );
    const root = fixture.nativeElement as HTMLElement;
    expect(root.querySelector('section.cbt-group h4')?.textContent?.trim()).toBe(
      'You aren\u2019t a host admin',
    );
    expect(root.querySelector('p.cbt-guide')?.textContent?.trim()).toBe(
      'This network has a password, so only host admins can apply it. Ask one to apply it or to add you.',
    );

    const leads = Array.from(root.querySelectorAll('.cbt-lead'));
    expect(leads.map((el) => el.textContent?.trim())).toEqual([
      'Host admins: alice and bob',
      'No host admin listed',
    ]);
    expect(leads[0].getAttribute('title')).toBe('alice, bob');
    expect(leads[1].getAttribute('title')).toBeNull();
    expect(
      root.querySelector(
        'button[aria-label="Copy 2 device IDs with host admins alice and bob"]',
      )?.textContent,
    ).toContain('Copy IDs');
    expect(
      root.querySelector('button[aria-label="Copy 1 device ID"]'),
    ).not.toBeNull();
  });

  it('renders host-specific reasons and empty-contact labels', () => {
    const hostFixture = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_PRINCIPAL_LIMIT',
          hostNames: ['host-a'],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_NOT_REPORTED',
          hostNames: ['host-b'],
        },
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: [],
          hostNames: ['host-c'],
        },
      ],
      {noun: 'host', selectedCount: 3, open: true},
    );
    const hostRoot = hostFixture.nativeElement as HTMLElement;
    const sections = Array.from(hostRoot.querySelectorAll('section.cbt-group'));
    expect(
      sections.map((el) => el.querySelector('h4')?.textContent?.trim()),
    ).toEqual([
      'Too many host admins and executors',
      'No report from the lab server',
      'You aren\u2019t a host admin',
    ]);
    expect(
      sections.map((el) => el.querySelector('p.cbt-guide')?.textContent?.trim()),
    ).toEqual([
      'A host can have up to 100 in total, counting the executors in its device config.',
      'Check that the lab server is running on the host, then search again.',
      'Ask a host admin to make this change or to add you.',
    ]);
    expect(
      sections[2].querySelector('.cbt-lead')?.textContent?.trim(),
    ).toBe('No host admin listed');

    const deviceFixture = render(
      [
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          contacts: [],
          devices: [{deviceId: 'd1'}],
        },
      ],
      {selectedCount: 1, open: true},
    );
    expect(
      (deviceFixture.nativeElement as HTMLElement)
        .querySelector('.cbt-lead')
        ?.textContent?.trim(),
    ).toBe('No owner listed');
  });
});
