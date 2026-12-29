/**
 * @fileoverview 1P single-host configuration dialog v2 with a left section list
 * (Host admins, Default or Shared device config, Device discovery, Host
 * properties), one Save, drift-based default application, Config Pusher
 * controls, and Switch to per-device config.
 */

import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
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
import {firstValueFrom, forkJoin, Observable, of, Subscription} from 'rxjs';
import {catchError, finalize, map, switchMap} from 'rxjs/operators';

import {
  ConfiguredDimension,
  DeviceWifi,
  GetWifiSuggestionsResponse,
  UpdateOptions,
} from '../../../../../core/models/device_config_models';
import {
  GetHostConfigResult,
  HostDefaultConfigItemKey,
  SwitchHostToPerDeviceConfigResponse,
} from '../../../../../core/models/host_config_models';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {ConfigNoteComponent} from '../../../../../shared/components/config_common/config_note/config_note';
import {
  DefaultConfigDriftState,
  DefaultConfigItem,
} from '../../../../../shared/components/config_common/default_config_table/default_config_table';
import {ConfigErrorBannerComponent} from '../../../../../shared/components/config_common/error_banner/error_banner';
import {ConfigLoadStatusComponent} from '../../../../../shared/components/config_common/load_status/load_status';
import {ConfigPrincipalInputComponent} from '../../../../../shared/components/config_common/principal_input/principal_input';
import {getRealPrincipals} from '../../../../../shared/components/config_common/principal_input/principal_input_utils';
import {ConfigPropertyFormComponent} from '../../../../../shared/components/config_common/property_form/property_form';
import {
  ConfigSectionItem,
  ConfigSectionListComponent,
} from '../../../../../shared/components/config_common/section_list/section_list';
import {WifiSuggestion} from '../../../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../../../shared/composables/unsaved_changes_guard';
import {SnackBarService} from '../../../../../shared/services/snackbar_service';
import {getErrorMessage} from '../../../../../shared/utils/error_utils';
import {
  CopyConfigDialog,
  CopyConfigDialogData,
} from '../../../../device_detail/components/device_config/single_config_common/copy_config_dialog';
import {SingleConfigConfirmDialog} from '../../../../device_detail/components/device_config/single_config_common/single_config_confirm_dialog';
import {
  buildDiscardConfirm,
  buildSaveErrorConfirmation,
  buildWifiSuggestions,
  formatCopyResultMessage,
  formatSaveSuccessMessage,
  hasSamePrincipalSet,
  SingleConfigConfirmSpec,
} from '../../../../device_detail/components/device_config/single_config_common/single_config_utils';
import {
  ApplyHostDefaultsDialog,
  ApplyHostDefaultsDialogData,
  ApplyHostDefaultsDialogResult,
} from './apply_host_defaults_dialog';
import {
  HostConfigV2DialogData,
  HostConfigV2DialogResult,
  HostConfigV2SectionId,
} from './host_config_v2_models';
import {
  buildHostCopyParts,
  buildStandardPusherRequest,
  buildStopPusherConfirm,
  buildUpdateHostConfigRequest,
  DerivedHostConfigView,
  deriveHostConfigView,
  filterEditableHostProperties,
  getHostAdminsSupport,
  HostConfigNote,
  HostConfigNoteAction,
  HostDirtyFlags,
  isHostConfigLoadFailed,
} from './host_config_v2_utils';
import {
  buildHostDefaultChanges,
  buildPostSaveOfferConfirm,
  computeCurrentDefaultItems,
  filterOfferableChanges,
  getWifiPasswordDiff,
  HostDefaultChange,
  toDefaultConfigDriftState,
  toHostDefaultConfigItemKey,
  toItemKeyString,
} from './host_defaults_flow_utils';
import {HostDefaultsSectionComponent} from './host_defaults_section';
import {HostDiscoveryFormComponent} from './host_discovery_form';
import {
  SwitchToPerDeviceDialog,
  SwitchToPerDeviceDialogData,
} from './switch_to_per_device_dialog';

const SAVE_FALLBACK_ERROR =
  'The service didn\u2019t answer. Your edits are still here.';

interface SavedDefaultsSnapshot {
  readonly admins: readonly string[];
  readonly executors: readonly string[];
  readonly wifi: DeviceWifi;
  readonly dimensions: readonly ConfiguredDimension[];
  readonly maxConsecutiveFail: number;
  readonly maxConsecutiveTest: number;
}

/** Multi-section 1P configuration dialog for a single host. */
@Component({
  selector: 'app-host-config-v2-dialog',
  templateUrl: './host_config_v2_dialog.ng.html',
  styleUrl: './host_config_v2_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    ConfigErrorBannerComponent,
    ConfigLoadStatusComponent,
    ConfigNoteComponent,
    ConfigPrincipalInputComponent,
    ConfigPropertyFormComponent,
    ConfigSectionListComponent,
    Dialog,
    HostDefaultsSectionComponent,
    HostDiscoveryFormComponent,
    MatButtonModule,
    MatIconModule,
  ],
})
export class HostConfigV2Dialog {
  readonly data = inject<HostConfigV2DialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<
      MatDialogRef<HostConfigV2Dialog, HostConfigV2DialogResult | undefined>
    >(MatDialogRef);
  private readonly dialog = inject(MatDialog);
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly snackBar = inject(SnackBarService);
  private readonly hostEl = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);

  private readonly sectionList = viewChild(ConfigSectionListComponent);
  private readonly adminsInput =
    viewChild<ConfigPrincipalInputComponent>('adminsInput');
  private readonly defaultsSection =
    viewChild<HostDefaultsSectionComponent>('defaultsSection');
  private readonly discoveryForm =
    viewChild<HostDiscoveryFormComponent>('discoveryForm');
  private readonly propertyForm =
    viewChild<ConfigPropertyFormComponent>('propertyForm');

  protected readonly loadState = signal<'loading' | 'error' | 'ready'>(
    'loading',
  );
  protected readonly loadError = signal<unknown>(null);
  protected readonly view = signal<DerivedHostConfigView | null>(null);
  protected readonly drift = signal<DefaultConfigDriftState>({
    state: 'loading',
  });
  protected readonly wifiSuggestions = signal<readonly WifiSuggestion[]>([]);
  protected readonly activeSectionId = signal<string>(
    this.data.initialSection ?? 'admins',
  );
  protected readonly admins = signal<readonly string[]>([]);
  protected readonly editingDefaults = signal(false);
  protected readonly isSaving = signal(false);
  protected readonly saveError = signal('');

  private readonly switchPreview =
    signal<SwitchHostToPerDeviceConfigResponse | null>(null);
  // Defers reading projected child signals until their initial template input
  // bindings have run, since `<app-config-section-list>` evaluates `sections`
  // earlier in the same update pass.
  private readonly childrenReady = signal(false);
  private readonly isChildOpen = signal(false);
  private hiddenOverlay: {
    readonly pane: HTMLElement | null;
    readonly backdrop: HTMLElement | null;
  } | null = null;
  private hasChanged = false;
  private loadSub: Subscription | null = null;
  private driftSub: Subscription | null = null;

  protected readonly effectiveAdmins = computed(() =>
    this.childrenReady()
      ? (this.adminsInput()?.effectiveValues() ?? this.admins())
      : this.admins(),
  );
  protected readonly adminsSupport = computed(() =>
    getHostAdminsSupport(this.effectiveAdmins(), this.view()?.shared ?? false),
  );
  private readonly adminsDirty = computed(() => {
    const saved = this.view()?.saved;
    return saved
      ? !hasSamePrincipalSet(this.effectiveAdmins(), saved.admins)
      : false;
  });

  protected readonly activeNotes = computed<readonly HostConfigNote[]>(() => {
    const v = this.view();
    if (!v) return [];
    const notes: HostConfigNote[] = [];
    if (v.topNote) notes.push(v.topNote);
    const sectionNote = v.sectionNotes.get(
      this.activeSectionId() as HostConfigV2SectionId,
    );
    if (sectionNote) notes.push(sectionNote);
    return notes;
  });

  protected readonly sections = computed<readonly ConfigSectionItem[]>(() => {
    const v = this.view();
    if (!v) return [];
    const ready = this.childrenReady();
    const canEditAll = !v.readOnly && !v.lockAll;
    const canEditProps = !v.readOnly && !v.lockProps;
    return [
      {
        id: 'admins',
        label: 'Host admins',
        icon: 'admin_panel_settings',
        locked: v.lockAll,
        dirty: ready && canEditAll && this.adminsDirty(),
        problemCount:
          ready && canEditAll && this.adminsInput()?.problem() ? 1 : 0,
      },
      {
        id: 'defaults',
        label: v.setTitle,
        heading:
          canEditAll && this.editingDefaults()
            ? `Edit ${v.setName}`
            : v.setTitle,
        icon: v.shared ? 'devices' : 'phonelink_setup',
        locked: v.lockAll,
        dirty:
          ready && canEditAll && (this.defaultsSection()?.isDirty() ?? false),
        problemCount:
          ready && canEditAll
            ? (this.defaultsSection()?.problemCount() ?? 0)
            : 0,
      },
      {
        id: 'discovery',
        label: 'Device discovery',
        icon: 'usb',
        dirty:
          ready && !v.readOnly && (this.discoveryForm()?.isDirty() ?? false),
        problemCount:
          ready && !v.readOnly
            ? (this.discoveryForm()?.problemCount() ?? 0)
            : 0,
      },
      {
        id: 'properties',
        label: 'Host properties',
        icon: 'list_alt',
        locked: v.lockProps,
        dirty:
          ready && canEditProps && (this.propertyForm()?.isDirty() ?? false),
        problemCount:
          ready && canEditProps
            ? (this.propertyForm()?.problemCount() ?? 0)
            : 0,
      },
    ];
  });

  protected readonly copyParts = computed(() =>
    buildHostCopyParts(this.sections()),
  );
  private readonly dirtySections = computed(() =>
    this.sections().filter((section) => section.dirty),
  );
  private readonly firstProblemSection = computed(() =>
    this.sections().find(
      (section) => !section.locked && (section.problemCount ?? 0) > 0,
    ),
  );

  constructor() {
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.isSaving() || this.isChildOpen(),
      close: () => {
        this.requestClose();
      },
    });
    this.destroyRef.onDestroy(() => {
      this.setOverlayHidden(false);
    });
    this.load();
  }

  /** Loads (or retries loading) the host configuration and optional preview. */
  load(onReady?: () => void): void {
    this.loadSub?.unsubscribe();
    this.driftSub?.unsubscribe();
    this.loadState.set('loading');
    this.loadError.set(null);
    this.view.set(null);
    this.childrenReady.set(false);
    this.switchPreview.set(null);
    this.drift.set({state: 'loading'});
    this.saveError.set('');
    this.loadSub = forkJoin({
      result: this.configService.getHostConfig(this.data.hostName),
      wifi: this.configService
        .getWifiSuggestions()
        .pipe(catchError(() => of<GetWifiSuggestionsResponse | null>(null))),
    })
      .pipe(
        switchMap(({result, wifi}) => {
          if (isHostConfigLoadFailed(result)) {
            return of({result, wifi, failed: true, preview: null});
          }
          const initial = deriveHostConfigView(result, this.data.hostName);
          if (!initial.shared || initial.readOnly || initial.lockProps) {
            return of({result, wifi, failed: false, preview: null});
          }
          return this.configService
            .switchHostToPerDeviceConfig({
              hostName: this.data.hostName,
              validateOnly: true,
            })
            .pipe(
              catchError(() =>
                of<SwitchHostToPerDeviceConfigResponse | null>(null),
              ),
              map((preview) => ({result, wifi, failed: false, preview})),
            );
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe({
        next: ({result, wifi, failed, preview}) => {
          if (failed) {
            this.loadError.set(new Error(''));
            this.loadState.set('error');
            return;
          }
          const derived = deriveHostConfigView(
            result,
            this.data.hostName,
            preview?.deviceCount ?? null,
            Boolean(preview),
          );
          this.switchPreview.set(preview);
          this.admins.set([...derived.saved.admins]);
          this.editingDefaults.set(false);
          this.wifiSuggestions.set(buildWifiSuggestions(wifi, null, 'device'));
          this.view.set(derived);
          this.loadState.set('ready');
          afterNextRender(
            () => {
              if (this.view() === derived) {
                this.childrenReady.set(true);
              }
            },
            {injector: this.injector},
          );
          if (derived.compare) {
            this.loadDrift();
          }
          onReady?.();
        },
        error: (err) => {
          this.loadError.set(err);
          this.loadState.set('error');
        },
      });
  }

  /** Loads counts-only drift between the saved default config and devices. */
  loadDrift(onDone?: () => void): void {
    this.driftSub?.unsubscribe();
    this.drift.set({state: 'loading'});
    this.driftSub = this.configService
      .getHostDefaultDeviceConfigDrift({hostName: this.data.hostName})
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          this.drift.set(toDefaultConfigDriftState(res));
          onDone?.();
        },
        error: () => {
          this.defaultsSection()?.captureIntroHeight();
          this.drift.set({state: 'failed'});
          onDone?.();
        },
      });
  }

  /** Closes the dialog immediately, or asks before discarding unsaved edits. */
  requestClose(): void {
    if (this.isSaving() || this.isChildOpen()) return;
    const labels = this.dirtySections().map((section) => section.label);
    if (labels.length === 0) {
      this.dialogRef.close({changed: this.hasChanged});
      return;
    }
    this.openConfirm(buildDiscardConfirm(labels), () => {
      this.dialogRef.close({changed: this.hasChanged});
    });
  }

  protected setEditingDefaults(on: boolean): void {
    this.editingDefaults.set(on);
    this.sectionList()?.scrollToTop();
    afterNextRender(
      () => {
        this.sectionList()?.focusHeading();
      },
      {injector: this.injector},
    );
  }

  protected showAdminsSection(): void {
    this.sectionList()?.selectSection('admins');
  }

  protected noteActionLabel(action: HostConfigNoteAction): string {
    switch (action) {
      case 'use_standard_pusher':
        return 'Use the standard setting';
      case 'stop_pusher':
        return 'Stop using Config Pusher';
      case 'switch_to_per_device':
        return 'Switch to per-device config';
      default: {
        const exhaustive: never = action;
        return exhaustive;
      }
    }
  }

  protected onNoteAction(action: HostConfigNoteAction): void {
    switch (action) {
      case 'use_standard_pusher':
        this.useStandardPusher();
        break;
      case 'stop_pusher':
        this.stopPusher();
        break;
      case 'switch_to_per_device':
        this.switchToPerDevice();
        break;
      default: {
        const exhaustive: never = action;
        return exhaustive;
      }
    }
  }

  protected onUndoSection(sectionId: string): void {
    const saved = this.view()?.saved;
    if (!saved) return;
    switch (sectionId) {
      case 'admins':
        this.adminsInput()?.setValues(saved.admins);
        break;
      case 'defaults':
        this.defaultsSection()?.reset();
        break;
      case 'discovery':
        this.discoveryForm()?.reset();
        break;
      case 'properties':
        this.propertyForm()?.reset();
        break;
      default:
        break;
    }
  }

  protected onFixProblem(sectionId: string): void {
    if (sectionId === 'defaults') {
      this.defaultsSection()?.focusNextProblem();
      return;
    }
    afterNextRender(
      () => {
        switch (sectionId) {
          case 'admins':
            this.adminsInput()?.focus();
            break;
          case 'discovery':
            this.discoveryForm()?.focusFirstProblem();
            break;
          case 'properties':
            this.propertyForm()?.focusFirstProblem();
            break;
          default:
            break;
        }
      },
      {injector: this.injector},
    );
  }

  protected openDefaultItem(item: DefaultConfigItem): void {
    if (this.isSaving() || this.isChildOpen()) return;
    const restore = () => {
      this.setOverlayHidden(false);
      this.isChildOpen.set(false);
    };
    this.setOverlayHidden(true);
    this.isChildOpen.set(true);
    let ref: MatDialogRef<
      ApplyHostDefaultsDialog,
      ApplyHostDefaultsDialogResult | undefined
    >;
    try {
      ref = this.dialog.open<
        ApplyHostDefaultsDialog,
        ApplyHostDefaultsDialogData,
        ApplyHostDefaultsDialogResult | undefined
      >(ApplyHostDefaultsDialog, {
        autoFocus: false,
        data: {hostName: this.data.hostName, changes: [{item}], hasBack: true},
      });
    } catch (err) {
      restore();
      throw err;
    }
    let settled = false;
    const finish = (applied: boolean) => {
      if (settled) return;
      settled = true;
      restore();
      if (this.destroyRef.destroyed) return;
      const restoreFocus = () => {
        afterNextRender(
          () => {
            if (
              this.activeSectionId() !== 'defaults' ||
              this.editingDefaults() ||
              this.isChildOpen()
            ) {
              return;
            }
            if (!this.defaultsSection()?.focusItem(item.key)) {
              this.sectionList()?.focusHeading();
            }
          },
          {injector: this.injector},
        );
      };
      if (applied) {
        this.hasChanged = true;
        this.loadDrift(restoreFocus);
      } else {
        restoreFocus();
      }
    };
    ref
      .afterClosed()
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          finish(false);
        }),
      )
      .subscribe({
        next: (res) => {
          finish(Boolean(res?.applied));
        },
        error: () => {
          finish(false);
        },
      });
  }

  protected openCopyDialog(): void {
    const parts = this.copyParts();
    if (this.isSaving() || this.isChildOpen() || parts.length === 0) return;
    this.isChildOpen.set(true);
    let ref: MatDialogRef<CopyConfigDialog, string | undefined>;
    try {
      ref = this.dialog.open<
        CopyConfigDialog,
        CopyConfigDialogData,
        string | undefined
      >(CopyConfigDialog, {
        autoFocus: false,
        data: {
          noun: 'host',
          parts,
          apply: (source, chosen) => this.copyFromHost(source, chosen),
        },
      });
    } catch (err) {
      this.isChildOpen.set(false);
      throw err;
    }
    let settled = false;
    const finish = (message?: string) => {
      if (settled) return;
      settled = true;
      this.isChildOpen.set(false);
      if (message && !this.destroyRef.destroyed) {
        this.snackBar.showInfo(message);
      }
    };
    ref
      .afterClosed()
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          finish();
        }),
      )
      .subscribe({
        next: (message) => {
          finish(message);
        },
        error: () => {
          finish();
        },
      });
  }

  private async copyFromHost(
    source: string,
    chosen: ReadonlySet<string>,
  ): Promise<string> {
    let other: GetHostConfigResult;
    try {
      other = await firstValueFrom(
        this.configService
          .getHostConfig(source)
          .pipe(takeUntilDestroyed(this.destroyRef)),
      );
    } catch (err) {
      if (this.destroyRef.destroyed) return '';
      throw err;
    }
    if (this.destroyRef.destroyed) return '';
    if (isHostConfigLoadFailed(other) || !other.hostConfig) {
      throw new Error('Failed to load source host configuration.');
    }
    const from = deriveHostConfigView(other, source).saved;
    if (chosen.has('admins')) {
      this.adminsInput()?.setValues(from.admins);
    }
    const skippedWifi = chosen.has('defaults') && from.wifiPasswordOmitted;
    if (chosen.has('defaults')) {
      this.defaultsSection()?.fillFromCopy(from, !skippedWifi);
    }
    if (chosen.has('properties')) {
      this.propertyForm()?.fill(
        filterEditableHostProperties(
          from.properties,
          this.view()?.blockedPropertyKeys,
        ),
      );
    }
    return formatCopyResultMessage(source, skippedWifi, false);
  }

  private stopPusher(): void {
    if (this.isSaving() || this.isChildOpen()) return;
    this.openConfirm(buildStopPusherConfirm(this.sections()), () => {
      this.runPusherMutation(
        this.configService.unlockHostProperties(this.data.hostName),
        'Stopped using Config Pusher for this host',
      );
    });
  }

  private useStandardPusher(): void {
    const v = this.view();
    if (!v || this.isSaving() || this.isChildOpen()) return;
    this.runPusherMutation(
      this.configService.updateHostConfig(
        buildStandardPusherRequest(this.data.hostName, v.saved),
      ),
      'Config Pusher uses its standard setting again',
    );
  }

  private runPusherMutation(
    request$: Observable<{success: boolean; error?: {message?: string}}>,
    successMessage: string,
  ): void {
    this.isSaving.set(true);
    this.saveError.set('');
    request$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (res) => {
        this.isSaving.set(false);
        if (res.success) {
          this.hasChanged = true;
          this.snackBar.showSuccess(successMessage);
          this.load();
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

  private switchToPerDevice(): void {
    if (this.isSaving() || this.isChildOpen() || !this.childrenReady()) return;
    this.commitPendingDrafts();
    const invalid = this.firstProblemSection();
    if (invalid) {
      this.sectionList()?.selectSection(invalid.id);
      this.onFixProblem(invalid.id);
      return;
    }
    const preview = this.switchPreview();
    if (!preview) return;
    if (this.dirtySections().length === 0) {
      this.openSwitchDialog(preview);
      return;
    }
    this.openConfirm(
      {
        title: 'Save your changes first?',
        paragraphs: ['Devices get a copy of the saved config.'],
        primary: 'Save and continue',
        secondary: 'Cancel',
      },
      () => {
        this.save(() => {
          this.activeSectionId.set('defaults');
          this.load(() => {
            const nextPreview = this.switchPreview();
            if (nextPreview) this.openSwitchDialog(nextPreview);
          });
        });
      },
    );
  }

  private openSwitchDialog(preview: SwitchHostToPerDeviceConfigResponse): void {
    this.isChildOpen.set(true);
    let ref: MatDialogRef<SwitchToPerDeviceDialog, boolean>;
    try {
      ref = this.dialog.open<
        SwitchToPerDeviceDialog,
        SwitchToPerDeviceDialogData,
        boolean
      >(SwitchToPerDeviceDialog, {
        autoFocus: false,
        data: {hostName: this.data.hostName, preview},
      });
    } catch (err) {
      this.isChildOpen.set(false);
      throw err;
    }
    let settled = false;
    const finish = (switched: boolean) => {
      if (settled) return;
      settled = true;
      this.isChildOpen.set(false);
      if (!switched || this.destroyRef.destroyed) return;
      this.hasChanged = true;
      this.activeSectionId.set('defaults');
      this.snackBar.showSuccess('Each device now has its own config');
      this.load();
    };
    ref
      .afterClosed()
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          finish(false);
        }),
      )
      .subscribe({
        next: (switched) => {
          finish(Boolean(switched));
        },
        error: () => {
          finish(false);
        },
      });
  }

  private commitPendingDrafts(): void {
    this.adminsInput()?.commit();
    this.defaultsSection()?.commitPending();
    this.discoveryForm()?.commitPending();
  }

  /** Commits pending drafts and saves all changed sections in one request. */
  save(onAfterSave?: () => void): void {
    const v = this.view();
    if (!v || v.readOnly || this.isSaving() || !this.childrenReady()) return;
    this.commitPendingDrafts();
    if (this.firstProblemSection()) return;

    const canEditAll = !v.lockAll;
    const canEditProps = !v.lockProps;
    const sub = canEditAll ? this.defaultsSection()?.dirtySubfields() : null;
    const dirty: HostDirtyFlags = {
      admins: canEditAll && this.adminsDirty(),
      executors: sub?.executors ?? false,
      wifi: sub?.wifi ?? false,
      dimensions: sub?.dimensions ?? false,
      settings: sub?.settings ?? false,
      discovery: this.discoveryForm()?.isDirty() ?? false,
      properties: canEditProps && (this.propertyForm()?.isDirty() ?? false),
    };
    if (
      !dirty.admins &&
      !dirty.executors &&
      !dirty.wifi &&
      !dirty.dimensions &&
      !dirty.settings &&
      !dirty.discovery &&
      !dirty.properties
    ) {
      return;
    }
    this.sendSave(v, dirty, {checkPublicAccess: true}, onAfterSave);
  }

  private sendSave(
    v: DerivedHostConfigView,
    dirty: HostDirtyFlags,
    options: UpdateOptions,
    onAfterSave?: () => void,
  ): void {
    const defaults = this.defaultsSection();
    const rawWifi = defaults?.wifi() ?? v.saved.wifi;
    const snapshot: SavedDefaultsSnapshot = {
      admins: this.admins(),
      executors: defaults?.executors() ?? v.saved.executors,
      wifi: {...rawWifi, ssid: rawWifi.ssid.trim()},
      dimensions: defaults?.dimensionsDraft() ?? v.saved.dimensions,
      maxConsecutiveFail:
        defaults?.maxConsecutiveFail() ?? v.saved.maxConsecutiveFail,
      maxConsecutiveTest:
        defaults?.maxConsecutiveTest() ?? v.saved.maxConsecutiveTest,
    };
    const request = buildUpdateHostConfigRequest({
      hostName: this.data.hostName,
      deviceConfigMode: v.saved.deviceConfigMode,
      dirty,
      ...snapshot,
      discovery: this.discoveryForm()?.draft() ?? v.saved.discovery,
      properties: this.propertyForm()?.draft() ?? v.saved.properties,
      options,
    });
    this.isSaving.set(true);
    this.saveError.set('');
    this.configService
      .updateHostConfig(request)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          if (res.success) {
            this.hasChanged = true;
            if (onAfterSave) {
              this.isSaving.set(false);
              onAfterSave();
              return;
            }
            this.finishSave(v, dirty, options, snapshot);
            return;
          }
          this.isSaving.set(false);
          const confirmation = buildSaveErrorConfirmation(res.error, {
            noun: 'host',
            hadPrincipals: v.saved.admins.length > 0,
            afterPrincipals: snapshot.admins,
            sharedHost: v.shared,
            hasExecutorsAfter: getRealPrincipals(snapshot.executors).length > 0,
            previousOptions: options,
          });
          if (confirmation) {
            this.openConfirm(confirmation.spec, () => {
              this.sendSave(v, dirty, confirmation.options, onAfterSave);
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

  private finishSave(
    v: DerivedHostConfigView,
    dirty: HostDirtyFlags,
    options: UpdateOptions,
    snapshot: SavedDefaultsSnapshot,
  ): void {
    const closeWithToast = () => {
      this.isSaving.set(false);
      this.snackBar.showSuccess(
        formatSaveSuccessMessage(this.data.hostName, dirty.admins),
      );
      this.dialogRef.close({changed: true});
    };
    const lockedSelfOut =
      Boolean(options.overrideSelfLockout) &&
      getRealPrincipals(snapshot.admins).length > 0;
    if (v.shared || v.lockAll || lockedSelfOut) {
      closeWithToast();
      return;
    }
    const currentItems = computeCurrentDefaultItems(
      v.saved.defaultItems,
      {
        owners: snapshot.admins,
        executors: snapshot.executors,
        wifi: snapshot.wifi,
        dimensions: snapshot.dimensions,
        maxConsecutiveFail: snapshot.maxConsecutiveFail,
        maxConsecutiveTest: snapshot.maxConsecutiveTest,
      },
      {wifiDirty: dirty.wifi},
    );
    const wifiPasswordDiff = dirty.wifi
      ? getWifiPasswordDiff(v.saved.wifi, v.saved.wifiHadPassword, snapshot.wifi)
      : undefined;
    const offered = filterOfferableChanges(
      buildHostDefaultChanges(
        v.saved.defaultItems,
        currentItems,
        wifiPasswordDiff,
      ),
    );
    const wireItems: HostDefaultConfigItemKey[] = [];
    for (const change of offered) {
      const key = toHostDefaultConfigItemKey(change.item);
      if (key) wireItems.push(key);
    }
    if (wireItems.length === 0) {
      closeWithToast();
      return;
    }
    let driftSettled = false;
    this.configService
      .getHostDefaultDeviceConfigDrift({
        hostName: this.data.hostName,
        items: wireItems,
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (data) => {
          driftSettled = true;
          const differingKeys = new Set(
            (data.items ?? [])
              .filter((row) => Number(row.differingDeviceCount ?? 0) > 0)
              .map((row) => toItemKeyString(row.item)),
          );
          const left = offered.filter((change) =>
            differingKeys.has(change.item.key),
          );
          if (left.length === 0) {
            closeWithToast();
            return;
          }
          this.isSaving.set(false);
          this.setOverlayHidden(true);
          this.openConfirm(
            buildPostSaveOfferConfirm(
              Number(data.differingDeviceCount ?? 0),
              left,
            ),
            () => {
              this.openPostSaveApply(left);
            },
            () => {
              this.dialogRef.close({changed: true});
            },
          );
        },
        error: () => {
          driftSettled = true;
          closeWithToast();
        },
        complete: () => {
          if (!driftSettled && !this.destroyRef.destroyed) {
            closeWithToast();
          }
        },
      });
  }

  private openPostSaveApply(changes: readonly HostDefaultChange[]): void {
    this.isChildOpen.set(true);
    let ref: MatDialogRef<
      ApplyHostDefaultsDialog,
      ApplyHostDefaultsDialogResult | undefined
    >;
    try {
      ref = this.dialog.open<
        ApplyHostDefaultsDialog,
        ApplyHostDefaultsDialogData,
        ApplyHostDefaultsDialogResult | undefined
      >(ApplyHostDefaultsDialog, {
        autoFocus: false,
        data: {hostName: this.data.hostName, changes, hasBack: false},
      });
    } catch (err) {
      this.isChildOpen.set(false);
      this.setOverlayHidden(false);
      this.dialogRef.close({changed: true});
      throw err;
    }
    let settled = false;
    const finish = () => {
      if (settled) return;
      settled = true;
      this.isChildOpen.set(false);
      if (!this.destroyRef.destroyed) {
        this.dialogRef.close({changed: true});
      }
    };
    ref
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef), finalize(finish))
      .subscribe({next: finish, error: finish});
  }

  private openConfirm(
    spec: SingleConfigConfirmSpec,
    onAccept: () => void,
    onDismiss?: () => void,
  ): void {
    this.isChildOpen.set(true);
    let ref: MatDialogRef<SingleConfigConfirmDialog, boolean>;
    try {
      ref = this.dialog.open<
        SingleConfigConfirmDialog,
        SingleConfigConfirmSpec,
        boolean
      >(SingleConfigConfirmDialog, {data: spec, autoFocus: false});
    } catch (err) {
      this.isChildOpen.set(false);
      this.setOverlayHidden(false);
      onDismiss?.();
      throw err;
    }
    let settled = false;
    const finish = (accepted: boolean) => {
      if (settled) return;
      settled = true;
      this.isChildOpen.set(false);
      if (this.destroyRef.destroyed) return;
      if (accepted) {
        onAccept();
      } else {
        onDismiss?.();
      }
    };
    ref
      .afterClosed()
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        finalize(() => {
          finish(false);
        }),
      )
      .subscribe({
        next: (accepted) => {
          finish(Boolean(accepted));
        },
        error: () => {
          finish(false);
        },
      });
  }

  private setOverlayHidden(hidden: boolean): void {
    if (!hidden) {
      if (!this.hiddenOverlay) return;
      const {pane, backdrop} = this.hiddenOverlay;
      this.hiddenOverlay = null;
      if (pane) pane.style.visibility = '';
      if (backdrop) backdrop.style.visibility = '';
      return;
    }
    const pane =
      this.hostEl.nativeElement.closest<HTMLElement>('.cdk-overlay-pane');
    const sibling = pane?.parentElement?.previousElementSibling;
    const backdrop =
      sibling instanceof HTMLElement &&
      sibling.classList.contains('cdk-overlay-backdrop')
        ? sibling
        : null;
    if (pane) pane.style.visibility = 'hidden';
    if (backdrop) backdrop.style.visibility = 'hidden';
    this.hiddenOverlay = {pane, backdrop};
  }
}
