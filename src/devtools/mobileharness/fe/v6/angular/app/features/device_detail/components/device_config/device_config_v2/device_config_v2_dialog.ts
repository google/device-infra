/**
 * @fileoverview 1P single-device configuration dialog v2 with a left section
 * list (Permissions, Wi-Fi, Dimensions, Stability & reboot) and one Save.
 */

import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  Injector,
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
import {firstValueFrom, forkJoin, of, Subscription} from 'rxjs';
import {catchError} from 'rxjs/operators';

import {
  DeviceWifi,
  GetDeviceConfigResult,
  GetWifiSuggestionsResponse,
  UpdateOptions,
} from '../../../../../core/models/device_config_models';
import {CommonParamsService} from '../../../../../core/services/common_params_service';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {ConfigNoteComponent} from '../../../../../shared/components/config_common/config_note/config_note';
import {DimensionFormComponent} from '../../../../../shared/components/config_common/dimension_form/dimension_form';
import {ConfigErrorBannerComponent} from '../../../../../shared/components/config_common/error_banner/error_banner';
import {ConfigFilterFieldComponent} from '../../../../../shared/components/config_common/filter_field/filter_field';
import {ConfigLimitFieldComponent} from '../../../../../shared/components/config_common/limit_field/limit_field';
import {ConfigLoadStatusComponent} from '../../../../../shared/components/config_common/load_status/load_status';
import {ConfigPrincipalInputComponent} from '../../../../../shared/components/config_common/principal_input/principal_input';
import {
  ConfigSectionItem,
  ConfigSectionListComponent,
} from '../../../../../shared/components/config_common/section_list/section_list';
import {WifiFormComponent} from '../../../../../shared/components/config_common/wifi_form/wifi_form';
import {
  EMPTY_WIFI,
  hasWifiEdits,
  matchesWifiTarget,
  WifiSuggestion,
} from '../../../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../../../shared/composables/unsaved_changes_guard';
import {SnackBarService} from '../../../../../shared/services/snackbar_service';
import {getErrorMessage} from '../../../../../shared/utils/error_utils';
import {
  CopyConfigDialog,
  CopyConfigDialogData,
  CopyConfigPart,
} from '../single_config_common/copy_config_dialog';
import {SingleConfigConfirmDialog} from '../single_config_common/single_config_confirm_dialog';
import {
  buildDiscardConfirm,
  buildReadOnlyLimits,
  buildSaveErrorConfirmation,
  buildWifiSuggestions,
  formatCopyResultMessage,
  formatReadOnlyWifi,
  formatSaveSuccessMessage,
  hasSamePrincipalSet,
  isWifiPasswordOmitted,
  SINGLE_CONFIG_DIMENSION_LABELS,
  SingleConfigConfirmSpec,
} from '../single_config_common/single_config_utils';
import {
  DeviceConfigV2DialogData,
  DeviceConfigV2DialogResult,
  DeviceConfigV2SectionId,
} from './device_config_v2_models';
import {
  buildDeviceWifiContext,
  buildUpdateDeviceConfigRequest,
  deriveDeviceConfigView,
  DerivedDeviceConfigView,
  formatReadOnlyExecutors,
  formatReadOnlyOwners,
  getDeviceExecutorsSupport,
  getDeviceOwnersSupport,
  getDevicePrincipalCount,
  isDeviceConfigLoadFailed,
  isKeepingStoredHostWifiPassword,
  MAX_DEVICE_PRINCIPALS,
  resolveSectionsToSave,
} from './device_config_v2_utils';

const COPY_PARTS: readonly CopyConfigPart[] = [
  {key: 'permissions', label: 'Permissions', checked: false},
  {key: 'wifi', label: 'Wi-Fi', checked: true},
  {key: 'dimensions', label: 'Dimensions', checked: true},
  {key: 'stability', label: 'Stability & reboot', checked: true},
];

const SAVE_FALLBACK_ERROR =
  'The service didn\u2019t answer. Your edits are still here.';

/** Multi-section 1P configuration dialog for a single device. */
@Component({
  selector: 'app-device-config-v2-dialog',
  templateUrl: './device_config_v2_dialog.ng.html',
  styleUrl: './device_config_v2_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigErrorBannerComponent,
    ConfigFilterFieldComponent,
    ConfigLimitFieldComponent,
    ConfigLoadStatusComponent,
    ConfigNoteComponent,
    ConfigPrincipalInputComponent,
    ConfigSectionListComponent,
    Dialog,
    DimensionFormComponent,
    MatButtonModule,
    MatIconModule,
    WifiFormComponent,
  ],
})
export class DeviceConfigV2Dialog {
  readonly data = inject<DeviceConfigV2DialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<
      MatDialogRef<DeviceConfigV2Dialog, DeviceConfigV2DialogResult | undefined>
    >(MatDialogRef);
  private readonly dialog = inject(MatDialog);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly commonParams = inject(CommonParamsService);
  private readonly snackBar = inject(SnackBarService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);

  private readonly ownersInput =
    viewChild<ConfigPrincipalInputComponent>('ownersInput');
  private readonly executorsInput =
    viewChild<ConfigPrincipalInputComponent>('executorsInput');
  private readonly wifiForm = viewChild<WifiFormComponent>('wifiForm');
  private readonly dimForm = viewChild<DimensionFormComponent>('dimForm');
  private readonly dimFilterField = viewChild(ConfigFilterFieldComponent);
  private readonly failsField =
    viewChild<ConfigLimitFieldComponent>('failsField');
  private readonly testsField =
    viewChild<ConfigLimitFieldComponent>('testsField');

  protected readonly dimensionLabels = SINGLE_CONFIG_DIMENSION_LABELS;
  protected readonly loadState = signal<'loading' | 'error' | 'ready'>(
    'loading',
  );
  protected readonly loadError = signal<unknown>(null);
  protected readonly view = signal<DerivedDeviceConfigView | null>(null);
  protected readonly wifiSuggestions = signal<readonly WifiSuggestion[]>([]);
  protected readonly activeSectionId = signal<string>(
    this.data.initialSection ?? 'permissions',
  );

  protected readonly owners = signal<readonly string[]>([]);
  protected readonly executors = signal<readonly string[]>([]);
  protected readonly wifi = signal<DeviceWifi>(EMPTY_WIFI);
  protected readonly wifiPasswordRequired = signal(false);
  protected readonly dimFilter = signal('');
  protected readonly maxConsecutiveFail = signal<number | null>(null);
  protected readonly maxConsecutiveTest = signal<number | null>(null);
  protected readonly isSaving = signal(false);
  protected readonly saveError = signal('');

  private readonly storedWifiPasswordDismissed = signal(false);
  private readonly usingHostDefaultWifi = signal(false);
  private readonly isChildOpen = signal(false);
  private loadSub: Subscription | null = null;
  private lastProblemKey = '';

  protected readonly subtitle = computed(() => {
    const host = this.view()?.saved.hostName ?? '';
    return host ? `${this.data.deviceId} on ${host}` : this.data.deviceId;
  });

  private readonly effectiveOwners = computed(
    () => this.ownersInput()?.effectiveValues() ?? this.owners(),
  );
  private readonly effectiveExecutors = computed(
    () => this.executorsInput()?.effectiveValues() ?? this.executors(),
  );
  private readonly isOverPrincipalLimit = computed(
    () =>
      getDevicePrincipalCount(
        this.effectiveOwners(),
        this.effectiveExecutors(),
      ) > MAX_DEVICE_PRINCIPALS,
  );
  protected readonly ownersSupport = computed(() =>
    getDeviceOwnersSupport(this.effectiveOwners(), this.effectiveExecutors()),
  );
  protected readonly executorsSupport = computed(() =>
    getDeviceExecutorsSupport(
      this.effectiveOwners(),
      this.effectiveExecutors(),
    ),
  );

  protected readonly keepsStoredWifiPassword = computed(() => {
    const v = this.view();
    return Boolean(
      v &&
        !this.wifiPasswordRequired() &&
        isKeepingStoredHostWifiPassword(
          v.saved,
          this.wifi(),
          this.storedWifiPasswordDismissed(),
        ),
    );
  });
  protected readonly wifiContext = computed(() =>
    buildDeviceWifiContext(this.wifi(), this.view()?.hostDefaultWifi ?? null),
  );

  protected readonly readOnlyOwners = computed(() =>
    formatReadOnlyOwners(this.view()?.saved.owners ?? []),
  );
  protected readonly readOnlyExecutors = computed(() =>
    formatReadOnlyExecutors(this.view()?.saved.executors ?? []),
  );
  protected readonly readOnlyWifi = computed(() =>
    formatReadOnlyWifi(this.view()?.saved.rawWifi),
  );
  protected readonly readOnlyLimits = computed(() => {
    const saved = this.view()?.saved;
    return saved
      ? buildReadOnlyLimits(saved.maxConsecutiveFail, saved.maxConsecutiveTest)
      : [];
  });

  private readonly permissionsDirty = computed(() => {
    const saved = this.view()?.saved;
    if (!saved) return false;
    return (
      !hasSamePrincipalSet(this.effectiveOwners(), saved.owners) ||
      !hasSamePrincipalSet(this.effectiveExecutors(), saved.executors)
    );
  });
  private readonly permissionsProblems = computed(() => {
    const count =
      (this.ownersInput()?.problem() ? 1 : 0) +
      (this.executorsInput()?.problem() ? 1 : 0);
    return count > 0 ? count : this.isOverPrincipalLimit() ? 1 : 0;
  });
  private readonly wifiDirty = computed(() => {
    const saved = this.view()?.saved;
    if (!saved) return false;
    return (
      hasWifiEdits(saved.wifi, this.wifi()) ||
      (saved.wifiPasswordOmitted &&
        (this.storedWifiPasswordDismissed() || this.wifiPasswordRequired()))
    );
  });
  private readonly stabilityDirty = computed(() => {
    const saved = this.view()?.saved;
    if (!saved) return false;
    return (
      this.maxConsecutiveFail() !== saved.maxConsecutiveFail ||
      this.maxConsecutiveTest() !== saved.maxConsecutiveTest
    );
  });

  protected readonly sections = computed<readonly ConfigSectionItem[]>(() => {
    const readOnly = this.view()?.readOnly ?? true;
    if (readOnly) {
      return [
        {id: 'permissions', label: 'Permissions', icon: 'manage_accounts'},
        {id: 'wifi', label: 'Wi-Fi', icon: 'wifi'},
        {id: 'dimensions', label: 'Dimensions', icon: 'tune'},
        {id: 'stability', label: 'Stability & reboot', icon: 'restart_alt'},
      ];
    }
    return [
      {
        id: 'permissions',
        label: 'Permissions',
        icon: 'manage_accounts',
        dirty: this.permissionsDirty(),
        problemCount: this.permissionsProblems(),
      },
      {
        id: 'wifi',
        label: 'Wi-Fi',
        icon: 'wifi',
        dirty: this.wifiDirty(),
        problemCount: this.wifiForm()?.problem() ? 1 : 0,
      },
      {
        id: 'dimensions',
        label: 'Dimensions',
        icon: 'tune',
        dirty: this.dimForm()?.isDirty() ?? false,
        problemCount: this.dimForm()?.problemCount() ?? 0,
      },
      {
        id: 'stability',
        label: 'Stability & reboot',
        icon: 'restart_alt',
        dirty: this.stabilityDirty(),
        problemCount:
          (this.failsField()?.hasProblem() ? 1 : 0) +
          (this.testsField()?.hasProblem() ? 1 : 0),
      },
    ];
  });

  private readonly dirtySections = computed(() =>
    this.sections().filter((section) => section.dirty),
  );
  private readonly hasProblems = computed(() =>
    this.sections().some((section) => (section.problemCount ?? 0) > 0),
  );

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.isSaving() || this.isChildOpen(),
      close: () => {
        this.requestClose();
      },
    });
    this.load();
  }

  /** Loads (or retries loading) the device configuration and Wi-Fi presets. */
  load(): void {
    this.loadSub?.unsubscribe();
    this.loadState.set('loading');
    this.loadError.set(null);
    this.view.set(null);
    this.saveError.set('');
    this.loadSub = forkJoin({
      result: this.configService.getDeviceConfig(
        this.data.deviceId,
        this.data.hostName,
      ),
      wifi: this.configService
        .getWifiSuggestions()
        .pipe(catchError(() => of<GetWifiSuggestionsResponse | null>(null))),
    })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: ({result, wifi}) => {
          if (isDeviceConfigLoadFailed(result)) {
            this.loadError.set(new Error(''));
            this.loadState.set('error');
            return;
          }
          const derived = deriveDeviceConfigView(
            result,
            this.data.hostName,
            this.commonParams.getCommonParams(),
          );
          this.owners.set([...derived.saved.owners]);
          this.executors.set([...derived.saved.executors]);
          this.wifi.set({...derived.saved.wifi});
          this.wifiPasswordRequired.set(false);
          this.storedWifiPasswordDismissed.set(false);
          this.usingHostDefaultWifi.set(false);
          this.dimFilter.set('');
          this.maxConsecutiveFail.set(derived.saved.maxConsecutiveFail);
          this.maxConsecutiveTest.set(derived.saved.maxConsecutiveTest);
          this.wifiSuggestions.set(
            buildWifiSuggestions(
              wifi,
              derived.hostDefaultWifi?.overridesDevice
                ? null
                : derived.hostDefaultWifi,
              'device',
            ),
          );
          this.view.set(derived);
          this.loadState.set('ready');
        },
        error: (err) => {
          this.loadError.set(err);
          this.loadState.set('error');
        },
      });
  }

  /** Closes the dialog immediately, or asks before discarding unsaved edits. */
  requestClose(): void {
    if (this.isSaving() || this.isChildOpen()) return;
    const labels = this.dirtySections().map((section) => section.label);
    if (labels.length === 0) {
      this.dialogRef.close(undefined);
      return;
    }
    this.openConfirm(buildDiscardConfirm(labels), () => {
      this.dialogRef.close(undefined);
    });
  }

  protected onWifiChange(next: DeviceWifi): void {
    const prev = this.wifi();
    this.wifi.set(next);
    const v = this.view();
    if (!v) return;
    if (this.usingHostDefaultWifi()) {
      const host = v.hostDefaultWifi;
      const matches =
        Boolean(host) &&
        !isWifiPasswordOmitted(host) &&
        matchesWifiTarget(
          {
            ssid: host!.ssid,
            psk: host!.psk ?? '',
            scanSsid: Boolean(host!.scanSsid),
          },
          next,
        );
      if (!matches) this.usingHostDefaultWifi.set(false);
    }
    if (!v.saved.wifiPasswordOmitted || this.storedWifiPasswordDismissed()) {
      return;
    }
    if (next.ssid !== v.saved.wifi.ssid) {
      this.storedWifiPasswordDismissed.set(true);
      return;
    }
    const nextHidden = Boolean(next.scanSsid);
    if (nextHidden !== Boolean(v.saved.wifi.scanSsid)) {
      this.wifiPasswordRequired.set(true);
    } else if (Boolean(prev.scanSsid) !== nextHidden) {
      this.wifiPasswordRequired.set(false);
    }
  }

  protected useHostDefaultWifi(): void {
    const host = this.view()?.hostDefaultWifi;
    if (!host?.ssid || host.overridesDevice) return;
    const omitted = isWifiPasswordOmitted(host);
    this.storedWifiPasswordDismissed.set(true);
    this.usingHostDefaultWifi.set(!omitted);
    this.wifiForm()?.useWifi(
      {
        ssid: host.ssid,
        psk: omitted ? '' : (host.psk ?? ''),
        scanSsid: Boolean(host.scanSsid),
      },
      {requirePassword: omitted},
    );
  }

  protected onUndoSection(sectionId: string): void {
    const saved = this.view()?.saved;
    if (!saved) return;
    switch (sectionId) {
      case 'permissions':
        this.ownersInput()?.setValues(saved.owners);
        this.executorsInput()?.setValues(saved.executors);
        break;
      case 'wifi':
        this.storedWifiPasswordDismissed.set(false);
        this.usingHostDefaultWifi.set(false);
        this.wifiForm()?.useWifi(saved.wifi);
        break;
      case 'dimensions':
        this.dimForm()?.reset();
        break;
      case 'stability':
        this.failsField()?.set(saved.maxConsecutiveFail);
        this.testsField()?.set(saved.maxConsecutiveTest);
        break;
      default:
        break;
    }
  }

  protected onFixProblem(sectionId: string): void {
    if (sectionId === 'dimensions') {
      this.dimFilter.set('');
      this.dimFilterField()?.clear();
    }
    afterNextRender(
      () => {
        if (sectionId === 'wifi') {
          this.wifiForm()?.focus();
        } else if (sectionId === 'dimensions') {
          this.dimForm()?.focusNextProblem();
        } else if (sectionId === 'permissions') {
          const owners = this.ownersInput();
          const execs = this.executorsInput();
          const targets: Array<{key: string; focus: () => void}> = [];
          if (owners?.problem()) {
            targets.push({
              key: 'owners',
              focus: () => {
                owners.focus();
              },
            });
          }
          if (execs?.problem()) {
            targets.push({
              key: 'executors',
              focus: () => {
                execs.focus();
              },
            });
          }
          if (targets.length === 0 && this.isOverPrincipalLimit() && owners) {
            targets.push({
              key: 'owners',
              focus: () => {
                owners.focus();
              },
            });
          }
          this.focusNextTarget(targets);
        } else if (sectionId === 'stability') {
          const fails = this.failsField();
          const tests = this.testsField();
          const targets: Array<{key: string; focus: () => void}> = [];
          if (fails?.hasProblem()) {
            targets.push({
              key: 'fails',
              focus: () => {
                fails.focus();
              },
            });
          }
          if (tests?.hasProblem()) {
            targets.push({
              key: 'tests',
              focus: () => {
                tests.focus();
              },
            });
          }
          this.focusNextTarget(targets);
        }
      },
      {injector: this.injector},
    );
  }

  protected openCopyDialog(): void {
    if (this.isSaving() || this.isChildOpen()) return;
    this.isChildOpen.set(true);
    this.dialog
      .open<CopyConfigDialog, CopyConfigDialogData, string | undefined>(
        CopyConfigDialog,
        {
          autoFocus: false,
          data: {
            noun: 'device',
            parts: COPY_PARTS,
            apply: (source, chosen) => this.copyFromDevice(source, chosen),
          },
        },
      )
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((message) => {
        this.isChildOpen.set(false);
        if (message) this.snackBar.showInfo(message);
      });
  }

  private async copyFromDevice(
    source: string,
    chosen: ReadonlySet<string>,
  ): Promise<string> {
    let other: GetDeviceConfigResult;
    try {
      other = await firstValueFrom(
        this.configService
          .getDeviceConfig(source, '')
          .pipe(takeUntilDestroyed(this.destroyRef)),
      );
    } catch (err) {
      if (this.destroyRef.destroyed) return '';
      throw err;
    }
    if (this.destroyRef.destroyed) return '';
    if (isDeviceConfigLoadFailed(other) || !other.deviceConfig) {
      throw new Error('Failed to load source device configuration.');
    }
    const from = deriveDeviceConfigView(other, '', {}).saved;
    if (chosen.has('permissions')) {
      this.ownersInput()?.setValues(from.owners);
      this.executorsInput()?.setValues(from.executors);
    }
    const skippedWifi = chosen.has('wifi') && from.wifiPasswordOmitted;
    if (chosen.has('wifi') && !skippedWifi) {
      this.storedWifiPasswordDismissed.set(true);
      this.usingHostDefaultWifi.set(false);
      this.wifiForm()?.useWifi(from.wifi);
    }
    if (chosen.has('dimensions')) {
      this.dimForm()?.fill(from.dimensions);
    }
    if (chosen.has('stability')) {
      this.failsField()?.set(from.maxConsecutiveFail);
      this.testsField()?.set(from.maxConsecutiveTest);
    }
    return formatCopyResultMessage(
      source,
      skippedWifi,
      chosen.size === 1 && chosen.has('wifi'),
    );
  }

  /** Commits pending drafts and saves all changed sections in one request. */
  save(): void {
    const v = this.view();
    if (!v || v.readOnly || this.isSaving()) return;
    this.ownersInput()?.commit();
    this.executorsInput()?.commit();
    this.dimForm()?.commitPending();
    if (this.hasProblems()) return;
    const edited = this.dirtySections().map(
      (section) => section.id as DeviceConfigV2SectionId,
    );
    const sections = resolveSectionsToSave(
      edited,
      v.startsDirty,
      this.keepsStoredWifiPassword(),
    );
    if (sections.length === 0) return;
    this.sendSave(v, sections, {checkPublicAccess: true});
  }

  private sendSave(
    v: DerivedDeviceConfigView,
    sections: readonly DeviceConfigV2SectionId[],
    options: UpdateOptions,
  ): void {
    this.isSaving.set(true);
    this.saveError.set('');
    const request = buildUpdateDeviceConfigRequest({
      deviceId: this.data.deviceId,
      hostName: v.saved.hostName,
      sections,
      owners: this.owners(),
      executors: this.executors(),
      wifi: this.wifi(),
      copyHostDefaultWifi: this.usingHostDefaultWifi(),
      dimensions: this.dimForm()?.draft() ?? v.saved.dimensions,
      maxConsecutiveFail:
        this.maxConsecutiveFail() ?? v.saved.maxConsecutiveFail,
      maxConsecutiveTest:
        this.maxConsecutiveTest() ?? v.saved.maxConsecutiveTest,
      options,
    });
    this.configService
      .updateDeviceConfig(request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          this.isSaving.set(false);
          if (res.success) {
            this.snackBar.showSuccess(
              formatSaveSuccessMessage(
                this.data.deviceId,
                sections.includes('permissions'),
              ),
            );
            this.dialogRef.close('saved');
            return;
          }
          const confirmation = buildSaveErrorConfirmation(res.error, {
            noun: 'device',
            hadPrincipals: v.saved.owners.length > 0,
            afterPrincipals: this.owners(),
            hasExecutorsAfter: this.executors().length > 0,
            previousOptions: options,
          });
          if (confirmation) {
            this.openConfirm(confirmation.spec, () => {
              this.sendSave(v, sections, confirmation.options);
            });
            return;
          }
          this.saveError.set(res.error?.message || 'The update was rejected.');
        },
        error: (err) => {
          this.isSaving.set(false);
          this.saveError.set(getErrorMessage(err, SAVE_FALLBACK_ERROR));
        },
      });
  }

  private openConfirm(
    spec: SingleConfigConfirmSpec,
    onAccept: () => void,
  ): void {
    this.isChildOpen.set(true);
    this.dialog
      .open<SingleConfigConfirmDialog, SingleConfigConfirmSpec, boolean>(
        SingleConfigConfirmDialog,
        {data: spec, autoFocus: false},
      )
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((accepted) => {
        this.isChildOpen.set(false);
        if (accepted) onAccept();
      });
  }

  private focusNextTarget(
    targets: ReadonlyArray<{key: string; focus: () => void}>,
  ): void {
    if (targets.length === 0) return;
    const index = targets.findIndex((item) => item.key === this.lastProblemKey);
    const next = targets[(index + 1) % targets.length];
    this.lastProblemKey = next.key;
    next.focus();
  }
}
