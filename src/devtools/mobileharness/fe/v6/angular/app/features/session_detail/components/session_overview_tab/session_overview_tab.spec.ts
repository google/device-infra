import {OverlayContainer} from '@angular/cdk/overlay';
import {HarnessLoader} from '@angular/cdk/testing';
import {TestbedHarnessEnvironment} from '@angular/cdk/testing/testbed';
import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatMenuHarness} from '@angular/material/menu/testing';
import {By} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {
  JobResult,
  JobStatus,
  SessionResult,
  SessionStatus,
} from '../../../../core/models/common_models';
import {SessionDetail} from '../../../../core/models/session_overview';
import {IS_ASSISTANT_ENABLED} from '../../../../shared/components/diagnose_in_assistant/diagnose_in_assistant';
import {ClipboardService} from '../../../../shared/services/clipboard_service';
import {SnackBarService} from '../../../../shared/services/snackbar_service';
import {dateUtils} from '../../../../shared/utils/date_utils';
import {SessionOverviewTab} from './session_overview_tab';

/** localStorage key of the Child Jobs columns that the user picked. */
const CHILD_JOBS_COLUMNS_STORAGE_KEY =
  'mh_fe_v6_detail_columns_session_child_jobs';

@Component({
  imports: [SessionOverviewTab],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<app-session-overview-tab [session]="session" />`,
})
class TestHostComponent {
  session!: SessionDetail;
}

describe('SessionOverviewTab Component', () => {
  const mockSession: SessionDetail = {
    id: 'session_12345',
    name: 'Sample Session',
    status: SessionStatus.SESSION_STATUS_DONE,
    result: SessionResult.SESSION_RESULT_FAIL,
    troubleshooting: {
      resultCause: {
        error: [{message: 'Session failed', trace: 'Stack trace'}],
      },
      warnings: {
        warning: [{message: 'Minor warning'}],
      },
    },
    executionDetails: {
      user: 'qiupingf',
      actualUser: 'qiupingf@google.com',
      createTime: '2026-06-08T03:00:00Z',
      startTime: '2026-06-08T03:01:00Z',
      endTime: '2026-06-08T03:05:00Z',
    },
    properties: {
      'prop_key_1': 'prop_val_1',
      'prop_key_2': 'prop_val_2',
    },
    jobs: [
      {
        id: 'job_101',
        name: 'Child Job Alpha',
        status: JobStatus.JOB_STATUS_DONE,
        result: JobResult.JOB_RESULT_PASS,
        startTime: '2026-06-08T03:01:00Z',
        endTime: '2026-06-08T03:03:00Z',
      },
      {
        id: 'job_102',
        name: 'Child Job Beta',
        status: JobStatus.JOB_STATUS_RUNNING,
        result: JobResult.JOB_RESULT_UNSPECIFIED,
      },
    ],
  };

  let fixture: ComponentFixture<TestHostComponent>;
  let component: SessionOverviewTab;
  let mockClipboard: jasmine.SpyObj<ClipboardService>;
  let mockSnackBar: jasmine.SpyObj<SnackBarService>;

  beforeEach(async () => {
    window.localStorage.removeItem(CHILD_JOBS_COLUMNS_STORAGE_KEY);
    mockClipboard = jasmine.createSpyObj<ClipboardService>('ClipboardService', [
      'copyToClipboard',
    ]);
    mockSnackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showSuccess',
      'showError',
    ]);

    await TestBed.configureTestingModule({
      imports: [TestHostComponent],
      providers: [
        provideNoopAnimations(),
        provideRouter([]),
        {provide: ClipboardService, useValue: mockClipboard},
        {provide: SnackBarService, useValue: mockSnackBar},
        {provide: IS_ASSISTANT_ENABLED, useValue: () => true},
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TestHostComponent);
    fixture.componentInstance.session = mockSession;
    fixture.detectChanges();
    component = fixture.debugElement.query(
      By.directive(SessionOverviewTab),
    ).componentInstance;
  });

  afterEach(() => {
    window.localStorage.removeItem(CHILD_JOBS_COLUMNS_STORAGE_KEY);
  });

  it('should be created and list overview nav items', () => {
    expect(component).toBeTruthy();
    expect(component.overviewNavList()).toEqual([
      {id: 'overview-error', label: 'Error Details'},
      {id: 'overview-warning', label: 'Warning Details'},
      {id: 'session-jobs', label: 'Child Jobs'},
      {id: 'overview-execution', label: 'Execution Details'},
      {id: 'overview-properties', label: 'Session Properties'},
    ]);
  });

  it('formats child job start and end times', () => {
    const finishedJob = mockSession.jobs![0];
    const runningJob = mockSession.jobs![1];

    expect(component.getJobStartTime(finishedJob)).toBe(
      dateUtils.formatDetailedLocal(new Date('2026-06-08T03:01:00Z')),
    );
    expect(component.getJobEndTime(finishedJob)).toBe(
      dateUtils.formatDetailedLocal(new Date('2026-06-08T03:03:00Z')),
    );
    expect(component.getJobStartTime(runningJob)).toBe('N/A');
    expect(component.getJobEndTime(runningJob)).toBe('N/A');
    expect(
      component.getJobStartTime({
        ...runningJob,
        startTime: 'invalid-timestamp',
      }),
    ).toBe('invalid-timestamp');
    expect(
      component.getJobEndTime({
        ...runningJob,
        endTime: 'invalid-end-timestamp',
      }),
    ).toBe('invalid-end-timestamp');

    const timeCells = fixture.nativeElement.querySelectorAll('.job-time-cell');
    expect(timeCells.length).toBe(4);
    expect(timeCells[0].textContent.trim()).toBe(
      component.getJobStartTime(finishedJob),
    );
    expect(timeCells[1].textContent.trim()).toBe(
      component.getJobEndTime(finishedJob),
    );
    expect(timeCells[2].textContent.trim()).toBe('N/A');
    expect(timeCells[3].textContent.trim()).toBe('N/A');
  });

  it('returns job status and result badges and filters unspecified results', () => {
    expect(component.getJobStatusBadge(mockSession.jobs![0]).text).toBe('Done');
    expect(component.getJobResultBadge(mockSession.jobs![0])?.text).toBe(
      'Passed',
    );
    expect(component.getJobResultBadge(mockSession.jobs![1])).toBeNull();
  });

  it('tracks copiedJobIds and resets after 2 seconds', () => {
    jasmine.clock().install();
    try {
      mockClipboard.copyToClipboard.and.returnValue(true);

      component.copyJobId('job_101');
      expect(component.copiedJobIds()['job_101']).toBeTrue();
      expect(mockSnackBar.showSuccess).toHaveBeenCalledWith(
        'Job ID copied to clipboard!',
      );

      jasmine.clock().tick(2000);
      expect(component.copiedJobIds()['job_101']).toBeFalse();

      mockClipboard.copyToClipboard.and.returnValue(false);
      component.copyJobId('job_102');
      expect(component.copiedJobIds()['job_102']).toBeUndefined();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('filters session properties when propertiesSearchTerm is set', () => {
    expect(component.hasProperties()).toBeTrue();
    expect(component.filteredProperties().length).toBe(2);

    component.propertiesSearchTerm.set('prop_key_1');
    expect(component.filteredProperties()).toEqual([
      {key: 'prop_key_1', value: 'prop_val_1'},
    ]);
  });

  it('renders TimestampDisplay and opens the time zone details popover on click', () => {
    const overlayContainer = TestBed.inject(OverlayContainer);
    const trigger: HTMLElement = fixture.nativeElement.querySelector(
      '.timestamp-interactive',
    );
    expect(trigger).not.toBeNull();

    trigger.click();
    fixture.detectChanges();

    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    const panel = overlayContainer
      .getContainerElement()
      .querySelector('.timezone-details-panel');
    expect(panel).not.toBeNull();
    expect(panel!.textContent).toContain('Time Zone Details');
  });

  describe('Child Jobs quick filters and Maximize', () => {
    function childJobsCard(): HTMLElement {
      return fixture.nativeElement.querySelector(
        '#session-jobs',
      ) as HTMLElement;
    }

    function childJobRowIds(): string[] {
      return Array.from(
        childJobsCard().querySelectorAll('tbody .job-id-link'),
        (link) => link.textContent!.trim(),
      );
    }

    it('filters by text, including status and result, and shows the count in the card header', () => {
      component.childJobsFilter.searchText.set('alpha');
      fixture.detectChanges();

      expect(childJobRowIds()).toEqual(['job_101']);
      expect(
        childJobsCard()
          .querySelector('.header-right .overview-table-showing-count')
          ?.textContent?.trim(),
      ).toBe('Showing 1 of 2 jobs');

      component.childJobsFilter.searchText.set('running');
      fixture.detectChanges();

      expect(childJobRowIds()).toEqual(['job_102']);

      component.childJobsFilter.searchText.set('passed');
      fixture.detectChanges();

      expect(childJobRowIds()).toEqual(['job_101']);

      component.childJobsFilter.searchText.set('no-such-job');
      fixture.detectChanges();

      expect(
        childJobsCard().querySelector('app-overview-table-empty-state')
          ?.textContent,
      ).toContain('No jobs match your filters.');
    });

    it('maximizes the card in place and restores it on Escape', () => {
      (
        childJobsCard().querySelector(
          'button[aria-label="Maximize table"]',
        ) as HTMLButtonElement
      ).click();
      fixture.detectChanges();

      expect(component.childJobsMaximized()).toBeTrue();
      expect(childJobsCard().classList).toContain('is-maximized');

      childJobsCard()
        .querySelector('button[aria-label="Restore table"]')!
        .dispatchEvent(
          new KeyboardEvent('keydown', {
            key: 'Escape',
            bubbles: true,
            cancelable: true,
          }),
        );
      fixture.detectChanges();

      expect(component.childJobsMaximized()).toBeFalse();
      expect(childJobsCard().classList).not.toContain('is-maximized');
    });

    it('keeps the quick filter and Maximize while the same session reloads and resets them for another session', () => {
      component.childJobsFilter.searchText.set('wifi');
      component.childJobsMaximized.set(true);
      fixture.detectChanges();
      const hostChangeDetector =
        fixture.debugElement.injector.get(ChangeDetectorRef);

      fixture.componentInstance.session = {...mockSession};
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(component.childJobsMaximized()).toBeTrue();
      expect(component.childJobsFilter.searchText()).toBe('wifi');
      expect(childJobsCard().classList).toContain('is-maximized');

      fixture.componentInstance.session = {...mockSession, id: 'session_67890'};
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(component.childJobsFilter.searchText()).toBe('');
      expect(component.childJobsMaximized()).toBeFalse();
      expect(childJobsCard().classList).not.toContain('is-maximized');
    });

    it('does not bring the Child Jobs card back maximized after a reload leaves it without rows', () => {
      const sessionWithJobs = fixture.componentInstance.session;
      component.childJobsMaximized.set(true);
      fixture.detectChanges();
      const hostChangeDetector =
        fixture.debugElement.injector.get(ChangeDetectorRef);

      fixture.componentInstance.session = {...sessionWithJobs, jobs: []};
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(childJobsCard()).toBeNull();

      fixture.componentInstance.session = {...sessionWithJobs};
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(component.childJobsMaximized()).toBeFalse();
      expect(childJobsCard().classList).not.toContain('is-maximized');
    });
  });

  describe('Child Jobs columns', () => {
    // Listed in the server's order.
    const sessionWithJobs: SessionDetail = {
      ...mockSession,
      jobs: [
        {
          id: 'job_10',
          name: 'Flash build',
          status: JobStatus.JOB_STATUS_DONE,
          result: JobResult.JOB_RESULT_PASS,
          startTime: '2026-06-08T03:02:00Z',
          endTime: '2026-06-08T03:10:00Z',
        },
        {
          id: 'job_2',
          name: 'Camera suite',
          status: JobStatus.JOB_STATUS_RUNNING,
          result: JobResult.JOB_RESULT_UNSPECIFIED,
          startTime: '2026-06-08T03:00:00Z',
        },
        {
          id: 'job_3',
          name: 'Audio suite',
          status: JobStatus.JOB_STATUS_DONE,
          result: JobResult.JOB_RESULT_FAIL,
          startTime: '2026-06-08T03:01:00Z',
          endTime: '2026-06-08T03:05:00Z',
        },
      ],
    };
    let loader: HarnessLoader;

    function childJobsCard(): HTMLElement {
      return fixture.nativeElement.querySelector(
        '#session-jobs',
      ) as HTMLElement;
    }

    function headerLabels(): string[] {
      return Array.from(childJobsCard().querySelectorAll('thead th'), (th) =>
        th.textContent!.trim(),
      );
    }

    function childJobRowIds(): string[] {
      return Array.from(
        childJobsCard().querySelectorAll('tbody .job-id-link'),
        (link) => link.textContent!.trim(),
      );
    }

    function columnRows(): Element[] {
      return Array.from(
        TestBed.inject(OverlayContainer)
          .getContainerElement()
          .querySelectorAll('[role="menuitemcheckbox"]'),
      );
    }

    async function openColumnsMenu(): Promise<MatMenuHarness> {
      const menu = await loader.getHarness(
        MatMenuHarness.with({selector: '#session-jobs .columns-button'}),
      );
      await menu.open();
      return menu;
    }

    beforeEach(() => {
      loader = TestbedHarnessEnvironment.loader(fixture);
      fixture.componentInstance.session = sessionWithJobs;
      fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
      fixture.detectChanges();
    });

    it('lists the Child Jobs columns in the Columns menu, all shown, with Job ID locked and no Root Cause', async () => {
      const menu = await openColumnsMenu();
      const rows = columnRows();

      expect(
        rows.map((row) =>
          row.querySelector('.column-option-label')!.textContent!.trim(),
        ),
      ).toEqual([
        'Job ID',
        'Job Name',
        'Status',
        'Result',
        'Start Time',
        'End Time',
      ]);
      expect(
        rows.every((row) => row.getAttribute('aria-checked') === 'true'),
      ).toBeTrue();
      expect(await (await menu.getItems())[0].isDisabled()).toBeTrue();
      expect(
        await (await menu.getItems({text: /Reset to default/}))[0].isDisabled(),
      ).toBeTrue();
    });

    it('hides a column from the menu, takes its text out of the quick filter, and saves the choice until Reset', async () => {
      component.childJobsFilter.searchText.set('running');
      fixture.detectChanges();

      expect(childJobRowIds()).toEqual(['job_2']);

      const menu = await openColumnsMenu();
      await (await menu.getItems({text: /Status/}))[0].click();

      expect(headerLabels()).toEqual([
        'Job ID',
        'Job Name',
        'Result',
        'Start Time',
        'End Time',
      ]);
      expect(childJobsCard().querySelector('.mat-column-status')).toBeNull();
      expect(childJobRowIds()).toEqual([]);
      expect(
        childJobsCard()
          .querySelector('.overview-table-showing-count')
          ?.textContent?.trim(),
      ).toBe('Showing 0 of 3 jobs');
      expect(
        JSON.parse(
          window.localStorage.getItem(CHILD_JOBS_COLUMNS_STORAGE_KEY)!,
        ),
      ).toEqual(['id', 'name', 'result', 'startTime', 'endTime']);

      await (await menu.getItems({text: /Reset to default/}))[0].click();

      expect(headerLabels()).toContain('Status');
      expect(childJobRowIds()).toEqual(['job_2']);
      expect(
        window.localStorage.getItem(CHILD_JOBS_COLUMNS_STORAGE_KEY),
      ).toBeNull();
    });
  });
});
