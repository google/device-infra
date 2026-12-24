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
import {MatTooltip} from '@angular/material/tooltip';
import {By} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {
  JobResult,
  JobStatus,
  TestOverviewData,
  TestResult,
  TestStatus,
} from '../../../../core/models/test_overview';
import {AccordionItem} from '../../../../shared/components/accordion_item/accordion_item';
import {IS_ASSISTANT_ENABLED} from '../../../../shared/components/diagnose_in_assistant/diagnose_in_assistant';
import {NavLink} from '../../../../shared/components/nav_link/nav_link';
import {getTestSummaryResultBadge} from '../../../../shared/composables/status_badge';
import {TooltipIfTruncatedDirective} from '../../../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';
import {ClipboardService} from '../../../../shared/services/clipboard_service';
import {dateUtils} from '../../../../shared/utils/date_utils';
import {TestOverviewTab} from './test_overview_tab';

/** localStorage key of the Sub-tests columns that the user picked. */
const SUB_TESTS_COLUMNS_STORAGE_KEY = 'mh_fe_v6_detail_columns_test_sub_tests';

@Component({
  imports: [TestOverviewTab],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<app-test-overview-tab [test]="test"></app-test-overview-tab>`,
})
class TestHostComponent {
  test!: TestOverviewData;
}

describe('TestOverviewTab Component', () => {
  const mockTest: TestOverviewData = {
    id: 'test_123',
    name: 'Example test execution',
    status: TestStatus.TEST_STATUS_DONE,
    result: TestResult.TEST_RESULT_PASS,
    job: {
      id: 'job_456',
      name: 'My Mobileharness Job',
      status: JobStatus.JOB_STATUS_DONE,
      result: JobResult.JOB_RESULT_PASS,
      spongeLink: 'http://sponge/mock-job-link',
    },
    devices: {
      device: [
        {
          id: 'device_01',
        },
      ],
    },
    host: {
      name: 'host-01.example.com',
      ip: '192.168.1.1',
    },
    executionDetails: {
      user: 'qiupingf',
      actualUser: 'qiupingf@google.com',
      createTime: '2026-06-08T03:00:00Z',
      startTime: '2026-06-08T03:01:00Z',
      endTime: '2026-06-08T03:05:00Z',
      updateTime: '2026-06-08T03:05:00Z',
    },
    properties: {
      'custom_prop_1': 'val1',
      'custom_prop_2': 'val2',
    },
  };

  let fixture: ComponentFixture<TestHostComponent>;
  let component: TestOverviewTab;

  beforeEach(async () => {
    window.localStorage.removeItem(SUB_TESTS_COLUMNS_STORAGE_KEY);
    await TestBed.configureTestingModule({
      imports: [TestHostComponent],
      providers: [
        provideNoopAnimations(),
        provideRouter([]),
        {provide: IS_ASSISTANT_ENABLED, useValue: () => true},
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TestHostComponent);
    fixture.componentInstance.test = mockTest;
    fixture.detectChanges();
    component = fixture.debugElement.query(
      By.directive(TestOverviewTab),
    ).componentInstance;
  });

  afterEach(() => {
    window.localStorage.removeItem(SUB_TESTS_COLUMNS_STORAGE_KEY);
  });

  it('should be created', () => {
    expect(component).toBeTruthy();
  });

  it('should list all overview nav items', () => {
    expect(component.overviewNavList()).toEqual([
      {id: 'overview-execution', label: 'Execution Details'},
      {id: 'overview-properties', label: 'Test Properties'},
    ]);
  });

  it('should show error details card if test error is present', () => {
    const errorTest: TestOverviewData = {
      ...mockTest,
      troubleshooting: {
        resultCause: {
          error: [{message: 'Fatal test crash', trace: 'Trace line 1'}],
        },
      },
    };
    fixture.componentInstance.test = errorTest;
    fixture.detectChanges();

    expect(component.overviewNavList()).toEqual([
      {id: 'overview-error', label: 'Error Details'},
      {id: 'overview-execution', label: 'Execution Details'},
      {id: 'overview-properties', label: 'Test Properties'},
    ]);
  });

  it('should filter properties based on search term', () => {
    component.propertiesSearchTerm.set('custom_prop_1');
    fixture.detectChanges();
    expect(component.filteredProperties()).toEqual([
      {key: 'custom_prop_1', value: 'val1'},
    ]);
  });

  it('should render http(s) property values as links and other values as text', () => {
    const spongeUrl = 'http://sponge2/00c8c57f-8e3a-4164-b6fa-8d7744108794';
    const antsUrl = 'https://ci.example.com/builds/tests/view?invocationId=I01';
    const genFileDir = '/tmp/mh_lab_gen_files/test_1';
    const linkTest: TestOverviewData = {
      ...mockTest,
      properties: {
        'ab_sponge_link': spongeUrl,
        'ants_link': antsUrl,
        'lab_test_gen_file_dir': genFileDir,
      },
    };
    fixture.componentInstance.test = linkTest;
    fixture.detectChanges();

    const rows = fixture.debugElement.queryAll(
      By.css('#overview-properties .data-block-row'),
    );
    expect(rows.length).toBe(3);

    const spongeLink = rows[0].query(By.css('dd a.property-link'));
    expect(spongeLink).toBeTruthy();
    expect(spongeLink.nativeElement.getAttribute('href')).toBe(spongeUrl);
    expect(spongeLink.nativeElement.getAttribute('target')).toBe('_blank');
    expect(spongeLink.nativeElement.getAttribute('rel')).toContain('noopener');
    expect(spongeLink.nativeElement.textContent.trim()).toBe(spongeUrl);

    const antsLink = rows[1].query(By.css('dd a.property-link'));
    expect(antsLink).toBeTruthy();
    expect(antsLink.nativeElement.getAttribute('href')).toBe(antsUrl);

    expect(rows[2].query(By.css('dd a'))).toBeNull();
    expect(rows[2].query(By.css('dd')).nativeElement.textContent.trim()).toBe(
      genFileDir,
    );
  });

  it('should show warning details card and list in nav if warnings are present', () => {
    const warningTest: TestOverviewData = {
      ...mockTest,
      troubleshooting: {
        warnings: {
          warning: [
            {message: 'Logcat daemon restarted'},
            {message: 'WARNING 1'},
            {message: 'WARNING 2'},
          ],
        },
      },
    };
    fixture.componentInstance.test = warningTest;
    fixture.detectChanges();

    expect(component.overviewNavList()).toEqual([
      {id: 'overview-warning', label: 'Warning Details'},
      {id: 'overview-execution', label: 'Execution Details'},
      {id: 'overview-properties', label: 'Test Properties'},
    ]);
  });

  it('should support multiple errors and warnings with count badges and accordion expansion toggle', () => {
    const multiTest: TestOverviewData = {
      ...mockTest,
      troubleshooting: {
        resultCause: {
          error: [
            {message: 'Error 1', trace: 'Trace 1'},
            {message: 'Error 2', trace: 'Trace 2'},
          ],
        },
        warnings: {
          warning: [{message: 'Warning 1'}, {message: 'Warning 2'}],
        },
      },
    };
    fixture.componentInstance.test = multiTest;
    fixture.detectChanges();

    expect(component.overviewNavList()).toEqual([
      {id: 'overview-error', label: 'Error Details'},
      {id: 'overview-warning', label: 'Warning Details'},
      {id: 'overview-execution', label: 'Execution Details'},
      {id: 'overview-properties', label: 'Test Properties'},
    ]);

    // Check count badges rendered in DOM
    const errorBadge = fixture.debugElement.query(By.css('.error-count-badge'));
    expect(errorBadge.nativeElement.textContent.trim()).toBe('2 errors');

    const warningBadge = fixture.debugElement.query(
      By.css('.warning-count-badge'),
    );
    expect(warningBadge.nativeElement.textContent.trim()).toBe('2 warnings');

    // Verify default signal expansion states on AccordionItem components (index 0 is expanded by default)
    const accordionItems = fixture.debugElement.queryAll(
      By.directive(AccordionItem),
    );
    expect(accordionItems.length).toBe(4); // 2 errors + 2 warnings

    const errorItem0 = accordionItems[0].componentInstance as AccordionItem;
    const errorItem1 = accordionItems[1].componentInstance as AccordionItem;
    expect(errorItem0.expanded()).toBeTrue();
    expect(errorItem1.expanded()).toBeFalse();

    // Toggle error index 1 and check signal updates
    errorItem1.toggle();
    expect(errorItem1.expanded()).toBeTrue();
    errorItem0.toggle();
    expect(errorItem0.expanded()).toBeFalse();

    // Verify warning accordion toggling
    const warningItem0 = accordionItems[2].componentInstance as AccordionItem;
    const warningItem1 = accordionItems[3].componentInstance as AccordionItem;
    expect(warningItem0.expanded()).toBeTrue();
    expect(warningItem1.expanded()).toBeFalse();
    warningItem1.toggle();
    expect(warningItem1.expanded()).toBeTrue();
    fixture.detectChanges();

    // Verify ARIA accessibility attributes on triggers
    const errorTrigger1 = fixture.debugElement.query(
      By.css('#error-panel-1-trigger'),
    );
    expect(errorTrigger1.nativeElement.getAttribute('aria-expanded')).toBe(
      'true',
    );
    expect(errorTrigger1.nativeElement.getAttribute('aria-controls')).toBe(
      'error-panel-1',
    );

    const errorPanel1 = fixture.debugElement.query(By.css('#error-panel-1'));
    expect(errorPanel1.nativeElement.getAttribute('role')).toBe('region');
    expect(errorPanel1.nativeElement.getAttribute('aria-labelledby')).toBe(
      'error-panel-1-trigger',
    );
  });

  it('should show sub-tests card and nav item when subTestsInfo has sub-tests', () => {
    const testWithSubTests: TestOverviewData = {
      ...mockTest,
      subTestsInfo: {
        rootTestId: 'test_123',
        subTests: {
          test: [
            {
              id: 'sub_01',
              name: 'SubTestCase1',
              status: TestStatus.TEST_STATUS_DONE,
              result: TestResult.TEST_RESULT_PASS,
            },
          ],
        },
      },
    };
    fixture.componentInstance.test = testWithSubTests;
    fixture.detectChanges();

    expect(component.overviewNavList()).toEqual([
      {id: 'test-sub-tests', label: 'Sub-tests'},
      {id: 'overview-execution', label: 'Execution Details'},
      {id: 'overview-properties', label: 'Test Properties'},
    ]);

    const subTestsCard = fixture.debugElement.query(By.css('#test-sub-tests'));
    expect(subTestsCard).not.toBeNull();
  });

  it('shows the MOSS result of a sub-test whose status stays NEW and has no Status column', () => {
    const testWithSubTests: TestOverviewData = {
      ...mockTest,
      subTestsInfo: {
        rootTestId: 'test_123',
        subTests: {
          test: [
            {
              id: 'sub_01',
              name: 'MoblyTest',
              status: TestStatus.TEST_STATUS_NEW,
              result: TestResult.TEST_RESULT_PASS,
            },
          ],
        },
      },
    };
    fixture.componentInstance.test = testWithSubTests;
    fixture.detectChanges();

    const subTestsCard = fixture.debugElement.query(By.css('#test-sub-tests'));
    expect(subTestsCard.query(By.css('th.mat-column-status'))).toBeNull();
    const resultCell = subTestsCard.query(By.css('td.mat-column-result'));
    expect(resultCell.nativeElement.textContent).toContain('Pass');
    expect(resultCell.nativeElement.textContent).not.toContain('N/A');
  });

  it('binds sub-test Host and Device NavLink configs with universe only when labUniverse is set', () => {
    const subTestWithHostAndDevices = {
      id: 'sub_01',
      name: 'MoblyTest',
      status: TestStatus.TEST_STATUS_DONE,
      result: TestResult.TEST_RESULT_PASS,
      host: {
        name: 'sub-host.example.com',
        ip: '10.0.0.2',
      },
      devices: {
        device: [{id: 'sub-dev-1'}],
      },
    };
    const emptyUniverseFixture = TestBed.createComponent(TestHostComponent);
    emptyUniverseFixture.componentInstance.test = {
      ...mockTest,
      labUniverse: '',
      subTestsInfo: {
        rootTestId: 'test_123',
        subTests: {test: [subTestWithHostAndDevices]},
      },
    };
    emptyUniverseFixture.detectChanges();

    const emptySubTestsCard = emptyUniverseFixture.debugElement.query(
      By.css('#test-sub-tests'),
    );
    const emptyHostLink = emptySubTestsCard
      .query(By.css('td.mat-column-host a'))
      .injector.get(NavLink);
    const emptyDeviceLink = emptySubTestsCard
      .query(By.css('td.mat-column-device a'))
      .injector.get(NavLink);
    expect(emptyHostLink.config()).toEqual({
      type: 'host',
      hostName: 'sub-host.example.com',
      hostIp: '10.0.0.2',
    });
    expect(emptyDeviceLink.config()).toEqual({
      type: 'device',
      hostName: 'sub-host.example.com',
      hostIp: '10.0.0.2',
      deviceId: 'sub-dev-1',
    });

    const atsUniverseFixture = TestBed.createComponent(TestHostComponent);
    atsUniverseFixture.componentInstance.test = {
      ...mockTest,
      labUniverse: 'ats_1',
      subTestsInfo: {
        rootTestId: 'test_123',
        subTests: {test: [subTestWithHostAndDevices]},
      },
    };
    atsUniverseFixture.detectChanges();

    const atsSubTestsCard = atsUniverseFixture.debugElement.query(
      By.css('#test-sub-tests'),
    );
    const atsHostLink = atsSubTestsCard
      .query(By.css('td.mat-column-host a'))
      .injector.get(NavLink);
    const atsDeviceLink = atsSubTestsCard
      .query(By.css('td.mat-column-device a'))
      .injector.get(NavLink);
    expect(atsHostLink.config()).toEqual({
      type: 'host',
      hostName: 'sub-host.example.com',
      hostIp: '10.0.0.2',
      universe: 'ats_1',
    });
    expect(atsDeviceLink.config()).toEqual({
      type: 'device',
      hostName: 'sub-host.example.com',
      hostIp: '10.0.0.2',
      deviceId: 'sub-dev-1',
      universe: 'ats_1',
    });
  });

  it('computes sub-test duration, start time, devices list, and result badge across edge cases', () => {
    expect(
      component.getTestDuration({
        id: 's1',
        name: 's1',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
      }),
    ).toBe('N/A');

    expect(
      component.getTestDuration({
        id: 's2',
        name: 's2',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: '2026-06-08T03:00:00Z',
        endTime: '2026-06-08T03:00:45Z',
      }),
    ).toBe('45s');

    expect(
      component.getTestDuration({
        id: 's3',
        name: 's3',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: '2026-06-08T03:00:00Z',
        endTime: '2026-06-08T03:02:05Z',
      }),
    ).toBe('2m 5s');

    expect(
      component.getTestDuration({
        id: 's4',
        name: 's4',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: '2026-06-08T03:00:00Z',
        endTime: '2026-06-08T04:02:03Z',
      }),
    ).toBe('1h 2m 3s');

    expect(
      component.getTestDuration({
        id: 's5',
        name: 's5',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: '2026-06-08T04:00:00Z',
        endTime: '2026-06-08T03:00:00Z',
      }),
    ).toBe('N/A');

    expect(
      component.getTestDuration({
        id: 's6',
        name: 's6',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: 'June 8, 2026 03:00:00 UTC',
        endTime: 'June 8, 2026 03:00:30 UTC',
      }),
    ).toBe('30s');

    expect(
      component.getTestDuration({
        id: 's7',
        name: 's7',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: 'not-a-date',
        endTime: 'also-not-a-date',
      }),
    ).toBe('N/A');

    expect(
      component.getTestDevicesList({
        id: 's1',
        name: 's1',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        devices: {device: [{id: 'dev-1'}, {id: 'dev-2'}]},
      }),
    ).toEqual(['dev-1', 'dev-2']);

    expect(
      component.getTestDevicesList({
        id: 's2',
        name: 's2',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
      }),
    ).toEqual([]);

    expect(
      component.getTestResultBadge({
        id: 's1',
        name: 's1',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_UNSPECIFIED,
      }),
    ).toBeNull();

    expect(
      getTestSummaryResultBadge(
        {
          id: 's1',
          name: 's1',
          status: TestStatus.TEST_STATUS_RUNNING,
          result: TestResult.TEST_RESULT_PASS,
        },
        {requireDoneStatus: true},
      ),
    ).toBeNull();

    expect(
      getTestSummaryResultBadge(
        {
          id: 's1',
          name: 's1',
          status: TestStatus.TEST_STATUS_DONE,
          result: TestResult.TEST_RESULT_UNSPECIFIED,
        },
        {requireDoneStatus: true},
      ),
    ).toBeNull();

    expect(
      getTestSummaryResultBadge(
        {
          id: 's1',
          name: 's1',
          status: TestStatus.TEST_STATUS_DONE,
          result: TestResult.TEST_RESULT_PASS,
        },
        {requireDoneStatus: true},
      )?.text,
    ).toBe('Pass');

    expect(
      component.getTestStartTime({
        id: 's1',
        name: 's1',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
      }),
    ).toBe('N/A');

    expect(
      component.getTestStartTime({
        id: 's2',
        name: 's2',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: 'invalid-timestamp',
      }),
    ).toBe('invalid-timestamp');

    expect(
      component.getTestStartTime({
        id: 's3',
        name: 's3',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: '2026-06-08T03:01:00Z',
      }),
    ).toBe(dateUtils.formatDetailedLocal(new Date('2026-06-08T03:01:00Z')));

    expect(
      component.getTestStartTime({
        id: 's4',
        name: 's4',
        status: TestStatus.TEST_STATUS_DONE,
        result: TestResult.TEST_RESULT_PASS,
        startTime: '2026-06-08T05:01:00+02:00',
      }),
    ).toBe(
      dateUtils.formatDetailedLocal(new Date('2026-06-08T05:01:00+02:00')),
    );
  });

  it('tracks copied sub-test ID state and resets after 2 seconds', () => {
    jasmine.clock().install();
    try {
      const clipboard = TestBed.inject(ClipboardService);
      const copySpy = spyOn(clipboard, 'copyToClipboard').and.returnValue(true);

      component.copyTestId('sub_01');
      expect(component.copiedTestIds()['sub_01']).toBeTrue();

      jasmine.clock().tick(1000);
      component.copyTestId('sub_01');
      jasmine.clock().tick(1000);
      expect(component.copiedTestIds()['sub_01']).toBeTrue();

      jasmine.clock().tick(1000);
      expect(component.copiedTestIds()['sub_01']).toBeFalse();

      copySpy.and.returnValue(false);
      component.copyTestId('sub_02');
      expect(component.copiedTestIds()['sub_02']).toBeUndefined();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('shows Diagnose in Assistant in Error Details only when finished with a failing result', () => {
    const runningFixture = TestBed.createComponent(TestHostComponent);
    runningFixture.componentInstance.test = {
      ...mockTest,
      status: TestStatus.TEST_STATUS_RUNNING,
      result: TestResult.TEST_RESULT_FAIL,
      troubleshooting: {
        resultCause: {error: [{message: 'Crash'}]},
      },
    };
    runningFixture.detectChanges();
    expect(
      runningFixture.nativeElement.querySelector(
        '#overview-error a.diagnose-chip',
      ),
    ).toBeNull();

    const failedFixture = TestBed.createComponent(TestHostComponent);
    failedFixture.componentInstance.test = {
      ...mockTest,
      status: TestStatus.TEST_STATUS_DONE,
      result: TestResult.TEST_RESULT_FAIL,
      troubleshooting: {
        resultCause: {error: [{message: 'Crash'}]},
      },
    };
    failedFixture.detectChanges();
    const chip = failedFixture.nativeElement.querySelector(
      '#overview-error .title-container a.diagnose-chip',
    ) as HTMLAnchorElement;
    expect(chip).not.toBeNull();
    expect(chip.getAttribute('href')).toContain(
      'q=Why%20did%20test%20test_123%20(Example%20test%20execution)%20fail%3F',
    );

    const subTestFixture = TestBed.createComponent(TestHostComponent);
    subTestFixture.componentInstance.test = {
      ...mockTest,
      id: 'sub_01',
      name: 'SubTestCase1',
      status: TestStatus.TEST_STATUS_NEW,
      result: TestResult.TEST_RESULT_FAIL,
      subTestsInfo: {rootTestId: 'test_123'},
      troubleshooting: {
        resultCause: {error: [{message: 'Sub-test failed'}]},
      },
    };
    subTestFixture.detectChanges();
    const subChip = subTestFixture.nativeElement.querySelector(
      '#overview-error .title-container a.diagnose-chip',
    ) as HTMLAnchorElement;
    expect(subChip).not.toBeNull();
    expect(subChip.getAttribute('href')).toContain(
      'q=Why%20did%20test%20sub_01%20(SubTestCase1)%20fail%3F',
    );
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

  describe('Sub-tests quick filters and Maximize', () => {
    function subTestsCard(): HTMLElement {
      return fixture.nativeElement.querySelector(
        '#test-sub-tests',
      ) as HTMLElement;
    }

    function subTestRowIds(): string[] {
      return Array.from(
        subTestsCard().querySelectorAll('tbody .test-id-link'),
        (link) => link.textContent!.trim(),
      );
    }

    beforeEach(() => {
      fixture.componentInstance.test = {
        ...mockTest,
        subTestsInfo: {
          rootTestId: 'test_123',
          subTests: {
            test: [
              {
                id: 'sub_01',
                name: 'CameraVideoTest',
                status: TestStatus.TEST_STATUS_DONE,
                result: TestResult.TEST_RESULT_PASS,
              },
              {
                id: 'sub_02',
                name: 'CameraCaptureTest',
                status: TestStatus.TEST_STATUS_DONE,
                result: TestResult.TEST_RESULT_FAIL,
              },
              {
                id: 'sub_03',
                name: 'AudioPlaybackTest',
                status: TestStatus.TEST_STATUS_DONE,
                result: TestResult.TEST_RESULT_PASS,
                host: {name: 'lab-host-7.example.com', ip: '10.0.0.7'},
                devices: {device: [{id: 'pixel-dev-9'}]},
              },
            ],
          },
        },
      };
      fixture.detectChanges();
    });

    it('filters by text, including the result, host, and devices, and shows the count in the card header', () => {
      component.subTestsFilter.searchText.set('camera');
      fixture.detectChanges();

      expect(subTestRowIds()).toEqual(['sub_01', 'sub_02']);
      expect(
        subTestsCard()
          .querySelector('.header-right .overview-table-showing-count')
          ?.textContent?.trim(),
      ).toBe('Showing 2 of 3 sub-tests');

      component.subTestsFilter.searchText.set('camera pass');
      fixture.detectChanges();

      expect(subTestRowIds()).toEqual(['sub_01']);

      component.subTestsFilter.searchText.set('lab-host-7');
      fixture.detectChanges();

      expect(subTestRowIds()).toEqual(['sub_03']);

      component.subTestsFilter.searchText.set('pixel-dev-9');
      fixture.detectChanges();

      expect(subTestRowIds()).toEqual(['sub_03']);

      component.subTestsFilter.searchText.set('no-such-sub-test');
      fixture.detectChanges();

      expect(
        subTestsCard().querySelector('app-overview-table-empty-state')
          ?.textContent,
      ).toContain('No sub-tests match your filters.');
    });

    it('maximizes the card in place and restores it on Escape', () => {
      (
        subTestsCard().querySelector(
          'button[aria-label="Maximize table"]',
        ) as HTMLButtonElement
      ).click();
      fixture.detectChanges();

      expect(component.subTestsMaximized()).toBeTrue();
      expect(subTestsCard().classList).toContain('is-maximized');

      subTestsCard()
        .querySelector('button[aria-label="Restore table"]')!
        .dispatchEvent(
          new KeyboardEvent('keydown', {
            key: 'Escape',
            bubbles: true,
            cancelable: true,
          }),
        );
      fixture.detectChanges();

      expect(component.subTestsMaximized()).toBeFalse();
      expect(subTestsCard().classList).not.toContain('is-maximized');
    });

    it('keeps the quick filter and Maximize while the same test reloads and resets them for another test', () => {
      const testWithSubTests = fixture.componentInstance.test;
      component.subTestsFilter.searchText.set('camera');
      component.subTestsMaximized.set(true);
      fixture.detectChanges();
      const hostChangeDetector =
        fixture.debugElement.injector.get(ChangeDetectorRef);

      fixture.componentInstance.test = {...testWithSubTests};
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(component.subTestsMaximized()).toBeTrue();
      expect(component.subTestsFilter.searchText()).toBe('camera');
      expect(subTestsCard().classList).toContain('is-maximized');

      fixture.componentInstance.test = {...testWithSubTests, id: 'test_67890'};
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(component.subTestsFilter.searchText()).toBe('');
      expect(component.subTestsMaximized()).toBeFalse();
      expect(subTestsCard().classList).not.toContain('is-maximized');
    });

    it('does not bring the Sub-tests card back maximized after a reload leaves it without rows', () => {
      const testWithSubTests = fixture.componentInstance.test;
      component.subTestsMaximized.set(true);
      fixture.detectChanges();
      const hostChangeDetector =
        fixture.debugElement.injector.get(ChangeDetectorRef);

      fixture.componentInstance.test = {
        ...testWithSubTests,
        subTestsInfo: {rootTestId: 'test_123', subTests: {test: []}},
      };
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(subTestsCard()).toBeNull();

      fixture.componentInstance.test = {...testWithSubTests};
      hostChangeDetector.markForCheck();
      fixture.detectChanges();

      expect(component.subTestsMaximized()).toBeFalse();
      expect(subTestsCard().classList).not.toContain('is-maximized');
    });
  });

  describe('Sub-tests columns', () => {
    const LONG_ROOT_CAUSE =
      'TEST_FAILURE: expected the camera preview to start within 5 seconds, but no frame arrived before the timeout on pixel-dev-9';
    const INFRA_ROOT_CAUSE = 'INFRA_ERROR: Device disconnected during test';
    // Listed in the server's order.
    const testWithRootCauses: TestOverviewData = {
      ...mockTest,
      subTestsInfo: {
        rootTestId: 'test_123',
        subTests: {
          test: [
            {
              id: 'sub_01',
              name: 'CameraVideoTest',
              status: TestStatus.TEST_STATUS_DONE,
              result: TestResult.TEST_RESULT_FAIL,
              host: {name: 'lab-host-7.example.com', ip: '10.0.0.7'},
              rootCause: LONG_ROOT_CAUSE,
            },
            {
              id: 'sub_02',
              name: 'CameraCaptureTest',
              status: TestStatus.TEST_STATUS_DONE,
              result: TestResult.TEST_RESULT_PASS,
              host: {name: 'lab-host-9.example.com', ip: '10.0.0.9'},
            },
            {
              id: 'sub_03',
              name: 'AudioPlaybackTest',
              status: TestStatus.TEST_STATUS_DONE,
              result: TestResult.TEST_RESULT_ERROR,
              host: {name: 'lab-host-8.example.com', ip: '10.0.0.8'},
              rootCause: INFRA_ROOT_CAUSE,
            },
          ],
        },
      },
    };
    let loader: HarnessLoader;

    function subTestsCard(): HTMLElement {
      return fixture.nativeElement.querySelector(
        '#test-sub-tests',
      ) as HTMLElement;
    }

    function headerLabels(): string[] {
      return Array.from(subTestsCard().querySelectorAll('thead th'), (th) =>
        th.textContent!.trim(),
      );
    }

    function subTestRowIds(): string[] {
      return Array.from(
        subTestsCard().querySelectorAll('tbody .test-id-link'),
        (link) => link.textContent!.trim(),
      );
    }

    function setColumnShown(id: string, shown: boolean) {
      component.subTestsColumns.setShown(id, shown);
      fixture.detectChanges();
    }

    beforeEach(() => {
      loader = TestbedHarnessEnvironment.loader(fixture);
      fixture.componentInstance.test = testWithRootCauses;
      fixture.debugElement.injector.get(ChangeDetectorRef).markForCheck();
      fixture.detectChanges();
    });

    it('lists the Sub-tests columns in the Columns menu, with Root Cause unchecked after Result', async () => {
      const menu = await loader.getHarness(
        MatMenuHarness.with({selector: '#test-sub-tests .columns-button'}),
      );
      await menu.open();
      const rows = Array.from(
        TestBed.inject(OverlayContainer)
          .getContainerElement()
          .querySelectorAll('[role="menuitemcheckbox"]'),
      );

      expect(
        rows.map((row) =>
          row.querySelector('.column-option-label')!.textContent!.trim(),
        ),
      ).toEqual([
        'Test ID',
        'Test Name',
        'Result',
        'Root Cause',
        'Start Time',
        'Duration',
        'Host',
        'Device(s)',
      ]);
      expect(rows.map((row) => row.getAttribute('aria-checked'))).toEqual([
        'true',
        'true',
        'true',
        'false',
        'true',
        'true',
        'true',
        'true',
      ]);
      expect(await (await menu.getItems())[0].isDisabled()).toBeTrue();
    });

    it('shows Root Cause right after Result on one line, with the full text in a tooltip and N/A when empty', () => {
      expect(headerLabels()).not.toContain('Root Cause');

      setColumnShown('rootCause', true);

      expect(headerLabels()).toEqual([
        'Test ID',
        'Test Name',
        'Result',
        'Root Cause',
        'Start Time',
        'Duration',
        'Host',
        'Device(s)',
      ]);
      expect(
        Array.from(
          subTestsCard().querySelectorAll('tbody td.mat-column-rootCause'),
          (cell) => cell.textContent!.trim(),
        ),
      ).toEqual([LONG_ROOT_CAUSE, 'N/A', INFRA_ROOT_CAUSE]);
      const rootCauseText = fixture.debugElement.query(
        By.css('#test-sub-tests .root-cause-text'),
      );
      expect(rootCauseText.injector.get(MatTooltip).message).toBe(
        LONG_ROOT_CAUSE,
      );
      expect(
        rootCauseText.injector.get(TooltipIfTruncatedDirective, null),
      ).not.toBeNull();
      expect(getComputedStyle(rootCauseText.nativeElement).textOverflow).toBe(
        'ellipsis',
      );
      expect(
        JSON.parse(window.localStorage.getItem(SUB_TESTS_COLUMNS_STORAGE_KEY)!),
      ).toContain('rootCause');
    });

    it('removes the header and cells of a hidden column', () => {
      setColumnShown('host', false);

      expect(headerLabels()).not.toContain('Host');
      expect(subTestsCard().querySelector('.mat-column-host')).toBeNull();
      expect(subTestRowIds()).toEqual(['sub_01', 'sub_02', 'sub_03']);
    });

    it('matches a phrase that only a Root Cause holds only while Root Cause shows', () => {
      component.subTestsFilter.searchText.set('camera preview');
      fixture.detectChanges();

      expect(subTestRowIds()).toEqual([]);
      expect(
        subTestsCard().querySelector('app-overview-table-empty-state')
          ?.textContent,
      ).toContain('No sub-tests match your filters.');

      setColumnShown('rootCause', true);

      expect(subTestRowIds()).toEqual(['sub_01']);
      expect(
        subTestsCard()
          .querySelector('.overview-table-showing-count')
          ?.textContent?.trim(),
      ).toBe('Showing 1 of 3 sub-tests');

      setColumnShown('rootCause', false);

      expect(subTestRowIds()).toEqual([]);

      component.subTestsFilter.searchText.set('lab-host-9');
      fixture.detectChanges();

      expect(subTestRowIds()).toEqual(['sub_02']);

      setColumnShown('host', false);

      expect(subTestRowIds()).toEqual([]);
    });
  });
});
