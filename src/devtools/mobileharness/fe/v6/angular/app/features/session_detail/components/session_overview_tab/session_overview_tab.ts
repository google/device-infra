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
import {RouterLink} from '@angular/router';

import {JobResult} from '../../../../core/models/common_models';
import {
  SessionDetail,
  SessionJob,
} from '../../../../core/models/session_overview';
import {AccordionItem} from '../../../../shared/components/accordion_item/accordion_item';
import {
  DiagnoseInAssistant,
  executionDiagnosePrompt,
} from '../../../../shared/components/diagnose_in_assistant/diagnose_in_assistant';
import {InfoCard} from '../../../../shared/components/info_card/info_card';
import {
  MasterDetailLayout,
  NavItem,
} from '../../../../shared/components/master_detail_layout/master_detail_layout';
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
  getJobResultBadge,
  getJobStatusBadgeOnly,
} from '../../../../shared/composables/status_badge';
import {
  createTimestampInfoMap,
  formatExecutionStartTime,
  STANDARD_TIMESTAMP_KEYS,
} from '../../../../shared/composables/timestamp_info';

/** localStorage key of the Child Jobs columns that the user picked. */
const CHILD_JOBS_COLUMNS_STORAGE_KEY =
  'mh_fe_v6_detail_columns_session_child_jobs';

/** Columns of the Child Jobs table, in table order. */
const CHILD_JOB_COLUMNS: readonly OverviewTableColumn[] = [
  {id: 'id', label: 'Job ID', locked: true},
  {id: 'name', label: 'Job Name'},
  {id: 'status', label: 'Status'},
  {id: 'result', label: 'Result'},
  {id: 'startTime', label: 'Start Time'},
  {id: 'endTime', label: 'End Time'},
];

/** Component for rendering the session overview tab content. */
@Component({
  selector: 'app-session-overview-tab',
  imports: [
    FormsModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatIconModule,
    MatTableModule,
    MatTooltipModule,
    RouterLink,
    InfoCard,
    DiagnoseInAssistant,
    MasterDetailLayout,
    AccordionItem,
    OverviewTableColumnsMenu,
    OverviewTableEmptyState,
    OverviewTableFilterBar,
    TimestampDisplay,
  ],
  templateUrl: './session_overview_tab.ng.html',
  styleUrl: './session_overview_tab.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SessionOverviewTab {
  readonly session = input.required<SessionDetail>();

  private readonly jobIdCopy = useCopiedIds('Job ID copied to clipboard!');
  readonly copiedJobIds = this.jobIdCopy.copiedIds;
  readonly copyJobId = this.jobIdCopy.copyId;

  /** The shown session's ID, which Maximize and the quick filters reset on. */
  private readonly sessionId = computed(() => this.session().id);

  /**
   * Whether the Child Jobs card is maximized. It stays on while the same
   * session reloads and resets for another session or when the session has no
   * child jobs.
   */
  readonly childJobsMaximized = linkedSignal({
    source: this.sessionId,
    computation: () => false,
  });

  /**
   * The Child Jobs columns that show, picked in the Columns menu. The choice
   * is saved in localStorage while it differs from the default (all columns).
   */
  readonly childJobsColumns = createOverviewTableColumns(
    CHILD_JOB_COLUMNS,
    CHILD_JOBS_COLUMNS_STORAGE_KEY,
  );

  /**
   * Text quick filter over the Child Jobs. It matches only the shown columns
   * among ID, name, status, and result.
   */
  readonly childJobsFilter = createOverviewTableFilter(
    computed(() => this.session().jobs ?? []),
    {
      getSearchText: (job) => this.getChildJobSearchText(job),
      itemNoun: 'jobs',
      resetKey: this.sessionId,
    },
  );

  private readonly propertiesFilter = createSearchFilter<string>(
    computed(() => this.session().properties),
  );
  readonly propertiesSearchTerm = this.propertiesFilter.searchTerm;
  readonly hasProperties = this.propertiesFilter.hasData;
  readonly filteredProperties = this.propertiesFilter.filteredData;

  readonly timestampKeys = STANDARD_TIMESTAMP_KEYS;
  private readonly executionDetails = computed(
    () => this.session().executionDetails,
  );
  readonly timestampInfoMap = createTimestampInfoMap(
    this.executionDetails,
    this.timestampKeys,
  );

  readonly diagnosePrompt = computed(() => {
    const s = this.session();
    return executionDiagnosePrompt(`session ${s.id}`, s.status, s.result);
  });

  readonly overviewNavList = computed(() => {
    const session = this.session();
    const list: NavItem[] = [];
    if (
      session.troubleshooting?.resultCause?.error != null &&
      session.troubleshooting.resultCause.error.length > 0
    ) {
      list.push({id: 'overview-error', label: 'Error Details'});
    }
    if (
      session.troubleshooting?.warnings?.warning != null &&
      session.troubleshooting.warnings.warning.length > 0
    ) {
      list.push({id: 'overview-warning', label: 'Warning Details'});
    }
    const jobs = session.jobs;
    if (jobs && jobs.length > 0) {
      list.push({id: 'session-jobs', label: 'Child Jobs'});
    }
    list.push({id: 'overview-execution', label: 'Execution Details'});
    list.push({id: 'overview-properties', label: 'Session Properties'});
    return list;
  });

  constructor() {
    // The Child Jobs card leaves the DOM with its last row, so nothing reads
    // the lazy `childJobsMaximized` while the session has no child jobs.
    // Restore it eagerly, or rows coming back for the same session would show
    // it maximized.
    effect(() => {
      if ((this.session().jobs?.length ?? 0) === 0) {
        this.childJobsMaximized.set(false);
      }
    });
  }

  getJobStatusBadge(job: SessionJob) {
    return getJobStatusBadgeOnly(job.status);
  }

  getJobResultBadge(job: SessionJob) {
    if (!job.result || job.result === JobResult.JOB_RESULT_UNSPECIFIED) {
      return null;
    }
    return getJobResultBadge(job.result);
  }

  getJobStartTime(job: SessionJob): string {
    return formatExecutionStartTime(job.startTime);
  }

  getJobEndTime(job: SessionJob): string {
    return formatExecutionStartTime(job.endTime);
  }

  /**
   * Returns the text that the quick filter matches for a child job: what its
   * shown ID, name, status, and result cells say. Times are not matched.
   */
  private getChildJobSearchText(job: SessionJob): string {
    return this.childJobsColumns
      .displayedColumns()
      .map((column) => {
        switch (column) {
          case 'id':
            return job.id;
          case 'name':
            return job.name;
          case 'status':
            return this.getJobStatusBadge(job).text;
          case 'result':
            return this.getJobResultBadge(job)?.text ?? '';
          default:
            return '';
        }
      })
      .join(' ');
  }
}
