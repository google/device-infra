/**
 * @fileoverview Shared dialog chrome for 1P v2 batch configuration wizards:
 * header targets, step bar, inline-size container, loading/error/all-blocked,
 * applying, and result views, docked error banner, and footer actions.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  output,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

import {ConfigBlockedGroup} from '../../../core/models/device_config_models';
import {ApplyFailuresTableComponent} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table';
import {ApplyFailure} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';
import {ApplyStatusComponent} from '../../../shared/components/config_common/apply_status/apply_status';
import {ConfigBlockedTargetsComponent} from '../../../shared/components/config_common/blocked_targets/blocked_targets';
import {formatCountedNoun} from '../../../shared/components/config_common/config_format_utils';
import {ConfigErrorBannerComponent} from '../../../shared/components/config_common/error_banner/error_banner';
import {ConfigLoadStatusComponent} from '../../../shared/components/config_common/load_status/load_status';
import {ConfigSelectedTargetsComponent} from '../../../shared/components/config_common/selected_targets/selected_targets';
import {ConfigStepBarComponent} from '../../../shared/components/config_common/step_bar/step_bar';
import {Dialog} from '../../../shared/components/dialog/dialog';

import {
  buildFailureBanner,
  BulkV2Noun,
  FailureBannerCopy,
  formatApplyProgress,
  formatApplyWidestLabel,
} from './bulk_v2_copy';

/** Active frame state rendered by {@link BulkV2WizardShellComponent}. */
export type BulkV2ShellView =
  | 'loading'
  | 'load_error'
  | 'all_blocked'
  | 'step'
  | 'review'
  | 'applying'
  | 'done';

/**
 * Renders the 896px GM3 dialog frame shared by 1P v2 batch wizards. Callers
 * project their active input or Review step as default content and optional
 * success follow-up controls under the `done-extra` attribute.
 */
@Component({
  selector: 'app-bulk-v2-wizard-shell',
  templateUrl: './bulk_v2_wizard_shell.ng.html',
  styleUrl: './bulk_v2_wizard_shell.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ApplyFailuresTableComponent,
    ApplyStatusComponent,
    ConfigBlockedTargetsComponent,
    ConfigErrorBannerComponent,
    ConfigLoadStatusComponent,
    ConfigSelectedTargetsComponent,
    ConfigStepBarComponent,
    Dialog,
    MatButtonModule,
    MatProgressSpinnerModule,
  ],
})
export class BulkV2WizardShellComponent {
  /** Dialog heading and accessible label. */
  readonly dialogTitle = input.required<string>();
  /** Target entity kind (`device` or `host`). */
  readonly noun = input.required<BulkV2Noun>();
  /** Selected device IDs or host names. */
  readonly targetIds = input.required<readonly string[]>();
  /** Optional host names parallel to `targetIds` for device wizards. */
  readonly targetHostNames = input<readonly string[]>([]);
  /** Prefix shown before the selected target count in the subtitle. */
  readonly targetPrefix = input('For');
  /** Ordered step labels shown in the step bar. */
  readonly steps = input.required<readonly string[]>();
  /** Zero-based index of the active step. */
  readonly activeStepIndex = input(0);
  /** Zero-based index of the highest reachable step; defaults to active. */
  readonly reachedStepIndex = input<number | null>(null);
  /** Current frame view. */
  readonly view = input.required<BulkV2ShellView>();
  /** Text displayed beside the loading spinner. */
  readonly loadingText = input('Loading current values\u2026');
  /** Error passed to the load-status view when `view` is `load_error`. */
  readonly loadError = input<unknown>(null);
  /** Lead sentence shown when `view` is `load_error`. */
  readonly loadErrorText = input('Couldn\u2019t load the current values.');
  /** Blocked groups displayed in the `all_blocked` view. */
  readonly blockedGroups = input<readonly ConfigBlockedGroup[]>([]);
  /** Optional error banner docked above the footer. */
  readonly dockError = input<FailureBannerCopy | null>(null);
  /** Whether to show a leading Back button on non-review steps. */
  readonly showBack = input(false);
  /** Whether the Next button is enabled on `step` views. */
  readonly canProceed = input(false);
  /** Whether a step transition or preview request is in flight. */
  readonly nextBusy = input(false);
  /** Whether the Review step has at least one changing group. */
  readonly hasReviewGroups = input(false);
  /** Number of currently selected targets in the Review step. */
  readonly selectedCount = input(0);
  /** Total number of changing targets in the Review step. */
  readonly changingCount = input(0);
  /** Number of targets finished so far while applying. */
  readonly applyDone = input(0);
  /** Total number of targets being applied. */
  readonly applyTotal = input(0);
  /** Number of targets updated in the finished apply run. */
  readonly updatedCount = input(0);
  /** Per-target failures from the finished apply run. */
  readonly failures = input<readonly ApplyFailure[]>([]);
  /** Number of targets whose update could not be confirmed. */
  readonly unsureCount = input(0);
  /** Number of retryable targets offered in the footer after a failed apply. */
  readonly retryCount = input(0);
  /** Optional summary line shown on a clean success result. */
  readonly successFacts = input('');
  /** Optional secondary line shown beneath `successFacts` on clean success. */
  readonly doneText = input('');

  /** Emits when the user clicks Cancel, Close, Done, or the header close X. */
  readonly closeRequested = output<void>();
  /** Emits when the user selects a step in the step bar. */
  readonly stepSelected = output<number>();
  /** Emits when the user clicks Try again in `load_error` or `all_blocked`. */
  readonly retryLoad = output<void>();
  /** Emits when the user clicks Back. */
  readonly back = output<void>();
  /** Emits when the user clicks Next. */
  readonly next = output<void>();
  /** Emits when the user clicks Apply. */
  readonly apply = output<void>();
  /** Emits when the user clicks Try again with the retryable targets. */
  readonly retryFailed = output<void>();

  protected readonly effectiveReachedIndex = computed(
    () => this.reachedStepIndex() ?? this.activeStepIndex(),
  );

  protected readonly showsTargets = computed(() => {
    const current = this.view();
    return current !== 'applying' && current !== 'done';
  });

  protected readonly showsStepBar = computed(() => {
    const current = this.view();
    return (
      current === 'loading' ||
      current === 'load_error' ||
      current === 'step' ||
      current === 'review'
    );
  });

  protected readonly applyLabel = computed(
    () => `Apply to ${formatCountedNoun(this.selectedCount(), this.noun())}`,
  );

  protected readonly applyWidestLabel = computed(() =>
    formatApplyWidestLabel(this.changingCount(), this.noun()),
  );

  protected readonly applyingHeadline = computed(
    () => `Applying to ${formatCountedNoun(this.applyTotal(), this.noun())}`,
  );

  protected readonly applyProgressText = computed(() =>
    formatApplyProgress(this.applyDone(), this.applyTotal()),
  );

  protected readonly updatedHeadline = computed(
    () => `${formatCountedNoun(this.updatedCount(), this.noun())} updated`,
  );

  protected readonly hasApplyFailures = computed(
    () => this.failures().length > 0 || this.unsureCount() > 0,
  );

  protected readonly failureBanner = computed<FailureBannerCopy>(() =>
    buildFailureBanner({
      failureCount: this.failures().length,
      unsureCount: this.unsureCount(),
      updatedCount: this.updatedCount(),
      noun: this.noun(),
    }),
  );

  protected readonly retryButtonLabel = computed(
    () => `Try again with ${formatCountedNoun(this.retryCount(), this.noun())}`,
  );
}
