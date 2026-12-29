/**
 * @fileoverview 1P v2 batch wizard dialog for configuring device Wi-Fi and host
 * default Wi-Fi (Choose action, Review, and chunked apply).
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatRadioModule} from '@angular/material/radio';
import {MatTooltipModule} from '@angular/material/tooltip';
import {Observable} from 'rxjs';

import {
  BatchWifiGroup,
  BatchWifiState,
  BatchWifiSuggestion,
  ConfigBlockedGroup,
  DeviceTarget,
  DeviceWifi,
} from '../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../core/services/config/config_service';
import {ConfigBlockedTargetsComponent} from '../../../shared/components/config_common/blocked_targets/blocked_targets';
import {ConfigCurrentGroupsTableComponent} from '../../../shared/components/config_common/current_groups_table/current_groups_table';
import {DiffChipsComponent} from '../../../shared/components/config_common/diff_chips/diff_chips';
import {SelectableGroupsTableComponent} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table';
import {WifiFormComponent} from '../../../shared/components/config_common/wifi_form/wifi_form';
import {
  describeWifiSecurity,
  EMPTY_WIFI,
} from '../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {useAccidentalCloseGuard} from '../../../shared/composables/unsaved_changes_guard';
import {
  BulkConfigActionMode,
  BulkConfigDialogResult,
  BulkV2WifiWizardDialogData,
} from '../models/bulk_config_models';
import {
  getSelectedDeviceTargets,
  getSelectedHostNames,
  runChunkedDeviceApply,
  runChunkedHostApply,
} from '../v2_common/bulk_v2_apply';
import {
  BulkV2AccessKind,
  BulkV2Noun,
  formatCurrentHeading,
  formatSelectionLine,
} from '../v2_common/bulk_v2_copy';
import {BulkV2WizardShellComponent} from '../v2_common/bulk_v2_wizard_shell';
import {
  BulkV2PreviewResponse,
  BulkV2WizardState,
} from '../v2_common/bulk_v2_wizard_state';

import {
  allGroupsMatchWifiTarget,
  CurrentWifiRow,
  getWifiContextNote,
  getWifiEmptyReviewText,
  getWifiFollowUpCopy,
  getWifiInitialDraft,
  getWifiRemoveSharedNote,
  getWifiSameText,
  getWifiSuccessFallback,
  toCurrentWifiRows,
  toTargetDeviceWifi,
  toWifiReviewGroups,
  toWifiSuggestion,
  WifiReviewGroup,
} from './bulk_v2_wifi_utils';

interface WifiStateResponse {
  readonly updatableCount: number;
  readonly blockedGroups?: ConfigBlockedGroup[];
  readonly wifi?: BatchWifiState;
}

const STEP_LABELS: readonly string[] = ['Choose action', 'Review'];

/**
 * Batch wizard for setting or removing Wi-Fi on selected 1P devices or default
 * Wi-Fi on selected 1P hosts, with grouped Review diffs, password reveal, and
 * retryable chunked apply.
 */
@Component({
  selector: 'app-bulk-v2-wifi-wizard-dialog',
  templateUrl: './bulk_v2_wifi_wizard_dialog.ng.html',
  styleUrl: './bulk_v2_wifi_wizard_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BulkV2WizardShellComponent,
    ConfigBlockedTargetsComponent,
    ConfigCurrentGroupsTableComponent,
    DiffChipsComponent,
    MatButtonModule,
    MatIconModule,
    MatRadioModule,
    MatTooltipModule,
    SelectableGroupsTableComponent,
    WifiFormComponent,
  ],
})
export class BulkV2WifiWizardDialog {
  private readonly data = inject<BulkV2WifiWizardDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<BulkV2WifiWizardDialog, BulkConfigDialogResult>>(
      MatDialogRef,
    );
  private readonly dialog = inject(MatDialog);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly wifiForm = viewChild(WifiFormComponent);

  protected readonly state = new BulkV2WizardState(inject(DestroyRef));
  protected readonly stepLabels = STEP_LABELS;
  protected readonly isHost = Boolean(this.data.hostNames);
  protected readonly dialogTitle = this.isHost
    ? 'Configure default Wi-Fi'
    : 'Configure Wi-Fi';
  protected readonly noun: BulkV2Noun = this.isHost ? 'host' : 'device';
  protected readonly nounCap = this.isHost ? 'Hosts' : 'Devices';
  private readonly accessKind: BulkV2AccessKind = this.isHost
    ? 'host_default_wifi'
    : 'device_other';
  private readonly emptyList: readonly string[] = [];

  private readonly devices = signal<readonly DeviceTarget[]>(
    this.data.devices ? [...this.data.devices] : [],
  );
  private readonly hostNames = signal<readonly string[]>(
    this.data.hostNames ? [...this.data.hostNames] : [],
  );
  protected readonly targetIds = computed(() =>
    this.isHost
      ? this.hostNames()
      : this.devices().map((device) => device.deviceId),
  );
  protected readonly targetHostNames = computed(() =>
    this.isHost
      ? this.emptyList
      : this.devices().map((device) => device.hostName ?? ''),
  );
  protected readonly hostsPhrase = computed(() =>
    this.targetIds().length === 1 ? 'this host' : 'these hosts',
  );

  protected readonly updatableCount = signal(0);
  protected readonly stateBlockedGroups = signal<readonly ConfigBlockedGroup[]>(
    [],
  );
  private readonly rawGroups = signal<readonly BatchWifiGroup[]>([]);
  private readonly rawSuggestions = signal<readonly BatchWifiSuggestion[]>([]);

  protected readonly mode = signal<BulkConfigActionMode>('set');
  protected readonly wifi = signal<DeviceWifi>({...EMPTY_WIFI});
  protected readonly passwordRequired = signal(false);
  private hasDraft = false;
  private startWifi: string | null | undefined = undefined;
  private goToReviewAfterLoad = false;

  protected readonly reviewGroups = signal<readonly WifiReviewGroup[]>([]);
  protected readonly reviewMode = signal<BulkConfigActionMode>('set');
  protected readonly reviewWifi = signal<DeviceWifi>({...EMPTY_WIFI});
  protected readonly showsPassword = signal(false);
  private readonly retryDevices = signal<readonly DeviceTarget[]>([]);
  private readonly retryHostNames = signal<readonly string[]>([]);
  private readonly followUpTargets = signal<readonly DeviceTarget[]>([]);
  private readonly followUpTotalCount = signal(0);

  protected readonly canRemove = computed(() =>
    this.rawGroups().some((group) => Boolean(group.ssid)),
  );
  protected readonly suggestions = computed(() =>
    this.rawSuggestions().map(toWifiSuggestion),
  );
  protected readonly currentRows = computed(() =>
    toCurrentWifiRows(this.rawGroups(), this.wifi(), this.mode()),
  );
  protected readonly currentHeading = computed(() =>
    formatCurrentHeading({
      what: 'networks',
      noun: this.noun,
      updatableCount: this.updatableCount(),
      selectedCount: this.targetIds().length,
    }),
  );
  protected readonly contextNote = computed(() =>
    getWifiContextNote({
      groups: this.rawGroups(),
      target: this.wifi(),
      updatableCount: this.updatableCount(),
      selectedCount: this.targetIds().length,
      noun: this.noun,
      hasSuggestions: this.suggestions().length > 0,
    }),
  );
  protected readonly removeSharedNote = computed(() =>
    getWifiRemoveSharedNote({
      groups: this.rawGroups(),
      updatableCount: this.updatableCount(),
      selectedCount: this.targetIds().length,
      noun: this.noun,
    }),
  );

  protected readonly canProceed = computed(() => {
    if (this.updatableCount() === 0) return false;
    if (this.mode() === 'remove') return this.canRemove();
    const target = this.wifi();
    if (!target.ssid.trim()) return false;
    if (this.passwordRequired() && !target.psk) return false;
    return !allGroupsMatchWifiTarget(this.rawGroups(), target);
  });

  protected readonly targetSecurity = computed(() =>
    describeWifiSecurity(this.reviewWifi(), {lowercaseHidden: true}),
  );
  protected readonly selectionLine = computed(() =>
    formatSelectionLine({
      selectedCount: this.state.selectedKeys().size,
      totalCount: this.state.changingCount(),
      noun: this.noun,
      keepText: 'Wi-Fi',
    }),
  );
  protected readonly sameText = computed(() =>
    getWifiSameText({
      sameCount: this.state.sameCount(),
      noun: this.noun,
      isRemove: this.reviewMode() === 'remove',
    }),
  );
  protected readonly emptyReviewText = computed(() =>
    getWifiEmptyReviewText({
      sameCount: this.state.sameCount(),
      selectedCount: this.targetIds().length,
      noun: this.noun,
      isRemove: this.reviewMode() === 'remove',
    }),
  );
  protected readonly successFacts = computed(
    () =>
      this.state.formatSuccessFacts(this.noun) ||
      getWifiSuccessFallback({
        noun: this.noun,
        isRemove: this.reviewMode() === 'remove',
        ssid: this.reviewWifi().ssid,
      }),
  );
  protected readonly retryCount = computed(() =>
    this.isHost ? this.retryHostNames().length : this.retryDevices().length,
  );
  protected readonly followUp = computed(() =>
    getWifiFollowUpCopy({
      totalDeviceCount: this.followUpTotalCount(),
      targetCount: this.followUpTargets().length,
      updatedHostCount: this.state.updatedCount(),
    }),
  );

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.hasUnsavedInput(),
      close: () => {
        this.close();
      },
    });
    void this.loadState();
  }

  protected onModeChange(nextMode: BulkConfigActionMode): void {
    if (nextMode === 'remove' && !this.canRemove()) return;
    this.mode.set(nextMode);
    this.state.dockError.set(null);
  }

  protected useGroup(row: CurrentWifiRow): void {
    if (row.isUnset || this.mode() === 'remove') return;
    this.wifiForm()?.useWifi(row.wifi, {requirePassword: row.requiresPassword});
  }

  protected onStepSelected(index: number): void {
    if (index === 0 && this.state.view() === 'review') this.goToAction();
  }

  protected goToAction(): void {
    this.state.cancelPending();
    this.state.dockError.set(null);
    this.state.view.set('step');
  }

  protected reloadState(): void {
    void this.loadState();
  }

  protected async goToReview(): Promise<void> {
    if (this.state.isLoadingPreview()) return;
    if (!this.canProceed()) {
      if (this.mode() === 'set' && this.wifiForm()?.problem()) {
        this.wifiForm()?.focus();
      }
      return;
    }
    await this.runPreview(this.mode(), this.wifi());
  }

  protected retryPreview(): void {
    if (this.state.isLoadingPreview()) return;
    void this.runPreview(this.reviewMode(), this.reviewWifi());
  }

  protected async apply(): Promise<void> {
    const wifiTarget = toTargetDeviceWifi(this.reviewMode(), this.reviewWifi());
    if (this.isHost) {
      const targets = getSelectedHostNames(
        this.state.rawReviewGroups(),
        this.state.selectedKeys(),
      );
      if (targets.length === 0) return;
      const plan = await this.state.confirmApply(this.dialog, this.accessKind);
      if (!plan) return;

      this.followUpTargets.set([]);
      this.followUpTotalCount.set(0);
      this.state.beginApply(targets.length);
      const result = await runChunkedHostApply({
        hostNames: targets,
        isCancelled: () => this.state.isDestroyed,
        onProgress: (done) => {
          this.state.applyDone.set(done);
        },
        send: (chunk) =>
          this.configService.batchUpdateHostConfigs({
            hostNames: chunk,
            change: {defaultWifi: wifiTarget},
            acknowledgesAccessLoss: plan.acknowledgesAccessLoss,
            acknowledgesPublicAccess: plan.acknowledgesPublicAccess,
          }),
      });
      if (this.state.finishApply(result)) {
        this.retryHostNames.set(result.retryHostNames);
        if (
          this.reviewMode() === 'set' &&
          result.failures.length === 0 &&
          result.unsureCount === 0
        ) {
          this.followUpTargets.set(result.perDeviceWifiTargets);
          this.followUpTotalCount.set(result.perDeviceWifiDeviceCount);
        }
      }
      return;
    }

    const targets = getSelectedDeviceTargets(
      this.state.rawReviewGroups(),
      this.state.selectedKeys(),
    );
    if (targets.length === 0) return;
    const plan = await this.state.confirmApply(this.dialog, this.accessKind);
    if (!plan) return;

    this.state.beginApply(targets.length);
    const result = await runChunkedDeviceApply({
      targets,
      isCancelled: () => this.state.isDestroyed,
      onProgress: (done) => {
        this.state.applyDone.set(done);
      },
      send: (chunk) =>
        this.configService.batchUpdateDeviceConfigs({
          devices: chunk,
          change: {wifi: wifiTarget},
          acknowledgesAccessLoss: plan.acknowledgesAccessLoss,
          acknowledgesPublicAccess: plan.acknowledgesPublicAccess,
        }),
    });
    if (this.state.finishApply(result)) {
      this.retryDevices.set(result.retryTargets);
    }
  }

  protected openFollowUp(): void {
    const targets = this.followUpTargets();
    if (targets.length === 0) return;
    this.dialogRef.close({
      updated: true,
      followUp: {
        kind: 'wifi',
        data: {devices: [...targets], presetWifi: {...this.reviewWifi()}},
      },
    });
  }

  protected retryFailed(): void {
    if (this.isHost) {
      const remaining = this.retryHostNames();
      if (remaining.length === 0) return;
      this.hostNames.set(remaining);
    } else {
      const remaining = this.retryDevices();
      if (remaining.length === 0) return;
      this.devices.set(remaining);
    }
    this.followUpTargets.set([]);
    this.followUpTotalCount.set(0);
    this.state.showBlocked.set(false);
    this.mode.set(this.reviewMode());
    this.wifi.set({...this.reviewWifi()});
    this.passwordRequired.set(false);
    this.hasDraft = true;
    this.startWifi = null;
    this.goToReviewAfterLoad = true;
    void this.loadState();
  }

  protected close(): void {
    this.state.close(this.dialogRef);
  }

  private hasUnsavedInput(): boolean {
    const current = this.state.view();
    if (current === 'applying' || current === 'review') return true;
    if (current !== 'step') return false;
    return (
      this.mode() !== 'set' || JSON.stringify(this.wifi()) !== this.startWifi
    );
  }

  private loadState(): Promise<void> {
    const fetch = (): Observable<WifiStateResponse> =>
      this.isHost
        ? this.configService.getBatchHostConfigState({
            hostNames: [...this.hostNames()],
            defaultWifi: {},
          })
        : this.configService.getBatchDeviceConfigState({
            devices: [...this.devices()],
            field: 'BATCH_DEVICE_CONFIG_FIELD_WIFI',
          });
    return this.state.runLoad(
      fetch,
      async (response) => {
        const blocked = response.blockedGroups ?? [];
        const groups = response.wifi?.groups ?? [];
        this.updatableCount.set(response.updatableCount);
        this.stateBlockedGroups.set(blocked);
        this.rawGroups.set(groups);
        this.rawSuggestions.set(response.wifi?.suggestions ?? []);
        if (response.updatableCount === 0 && blocked.length > 0) {
          this.goToReviewAfterLoad = false;
          this.state.view.set('all_blocked');
          return;
        }
        if (!this.hasDraft) {
          const initial = getWifiInitialDraft(groups, this.data.presetWifi);
          this.wifi.set(initial.wifi);
          this.passwordRequired.set(initial.passwordRequired);
          this.hasDraft = true;
        }
        if (this.startWifi === undefined) {
          this.startWifi = this.data.presetWifi
            ? null
            : JSON.stringify(this.wifi());
        }
        if (this.mode() === 'remove' && !this.canRemove()) {
          this.mode.set('set');
          this.wifi.set({...EMPTY_WIFI});
          this.passwordRequired.set(false);
          if (this.goToReviewAfterLoad) {
            this.goToReviewAfterLoad = false;
            await this.runPreview('remove', EMPTY_WIFI);
            return;
          }
        }
        if (this.goToReviewAfterLoad) {
          this.goToReviewAfterLoad = false;
          await this.runPreview(this.mode(), this.wifi());
          return;
        }
        this.state.view.set('step');
      },
    );
  }

  private runPreview(
    targetMode: BulkConfigActionMode,
    targetWifi: DeviceWifi,
  ): Promise<void> {
    const normalized: DeviceWifi = {
      ssid: targetWifi.ssid.trim(),
      psk: targetWifi.psk ?? '',
      scanSsid: Boolean(targetWifi.scanSsid),
    };
    const wifiTarget = toTargetDeviceWifi(targetMode, normalized);
    const fetch = (): Observable<BulkV2PreviewResponse> =>
      this.isHost
        ? this.configService.previewBatchHostConfigUpdate({
            hostNames: [...this.hostNames()],
            change: {defaultWifi: wifiTarget},
          })
        : this.configService.previewBatchDeviceConfigUpdate({
            devices: [...this.devices()],
            change: {wifi: wifiTarget},
          });
    return this.state.runPreview(
      fetch,
      (groups) => {
        this.reviewGroups.set(toWifiReviewGroups(groups, this.accessKind));
        this.reviewMode.set(targetMode);
        this.reviewWifi.set(
          targetMode === 'remove' ? {...EMPTY_WIFI} : normalized,
        );
        this.showsPassword.set(false);
      },
    );
  }
}
