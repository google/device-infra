import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  input,
  linkedSignal,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';
import {MatTableModule} from '@angular/material/table';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  getTestSummaryDevicesList,
  TestOverviewData,
  TestStatus,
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
import {getTestSummaryResultBadge} from '../../../../shared/composables/status_badge';
import {
  createTimestampInfoMap,
  formatExecutionDuration,
  formatExecutionStartTime,
  STANDARD_TIMESTAMP_KEYS,
} from '../../../../shared/composables/timestamp_info';
import {TooltipIfTruncatedDirective} from '../../../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';

/** localStorage key of the Sub-tests columns that the user picked. */
const SUB_TESTS_COLUMNS_STORAGE_KEY = 'mh_fe_v6_detail_columns_test_sub_tests';

/** Columns of the Sub-tests table, in table order. */
const SUB_TEST_COLUMNS: readonly OverviewTableColumn[] = [
  {id: 'id', label: 'Test ID', locked: true},
  {id: 'name', label: 'Test Name'},
  {id: 'result', label: 'Result'},
  {id: 'rootCause', label: 'Root Cause', hiddenByDefault: true},
  {id: 'startTime', label: 'Start Time'},
  {id: 'duration', label: 'Duration'},
  {id: 'host', label: 'Host'},
  {id: 'device', label: 'Device(s)'},
];

const NAV_ITEM_ERROR: NavItem = {id: 'overview-error', label: 'Error Details'};
const NAV_ITEM_WARNING: NavItem = {
  id: 'overview-warning',
  label: 'Warning Details',
};
const NAV_ITEM_SUB_TESTS: NavItem = {
  id: 'test-sub-tests',
  label: 'Sub-tests',
};
const NAV_ITEM_EXECUTION: NavItem = {
  id: 'overview-execution',
  label: 'Execution Details',
};
const NAV_ITEM_PROPERTIES: NavItem = {
  id: 'overview-properties',
  label: 'Test Properties',
};

/** Component for rendering the test overview tab content. */
@Component({
  selector: 'app-test-overview-tab',
  imports: [
    FormsModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatIconModule,
    MatTableModule,
    MatTooltipModule,
    AccordionItem,
    DiagnoseInAssistant,
    InfoCard,
    MasterDetailLayout,
    NavLink,
    OverviewTableColumnsMenu,
    OverviewTableEmptyState,
    OverviewTableFilterBar,
    TimestampDisplay,
    TooltipIfTruncatedDirective,
  ],
  templateUrl: './test_overview_tab.ng.html',
  styleUrl: './test_overview_tab.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TestOverviewTab {
  /** The target test overview data passed from the parent component. */
  readonly test = input.required<TestOverviewData>();

  private readonly testIdCopy = useCopiedIds('Test ID copied to clipboard!');
  readonly copiedTestIds = this.testIdCopy.copiedIds;
  readonly copyTestId = this.testIdCopy.copyId;
  readonly getTestDevicesList = getTestSummaryDevicesList;

  readonly rootTestId = computed(
    () => this.test().subTestsInfo?.rootTestId || this.test().id,
  );

  readonly diagnosePrompt = computed(() => {
    const t = this.test();
    const status =
      this.rootTestId() !== t.id ? TestStatus.TEST_STATUS_DONE : t.status;
    return executionDiagnosePrompt(
      namedExecutionSubject('test', t.id, t.name),
      status,
      t.result,
    );
  });

  readonly subTestsList = computed(
    () => this.test().subTestsInfo?.subTests?.test ?? [],
  );

  /** The shown test's ID, which Maximize and the quick filters reset on. */
  private readonly testId = computed(() => this.test().id);

  /**
   * Whether the Sub-tests card is maximized. It stays on while the same test
   * reloads and resets for another test or when the test has no sub-tests.
   */
  readonly subTestsMaximized = linkedSignal({
    source: this.testId,
    computation: () => false,
  });

  /**
   * The Sub-tests columns that show, picked in the Columns menu. The choice is
   * saved in localStorage while it differs from the default, which hides Root
   * Cause.
   */
  readonly subTestsColumns = createOverviewTableColumns(
    SUB_TEST_COLUMNS,
    SUB_TESTS_COLUMNS_STORAGE_KEY,
  );

  /**
   * Text quick filter over the Sub-tests. It matches only the shown columns
   * among ID, name, result, root cause, host, and devices, and resets per test.
   */
  readonly subTestsFilter = createOverviewTableFilter(this.subTestsList, {
    getSearchText: (subTest) => this.getSubTestSearchText(subTest),
    itemNoun: 'sub-tests',
    resetKey: this.testId,
  });

  private readonly propertiesFilter = createSearchFilter(
    computed(() => this.test().properties),
  );
  readonly propertiesSearchTerm = this.propertiesFilter.searchTerm;
  readonly hasProperties = this.propertiesFilter.hasData;
  readonly filteredProperties = this.propertiesFilter.filteredData;
  /** Whether a property value is an http(s) URL to render as a link. */
  readonly isHttpUrl = isHttpUrl;

  readonly overviewNavList = computed((): NavItem[] => {
    const troubleshooting = this.test().troubleshooting;
    const hasErrors = (troubleshooting?.resultCause?.error?.length ?? 0) > 0;
    const hasWarnings = (troubleshooting?.warnings?.warning?.length ?? 0) > 0;
    const hasSubTests = this.subTestsList().length > 0;

    return [
      ...(hasErrors ? [NAV_ITEM_ERROR] : []),
      ...(hasWarnings ? [NAV_ITEM_WARNING] : []),
      ...(hasSubTests ? [NAV_ITEM_SUB_TESTS] : []),
      NAV_ITEM_EXECUTION,
      NAV_ITEM_PROPERTIES,
    ];
  });

  /** Immutable list of timestamp metadata keys and their corresponding display labels. */
  readonly timestampKeys = STANDARD_TIMESTAMP_KEYS;
  private readonly executionDetails = computed(
    () => this.test().executionDetails,
  );
  readonly timestampInfoMap = createTimestampInfoMap(
    this.executionDetails,
    this.timestampKeys,
  );

  constructor() {
    // The Sub-tests card leaves the DOM with its last row, so nothing reads
    // the lazy `subTestsMaximized` while the test has no sub-tests. Restore it
    // eagerly, or rows coming back for the same test would show it maximized.
    effect(() => {
      if (this.subTestsList().length === 0) {
        this.subTestsMaximized.set(false);
      }
    });
  }

  getTestDuration(subTest: TestSummary): string {
    return formatExecutionDuration(subTest.startTime, subTest.endTime);
  }

  getTestResultBadge(subTest: TestSummary) {
    return getTestSummaryResultBadge(subTest);
  }

  getTestStartTime(subTest: TestSummary): string {
    return formatExecutionStartTime(subTest.startTime);
  }

  /**
   * Returns the text that the quick filter matches for a sub-test: what its
   * shown ID, name, result, root cause, host, and devices cells say. Times and
   * durations are not matched.
   */
  private getSubTestSearchText(subTest: TestSummary): string {
    return this.subTestsColumns
      .displayedColumns()
      .map((column) => {
        switch (column) {
          case 'id':
            return subTest.id;
          case 'name':
            return subTest.name;
          case 'result':
            return this.getTestResultBadge(subTest)?.text ?? '';
          case 'rootCause':
            return subTest.rootCause ?? '';
          case 'host':
            return subTest.host?.name ?? '';
          case 'device':
            return this.getTestDevicesList(subTest).join(' ');
          default:
            return '';
        }
      })
      .join(' ');
  }
}
