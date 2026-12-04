import {OverlayContainer} from '@angular/cdk/overlay';
import {ChangeDetectionStrategy, Component} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {By} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {
  JobOverviewData,
  JobResult,
  JobStatus,
  TestResult,
  TestStatus,
} from '../../../../core/models/job_overview';
import {IS_ASSISTANT_ENABLED} from '../../../../shared/components/diagnose_in_assistant/diagnose_in_assistant';
import {JobOverviewTab} from './job_overview_tab';

@Component({
  imports: [JobOverviewTab],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<app-job-overview-tab [job]="job"></app-job-overview-tab>`,
})
class TestHostComponent {
  job!: JobOverviewData;
}

describe('JobOverviewTab Component', () => {
  const mockJob: JobOverviewData = {
    id: 'job_12345',
    name: 'Sample Job Execution',
    status: JobStatus.JOB_STATUS_DONE,
    result: JobResult.JOB_RESULT_PASS,
    executionDetails: {
      user: 'qiupingf',
      actualUser: 'qiupingf@google.com',
      createTime: '2026-06-08T03:00:00Z',
      startTime: '2026-06-08T03:01:00Z',
      endTime: '2026-06-08T03:05:00Z',
      updateTime: '2026-06-08T03:05:00Z',
    },
    config: {
      devices: {
        device: [
          {
            deviceType: 'AndroidRealDevice',
            driver: 'AndroidInstrumentation',
            decorators: ['AndroidAdbShell'],
            dimensions: {
              'label': 'pixel_8',
              'pool': 'shared',
            },
          },
        ],
      },
      params: {
        'test_timeout': '300',
      },
    },
    properties: {
      'prop_key_1': 'prop_val_1',
      'prop_key_2': 'prop_val_2',
    },
    tests: {
      test: [
        {
          id: 'test_101',
          name: 'Test Alpha',
          status: TestStatus.TEST_STATUS_DONE,
          result: TestResult.TEST_RESULT_PASS,
          startTime: '2026-06-08T03:01:00Z',
          endTime: '2026-06-08T03:03:00Z',
          host: {
            name: 'host-01.example.com',
            ip: '192.168.1.1',
          },
          devices: {
            device: [{id: 'dev_01'}],
          },
        },
        {
          id: 'test_102',
          name: 'Test Charlie',
          status: TestStatus.TEST_STATUS_RUNNING,
          startTime: '2026-06-08T03:02:00Z',
          host: {
            name: 'host-03.example.com',
            ip: '192.168.1.3',
          },
          devices: {
            device: [{id: 'dev_03'}],
          },
        },
        {
          id: 'test_103',
          name: 'Test Beta',
          status: TestStatus.TEST_STATUS_DONE,
          result: TestResult.TEST_RESULT_FAIL,
          startTime: '2026-06-08T03:00:30Z',
          endTime: '2026-06-08T03:04:30Z',
          host: {
            name: 'host-02.example.com',
            ip: '192.168.1.2',
          },
          devices: {
            device: [{id: 'dev_02'}],
          },
        },
      ],
    },
  };

  let fixture: ComponentFixture<TestHostComponent>;
  let component: JobOverviewTab;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHostComponent],
      providers: [
        provideNoopAnimations(),
        provideRouter([]),
        {provide: IS_ASSISTANT_ENABLED, useValue: () => true},
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TestHostComponent);
    fixture.componentInstance.job = mockJob;
    fixture.detectChanges();
    component = fixture.debugElement.query(
      By.directive(JobOverviewTab),
    ).componentInstance;
  });

  it('should be created', () => {
    expect(component).toBeTruthy();
  });

  it('should filter properties when propertiesSearchTerm is set', () => {
    expect(component.filteredProperties().length).toBe(2);

    component.propertiesSearchTerm.set('prop_key_1');
    expect(component.filteredProperties()).toEqual([
      {key: 'prop_key_1', value: 'prop_val_1'},
    ]);
  });

  it('should render http(s) property values as links and other values as text', () => {
    const antsUrl = 'https://ci.example.com/builds/tests/view?invocationId=I01';
    const mhfeUrl = 'http://mobileharness-fe/jobdetailview/job_12345';
    const linkJob: JobOverviewData = {
      ...mockJob,
      properties: {
        'ants_link': antsUrl,
        'job_link_in_mhfe': mhfeUrl,
        'run_as': 'android-hammock',
      },
    };
    fixture.componentInstance.job = linkJob;
    fixture.detectChanges();

    const rows = fixture.debugElement.queryAll(
      By.css('#overview-properties .data-block-row'),
    );
    expect(rows.length).toBe(3);

    const antsLink = rows[0].query(By.css('dd a.property-link'));
    expect(antsLink).toBeTruthy();
    expect(antsLink.nativeElement.getAttribute('href')).toBe(antsUrl);
    expect(antsLink.nativeElement.getAttribute('target')).toBe('_blank');
    expect(antsLink.nativeElement.getAttribute('rel')).toContain('noopener');
    expect(antsLink.nativeElement.textContent.trim()).toBe(antsUrl);

    const mhfeLink = rows[1].query(By.css('dd a.property-link'));
    expect(mhfeLink).toBeTruthy();
    expect(mhfeLink.nativeElement.getAttribute('href')).toBe(mhfeUrl);

    expect(rows[2].query(By.css('dd a'))).toBeNull();
    expect(rows[2].query(By.css('dd')).nativeElement.textContent.trim()).toBe(
      'android-hammock',
    );
  });

  it('should calculate timestamp info map correctly', () => {
    const map = component.timestampInfoMap();
    expect(map['createTime'].displayValue).not.toBe('N/A');
    expect(map['startTime'].displayValue).not.toBe('N/A');
    expect(map['endTime'].displayValue).not.toBe('N/A');
  });

  it('should handle single device configuration correctly', () => {
    expect(component.isMultiDevice()).toBeFalse();
    expect(component.hasDimensions()).toBeTrue();
    expect(component.deviceRequirementsBasic()).toEqual({
      deviceType: 'AndroidRealDevice',
      driver: 'AndroidInstrumentation',
      decorators: ['AndroidAdbShell'],
    });

    const noDeviceFixture = TestBed.createComponent(TestHostComponent);
    noDeviceFixture.componentInstance.job = {
      ...mockJob,
      config: {},
    };
    noDeviceFixture.detectChanges();
    const noDeviceComponent: JobOverviewTab =
      noDeviceFixture.debugElement.query(
        By.directive(JobOverviewTab),
      ).componentInstance;
    expect(noDeviceComponent.deviceRequirementsBasic()).toEqual({
      deviceType: '',
      driver: '',
      decorators: [],
    });
  });

  it('should format test duration correctly', () => {
    const test = mockJob.tests!.test![0];
    expect(component.getTestDuration(test)).toBe('2m 0s');
    expect(
      component.getTestDuration({
        ...test,
        startTime: '2026-06-08T03:01:00Z',
        endTime: '2026-06-08T03:01:00Z',
      }),
    ).toBe('0s');
    expect(
      component.getTestDuration({
        ...test,
        startTime: '2026-06-08T03:05:00Z',
        endTime: '2026-06-08T03:01:00Z',
      }),
    ).toBe('N/A');
    expect(
      component.getTestDuration({
        ...test,
        startTime: 'invalid-date',
        endTime: '2026-06-08T03:01:00Z',
      }),
    ).toBe('N/A');
  });

  it('should return correct test result badge and test start time', () => {
    const test = mockJob.tests!.test![0];
    const badge = component.getTestResultBadge(test);
    expect(badge?.text).toBe('Pass');
    expect(component.getTestStartTime(test)).not.toBe('N/A');
  });

  it('shows Diagnose in Assistant in Error Details when finished with an error result', () => {
    const failedFixture = TestBed.createComponent(TestHostComponent);
    failedFixture.componentInstance.job = {
      ...mockJob,
      status: JobStatus.JOB_STATUS_DONE,
      result: JobResult.JOB_RESULT_ERROR,
      troubleshooting: {
        resultCause: {error: [{message: 'Allocation failed'}]},
      },
    };
    failedFixture.detectChanges();

    const chip = failedFixture.nativeElement.querySelector(
      '#overview-error .title-container a.diagnose-chip',
    ) as HTMLAnchorElement;
    expect(chip).not.toBeNull();
    expect(chip.getAttribute('href')).toContain(
      'q=Why%20did%20job%20job_12345%20(Sample%20Job%20Execution)%20end%20with%20an%20error%3F',
    );
  });

  it('should sort child tests by name, startTime, duration, status, result, id, host, and device', () => {
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_101',
      'test_102',
      'test_103',
    ]);

    component.onSortChange({active: 'id', direction: 'desc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_103',
      'test_102',
      'test_101',
    ]);

    component.onSortChange({active: 'name', direction: 'asc'});
    expect(component.sortedTests().map((t) => t.name)).toEqual([
      'Test Alpha',
      'Test Beta',
      'Test Charlie',
    ]);

    component.onSortChange({active: 'name', direction: 'desc'});
    expect(component.sortedTests().map((t) => t.name)).toEqual([
      'Test Charlie',
      'Test Beta',
      'Test Alpha',
    ]);

    component.onSortChange({active: 'startTime', direction: 'asc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_103',
      'test_101',
      'test_102',
    ]);

    component.onSortChange({active: 'startTime', direction: 'desc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_102',
      'test_101',
      'test_103',
    ]);

    // test_101 = 120s, test_103 = 240s, test_102 = N/A (kept last)
    component.onSortChange({active: 'duration', direction: 'asc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_101',
      'test_103',
      'test_102',
    ]);

    component.onSortChange({active: 'duration', direction: 'desc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_103',
      'test_101',
      'test_102',
    ]);

    // test_103 = Fail, test_101 = Pass, test_102 = N/A (kept last)
    component.onSortChange({active: 'result', direction: 'asc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_103',
      'test_101',
      'test_102',
    ]);

    component.onSortChange({active: 'status', direction: 'desc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_102',
      'test_101',
      'test_103',
    ]);

    component.onSortChange({active: 'host', direction: 'desc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_102',
      'test_103',
      'test_101',
    ]);

    component.onSortChange({active: 'device', direction: 'desc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_102',
      'test_103',
      'test_101',
    ]);

    component.onSortChange({active: 'unknown', direction: 'asc'});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_101',
      'test_102',
      'test_103',
    ]);

    // Reset sort order
    component.onSortChange({active: 'name', direction: ''});
    expect(component.sortedTests().map((t) => t.id)).toEqual([
      'test_101',
      'test_102',
      'test_103',
    ]);
  });

  it('should keep missing values last and tie-break by id when sorting', () => {
    const tieFixture = TestBed.createComponent(TestHostComponent);
    tieFixture.componentInstance.job = {
      ...mockJob,
      tests: {
        test: [
          {
            id: 'test_202',
            name: 'Test 202',
            status: TestStatus.TEST_STATUS_RUNNING,
          },
          {
            id: 'test_201',
            name: 'Test 201',
            status: TestStatus.TEST_STATUS_RUNNING,
          },
        ],
      },
    };
    tieFixture.detectChanges();
    const tieComponent: JobOverviewTab = tieFixture.debugElement.query(
      By.directive(JobOverviewTab),
    ).componentInstance;

    tieComponent.onSortChange({active: 'result', direction: 'asc'});
    expect(tieComponent.sortedTests().map((t) => t.id)).toEqual([
      'test_201',
      'test_202',
    ]);

    tieComponent.onSortChange({active: 'startTime', direction: 'asc'});
    expect(tieComponent.sortedTests().map((t) => t.id)).toEqual([
      'test_201',
      'test_202',
    ]);

    tieComponent.onSortChange({active: 'duration', direction: 'desc'});
    expect(tieComponent.sortedTests().map((t) => t.id)).toEqual([
      'test_201',
      'test_202',
    ]);

    tieComponent.onSortChange({active: 'host', direction: 'asc'});
    expect(tieComponent.sortedTests().map((t) => t.id)).toEqual([
      'test_201',
      'test_202',
    ]);

    tieComponent.onSortChange({active: 'device', direction: 'asc'});
    expect(tieComponent.sortedTests().map((t) => t.id)).toEqual([
      'test_201',
      'test_202',
    ]);

    const emptyFixture = TestBed.createComponent(TestHostComponent);
    emptyFixture.componentInstance.job = {...mockJob, tests: undefined};
    emptyFixture.detectChanges();
    const emptyComponent: JobOverviewTab = emptyFixture.debugElement.query(
      By.directive(JobOverviewTab),
    ).componentInstance;
    expect(emptyComponent.sortedTests()).toEqual([]);
  });

  it('opens the time zone details of a timestamp on click', () => {
    const overlayContainer = TestBed.inject(OverlayContainer);
    const trigger: HTMLElement = fixture.nativeElement.querySelector(
      '.timestamp-interactive',
    );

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
