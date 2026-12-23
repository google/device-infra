/**
 * @fileoverview Two-step wizard dialog for batch-configuring Wi-Fi across the selected hosts (ATS).
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  linkedSignal,
  signal,
} from '@angular/core';
import {rxResource, takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';

import {
  BatchGetHostWifiConfigsResponse,
  BatchUpdateHostWifiConfigsResponse,
  DeviceWifi,
  PreviewBatchHostWifiConfigUpdateResponse,
  TargetDeviceWifi,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {ApplyFailuresTableComponent} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table';
import {ApplyFailure} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table_models';
import {ApplyStatusComponent} from '../../../shared/components/config_common/apply_status/apply_status';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {ConfigErrorBannerComponent} from '../../../shared/components/config_common/error_banner/error_banner';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {ConfigSelectedTargetsComponent} from '../../../shared/components/config_common/selected_targets/selected_targets';
import {ConfigStepBarComponent} from '../../../shared/components/config_common/step_bar/step_bar';
import {
  describeWifiSecurity,
  EMPTY_WIFI,
  hasWifiEdits,
  matchesWifiTarget,
  toEditedWifi,
} from '../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {Dialog} from '../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../shared/composables/unsaved_changes_guard';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {getErrorMessage} from '../../../shared/utils/error_utils';
import {
  BulkConfigActionMode,
  BulkConfigDialogResult,
  BulkInlineTask,
  BulkWifiWizardDialogData,
} from '../models/bulk_config_models';

import {BulkWifiActionStep} from './bulk_wifi_action_step';

/**
 * Two-step bulk Wi-Fi configuration wizard dialog, opened for the hosts
 * selected on the ATS host search page.
 *
 *   Step 1: Choose action (set a Wi-Fi network or remove Wi-Fi), rendered by
 *     `BulkWifiActionStep`; its state lives here so that it survives while
 *     Review is on screen.
 *   Step 2: Review the hosts that would change, as the backend groups them,
 *     select which of them to update, and apply.
 */
@Component({
  selector: 'app-bulk-wifi-wizard-dialog',
  templateUrl: './bulk_wifi_wizard_dialog.ng.html',
  styleUrl: './bulk_wifi_wizard_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ApplyFailuresTableComponent,
    ApplyStatusComponent,
    BulkWifiActionStep,
    ConfigErrorBannerComponent,
    ConfigSelectedTargetsComponent,
    ConfigStepBarComponent,
    Dialog,
    DiffChipsComponent,
    MatButtonModule,
    MatIconModule,
    PluralPipe,
    SelectableGroupsTableComponent,
  ],
})
export class BulkWifiWizardDialog {
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef =
    inject<MatDialogRef<BulkWifiWizardDialog, BulkConfigDialogResult>>(
      MatDialogRef,
    );

  /** The selected hosts, listed in the subtitle drawer. */
  readonly hostNames: readonly string[] =
    inject<BulkWifiWizardDialogData>(MAT_DIALOG_DATA).hostNames;

  readonly stepLabels: readonly string[] = ['Choose action', 'Review'];

  // --- Step 1: Choose action ---

  /** Step 1 selected action ('set' or 'remove'), preserved across Review. */
  readonly actionMode = signal<BulkConfigActionMode>('set');
  readonly isRemove = computed(() => this.actionMode() === 'remove');

  /**
   * Current Wi-Fi of the selected hosts as the backend groups it, with the
   * networks used on other hosts.
   */
  readonly currentWifiResource = rxResource<
    BatchGetHostWifiConfigsResponse,
    void
  >({
    defaultValue: {},
    stream: () =>
      this.configService.batchGetHostWifiConfigs({
        hostNames: [...this.hostNames],
      }),
  });

  /** The loaded response; empty while loading or after a failure. */
  private readonly currentWifi = computed<BatchGetHostWifiConfigsResponse>(
    () =>
      this.currentWifiResource.hasValue()
        ? this.currentWifiResource.value()
        : {},
  );

  /** Status adapter passed to `BulkPanelStatus`. */
  readonly currentWifiStatus: Pick<
    BulkInlineTask,
    'isLoading' | 'error' | 'retry'
  > = {
    isLoading: this.currentWifiResource.isLoading,
    error: computed(() => {
      const err = this.currentWifiResource.error();
      return err
        ? getErrorMessage(err, 'Failed to load current Wi-Fi on selected hosts')
        : null;
    }),
    retry: () => {
      this.currentWifiResource.reload();
    },
  };

  readonly currentWifiLoaded = computed(
    () =>
      !this.currentWifiResource.isLoading() &&
      !this.currentWifiResource.error(),
  );

  /**
   * The selected hosts grouped by their current Wi-Fi, as the backend groups
   * and orders them.
   */
  readonly currentWifiGroups = computed(() => this.currentWifi().groups ?? []);

  /** Networks used on hosts outside the selection, for the SSID autocomplete. */
  readonly suggestions = computed(
    () => this.currentWifi().candidateWifis ?? [],
  );

  /** The network shared by all hosts; absent for mixed or unset networks. */
  readonly sharedWifi = computed(() => {
    const groups = this.currentWifiGroups();
    const wifi = groups.length === 1 ? groups[0].currentWifi : undefined;
    return wifi?.ssid ? wifi : undefined;
  });

  // Only an untouched form can be prefilled. Clear fields is an explicit edit.
  readonly editedWifi = signal<DeviceWifi | undefined>(undefined);
  readonly targetWifi = computed(
    () => this.editedWifi() ?? toEditedWifi(this.sharedWifi()),
  );

  /** Whether every selected host already has the network in the form. */
  readonly allMatchTarget = computed(() => {
    const shared = this.sharedWifi();
    return (
      shared !== undefined && matchesWifiTarget(shared, this.targetWifi())
    );
  });

  /**
   * Whether Wi-Fi can be removed: known to be set on at least one selected
   * host.
   */
  readonly canRemove = computed(
    () =>
      this.currentWifiLoaded() &&
      this.currentWifiGroups().some((group) => group.currentWifi?.ssid),
  );

  /**
   * Whether the user can proceed to Review. Set needs an SSID that differs
   * from what every selected host already uses; it does not wait for the
   * current Wi-Fi to load, since Review checks each host again.
   */
  readonly canProceed = computed(() => {
    if (this.isRemove()) return this.canRemove();
    return Boolean(this.targetWifi().ssid.trim()) && !this.allMatchTarget();
  });

  /**
   * The change to preview. The network is sent as entered: the backend trims
   * its name.
   */
  readonly targetPayload = computed<TargetDeviceWifi>(() =>
    this.isRemove() ? {clearWifi: {}} : {wifi: this.targetWifi()},
  );

  // --- Step 2: Review ---

  /**
   * The change to review, set by Next and unset by Back. Review and Apply use
   * the same snapshot. The form is inert while the preview loads.
   */
  private readonly previewTarget = signal<TargetDeviceWifi | undefined>(
    undefined,
  );

  /** What `previewTarget` would do to the selected hosts. */
  private readonly previewResource = rxResource<
    PreviewBatchHostWifiConfigUpdateResponse | undefined,
    TargetDeviceWifi | undefined
  >({
    params: () => this.previewTarget(),
    stream: ({params: target}) =>
      this.configService.previewBatchHostWifiConfigUpdate({
        hostNames: [...this.hostNames],
        target,
      }),
  });

  /** Whether the backend is being asked what the change would do. */
  readonly isLoadingPreview = this.previewResource.isLoading;
  /** Why the backend could not tell what the change would do. */
  readonly previewError = computed(() => {
    const error = this.previewResource.error();
    return error ? getErrorMessage(error, 'Request failed.') : '';
  });
  /** What the change would do to the selected hosts; set while on Review. */
  readonly preview = computed(() =>
    this.previewResource.hasValue() ? this.previewResource.value() : undefined,
  );
  /** Whether the change on Review removes Wi-Fi. */
  readonly isReviewRemove = computed(
    () => this.previewTarget()?.clearWifi !== undefined,
  );
  /** The network that the change on Review sets; empty for a removal. */
  readonly reviewWifi = computed(
    () => this.previewTarget()?.wifi ?? EMPTY_WIFI,
  );

  /** Security of the target network (e.g. 'Password protected, Hidden'). */
  readonly targetSecurity = computed(() =>
    describeWifiSecurity(this.reviewWifi()),
  );
  /** Whether Review shows the password of the target network; not at first. */
  readonly showsPassword = linkedSignal({
    source: () => this.preview(),
    computation: () => false,
  });

  /**
   * The hosts that would change, grouped as the backend returns them, with
   * what the backend says the change keeps, removes and adds.
   */
  readonly reviewGroups = computed(() =>
    (this.preview()?.groups ?? []).map((group) => ({
      ...group,
      targets: (group.hostNames ?? []).map((id) => ({id})),
    })),
  );

  /** Number of hosts that would change. */
  readonly changingCount = computed(() =>
    this.reviewGroups().reduce((sum, group) => sum + group.targets.length, 0),
  );

  /** Names of the hosts to update; every host that would change at first. */
  readonly selectedHostNames = linkedSignal<ReadonlySet<string>>(
    () =>
      new Set(
        this.reviewGroups().flatMap((group) => group.targets.map(({id}) => id)),
      ),
  );

  // --- Apply ---

  private readonly isApplying = signal(false);
  /** Why the change could not be sent; no host was updated. */
  readonly applyError = signal('');
  /** What the backend did to the hosts, once the change is applied. */
  readonly result = signal<BatchUpdateHostWifiConfigsResponse | undefined>(
    undefined,
  );

  /** What the dialog shows. */
  readonly state = computed(() => {
    if (this.result()) return 'done';
    if (this.isApplying()) return 'applying';
    return this.preview() ? 'review' : 'action';
  });

  readonly canApply = computed(
    () => this.state() === 'review' && this.selectedHostNames().size > 0,
  );

  readonly updatedCount = computed(
    () => this.result()?.updatedHostNames?.length ?? 0,
  );

  /**
   * The hosts that could not be updated, as rows of a table, each with the
   * reason the backend gives.
   */
  readonly failures = computed<ApplyFailure[]>(() =>
    Object.entries(this.result()?.errors ?? {}).map(([id, error]) => ({
      id,
      reason:
        error.message?.trim() ||
        (error.code === 'PERMISSION_DENIED'
          ? 'Permission denied to update host Wi-Fi.'
          : 'Could not update host Wi-Fi.'),
    })),
  );

  /** Number of hosts that would change and that the user left out. */
  readonly excludedCount = computed(
    () => this.changingCount() - this.selectedHostNames().size,
  );

  /**
   * Whether closing would drop what the user chose and has not applied: an
   * action other than the one the dialog opens with, a network that the user
   * entered, or the Review of a change to at least one host. Also while the
   * change is applied.
   */
  private readonly hasUnappliedInput = computed(() => {
    const state = this.state();
    if (state === 'applying') return true;
    if (state === 'review') return this.changingCount() > 0;
    if (state !== 'action') return false;
    if (this.isRemove()) return true;
    const prefilled = this.sharedWifi() ?? EMPTY_WIFI;
    return hasWifiEdits(prefilled, this.targetWifi());
  });

  constructor() {
    // Escape and the backdrop close the dialog as its buttons do, so that the
    // hosts page is told of an update however the dialog is closed; they
    // leave it open while it has unapplied input.
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.hasUnappliedInput(),
      close: () => {
        this.close();
      },
    });
  }

  /** Asks the backend what the change would do, then shows Review. */
  goToReview(): void {
    if (!this.canProceed() || this.isLoadingPreview()) return;
    // A copy, so that asking again after a failure loads the preview again.
    this.previewTarget.set({...this.targetPayload()});
  }

  /** Returns to Choose action, which keeps what the user entered. */
  goToAction(): void {
    this.applyError.set('');
    this.previewTarget.set(undefined);
  }

  /**
   * Applies the change on Review to the selected hosts, then shows what
   * happened to each. A request that fails as a whole updated no host: Review
   * stays, with the reason.
   */
  apply(): void {
    const target = this.previewTarget();
    if (!target || !this.canApply()) return;
    this.isApplying.set(true);
    this.applyError.set('');
    this.configService
      .batchUpdateHostWifiConfigs({
        hostNames: [...this.selectedHostNames()],
        target,
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (result) => {
          this.isApplying.set(false);
          this.result.set(result);
        },
        error: (err: unknown) => {
          this.isApplying.set(false);
          this.applyError.set(getErrorMessage(err, 'Request failed.'));
        },
      });
  }

  /** Closes the dialog, telling whether a host was updated. */
  close(): void {
    if (this.state() === 'applying') return;
    this.dialogRef.close(this.updatedCount() > 0 ? {updated: true} : undefined);
  }
}
