import {OverlayContainer} from '@angular/cdk/overlay';
import {ChangeDetectionStrategy, Component} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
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
});
