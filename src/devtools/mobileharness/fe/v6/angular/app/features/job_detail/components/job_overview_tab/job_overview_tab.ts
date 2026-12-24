import {KeyValuePipe} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  input,
  linkedSignal,
  signal,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';
import {MatSortModule, Sort, SortDirection} from '@angular/material/sort';
import {MatTableModule} from '@angular/material/table';
import {MatTooltipModule} from '@angular/material/tooltip';
import {RouterLink} from '@angular/router';

import {JobOverviewData} from '../../../../core/models/job_overview';
import {
  getTestSummaryDevicesList,
  TestSummary,
} from '../../../../core/models/test_overview';
import {isHttpUrl} from '../../../../core/utils/url_utils';
import {AccordionItem} from '../../../../shared/components/accordion_item/accordion_item';
import {
  DiagnoseInAssistant,
  executionDiagnosePrompt,
  namedExecutionSubject,
} from '../../../../shared/components/diagnose_in_assistant/diagnose_in_assistant';
import {InfoCard} from '../../../../shared/components/info_card/info_card';
import {
  MasterDetailLayout,
  NavItem,
} from '../../../../shared/components/master_detail_layout/master_detail_layout';
import {NavLink} from '../../../../shared/components/nav_link/nav_link';
import {
  createOverviewTableColumns,
  OverviewTableColumn,
} from '../../../../shared/components/overview_table_filter/overview_table_columns';
import {OverviewTableColumnsMenu} from '../../../../shared/components/overview_table_filter/overview_table_columns_menu';
import {OverviewTableEmptyState} from '../../../../shared/components/overview_table_filter/overview_table_empty_state';
import {createOverviewTableFilter} from '../../../../shared/components/overview_table_filter/overview_table_filter';
import {OverviewTableFilterBar} from '../../../../shared/components/overview_table_filter/overview_table_filter_bar';
import {TimestampDisplay} from '../../../../shared/components/timestamp_display/timestamp_display';
import {useCopiedIds} from '../../../../shared/composables/copy';
import {createSearchFilter} from '../../../../shared/composables/search_filter';
import {
  getTestStatusBadge,
  getTestSummaryResultBadge,
} from '../../../../shared/composables/status_badge';
import {
  createTimestampInfoMap,
  formatExecutionDuration,
  formatExecutionStartTime,
  STANDARD_TIMESTAMP_KEYS,
} from '../../../../shared/composables/timestamp_info';
import {TooltipIfTruncatedDirective} from '../../../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';
import {dateUtils} from '../../../../shared/utils/date_utils';

/** localStorage key of the Child Tests columns that the user picked. */
const CHILD_TESTS_COLUMNS_STORAGE_KEY =
  'mh_fe_v6_detail_columns_job_child_tests';

/** Columns of the Child Tests table, in table order. */
const CHILD_TEST_COLUMNS: readonly OverviewTableColumn[] = [
  {id: 'id', label: 'Test ID', locked: true},
  {id: 'name', label: 'Test Name'},
  {id: 'status', label: 'Status'},
  {id: 'result', label: 'Result'},
  {id: 'rootCause', label: 'Root Cause', hiddenByDefault: true},
  {id: 'startTime', label: 'Start Time'},
  {id: 'duration', label: 'Duration'},
  {id: 'host', label: 'Host'},
  {id: 'device', label: 'Device(s)'},
];

/** Component for rendering the job overview tab content. */
@Component({
  selector: 'app-job-overview-tab',
  imports: [
    KeyValuePipe,
    FormsModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatIconModule,
    MatSortModule,
    MatTableModule,
    MatTooltipModule,
    RouterLink,
    InfoCard,
    DiagnoseInAssistant,
    MasterDetailLayout,
    AccordionItem,
    NavLink,
    OverviewTableColumnsMenu,
    OverviewTableEmptyState,
    OverviewTableFilterBar,
    TimestampDisplay,
    TooltipIfTruncatedDirective,
  ],
  templateUrl: './job_overview_tab.ng.html',
  styleUrl: './job_overview_tab.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class JobOverviewTab {
  readonly job = input.required<JobOverviewData>();

  /**
   * The Child Tests columns that show, picked in the Columns menu. The choice
   * is saved in localStorage while it differs from the default, which hides
   * Root Cause.
   */
  readonly childTestsColumns = createOverviewTableColumns(
    CHILD_TEST_COLUMNS,
    CHILD_TESTS_COLUMNS_STORAGE_KEY,
  );

  private readonly testIdCopy = useCopiedIds('Test ID copied to clipboard!');
  readonly copiedTestIds = this.testIdCopy.copiedIds;
  readonly copyTestId = this.testIdCopy.copyId;
  readonly getTestDevicesList = getTestSummaryDevicesList;
  readonly sortColumn = signal<string>('');
  readonly sortDirection = signal<SortDirection>('');

  readonly sortedTests = computed<TestSummary[]>(() => {
    const tests = this.job().tests?.test ?? [];
    const column = this.sortColumn();
    const direction = this.sortDirection();
    if (!column || !direction) {
      return tests;
    }
    return [...tests].sort((a, b) =>
      this.compareTests(a, b, column, direction),
    );
  });

  /** The shown job's ID, which Maximize and the quick filters reset on. */
  private readonly jobId = computed(() => this.job().id);

  /**
   * Whether the Child Tests card is maximized. It stays on while the same job
   * reloads and resets for another job or when the job has no child tests.
   */
  readonly childTestsMaximized = linkedSignal({
    source: this.jobId,
    computation: () => false,
  });

  /**
   * Text quick filter over the sorted Child Tests, so filtered rows keep the
   * chosen sort order. It matches only the shown columns among ID, name,
   * status, result, root cause, host, and devices, and resets for each job.
   */
  readonly childTestsFilter = createOverviewTableFilter(this.sortedTests, {
    getSearchText: (test) => this.getChildTestSearchText(test),
    itemNoun: 'tests',
    resetKey: this.jobId,
  });

  private readonly propertiesFilter = createSearchFilter<string>(
    computed(() => this.job().properties),
  );
  readonly propertiesSearchTerm = this.propertiesFilter.searchTerm;
  readonly hasProperties = this.propertiesFilter.hasData;
  readonly filteredProperties = this.propertiesFilter.filteredData;
  /** Whether a property value is an http(s) URL to render as a link. */
  readonly isHttpUrl = isHttpUrl;
  readonly timestampKeys = STANDARD_TIMESTAMP_KEYS;
  private readonly executionDetails = computed(
    () => this.job().executionDetails,
  );
  readonly diagnosePrompt = computed(() => {
    const j = this.job();
    return executionDiagnosePrompt(
      namedExecutionSubject('job', j.id, j.name),
      j.status,
      j.result,
    );
  });
  readonly overviewNavList = computed(() => {
    const job = this.job();
    const list: NavItem[] = [];
    const errors = job.troubleshooting?.resultCause?.error;
    const warnings = job.troubleshooting?.warnings?.warning;
    if (errors && errors.length > 0) {
      list.push({id: 'overview-error', label: 'Error Details'});
    }
    if (warnings && warnings.length > 0) {
      list.push({id: 'overview-warning', label: 'Warning Details'});
    }
    const tests = job.tests?.test;
    if (tests && tests.length > 0) {
      list.push({id: 'job-tests', label: 'Child Tests'});
    }
    list.push({id: 'overview-execution', label: 'Execution Details'});
    list.push({id: 'overview-config', label: 'Job Configuration'});
    list.push({id: 'overview-properties', label: 'Job Properties'});
    return list;
  });

  readonly timestampInfoMap = createTimestampInfoMap(
    this.executionDetails,
    this.timestampKeys,
  );

  readonly isMultiDevice = computed(() => {
    const devices = this.job().config.devices?.device || [];
    return devices.length > 1;
  });

  readonly jobSettingsMap = computed(() => {
    const job = this.job();
    const settings = job.config.settings || {};
    const result: Record<string, string> = {};

    if (settings.priority) {
      result['Job Priority'] = settings.priority;
    }
    if (settings.totalTestCount !== undefined) {
      result['Total Test Count'] = String(settings.totalTestCount);
    }
    if (settings.jobTimeoutSec !== undefined) {
      result['Job Timeout(s)'] = String(settings.jobTimeoutSec);
    }
    if (settings.testTimeoutSec !== undefined) {
      result['Test Timeout(s)'] = String(settings.testTimeoutSec);
    }
    if (settings.startTimeoutSec !== undefined) {
      result['Start Timeout(s)'] = String(settings.startTimeoutSec);
    }
    if (settings.testAttempts !== undefined) {
      result['Test Attempts'] = String(settings.testAttempts);
    }
    if (settings.forceRetry !== undefined) {
      result['Force Retry'] = String(settings.forceRetry);
    }
    if (settings.retryLevel) {
      result['Retry Level'] = settings.retryLevel;
    }
    return result;
  });

  readonly hasJobSettings = computed(() => {
    return Object.keys(this.jobSettingsMap()).length > 0;
  });

  readonly hasJobParams = computed(() => {
    const params = this.job().config.params;
    return params && Object.keys(params).length > 0;
  });

  readonly hasDimensions = computed(() => {
    const devices = this.job().config.devices?.device || [];
    const dims = devices[0]?.dimensions;
    return dims && Object.keys(dims).length > 0;
  });

  readonly deviceRequirementsBasic = computed(() => {
    const firstDev = this.job().config.devices?.device?.[0];
    return {
      deviceType: firstDev?.deviceType ?? '',
      driver: firstDev?.driver ?? '',
      decorators: firstDev?.decorators ?? [],
    };
  });

  constructor() {
    // The Child Tests card leaves the DOM with its last row, so nothing reads
    // the lazy `childTestsMaximized` while the job has no child tests. Restore
    // it eagerly, or rows coming back for the same job would show it maximized.
    effect(() => {
      if ((this.job().tests?.test?.length ?? 0) === 0) {
        this.childTestsMaximized.set(false);
      }
    });

    // Hiding the sorted column in the Columns menu puts the Child Tests back in
    // the server's order and clears the header arrow; hiding any other column
    // keeps the sort.
    effect(() => {
      const column = this.sortColumn();
      if (
        column &&
        !this.childTestsColumns.displayedColumns().includes(column)
      ) {
        this.sortColumn.set('');
        this.sortDirection.set('');
      }
    });
  }

  private getTestDurationSec(test: TestSummary): number | null {
    const startMs = this.parseTimestampMs(test.startTime);
    const endMs = this.parseTimestampMs(test.endTime);
    if (startMs === null || endMs === null) return null;
    return Math.round((endMs - startMs) / 1000);
  }

  getTestDuration(test: TestSummary): string {
    return formatExecutionDuration(test.startTime, test.endTime);
  }

  private parseTimestampMs(timestamp?: string): number | null {
    if (!timestamp) return null;
    return dateUtils.parseUtcTimestamp(timestamp).getTime();
  }

  onSortChange(sort: Sort): void {
    this.sortColumn.set(sort.active);
    this.sortDirection.set(sort.direction);
  }

  private compareTests(
    a: TestSummary,
    b: TestSummary,
    column: string,
    direction: 'asc' | 'desc',
  ): number {
    const dir = direction === 'asc' ? 1 : -1;
    let cmp = 0;

    switch (column) {
      case 'id':
        cmp = this.compareStrings(a.id, b.id, dir);
        break;
      case 'name':
        cmp = this.compareStrings(a.name, b.name, dir);
        break;
      case 'status':
        cmp = this.compareStrings(
          this.getTestStatusBadge(a).text,
          this.getTestStatusBadge(b).text,
          dir,
        );
        break;
      case 'result':
        cmp = this.compareNullableStrings(
          this.getTestResultBadge(a)?.text ?? null,
          this.getTestResultBadge(b)?.text ?? null,
          dir,
        );
        break;
      case 'startTime':
        cmp = this.compareNullableNumbers(
          this.parseTimestampMs(a.startTime),
          this.parseTimestampMs(b.startTime),
          dir,
        );
        break;
      case 'duration':
        cmp = this.compareNullableNumbers(
          this.getTestDurationSec(a),
          this.getTestDurationSec(b),
          dir,
        );
        break;
      case 'host':
        cmp = this.compareNullableStrings(
          a.host?.name || null,
          b.host?.name || null,
          dir,
        );
        break;
      case 'device':
        cmp = this.compareNullableStrings(
          this.getTestDevicesList(a).join(', ') || null,
          this.getTestDevicesList(b).join(', ') || null,
          dir,
        );
        break;
      case 'rootCause':
        cmp = this.compareNullableStrings(
          a.rootCause || null,
          b.rootCause || null,
          dir,
        );
        break;
      default:
        break;
    }

    return cmp !== 0 ? cmp : this.compareStrings(a.id, b.id, 1);
  }

  private compareStrings(a: string, b: string, dir: number): number {
    return (
      a.localeCompare(b, undefined, {
        numeric: true,
        sensitivity: 'base',
      }) * dir
    );
  }

  private compareNullableStrings(
    a: string | null,
    b: string | null,
    dir: number,
  ): number {
    if (a === null && b === null) return 0;
    if (a === null) return 1;
    if (b === null) return -1;
    return this.compareStrings(a, b, dir);
  }

  private compareNullableNumbers(
    a: number | null,
    b: number | null,
    dir: number,
  ): number {
    if (a === null && b === null) return 0;
    if (a === null) return 1;
    if (b === null) return -1;
    return (a - b) * dir;
  }

  getTestStatusBadge(test: TestSummary) {
    return getTestStatusBadge(test.status);
  }

  getTestResultBadge(test: TestSummary) {
    return getTestSummaryResultBadge(test, {requireDoneStatus: true});
  }

  getTestStartTime(test: TestSummary): string {
    return formatExecutionStartTime(test.startTime);
  }

  /**
   * Returns the text that the quick filter matches for a child test: what its
   * shown ID, name, status, result, root cause, host, and devices cells say.
   * Times and durations are not matched.
   */
  private getChildTestSearchText(test: TestSummary): string {
    return this.childTestsColumns
      .displayedColumns()
      .map((column) => {
        switch (column) {
          case 'id':
            return test.id;
          case 'name':
            return test.name;
          case 'status':
            return this.getTestStatusBadge(test).text;
          case 'result':
            return this.getTestResultBadge(test)?.text ?? '';
          case 'rootCause':
            return test.rootCause ?? '';
          case 'host':
            return test.host?.name ?? '';
          case 'device':
            return this.getTestDevicesList(test).join(' ');
          default:
            return '';
        }
      })
      .join(' ');
  }
}
