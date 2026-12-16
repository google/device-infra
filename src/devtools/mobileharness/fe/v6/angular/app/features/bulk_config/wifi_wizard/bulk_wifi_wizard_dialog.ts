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
import {merge, of} from 'rxjs';
import {catchError, filter} from 'rxjs/operators';

import {
  BatchGetHostWifiConfigsResponse,
  BatchUpdateHostWifiConfigsResponse,
  DeviceWifi,
  PreviewBatchHostWifiConfigUpdateResponse,
  TargetDeviceWifi,
  UpdateError,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {
  ApplyFailure,
  ApplyFailuresTableComponent,
} from '../../../shared/components/config_common/apply_failures_table/apply_failures_table';
import {ApplyStatusComponent} from '../../../shared/components/config_common/apply_status/apply_status';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {ConfigErrorBannerComponent} from '../../../shared/components/config_common/error_banner/error_banner';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {ConfigStepBarComponent} from '../../../shared/components/config_common/step_bar/step_bar';
import {
  describeWifiSecurity,
  WifiSuggestion,
} from '../../../shared/components/config_common/wifi_form/wifi_form';
import {Dialog} from '../../../shared/components/dialog/dialog';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {getErrorMessage} from '../../../shared/utils/error_utils';
import {
  BulkConfigActionMode,
  BulkConfigDialogResult,
  BulkInlineTask,
  BulkWifiWizardDialogData,
} from '../models/bulk_config_models';

import {BulkWifiActionStep} from './bulk_wifi_action_step';
import {
  getWifiChange,
  normalizeWifi,
  toWifiGroups,
  WifiChange,
  wifiKey,
} from './wifi_groups';

/** Hosts on Review that share a current Wi-Fi, with what the change does to it. */
interface ReviewGroup {
  readonly targets: ReadonlyArray<{readonly id: string}>;
  readonly change: WifiChange;
}

const EMPTY_WIFI: DeviceWifi = {ssid: '', psk: '', scanSsid: false};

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
  standalone: true,
  templateUrl: './bulk_wifi_wizard_dialog.ng.html',
  styleUrl: './bulk_wifi_wizard_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ApplyFailuresTableComponent,
    ApplyStatusComponent,
    BulkWifiActionStep,
    ConfigErrorBannerComponent,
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
  readonly dialogData: BulkWifiWizardDialogData = inject(MAT_DIALOG_DATA);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly destroyRef = inject(DestroyRef);
  private readonly dialogRef =
    inject<MatDialogRef<BulkWifiWizardDialog, BulkConfigDialogResult>>(
      MatDialogRef,
    );

  /** The selected hosts, listed in the subtitle drawer. */
  readonly hostNames: readonly string[] = this.dialogData.hostNames;

  /** Whether the subtitle lists the selected hosts. */
  readonly showsHostNames = signal(false);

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

  /** The selected hosts grouped by their current Wi-Fi. */
  readonly currentWifiGroups = computed(() =>
    toWifiGroups(
      (this.currentWifi().groups ?? []).map((group) => ({
        currentWifi: group.currentWifi,
        ids: group.hostNames ?? [],
      })),
      'host',
    ),
  );

  /** Number of selected hosts that the backend returned. */
  readonly currentHostCount = computed(() =>
    this.currentWifiGroups().reduce((sum, group) => sum + group.ids.length, 0),
  );

  /** Networks used on hosts outside the selection, for the SSID autocomplete. */
  readonly suggestions = computed<WifiSuggestion[]>(() =>
    (this.currentWifi().candidateWifis ?? []).map((candidate) => ({
      wifi: candidate.wifi,
      usageCount: candidate.usedOnOtherHostsCount ?? 0,
    })),
  );

  /** Shown inside the SSID autocomplete while the networks load. */
  readonly suggestionsStatus = computed(() =>
    !this.isRemove() && this.currentWifiResource.isLoading()
      ? 'Loading networks…'
      : '',
  );

  /** The network shared by every selected host, or null if mixed or unset. */
  readonly sharedWifi = computed<DeviceWifi | null>(() => {
    const groups = this.currentWifiGroups();
    return groups.length === 1 && !groups[0].isUnset ? groups[0].wifi : null;
  });

  /**
   * Form value for the target Wi-Fi network. Auto-prefills once `sharedWifi`
   * resolves, without overwriting if the user already started editing.
   */
  readonly targetWifi = linkedSignal<DeviceWifi | null, DeviceWifi>({
    source: () => this.sharedWifi(),
    computation: (shared, previous) => {
      const prev = previous?.value;
      if (prev && (prev.ssid || prev.psk || prev.scanSsid)) {
        return prev;
      }
      return shared ? {...shared} : {...EMPTY_WIFI};
    },
  });

  readonly normalizedTargetWifi = computed(() =>
    normalizeWifi(this.targetWifi()),
  );

  /**
   * Whether the user can proceed to Review. Set needs an SSID that differs
   * from what every selected host already uses; it does not wait for the
   * current Wi-Fi to load, since Review checks each host again. Remove needs
   * to know that at least one selected host has Wi-Fi set.
   */
  readonly canProceed = computed(() => {
    const groups = this.currentWifiGroups();
    if (this.isRemove()) {
      return this.currentWifiLoaded() && groups.some((group) => !group.isUnset);
    }
    const key = wifiKey(this.normalizedTargetWifi());
    if (!key) return false;
    if (!this.currentWifiLoaded()) return true;
    if (groups.length === 0) return false;
    return !(groups.length === 1 && groups[0].key === key);
  });

  readonly targetPayload = computed<TargetDeviceWifi>(() =>
    this.isRemove() ? {clearWifi: {}} : {wifi: this.normalizedTargetWifi()},
  );

  // --- Step 2: Review ---

  /** Whether the backend is being asked what the change would do. */
  readonly isLoadingPreview = signal(false);
  /** Why the backend could not tell what the change would do. */
  readonly previewError = signal('');
  /** What the change would do to the selected hosts; set while on Review. */
  readonly preview = signal<
    PreviewBatchHostWifiConfigUpdateResponse | undefined
  >(undefined);

  /** Security of the target network (e.g. 'Password protected, Hidden'). */
  readonly targetSecurity = computed(() =>
    describeWifiSecurity(this.normalizedTargetWifi()),
  );
  /** Whether Review shows the password of the target network. */
  readonly showsPassword = signal(false);

  /**
   * The hosts that would change, grouped by current Wi-Fi as the backend
   * returns them. The backend returns the current Wi-Fi only, so the chips
   * that tell the change are worked out here.
   */
  readonly reviewGroups = computed<ReviewGroup[]>(() => {
    const target = this.isRemove() ? undefined : this.normalizedTargetWifi();
    return (this.preview()?.groups ?? []).map((group) => ({
      targets: (group.hostNames ?? []).map((id) => ({id})),
      change: getWifiChange(group.currentWifi, target),
    }));
  });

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

  readonly updatedCount = computed(
    () => this.result()?.updatedHostNames?.length ?? 0,
  );

  /**
   * The hosts that could not be updated, as rows of a table, each with the
   * error code and message of the backend.
   */
  readonly failures = computed<ApplyFailure[]>(() =>
    Object.entries(this.result()?.errors ?? {}).map(([id, error]) => ({
      id,
      reason: [error.code, error.message || 'Unknown error']
        .filter((part) => part && part !== 'CODE_UNSPECIFIED')
        .join(': '),
    })),
  );

  /** Number of hosts that would change and that the user left out. */
  readonly excludedCount = computed(
    () => this.changingCount() - this.selectedHostNames().size,
  );

  constructor() {
    // Esc and the backdrop close the dialog as its buttons do, so that the
    // hosts page is told of an update however the dialog is closed.
    this.dialogRef.disableClose = true;
    merge(
      this.dialogRef.backdropClick(),
      this.dialogRef
        .keydownEvents()
        .pipe(filter((event) => event.key === 'Escape')),
    )
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        this.close();
      });
  }

  /** Asks the backend what the change would do, then shows Review. */
  goToReview(): void {
    if (!this.canProceed() || this.isLoadingPreview()) return;
    this.isLoadingPreview.set(true);
    this.previewError.set('');
    this.configService
      .previewBatchHostWifiConfigUpdate({
        hostNames: [...this.hostNames],
        target: this.targetPayload(),
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (preview) => {
          this.isLoadingPreview.set(false);
          this.showsPassword.set(false);
          this.preview.set(preview);
        },
        error: (err: unknown) => {
          this.isLoadingPreview.set(false);
          this.previewError.set(getErrorMessage(err, 'Request failed.'));
        },
      });
  }

  /** Returns to Choose action, which keeps what the user entered. */
  goToAction(): void {
    this.preview.set(undefined);
  }

  /** Applies the change to the selected hosts, then shows what happened. */
  apply(): void {
    const hostNames = [...this.selectedHostNames()];
    this.isApplying.set(true);
    this.configService
      .batchUpdateHostWifiConfigs({hostNames, target: this.targetPayload()})
      .pipe(
        // A request that failed as a whole updated no host.
        catchError((err: unknown) => {
          const error: UpdateError = {
            code: 'CODE_UNSPECIFIED',
            message: getErrorMessage(err, 'Request failed.'),
          };
          return of<BatchUpdateHostWifiConfigsResponse>({
            errors: Object.fromEntries(
              hostNames.map((hostName) => [hostName, error]),
            ),
          });
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((result) => {
        this.result.set(result);
      });
  }

  /** Closes the dialog, telling whether a host was updated. */
  close(): void {
    if (this.state() === 'applying') return;
    this.dialogRef.close(this.updatedCount() > 0 ? {updated: true} : undefined);
  }
}
