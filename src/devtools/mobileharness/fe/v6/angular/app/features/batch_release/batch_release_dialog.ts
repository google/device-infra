/**
 * @fileoverview Dialog for releasing a MobileHarness Lab Server version across
 * up to 200 explicitly selected Google-internal 1P hosts in one Legislator
 * rollout while preserving each host's existing pass-through flags.
 */

import {NgTemplateOutlet} from '@angular/common';
import {
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  linkedSignal,
  signal,
  untracked,
  viewChild,
  viewChildren,
} from '@angular/core';
import {rxResource, takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  BatchPreflightLabServerReleaseResponse,
  DeployableVersion,
  HostReleasePreflightItem,
} from '../../core/models/host_action';
import {HOST_SERVICE} from '../../core/services/host/host_service';
import {ApplyStatusComponent} from '../../shared/components/config_common/apply_status/apply_status';
import {ConfigErrorBannerComponent} from '../../shared/components/config_common/error_banner/error_banner';
import {ConfigSelectedTargetsComponent} from '../../shared/components/config_common/selected_targets/selected_targets';
import {ConfigStepBarComponent} from '../../shared/components/config_common/step_bar/step_bar';
import {Dialog} from '../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../shared/composables/unsaved_changes_guard';
import {ClipboardService} from '../../shared/services/clipboard_service';
import {SnackBarService} from '../../shared/services/snackbar_service';
import {getErrorMessage} from '../../shared/utils/error_utils';
import {formatPlural} from '../../shared/utils/plural_utils';

import {
  appendSentence,
  BatchReleaseDialogData,
  BatchReleaseDialogResult,
  buildReviewBuckets,
  buildSkippedGroups,
  buildSkippedRows,
  buildVersionRows,
  DEFAULT_RELEASE_NAME,
  DeployRowViewModel,
  formatAllIneligibleSentence,
  formatNothingToDeployMessage,
  getVersionRoleInfo,
  isFailedPreconditionError,
  isIntegrationVersion,
  isLatestVersion,
  LEGISLATOR_MAX_CONCURRENCY,
  normalizeHostNames,
  normalizeVersion,
  REVIEW_SEARCH_THRESHOLD,
  ReviewBucket,
  ReviewBuckets,
  RunningRowViewModel,
  SkippedGroupViewModel,
  SkippedRowViewModel,
  toSafeHttpUrl,
  VersionRoleInfo,
  VersionRowViewModel,
} from './batch_release_utils';

type SubmitState = 'idle' | 'submitting' | 'success';

type DialogViewState =
  | 'loading'
  | 'preflight_error'
  | 'disabled'
  | 'all_ineligible'
  | 'empty_catalog'
  | 'step1'
  | 'step2'
  | 'submitting'
  | 'success';

interface PendingPrecondition {
  readonly message: string;
  readonly version: string;
}

type RolloutError =
  | {
      readonly kind: 'transient' | 'precondition';
      readonly headline: string;
      readonly detail: string;
    }
  | {
      readonly kind: 'recheck_failed';
      readonly headline: string;
      readonly detail: string;
      readonly precondition: PendingPrecondition;
    };

interface ReviewTabItem {
  readonly id: ReviewBucket;
  readonly label: string;
  readonly active: boolean;
}

interface EmptySearchMatch {
  readonly id: ReviewBucket;
  readonly countText: string;
  readonly tabName: string;
}

const COPY_FEEDBACK_DURATION_MS = 1800;
const ROLLOUT_ERROR_HEADLINE = "Couldn't start the rollout";
const TABLE_HEADER_HEIGHT_PX = 48;
const TABLE_ROW_HEIGHT_PX = 44;
// Beyond this height a table bucket already exceeds the dialog's 88vh cap, so
// probing the skipped-group list adds no height stability.
const SKIPPED_PROBE_MAX_TABLE_HEIGHT_PX = 1200;
const REVIEW_TABPANEL_ID = 'br-review-tabpanel';

/**
 * Multi-step GM3 dialog for batch Lab Server release (version selection,
 * segmented deployment review, and Legislator rollout tracking).
 */
@Component({
  selector: 'app-batch-release-dialog',
  templateUrl: './batch_release_dialog.ng.html',
  styleUrl: './batch_release_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ApplyStatusComponent,
    ConfigErrorBannerComponent,
    ConfigSelectedTargetsComponent,
    ConfigStepBarComponent,
    Dialog,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
    MatTooltipModule,
    NgTemplateOutlet,
  ],
})
export class BatchReleaseDialog {
  private readonly hostService = inject(HOST_SERVICE);
  private readonly clipboardService = inject(ClipboardService);
  private readonly snackBarService = inject(SnackBarService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly data = inject<BatchReleaseDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<BatchReleaseDialog, BatchReleaseDialogResult>>(
      MatDialogRef,
    );
  private readonly versionRowEls =
    viewChildren<ElementRef<HTMLElement>>('versionRow');
  private readonly reviewTabEls =
    viewChildren<ElementRef<HTMLButtonElement>>('reviewTabBtn');
  private readonly searchInputEl =
    viewChild<ElementRef<HTMLInputElement>>('searchInput');
  private readonly scrollAreaEls =
    viewChildren<ElementRef<HTMLElement>>('scrollArea');
  private readonly skippedProbeEl =
    viewChild<ElementRef<HTMLElement>>('skippedProbe');

  private copyResetTimer: ReturnType<typeof setTimeout> | undefined;

  protected readonly stepLabels: readonly string[] = [
    'Choose version',
    'Review',
  ];
  protected readonly hostNames: readonly string[] = normalizeHostNames(
    this.data.hostNames,
  );
  protected readonly step = signal<1 | 2>(1);
  protected readonly ineligibleExpanded = signal<boolean>(false);
  protected readonly reviewSearch = signal<string>('');
  protected readonly submitState = signal<SubmitState>('idle');
  protected readonly rolloutError = signal<RolloutError | null>(null);
  private readonly pendingPrecondition = signal<PendingPrecondition | null>(
    null,
  );
  private readonly retainPreviousOnError = signal<boolean>(false);
  private readonly measuredSkippedHeightPx = signal<number>(0);
  protected readonly trackingUrl = signal<string>('');
  protected readonly deployedCount = signal<number>(0);
  protected readonly deployedVersion = signal<string>('');
  protected readonly copied = signal<boolean>(false);

  protected readonly isSubmitting = computed<boolean>(
    () => this.submitState() === 'submitting',
  );

  protected readonly preflight = rxResource<
    BatchPreflightLabServerReleaseResponse,
    readonly string[] | undefined
  >({
    params: () => (this.hostNames.length === 0 ? undefined : this.hostNames),
    stream: ({params: hostNames}) =>
      this.hostService.batchPreflightLabServerRelease({
        hostNames: [...hostNames],
      }),
  });

  private readonly lastPreflightResponse = linkedSignal<
    BatchPreflightLabServerReleaseResponse | undefined,
    BatchPreflightLabServerReleaseResponse | undefined
  >({
    source: () =>
      this.preflight.hasValue() ? this.preflight.value() : undefined,
    computation: (current, previous) => current ?? previous?.value,
  });

  // Always read lastPreflightResponse so the lazy linkedSignal caches each
  // resolved response before a subsequent precondition recheck can fail.
  private readonly preflightResponse = computed<
    BatchPreflightLabServerReleaseResponse | undefined
  >(() => {
    const latest = this.lastPreflightResponse();
    return this.preflight.hasValue() || this.retainPreviousOnError()
      ? latest
      : undefined;
  });

  protected readonly isRechecking = computed<boolean>(
    () => this.pendingPrecondition() !== null && this.preflight.isLoading(),
  );

  protected readonly preflightErrorMessage = computed<string>(() => {
    const err = this.preflight.error();
    return err ? getErrorMessage(err, 'Request failed.') : '';
  });

  protected readonly releaseConfigs = computed<readonly DeployableVersion[]>(
    () => this.preflightResponse()?.releaseConfigs ?? [],
  );
  protected readonly hosts = computed<readonly HostReleasePreflightItem[]>(
    () => this.preflightResponse()?.hosts ?? [],
  );
  protected readonly eligibleHosts = computed<
    readonly HostReleasePreflightItem[]
  >(() =>
    this.hosts().filter(
      (host) =>
        host.eligibilityStatus === 'HOST_RELEASE_ELIGIBILITY_STATUS_ELIGIBLE',
    ),
  );
  protected readonly ineligibleHosts = computed<
    readonly HostReleasePreflightItem[]
  >(() =>
    this.hosts().filter(
      (host) =>
        host.eligibilityStatus !== 'HOST_RELEASE_ELIGIBILITY_STATUS_ELIGIBLE',
    ),
  );
  protected readonly skippedGroups = computed<readonly SkippedGroupViewModel[]>(
    () => buildSkippedGroups(buildSkippedRows(this.ineligibleHosts())),
  );

  // Key selection by normalized version string so reloading preflight (such as
  // after a FAILED_PRECONDITION rollout error) keeps the chosen version.
  private readonly selectedVersionKey = linkedSignal<
    readonly DeployableVersion[],
    string
  >({
    source: this.releaseConfigs,
    computation: (configs, previous) => {
      if (configs.length === 0) return previous?.value ?? '';
      const previousKey = previous?.value ?? '';
      if (
        previousKey &&
        configs.some((cfg) => normalizeVersion(cfg.version) === previousKey)
      ) {
        return previousKey;
      }
      const fallback = configs.find(isLatestVersion) ?? configs[0];
      return normalizeVersion(fallback.version);
    },
  });

  protected readonly selectedVersionIndex = computed<number>(() => {
    const configs = this.releaseConfigs();
    const key = this.selectedVersionKey();
    const matched = configs.findIndex(
      (cfg) => normalizeVersion(cfg.version) === key,
    );
    return matched >= 0 ? matched : 0;
  });

  protected readonly selectedConfig = computed<DeployableVersion | undefined>(
    () => this.releaseConfigs()[this.selectedVersionIndex()],
  );
  protected readonly selectedRole = computed<VersionRoleInfo | undefined>(
    () => {
      const config = this.selectedConfig();
      return config
        ? getVersionRoleInfo(
            config,
            this.selectedVersionIndex(),
            this.releaseConfigs(),
          )
        : undefined;
    },
  );
  protected readonly isSelectedIntegration = computed<boolean>(() =>
    isIntegrationVersion(this.selectedConfig()),
  );

  protected readonly versionRows = computed<readonly VersionRowViewModel[]>(
    () =>
      buildVersionRows(
        this.releaseConfigs(),
        this.eligibleHosts(),
        this.selectedVersionIndex(),
      ),
  );

  private readonly reviewBuckets = computed<ReviewBuckets>(() =>
    buildReviewBuckets(this.hosts(), this.selectedConfig()),
  );
  protected readonly willDeployRows = computed<readonly DeployRowViewModel[]>(
    () => this.reviewBuckets().willDeploy,
  );
  protected readonly alreadyRunningRows = computed<
    readonly RunningRowViewModel[]
  >(() => this.reviewBuckets().alreadyRunning);
  protected readonly ineligibleRows = computed<readonly SkippedRowViewModel[]>(
    () => this.reviewBuckets().ineligible,
  );

  protected readonly showReviewSearch = computed<boolean>(
    () => this.hosts().length > REVIEW_SEARCH_THRESHOLD,
  );
  private readonly normalizedSearch = computed<string>(() =>
    this.showReviewSearch() ? this.reviewSearch().trim().toLowerCase() : '',
  );
  protected readonly visibleDeployRows = computed<
    readonly DeployRowViewModel[]
  >(() => filterByHostName(this.willDeployRows(), this.normalizedSearch()));
  protected readonly visibleRunningRows = computed<
    readonly RunningRowViewModel[]
  >(() => filterByHostName(this.alreadyRunningRows(), this.normalizedSearch()));
  protected readonly visibleSkippedRows = computed<
    readonly SkippedRowViewModel[]
  >(() => filterByHostName(this.ineligibleRows(), this.normalizedSearch()));
  protected readonly visibleSkippedGroups = computed<
    readonly SkippedGroupViewModel[]
  >(() => buildSkippedGroups(this.visibleSkippedRows()));

  private readonly availableTabIds = computed<readonly ReviewBucket[]>(() => {
    const ids: ReviewBucket[] = [];
    if (this.willDeployRows().length > 0) ids.push('will_deploy');
    if (this.alreadyRunningRows().length > 0) ids.push('already_running');
    if (this.ineligibleRows().length > 0) ids.push('ineligible');
    return ids;
  });

  protected readonly reviewTab = linkedSignal<
    readonly ReviewBucket[],
    ReviewBucket
  >({
    source: this.availableTabIds,
    computation: (available, previous) => {
      if (previous && available.includes(previous.value)) {
        return previous.value;
      }
      return available[0] ?? 'will_deploy';
    },
  });

  protected readonly viewState = computed<DialogViewState>(() => {
    const submit = this.submitState();
    if (submit === 'submitting') return 'submitting';
    if (submit === 'success') return 'success';
    if (this.hostNames.length === 0) return 'all_ineligible';
    if (this.preflight.isLoading()) return 'loading';
    if (this.preflight.error() && !this.retainPreviousOnError()) {
      return 'preflight_error';
    }
    const response = this.preflightResponse();
    if (!response) {
      return this.preflight.error() ? 'preflight_error' : 'loading';
    }
    if (!response.enabled) return 'disabled';
    if (this.eligibleHosts().length === 0) return 'all_ineligible';
    if (this.releaseConfigs().length === 0) return 'empty_catalog';
    return this.step() === 2 ? 'step2' : 'step1';
  });

  protected readonly showTargets = computed<boolean>(() => {
    if (this.hostNames.length === 0) return false;
    const state = this.viewState();
    return (
      state !== 'disabled' && state !== 'submitting' && state !== 'success'
    );
  });
  protected readonly showStepBar = computed<boolean>(() => {
    const state = this.viewState();
    return (
      state === 'step1' ||
      state === 'step2' ||
      (state === 'loading' && this.isRechecking())
    );
  });
  protected readonly activeStepIndex = computed<number>(() =>
    this.step() === 2 ? 1 : 0,
  );

  protected readonly showSwitcher = computed<boolean>(
    () => this.availableTabIds().length > 1,
  );
  protected readonly showSwitcherRow = computed<boolean>(
    () => this.showSwitcher() || this.showReviewSearch(),
  );

  protected readonly reviewTabs = computed<readonly ReviewTabItem[]>(() => {
    const active = this.reviewTab();
    const tabs: ReviewTabItem[] = [];
    if (this.willDeployRows().length > 0) {
      tabs.push({
        id: 'will_deploy',
        label: `To deploy (${this.visibleDeployRows().length.toLocaleString()})`,
        active: active === 'will_deploy',
      });
    }
    if (this.alreadyRunningRows().length > 0) {
      tabs.push({
        id: 'already_running',
        label: `Already running (${this.visibleRunningRows().length.toLocaleString()})`,
        active: active === 'already_running',
      });
    }
    if (this.ineligibleRows().length > 0) {
      tabs.push({
        id: 'ineligible',
        label: `Skipped (${this.visibleSkippedRows().length.toLocaleString()})`,
        active: active === 'ineligible',
      });
    }
    return tabs;
  });

  private readonly maxTableContentPx = computed<number>(() => {
    const deployCount = this.willDeployRows().length;
    const runningCount = this.alreadyRunningRows().length;
    const deployPx =
      deployCount > 0
        ? TABLE_HEADER_HEIGHT_PX + deployCount * TABLE_ROW_HEIGHT_PX
        : 0;
    const runningPx =
      runningCount > 0
        ? TABLE_HEADER_HEIGHT_PX + runningCount * TABLE_ROW_HEIGHT_PX
        : 0;
    return Math.max(deployPx, runningPx);
  });
  protected readonly shouldMeasureSkipped = computed<boolean>(
    () =>
      this.showSwitcher() &&
      this.ineligibleRows().length > 0 &&
      this.maxTableContentPx() < SKIPPED_PROBE_MAX_TABLE_HEIGHT_PX,
  );
  protected readonly reservedBucketBasisPx = computed<number | null>(() => {
    if (!this.showSwitcher()) return null;
    const skippedPx = this.shouldMeasureSkipped()
      ? this.measuredSkippedHeightPx()
      : 0;
    const reserved = Math.max(this.maxTableContentPx(), skippedPx);
    // Add 2px for the 1px top and bottom border on .br-table-frame.
    return reserved > 0 ? reserved + 2 : null;
  });

  protected readonly isActiveBucketEmpty = computed<boolean>(() => {
    const tab = this.reviewTab();
    switch (tab) {
      case 'will_deploy':
        return this.visibleDeployRows().length === 0;
      case 'already_running':
        return this.visibleRunningRows().length === 0;
      case 'ineligible':
        return this.visibleSkippedRows().length === 0;
      default:
        return assertNever(tab);
    }
  });

  protected readonly emptyRowMessage = computed<string>(() => {
    if (!this.normalizedSearch()) return 'No matching hosts.';
    const tab = this.reviewTab();
    switch (tab) {
      case 'will_deploy':
        return 'No matching hosts to deploy.';
      case 'already_running':
        return 'No matching hosts already running.';
      case 'ineligible':
        return 'No matching skipped hosts.';
      default:
        return assertNever(tab);
    }
  });
  protected readonly otherTabMatches = computed<readonly EmptySearchMatch[]>(
    () => {
      if (!this.normalizedSearch()) return [];
      const active = this.reviewTab();
      const candidates: ReadonlyArray<{
        readonly id: ReviewBucket;
        readonly tabName: string;
        readonly count: number;
      }> = [
        {
          id: 'will_deploy',
          tabName: 'To deploy',
          count: this.visibleDeployRows().length,
        },
        {
          id: 'already_running',
          tabName: 'Already running',
          count: this.visibleRunningRows().length,
        },
        {
          id: 'ineligible',
          tabName: 'Skipped',
          count: this.visibleSkippedRows().length,
        },
      ];
      return candidates
        .filter((item) => item.id !== active && item.count > 0)
        .map((item) => ({
          id: item.id,
          tabName: item.tabName,
          countText:
            item.count === 1
              ? '1 match'
              : `${item.count.toLocaleString()} matches`,
        }));
    },
  );

  protected readonly loadingLabel = computed<string>(() => {
    const verb = this.isRechecking() ? 'Rechecking' : 'Checking';
    return `${verb} ${formatPlural(this.hostNames.length, 'host')}`;
  });
  protected readonly allIneligibleSentence = computed<string>(() =>
    formatAllIneligibleSentence(this.hosts().length),
  );
  protected readonly disclosureSummary = computed<string>(
    () =>
      `${formatPlural(this.ineligibleHosts().length, 'selected host')} can't be released.`,
  );
  protected readonly nothingToDeployMessage = computed<string>(() =>
    formatNothingToDeployMessage(
      this.alreadyRunningRows().length,
      this.ineligibleRows().length,
      this.selectedConfig()?.version ?? '',
    ),
  );
  protected readonly reviewPacingNote = computed<string>(() =>
    this.willDeployRows().length > LEGISLATOR_MAX_CONCURRENCY
      ? `Legislator works through up to ${LEGISLATOR_MAX_CONCURRENCY} hosts at a time, starting with 3.`
      : '',
  );
  protected readonly deployButtonLabel = computed<string>(() => {
    const errorKind = this.rolloutError()?.kind;
    return errorKind === 'transient' || errorKind === 'recheck_failed'
      ? 'Try again'
      : `Deploy to ${formatPlural(this.willDeployRows().length, 'host')}`;
  });
  protected readonly submittingHeadline = computed<string>(
    () =>
      `Starting rollout for ${formatPlural(this.willDeployRows().length, 'host')}`,
  );
  protected readonly successHeadline = computed<string>(
    () => `Rollout started for ${formatPlural(this.deployedCount(), 'host')}`,
  );
  protected readonly successSupport = computed<string>(
    () =>
      `Legislator is deploying Lab Server ${this.deployedVersion()}. You can close this dialog while it runs.`,
  );

  constructor() {
    // Route Escape and backdrop clicks through close() so rollout submission
    // stays locked and closing after success still reports {started: true}.
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.isSubmitting(),
      close: () => {
        this.close();
      },
    });

    // Finalize the inline banner once a FAILED_PRECONDITION preflight recheck
    // settles, preserving the prior host list if the recheck itself fails and
    // returning to Step 1 if the chosen version left the refreshed catalog.
    effect(() => {
      const pending = this.pendingPrecondition();
      if (pending === null || this.preflight.isLoading()) return;
      const error = this.preflight.error();
      const hasValue = this.preflight.hasValue();
      if (!error && !hasValue) return;
      untracked(() => {
        this.pendingPrecondition.set(null);
        if (error) {
          const fallback = this.lastPreflightResponse();
          if (
            fallback &&
            fallback.hosts.length > 0 &&
            fallback.releaseConfigs.length > 0
          ) {
            this.rolloutError.set({
              kind: 'recheck_failed',
              headline: ROLLOUT_ERROR_HEADLINE,
              detail: appendSentence(
                pending.message,
                "Host eligibility couldn't be rechecked. Try again.",
              ),
              precondition: pending,
            });
          } else {
            this.retainPreviousOnError.set(false);
            this.rolloutError.set(null);
          }
          return;
        }
        this.retainPreviousOnError.set(false);
        const response = this.preflight.value();
        const configs = this.releaseConfigs();
        const hasEligible = this.eligibleHosts().length > 0;
        if (!response?.enabled || (hasEligible && configs.length === 0)) {
          this.step.set(1);
          this.rolloutError.set(null);
          return;
        }
        const targetKey = normalizeVersion(pending.version);
        const hasChosenVersion = configs.some(
          (cfg) => normalizeVersion(cfg.version) === targetKey,
        );
        if (hasEligible && !hasChosenVersion) {
          this.step.set(1);
          this.rolloutError.set({
            kind: 'precondition',
            headline: ROLLOUT_ERROR_HEADLINE,
            detail: appendSentence(
              pending.message,
              `Lab Server ${pending.version} isn't available. Choose another version.`,
            ),
          });
          return;
        }
        this.rolloutError.set({
          kind: 'precondition',
          headline: ROLLOUT_ERROR_HEADLINE,
          detail: appendSentence(
            pending.message,
            'Host eligibility was rechecked. The lists below are up to date.',
          ),
        });
        this.reviewTab.set(this.availableTabIds()[0] ?? 'will_deploy');
      });
    });

    // Measure the unfiltered grouped skipped-host list at the table frame's
    // inner width so switching Step 2 segments does not jump dialog height.
    afterRenderEffect((onCleanup) => {
      const probe = this.skippedProbeEl()?.nativeElement;
      if (!probe) return;
      this.skippedGroups();
      const measure = () => {
        const height = probe.offsetHeight;
        if (height !== untracked(this.measuredSkippedHeightPx)) {
          this.measuredSkippedHeightPx.set(height);
        }
      };
      measure();
      if (typeof ResizeObserver === 'undefined') return;
      const observer = new ResizeObserver(measure);
      observer.observe(probe);
      onCleanup(() => {
        observer.disconnect();
      });
    });

    // Keep the subtle bottom scroll shadow in sync with overflowing frames.
    afterRenderEffect((onCleanup) => {
      const scrollEls = this.scrollAreaEls().map((ref) => ref.nativeElement);
      if (scrollEls.length === 0) return;
      this.viewState();
      this.reviewTab();
      this.visibleDeployRows();
      this.visibleRunningRows();
      this.visibleSkippedGroups();
      this.skippedGroups();
      this.ineligibleExpanded();
      this.reservedBucketBasisPx();
      const syncAll = () => {
        for (const el of scrollEls) {
          syncScrollShadow(el);
        }
      };
      syncAll();
      if (typeof ResizeObserver === 'undefined') return;
      const observer = new ResizeObserver(syncAll);
      for (const el of scrollEls) {
        observer.observe(el);
        if (el.firstElementChild) {
          observer.observe(el.firstElementChild);
        }
      }
      onCleanup(() => {
        observer.disconnect();
      });
    });

    this.destroyRef.onDestroy(() => {
      this.clearCopyTimer();
    });
  }

  /** Closes the dialog unless a rollout request is currently in flight. */
  close(): void {
    if (this.isSubmitting()) return;
    this.dialogRef.close({started: this.submitState() === 'success'});
  }

  protected retryPreflight(): void {
    this.rolloutError.set(null);
    this.pendingPrecondition.set(null);
    this.retainPreviousOnError.set(false);
    this.step.set(1);
    this.preflight.reload();
  }

  protected toggleIneligible(): void {
    this.ineligibleExpanded.update((expanded) => !expanded);
  }

  protected selectVersion(index: number): void {
    const config = this.releaseConfigs()[index];
    if (!config) return;
    this.selectedVersionKey.set(normalizeVersion(config.version));
  }

  protected onVersionRowKeydown(event: KeyboardEvent, index: number): void {
    const count = this.releaseConfigs().length;
    if (count === 0) return;
    if (event.key === 'Enter' || event.key === ' ') {
      event.preventDefault();
      this.selectVersion(index);
      return;
    }
    let nextIndex: number | undefined;
    if (event.key === 'ArrowDown' || event.key === 'ArrowRight') {
      nextIndex = (index + 1) % count;
    } else if (event.key === 'ArrowUp' || event.key === 'ArrowLeft') {
      nextIndex = (index - 1 + count) % count;
    }
    if (nextIndex === undefined) return;
    event.preventDefault();
    this.selectVersion(nextIndex);
    this.versionRowEls()[nextIndex]?.nativeElement.focus();
  }

  protected goToReview(): void {
    if (!this.selectedConfig()) return;
    this.rolloutError.set(null);
    this.pendingPrecondition.set(null);
    this.reviewSearch.set('');
    this.reviewTab.set(this.availableTabIds()[0] ?? 'will_deploy');
    this.step.set(2);
  }

  protected goToStep1(): void {
    if (this.isRechecking() || this.isSubmitting()) return;
    if (this.retainPreviousOnError() && this.preflight.error()) {
      this.retryPreflight();
      return;
    }
    this.rolloutError.set(null);
    this.pendingPrecondition.set(null);
    this.step.set(1);
  }

  protected onStepSelected(index: number): void {
    if (this.isRechecking() || this.isSubmitting()) return;
    if (index === 0) {
      this.goToStep1();
    }
  }

  protected setReviewTab(tab: ReviewBucket): void {
    if (this.reviewTab() === tab) return;
    this.reviewTab.set(tab);
    this.resetReviewScroll();
  }

  protected onReviewTabKeydown(event: KeyboardEvent, index: number): void {
    const tabs = this.reviewTabs();
    if (tabs.length < 2) return;
    let nextIndex: number | undefined;
    if (event.key === 'ArrowRight') {
      nextIndex = (index + 1) % tabs.length;
    } else if (event.key === 'ArrowLeft') {
      nextIndex = (index - 1 + tabs.length) % tabs.length;
    } else if (event.key === 'Home') {
      nextIndex = 0;
    } else if (event.key === 'End') {
      nextIndex = tabs.length - 1;
    }
    if (nextIndex === undefined) return;
    event.preventDefault();
    this.reviewTab.set(tabs[nextIndex].id);
    this.resetReviewScroll();
    this.reviewTabEls()[nextIndex]?.nativeElement.focus();
  }

  protected onSearchInput(event: Event): void {
    const target = event.target;
    if (target instanceof HTMLInputElement) {
      this.reviewSearch.set(target.value);
      this.resetReviewScroll();
    }
  }

  protected onSearchKeydown(event: KeyboardEvent): void {
    if (event.key !== 'Escape') return;
    const target = event.currentTarget;
    const hasValue =
      this.reviewSearch().length > 0 ||
      (target instanceof HTMLInputElement && target.value.length > 0);
    if (!hasValue) return;
    event.preventDefault();
    event.stopPropagation();
    this.clearSearch();
  }

  protected clearSearch(): void {
    this.reviewSearch.set('');
    this.resetReviewScroll();
    const input = this.searchInputEl()?.nativeElement;
    if (input) {
      input.value = '';
      input.focus();
    }
  }

  protected onScrollAreaScroll(event: Event): void {
    const target = event.currentTarget;
    if (target instanceof HTMLElement) {
      syncScrollShadow(target);
    }
  }

  protected setTitleIfTruncated(event: MouseEvent, fullText: string): void {
    const el = event.currentTarget;
    if (!(el instanceof HTMLElement)) return;
    if (el.scrollWidth > el.clientWidth + 1) {
      el.title = fullText;
    } else {
      el.removeAttribute('title');
    }
  }

  protected onReviewPrimaryAction(): void {
    if (this.isSubmitting() || this.isRechecking()) return;
    const err = this.rolloutError();
    if (err?.kind === 'recheck_failed') {
      this.beginPreconditionRecheck(err.precondition);
      return;
    }
    this.startRollout();
  }

  private beginPreconditionRecheck(precondition: PendingPrecondition): void {
    this.rolloutError.set({
      kind: 'precondition',
      headline: ROLLOUT_ERROR_HEADLINE,
      detail: precondition.message,
    });
    this.retainPreviousOnError.set(true);
    this.pendingPrecondition.set(precondition);
    this.preflight.reload();
  }

  private startRollout(): void {
    if (this.isSubmitting() || this.pendingPrecondition() !== null) return;
    const target = this.selectedConfig();
    const hostNames = this.willDeployRows().map((row) => row.host.hostName);
    if (!target || hostNames.length === 0) return;

    this.submitState.set('submitting');
    this.rolloutError.set(null);
    this.pendingPrecondition.set(null);
    this.copied.set(false);
    this.clearCopyTimer();

    this.hostService
      .batchReleaseLabServers({
        hostNames,
        version: target.version,
        releaseName: target.releaseName || DEFAULT_RELEASE_NAME,
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (response) => {
          this.trackingUrl.set(toSafeHttpUrl(response.trackingUrl));
          this.deployedCount.set(hostNames.length);
          this.deployedVersion.set(target.version);
          this.submitState.set('success');
        },
        error: (err: unknown) => {
          const message = getErrorMessage(err, 'Unknown error.');
          this.submitState.set('idle');
          this.step.set(2);
          if (isFailedPreconditionError(err)) {
            this.beginPreconditionRecheck({message, version: target.version});
            return;
          }
          this.rolloutError.set({
            kind: 'transient',
            headline: ROLLOUT_ERROR_HEADLINE,
            detail: message,
          });
        },
      });
  }

  protected copyTrackingLink(): void {
    const url = this.trackingUrl();
    if (!url) return;
    if (!this.clipboardService.copyToClipboard(url)) {
      this.snackBarService.showError('Failed to copy to clipboard.');
      return;
    }
    this.copied.set(true);
    this.clearCopyTimer();
    this.copyResetTimer = setTimeout(() => {
      this.copyResetTimer = undefined;
      this.copied.set(false);
    }, COPY_FEEDBACK_DURATION_MS);
  }

  private resetReviewScroll(): void {
    const reviewScroll = this.scrollAreaEls().find(
      (ref) => ref.nativeElement.id === REVIEW_TABPANEL_ID,
    )?.nativeElement;
    if (reviewScroll) {
      reviewScroll.scrollTop = 0;
    }
  }

  private clearCopyTimer(): void {
    if (this.copyResetTimer !== undefined) {
      clearTimeout(this.copyResetTimer);
      this.copyResetTimer = undefined;
    }
  }
}

function filterByHostName<T extends {readonly host: HostReleasePreflightItem}>(
  rows: readonly T[],
  normalizedQuery: string,
): readonly T[] {
  if (!normalizedQuery) return rows;
  return rows.filter((row) =>
    row.host.hostName.toLowerCase().includes(normalizedQuery),
  );
}

function syncScrollShadow(scrollEl: HTMLElement): void {
  const frame = scrollEl.parentElement;
  if (!frame) return;
  const hasMore =
    scrollEl.scrollHeight - scrollEl.scrollTop - scrollEl.clientHeight > 1;
  frame.classList.toggle('has-scroll-bottom', hasMore);
}

function assertNever(value: never): never {
  throw new Error(`Unhandled batch release dialog state: ${String(value)}`);
}
