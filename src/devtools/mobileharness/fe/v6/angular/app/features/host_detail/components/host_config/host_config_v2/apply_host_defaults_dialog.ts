/**
 * @fileoverview Dialog that applies one or more saved items of a host's default
 * device configuration to explicitly selected differing devices.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {Subscription} from 'rxjs';

import {
  ApplyHostDefaultDeviceConfigResponse,
  HostDefaultConfigItemKey,
} from '../../../../../core/models/host_config_models';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {ApplyFailuresTableComponent} from '../../../../../shared/components/config_common/apply_failures_table/apply_failures_table';
import {ApplyFailure} from '../../../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';
import {ApplyStatusComponent} from '../../../../../shared/components/config_common/apply_status/apply_status';
import {formatCountedNoun} from '../../../../../shared/components/config_common/config_format_utils';
import {ConfigErrorBannerComponent} from '../../../../../shared/components/config_common/error_banner/error_banner';
import {ConfigLoadStatusComponent} from '../../../../../shared/components/config_common/load_status/load_status';
import {TemplateChangeStepComponent} from '../../../../../shared/components/config_common/template_change_step/template_change_step';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../../../shared/composables/unsaved_changes_guard';
import {SingleConfigConfirmDialog} from '../../../../device_detail/components/device_config/single_config_common/single_config_confirm_dialog';
import {SingleConfigConfirmSpec} from '../../../../device_detail/components/device_config/single_config_common/single_config_utils';
import {
  ApplyItemPart,
  buildApplyAccessConfirm,
  buildApplyItemPart,
  collectApplyAccessStats,
  HostDefaultChange,
  toHostDefaultConfigItemKey,
  toItemKeyString,
} from './host_defaults_flow_utils';

/** Input data passed to {@link ApplyHostDefaultsDialog}. */
export interface ApplyHostDefaultsDialogData {
  readonly hostName: string;
  readonly changes: readonly HostDefaultChange[];
  /** True when opened from the host dialog overview (shows Back vs Not now). */
  readonly hasBack: boolean;
}

/** Close result emitted by {@link ApplyHostDefaultsDialog}. */
export interface ApplyHostDefaultsDialogResult {
  readonly applied: boolean;
}

interface ItemSelection {
  readonly part: ApplyItemPart;
  readonly deviceIds: string[];
}

interface ResultItemRow {
  readonly label: string;
  readonly text: string;
}

interface ApplyResultView {
  readonly updatedHeadline: string;
  readonly updatedDetail: string;
  readonly failureHeadline: string;
  readonly singleNote: string;
  readonly itemRows: readonly ResultItemRow[];
  readonly failures: readonly ApplyFailure[];
  readonly retryIds: readonly string[];
  readonly retryLabel: string;
}

type DialogPhase = 'loading' | 'error' | 'select' | 'applying' | 'result';

const EMPTY_KEYS: ReadonlySet<string> = new Set<string>();

/** Applies saved host default device config items to selected devices. */
@Component({
  selector: 'app-apply-host-defaults-dialog',
  templateUrl: './apply_host_defaults_dialog.ng.html',
  styleUrl: './apply_host_defaults_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ApplyFailuresTableComponent,
    ApplyStatusComponent,
    ConfigErrorBannerComponent,
    ConfigLoadStatusComponent,
    Dialog,
    MatButtonModule,
    MatIconModule,
    TemplateChangeStepComponent,
  ],
})
export class ApplyHostDefaultsDialog {
  readonly data = inject<ApplyHostDefaultsDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<
      MatDialogRef<ApplyHostDefaultsDialog, ApplyHostDefaultsDialogResult>
    >(MatDialogRef);
  private readonly dialog = inject(MatDialog);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly destroyRef = inject(DestroyRef);
  private readonly bodyEl = viewChild<ElementRef<HTMLElement>>('bodyEl');

  protected readonly phase = signal<DialogPhase>('loading');
  protected readonly loadError = signal<unknown>(null);
  protected readonly parts = signal<readonly ApplyItemPart[]>([]);
  protected readonly selectedByKey = signal<
    ReadonlyMap<string, ReadonlySet<string>>
  >(new Map());
  protected readonly isScrolled = signal(false);
  protected readonly dockError = signal(false);
  protected readonly applyingCount = signal(0);
  protected readonly resultView = signal<ApplyResultView | null>(null);

  private readonly isChildOpen = signal(false);
  /** Item key to cumulative device IDs updated across all attempts. */
  private readonly updatedBy = new Map<string, Set<string>>();
  private hasApplied = false;
  private loadSub: Subscription | null = null;

  protected readonly isAlone = computed(() => this.data.changes.length === 1);
  protected readonly exitLabel = computed(() =>
    this.data.hasBack ? 'Back' : 'Not now',
  );

  protected readonly pickedCount = computed(() => {
    const ids = new Set<string>();
    const selected = this.selectedByKey();
    for (const part of this.parts()) {
      const keys = selected.get(part.change.item.key);
      if (!keys) continue;
      for (const key of keys) {
        const id = part.deviceIdByKey.get(key);
        if (id) ids.add(id);
      }
    }
    return ids.size;
  });

  protected readonly applyLabel = computed(
    () => `Apply to ${formatCountedNoun(this.pickedCount(), 'device')}`,
  );

  protected readonly widestApplyLabel = computed(() => {
    const all = new Set<string>();
    for (const part of this.parts()) {
      for (const id of part.deviceIdByKey.values()) all.add(id);
    }
    return `Apply to ${formatCountedNoun(Math.max(all.size, 2), 'device')}`;
  });

  protected readonly applyingHeadline = computed(
    () => `Applying to ${formatCountedNoun(this.applyingCount(), 'device')}`,
  );

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () =>
        this.phase() === 'applying' ||
        this.isChildOpen() ||
        (this.phase() === 'select' && this.pickedCount() > 0) ||
        (this.phase() === 'result' &&
          (this.resultView()?.retryIds.length ?? 0) > 0),
      close: () => {
        this.leave();
      },
    });
    this.load();
  }

  /** Loads (or retries loading) grouped drift for the requested items. */
  load(): void {
    this.loadSub?.unsubscribe();
    this.phase.set('loading');
    this.loadError.set(null);
    this.dockError.set(false);
    this.scrollBodyTop();

    const items: HostDefaultConfigItemKey[] = [];
    for (const change of this.data.changes) {
      const key = toHostDefaultConfigItemKey(change.item);
      if (key) items.push(key);
    }

    this.loadSub = this.configService
      .getHostDefaultDeviceConfigDrift({
        hostName: this.data.hostName,
        items,
        includeGroups: true,
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (response) => {
          const byKey = new Map(
            (response.items ?? []).map((row) => [
              toItemKeyString(row.item),
              row,
            ]),
          );
          const nextParts: ApplyItemPart[] = [];
          for (const change of this.data.changes) {
            const part = buildApplyItemPart(
              change,
              byKey.get(change.item.key),
            );
            if (part) nextParts.push(part);
          }
          this.parts.set(nextParts);
          // Every item starts unchecked because devices can differ on purpose.
          this.selectedByKey.set(new Map());
          this.phase.set('select');
          this.scrollBodyTop();
        },
        error: (err) => {
          this.loadError.set(err);
          this.phase.set('error');
        },
      });
  }

  /** Closes the dialog unless an apply request is currently in flight. */
  leave(): void {
    if (this.phase() === 'applying' || this.isChildOpen()) return;
    this.dialogRef.close({applied: this.hasApplied});
  }

  protected selectedFor(itemKey: string): ReadonlySet<string> {
    return this.selectedByKey().get(itemKey) ?? EMPTY_KEYS;
  }

  protected onSelectionChange(
    itemKey: string,
    keys: ReadonlySet<string>,
  ): void {
    this.selectedByKey.update((current) => {
      const next = new Map(current);
      next.set(itemKey, keys);
      return next;
    });
  }

  protected onBodyScroll(): void {
    const el = this.bodyEl()?.nativeElement;
    this.isScrolled.set(Boolean(el && el.scrollTop > 0));
  }

  /** Applies the selected items, optionally restricted to `onlyIds` on retry. */
  protected run(onlyIds?: readonly string[]): void {
    if (this.phase() === 'applying' || this.isChildOpen()) return;
    const onlySet = onlyIds ? new Set(onlyIds) : null;
    const selected = this.selectedByKey();
    const selections: ItemSelection[] = [];
    const distinctIds = new Set<string>();

    for (const part of this.parts()) {
      const keys = selected.get(part.change.item.key);
      if (!keys || keys.size === 0) continue;
      const deviceIds: string[] = [];
      for (const key of keys) {
        const id = part.deviceIdByKey.get(key);
        if (id && (!onlySet || onlySet.has(id))) {
          deviceIds.push(id);
          distinctIds.add(id);
        }
      }
      if (deviceIds.length > 0) selections.push({part, deviceIds});
    }
    if (selections.length === 0) return;

    const confirm = buildApplyAccessConfirm(
      collectApplyAccessStats(selections),
    );
    if (!confirm) {
      this.executeApply(selections, distinctIds.size, false, false);
      return;
    }
    this.isChildOpen.set(true);
    this.dialog
      .open<SingleConfigConfirmDialog, SingleConfigConfirmSpec, boolean>(
        SingleConfigConfirmDialog,
        {data: confirm.spec, autoFocus: false},
      )
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((accepted) => {
        this.isChildOpen.set(false);
        if (accepted) {
          this.executeApply(
            selections,
            distinctIds.size,
            confirm.acknowledgesAccessLoss,
            confirm.acknowledgesPublicAccess,
          );
        }
      });
  }

  private executeApply(
    selections: readonly ItemSelection[],
    deviceCount: number,
    acknowledgesAccessLoss: boolean,
    acknowledgesPublicAccess: boolean,
  ): void {
    this.dockError.set(false);
    this.applyingCount.set(deviceCount);
    this.phase.set('applying');
    this.scrollBodyTop();

    this.configService
      .applyHostDefaultDeviceConfig({
        hostName: this.data.hostName,
        applies: selections.map(({part, deviceIds}) => ({
          item: part.itemKey,
          deviceIds,
        })),
        ...(acknowledgesAccessLoss ? {acknowledgesAccessLoss: true} : {}),
        ...(acknowledgesPublicAccess ? {acknowledgesPublicAccess: true} : {}),
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (response) => {
          this.hasApplied = true;
          this.resultView.set(this.recordResult(selections, response));
          this.phase.set('result');
          this.scrollBodyTop();
        },
        error: () => {
          this.phase.set('select');
          this.dockError.set(true);
          this.scrollBodyTop();
        },
      });
  }

  private recordResult(
    selections: readonly ItemSelection[],
    response: ApplyHostDefaultDeviceConfigResponse,
  ): ApplyResultView {
    const rawFailures = response.failures ?? [];
    const failures: ApplyFailure[] = rawFailures.map((failure) => ({
      id: failure.device?.deviceId ?? '',
      reason: failure.error?.message || 'The update was rejected',
    }));
    const failedIds = new Set(failures.map((failure) => failure.id));
    const retryIds: string[] = [];
    for (const failure of rawFailures) {
      const id = failure.device?.deviceId;
      if (failure.retryable === true && id) retryIds.push(id);
    }

    for (const {part, deviceIds} of selections) {
      const key = part.change.item.key;
      let done = this.updatedBy.get(key);
      if (!done) {
        done = new Set<string>();
        this.updatedBy.set(key, done);
      }
      for (const id of deviceIds) {
        if (!failedIds.has(id)) done.add(id);
      }
    }

    const allUpdated = new Set<string>();
    for (const ids of this.updatedBy.values()) {
      for (const id of ids) allUpdated.add(id);
    }
    const updated = allUpdated.size;
    const single =
      this.data.changes.length === 1 ? this.data.changes[0].item : null;
    const singleNote = !single
      ? ''
      : single.key === 'owners'
        ? 'Access changes can take up to 5 minutes.'
        : single.values.length === 0
          ? `${single.label} was removed from every updated device.`
          : `${updated === 1 ? 'It now matches' : 'They now match'} this host\u2019s default.`;
    const itemRows: ResultItemRow[] = single
      ? []
      : this.parts().map((part) => {
          const done = this.updatedBy.get(part.change.item.key);
          return {
            label: part.change.item.label,
            text: done
              ? `${formatCountedNoun(done.size, 'device')} updated`
              : 'Not applied',
          };
        });

    return {
      updatedHeadline: `${formatCountedNoun(updated, 'device')} updated`,
      updatedDetail: `Updated ${formatCountedNoun(updated, 'device')}.`,
      failureHeadline: `${formatCountedNoun(failures.length, 'device')} could not be updated`,
      singleNote,
      itemRows,
      failures,
      retryIds,
      retryLabel:
        retryIds.length > 0
          ? `Try again with ${formatCountedNoun(retryIds.length, 'device')}`
          : '',
    };
  }

  private scrollBodyTop(): void {
    const el = this.bodyEl()?.nativeElement;
    if (el) el.scrollTop = 0;
    this.isScrolled.set(false);
  }
}
