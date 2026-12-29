/**
 * @fileoverview Shared async lifecycle and Review/apply state holder for 1P v2
 * batch configuration wizards.
 */

import {computed, DestroyRef, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {firstValueFrom, Observable} from 'rxjs';

import {
  BatchConfigChangeGroup,
  ConfigBlockedGroup,
} from '../../../core/models/device_config_models';
import {ApplyFailure} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';
import {countBlockedTargets} from '../../../shared/components/config_common/blocked_targets/blocked_targets';
import {BulkConfigDialogResult} from '../models/bulk_config_models';

import {getAllGroupTargetKeys} from './bulk_v2_apply';
import {openBulkV2Confirm} from './bulk_v2_confirm_dialog';
import {
  AccessConfirmPlan,
  buildAccessConfirmPlan,
  buildSuccessFacts,
  BulkV2AccessKind,
  BulkV2Noun,
  FailureBannerCopy,
} from './bulk_v2_copy';
import {BulkV2ShellView} from './bulk_v2_wizard_shell';

/** Common fields returned by 1P batch device and host preview RPCs. */
export interface BulkV2PreviewResponse {
  readonly groups?: BatchConfigChangeGroup[];
  readonly alreadyMatchesCount: number;
  readonly blockedGroups?: ConfigBlockedGroup[];
}

/** Common fields returned by chunked device and host apply runs. */
export interface BulkV2ApplySummary {
  readonly updatedCount: number;
  readonly failures: readonly ApplyFailure[];
  readonly unsureCount: number;
}

const PREVIEW_ERROR: FailureBannerCopy = {
  title: 'Couldn\u2019t prepare the review',
  detail: 'Nothing was changed. Try again.',
};

/**
 * Holds view, request-sequencing, Review selection, and apply-result signals
 * shared by 1P v2 batch wizards so stale responses and post-destroy updates are
 * discarded consistently.
 */
export class BulkV2WizardState {
  readonly view = signal<BulkV2ShellView>('loading');
  readonly loadError = signal<unknown>(null);
  readonly dockError = signal<FailureBannerCopy | null>(null);
  readonly isLoadingPreview = signal(false);
  readonly showBlocked = signal(false);

  readonly rawReviewGroups = signal<readonly BatchConfigChangeGroup[]>([]);
  readonly reviewBlockedGroups = signal<readonly ConfigBlockedGroup[]>([]);
  readonly sameCount = signal(0);
  readonly selectedKeys = signal<ReadonlySet<string>>(new Set());

  readonly applyDone = signal(0);
  readonly applyTotal = signal(0);
  readonly updatedCount = signal(0);
  readonly failures = signal<readonly ApplyFailure[]>([]);
  readonly unsureCount = signal(0);

  readonly changingCount = computed(
    () => getAllGroupTargetKeys(this.rawReviewGroups()).size,
  );

  private hasAnyUpdated = false;
  private isConfirming = false;
  private destroyed = false;
  private requestSeq = 0;

  constructor(private readonly destroyRef: DestroyRef) {
    destroyRef.onDestroy(() => {
      this.destroyed = true;
    });
  }

  /** Whether the owning dialog component has been destroyed. */
  get isDestroyed(): boolean {
    return this.destroyed;
  }

  /** Invalidates any in-flight load or preview request. */
  cancelPending(): void {
    this.requestSeq += 1;
    this.isLoadingPreview.set(false);
  }

  /** Runs a state-loading RPC and routes errors to the `load_error` view. */
  async runLoad<T>(
    fetch: () => Observable<T>,
    onSuccess: (response: T) => void | Promise<void>,
  ): Promise<void> {
    if (this.destroyed) return;
    const seq = ++this.requestSeq;
    this.isLoadingPreview.set(false);
    this.view.set('loading');
    this.loadError.set(null);
    this.dockError.set(null);
    try {
      const response = await firstValueFrom(
        fetch().pipe(takeUntilDestroyed(this.destroyRef)),
      );
      if (this.destroyed || seq !== this.requestSeq) return;
      await onSuccess(response);
    } catch (err) {
      if (this.destroyed || seq !== this.requestSeq) return;
      this.loadError.set(err);
      this.view.set('load_error');
    }
  }

  /** Runs a preview RPC, populates Review state, or docks an error banner. */
  async runPreview<T extends BulkV2PreviewResponse>(
    fetch: () => Observable<T>,
    onSuccess: (groups: readonly BatchConfigChangeGroup[], response: T) => void,
  ): Promise<void> {
    if (this.destroyed) return;
    const seq = ++this.requestSeq;
    this.isLoadingPreview.set(true);
    this.dockError.set(null);
    try {
      const response = await firstValueFrom(
        fetch().pipe(takeUntilDestroyed(this.destroyRef)),
      );
      if (this.destroyed || seq !== this.requestSeq) return;
      const groups = response.groups ?? [];
      this.rawReviewGroups.set(groups);
      this.reviewBlockedGroups.set(response.blockedGroups ?? []);
      this.sameCount.set(response.alreadyMatchesCount);
      this.selectedKeys.set(getAllGroupTargetKeys(groups));
      onSuccess(groups, response);
      this.view.set('review');
    } catch {
      if (this.destroyed || seq !== this.requestSeq) return;
      if (this.view() === 'loading') this.view.set('step');
      this.dockError.set(PREVIEW_ERROR);
    } finally {
      if (!this.destroyed && seq === this.requestSeq) {
        this.isLoadingPreview.set(false);
      }
    }
  }

  /**
   * Computes the access-change confirmation plan for the selected Review
   * targets and prompts once if needed. Returns `null` when blocked or
   * declined.
   */
  async confirmApply(
    dialog: MatDialog,
    kind: BulkV2AccessKind,
  ): Promise<AccessConfirmPlan | null> {
    if (this.isConfirming || this.view() !== 'review') return null;
    const plan = buildAccessConfirmPlan(
      this.rawReviewGroups(),
      this.selectedKeys(),
      kind,
    );
    if (!plan.confirm) return plan;
    this.isConfirming = true;
    try {
      const accepted = await openBulkV2Confirm(dialog, plan.confirm);
      return accepted && !this.destroyed ? plan : null;
    } finally {
      this.isConfirming = false;
    }
  }

  /** Transitions to the `applying` view for `total` selected targets. */
  beginApply(total: number): void {
    this.dockError.set(null);
    this.applyTotal.set(total);
    this.applyDone.set(0);
    this.view.set('applying');
  }

  /** Records a completed apply run and transitions to `done` if alive. */
  finishApply(summary: BulkV2ApplySummary): boolean {
    if (this.destroyed) return false;
    if (summary.updatedCount > 0) this.hasAnyUpdated = true;
    this.updatedCount.set(summary.updatedCount);
    this.failures.set(summary.failures);
    this.unsureCount.set(summary.unsureCount);
    this.view.set('done');
    return true;
  }

  /** Formats the already-matched, excluded, and blocked facts for `done`. */
  formatSuccessFacts(noun?: BulkV2Noun): string {
    return buildSuccessFacts({
      sameCount: this.sameCount(),
      excludedCount: Math.max(0, this.changingCount() - this.applyTotal()),
      blockedCount: countBlockedTargets(this.reviewBlockedGroups()),
      noun,
    });
  }

  /** Closes `dialogRef` unless applying, preserving `{updated: true}`. */
  close(dialogRef: MatDialogRef<unknown, BulkConfigDialogResult>): void {
    if (this.view() === 'applying') return;
    dialogRef.close(this.hasAnyUpdated ? {updated: true} : undefined);
  }
}
