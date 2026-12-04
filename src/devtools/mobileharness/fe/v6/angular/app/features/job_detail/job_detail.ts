import {KeyValuePipe} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  computed,
  inject,
  signal,
} from '@angular/core';
import {toSignal} from '@angular/core/rxjs-interop';
import {MatIconModule} from '@angular/material/icon';
import {MatTooltipModule} from '@angular/material/tooltip';
import {ActivatedRoute, Router, RouterLink} from '@angular/router';
import {of} from 'rxjs';
import {catchError, map, tap} from 'rxjs/operators';
import {JOB_ACTION_UI_CONFIG} from '../../core/constants/action_bar_config';
import {APP_DATA, getLegacyFeUrl} from '../../core/models/app_data';
import {
  GetJobRequest,
  JobOverviewData,
  JobResult,
  JobStatus,
} from '../../core/models/job_overview';
import {JOB_SERVICE} from '../../core/services/job/job_service';
import {ActionButton} from '../../shared/components/action_button/action_button';
import {LegacyConsoleBanner} from '../../shared/components/legacy_console_banner/legacy_console_banner';
import {useCopiedIds} from '../../shared/composables/copy';
import {useJobActions} from '../../shared/composables/job_actions';
import {usePageTitle} from '../../shared/composables/page_title';
import {useSilentResource} from '../../shared/composables/silent_resource';
import {TapPopover} from '../../shared/directives/tap_popover/tap_popover';
import {TooltipIfTruncatedDirective} from '../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';
import {DetailTab, parseDetailTab} from '../../shared/utils/enum_utils';
import {JobFilesTab} from './components/job_files_tab/job_files_tab';
import {JobLogTab} from './components/job_log_tab/job_log_tab';
import {JobOverviewTab} from './components/job_overview_tab/job_overview_tab';
import {JobTimelineTab} from './components/job_timeline_tab/job_timeline_tab';
import {JobPageData} from './models/job_page_ui';

/**
 * Component for displaying the detailed information of a single job.
 * It fetches job data based on the ID from the route parameters and
 * presents different tabs for overview, timeline, and logs.
 */
@Component({
  selector: 'app-job-detail',
  templateUrl: './job_detail.ng.html',
  styleUrl: './job_detail.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    KeyValuePipe,
    MatIconModule,
    MatTooltipModule,
    RouterLink,
    JobOverviewTab,
    JobTimelineTab,
    JobLogTab,
    JobFilesTab,
    ActionButton,
    TapPopover,
    TooltipIfTruncatedDirective,
    LegacyConsoleBanner,
  ],
})
export class JobDetail {
  private readonly activatedRoute = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly jobService = inject(JOB_SERVICE);
  private readonly elementRef = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly appData = inject(APP_DATA);
  protected readonly jobActions = useJobActions();
  readonly isKillingJob = this.jobActions.isKillingJob;
  readonly legacyFeUrl = getLegacyFeUrl(this.appData.applicationId ?? '');
  private readonly jobIdCopy = useCopiedIds('Job ID copied to clipboard!');
  private readonly sessionIdCopy = useCopiedIds(
    'Session ID copied to clipboard!',
  );

  readonly jobActionUiConfig = JOB_ACTION_UI_CONFIG;

  readonly jobId = toSignal(
    this.activatedRoute.paramMap.pipe(map((params) => params.get('id'))),
    {initialValue: null},
  );

  readonly activeTab = signal<DetailTab>('overview');
  readonly timelineVisited = signal<boolean>(false);
  private activeJobId: string | null = null;
  private scrollConfigTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly requestedTab = toSignal(
    this.activatedRoute.queryParamMap.pipe(
      map((q) => parseDetailTab(q.get('tab'))),
    ),
    {initialValue: null},
  );
  readonly copiedJobId = computed(() =>
    Object.values(this.jobIdCopy.copiedIds()).some(Boolean),
  );
  readonly copiedSessionId = computed(() =>
    Object.values(this.sessionIdCopy.copiedIds()).some(Boolean),
  );
  readonly copyJobId = this.jobIdCopy.copyId;
  readonly copySessionId = this.sessionIdCopy.copyId;

  private readonly silentResourceResult = useSilentResource<
    JobPageData,
    string | null
  >({
    params: () => this.jobId(),
    stream: (jobId) => {
      const isNewJob = jobId !== this.activeJobId;
      if (isNewJob) {
        this.timelineVisited.set(false);
      }
      if (!jobId) {
        this.activeJobId = null;
        return of<JobPageData>({
          jobOverviewData: null,
          error: 'No job ID provided in the route.',
        });
      }

      const request: GetJobRequest = {jobId};

      return this.jobService.getJob(request).pipe(
        tap((response) => {
          if (isNewJob && response.job) {
            this.activeJobId = jobId;
            this.applyInitialTab(response.job);
          }
        }),
        map(
          (response) =>
            ({
              jobOverviewData: response.job,
              actions: response.actions,
            }) as JobPageData,
        ),
        catchError((err) => {
          console.error(`Error fetching job ${jobId}:`, err);
          return of<JobPageData>({
            jobOverviewData: null,
            error: `Failed to load job data for ID: ${jobId}. ${err.message || ''}`,
          });
        }),
      );
    },
  });

  readonly jobResource = this.silentResourceResult.resource;

  readonly jobPageData = computed(() => this.jobResource.value() || null);

  readonly pageTitle = computed(() => {
    const id = this.jobPageData()?.jobOverviewData?.id;
    return id ? `Job ${id.substring(0, 8)}...` : null;
  });

  constructor() {
    usePageTitle(this.pageTitle);
    this.destroyRef.onDestroy(() => {
      this.clearScrollConfigTimer();
    });
  }

  readonly job = computed(() => this.jobPageData()?.jobOverviewData || null);
  readonly actions = computed(() => this.jobPageData()?.actions || null);
  readonly errorMessage = computed(() => this.jobPageData()?.error || null);

  readonly statusPillLabel = computed(() => {
    const job = this.job();
    if (
      !job ||
      !job.status ||
      job.status === JobStatus.JOB_STATUS_UNSPECIFIED
    ) {
      return 'UNKNOWN';
    }
    return job.status.replace('JOB_STATUS_', '');
  });

  readonly resultPillLabel = computed(() => {
    const job = this.job();
    if (
      !job ||
      job.status !== JobStatus.JOB_STATUS_DONE ||
      !job.result ||
      job.result === JobResult.JOB_RESULT_UNSPECIFIED
    ) {
      return null;
    }
    return job.result.replace('JOB_RESULT_', '');
  });

  readonly isMultiDevice = computed(() => {
    const job = this.job();
    return !!(
      job &&
      job.config &&
      job.config.devices?.device &&
      job.config.devices.device.length > 1
    );
  });

  readonly killActionState = computed(() => this.actions()?.kill || null);

  private applyInitialTab(job: JobOverviewData) {
    const tabFromUrl = this.requestedTab();
    if (tabFromUrl && (tabFromUrl !== 'files' || Boolean(job.fileExplorer))) {
      this.setActiveTab(tabFromUrl, false);
    } else {
      this.setActiveTab(
        job.status === JobStatus.JOB_STATUS_RUNNING ? 'log' : 'overview',
        Boolean(tabFromUrl),
      );
    }
  }

  setActiveTab(tab: DetailTab, syncUrl = true) {
    if (tab === 'timeline') {
      this.timelineVisited.set(true);
    }
    this.activeTab.set(tab);
    const targetParam = tab === 'overview' ? null : tab;
    if (syncUrl && this.requestedTab() !== targetParam) {
      void this.router.navigate([], {
        relativeTo: this.activatedRoute,
        queryParams: {tab: targetParam},
        queryParamsHandling: 'merge',
        replaceUrl: true,
      });
    }
  }

  onLogStreamCompleted() {
    const job = this.job();
    if (job && job.status === JobStatus.JOB_STATUS_RUNNING) {
      this.silentResourceResult.reloadSilent();
    }
  }

  /** Reloads the job once its live timeline reports that it is over. */
  onTimelineFinished() {
    const job = this.job();
    if (job && job.status !== JobStatus.JOB_STATUS_DONE) {
      this.silentResourceResult.reloadSilent();
    }
  }

  private clearScrollConfigTimer() {
    if (this.scrollConfigTimer !== null) {
      clearTimeout(this.scrollConfigTimer);
      this.scrollConfigTimer = null;
    }
  }

  scrollToJobConfig(event: Event) {
    event.preventDefault();
    this.setActiveTab('overview');
    this.clearScrollConfigTimer();
    this.scrollConfigTimer = setTimeout(() => {
      this.scrollConfigTimer = null;
      const element =
        this.elementRef.nativeElement.querySelector('#overview-config');
      if (element) {
        element.scrollIntoView({behavior: 'smooth', block: 'start'});
      }
    }, 100);
  }

  readonly onKillJobClicked = (job: JobOverviewData) => {
    this.jobActions.killJob(job.id, () => {
      this.silentResourceResult.reloadSilent();
    });
  };
}
