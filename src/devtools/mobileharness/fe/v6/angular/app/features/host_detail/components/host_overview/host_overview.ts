import {SelectionModel} from '@angular/cdk/collections';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  input,
  linkedSignal,
  output,
  signal,
  untracked,
} from '@angular/core';
import {takeUntilDestroyed, toSignal} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {MatCheckboxModule} from '@angular/material/checkbox';
import {MatDialog} from '@angular/material/dialog';
import {MatDividerModule} from '@angular/material/divider';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';
import {MatMenuModule} from '@angular/material/menu';
import {MatProgressBarModule} from '@angular/material/progress-bar';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {MatTableDataSource, MatTableModule} from '@angular/material/table';
import {MatTooltipModule} from '@angular/material/tooltip';
import {ActivatedRoute} from '@angular/router';

import {EMPTY, Observable, of, Subject, throwError} from 'rxjs';
import {catchError, map, switchMap, tap} from 'rxjs/operators';
import {ActionButton} from '../../../../shared/components/action_button/action_button';
import {NavLink} from '../../../../shared/components/nav_link/nav_link';

import {
  ActionBarAction,
  DEVICE_ACTION_UI_CONFIG,
  LAB_SERVER_ACTION_UI_CONFIG,
} from '../../../../core/constants/action_bar_config';
import {DEVICE_VERSION_DESCRIPTION} from '../../../../core/constants/device_version_constants';
import {ActionButtonState} from '../../../../core/models/action_common';
import {APP_DATA, getLegacyFeUrl} from '../../../../core/models/app_data';
import {DeviceActions} from '../../../../core/models/device_action';
import {DimensionList} from '../../../../core/models/device_config_models';
import {
  HealthState,
  type SubDeviceInfo,
} from '../../../../core/models/device_overview';
import type {LabServerActions} from '../../../../core/models/host_action';

import {
  DaemonServerStatus,
  DeviceHealthBreakdown,
  DeviceSummary,
  DiagnosticLink,
  GetHostDeviceSummariesResponse,
  HostConnectivityStatus,
  LabServerReleaseStatus,
  type HostOverview,
} from '../../../../core/models/host_overview';

import {EnvUniverseService} from '../../../../core/services/env_universe_service';
import {FeatureEnablementService} from '../../../../core/services/feature_enablement_service';
import {HOST_SERVICE} from '../../../../core/services/host/host_service';
import {ConfirmDialog} from '../../../../shared/components/confirm_dialog/confirm_dialog';
import {DecommissionContent} from '../../../../shared/components/decommission_content/decommission_content';
import {DeviceErrorDialog} from '../../../../shared/components/device_error_dialog/device_error_dialog';
import {InfoCard} from '../../../../shared/components/info_card/info_card';
import {
  MasterDetailLayout,
  NavItem,
} from '../../../../shared/components/master_detail_layout/master_detail_layout';
import {OverflowChipListComponent} from '../../../../shared/components/overflow_chip_list/overflow_chip_list';
import {
  type ReinitializeTargetDevice,
  type SkippedReinitializeDevice,
} from '../../../../shared/components/reinitialize_devices_dialog/reinitialize_devices_dialog';
import {useDeviceActions} from '../../../../shared/composables/device_actions';
import {KeyDescriptionTooltipDirective} from '../../../../shared/directives/key_description_tooltip/key_description_tooltip';
import {TooltipIfTruncatedDirective} from '../../../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';
import {ComingSoonService} from '../../../../shared/services/coming_soon_service';
import {SnackBarService} from '../../../../shared/services/snackbar_service';
import {dateUtils} from '../../../../shared/utils/date_utils';
import {getErrorMessage} from '../../../../shared/utils/error_utils';
import {objectUtils} from '../../../../shared/utils/object_utils';
import {useBulkConfigActions} from '../../../bulk_config/bulk_config_actions';
import {DeviceBreakdown} from './device_breakdown/device_breakdown';
import {FlagsDialog} from './flags_dialog/flags_dialog';
import {LabServerActionService} from './lab_server_action_service';
import {
  parsePassThroughFlags,
  type ParsedPassThroughFlag,
} from './pass_through_flags_utils';

const HEALTH_SEMANTIC_MAP: Record<string, {icon: string; colorClass: string}> =
  {
    'IN_SERVICE_IDLE': {
      icon: 'check_circle',
      colorClass: 'text-green-600',
    },
    'IN_SERVICE_BUSY': {
      icon: 'sync',
      colorClass: 'text-blue-600',
    },
    'OUT_OF_SERVICE_RECOVERING': {
      icon: 'autorenew',
      colorClass: 'text-amber-600',
    },
    'OUT_OF_SERVICE_TEMP_MAINT': {
      icon: 'warning',
      colorClass: 'text-amber-600',
    },
    'OUT_OF_SERVICE_NEEDS_FIXING': {
      icon: 'error',
      colorClass: 'text-red-600',
    },
  };

const DEFAULT_HEALTH_SEMANTIC = {
  icon: 'help_outline',
  colorClass: 'text-gray-700',
};

const LAB_RELEASE_STATUS_SEMANTIC_MAP: Record<
  string,
  {icon: string; colorClass: string; isSpinning?: boolean}
> = {
  'LAB_SERVER_RELEASE_STATE_RUNNING': {
    icon: 'check_circle',
    colorClass: 'text-green-600',
  },
  'LAB_SERVER_RELEASE_STATE_STARTING': {
    icon: 'sync',
    colorClass: 'text-blue-600',
    isSpinning: true,
  },
  'LAB_SERVER_RELEASE_STATE_ERROR': {
    icon: 'error_outline',
    colorClass: 'text-red-600',
  },
  'LAB_SERVER_RELEASE_STATE_DRAINING': {
    icon: 'timelapse',
    colorClass: 'text-amber-600',
  },
  'LAB_SERVER_RELEASE_STATE_DRAINED': {
    icon: 'hourglass_empty',
    colorClass: 'text-gray-600',
  },
  'LAB_SERVER_RELEASE_STATE_STOPPING': {
    icon: 'sync',
    colorClass: 'text-blue-600',
    isSpinning: true,
  },
  'LAB_SERVER_RELEASE_STATE_STOPPED': {
    icon: 'stop_circle',
    colorClass: 'text-gray-700',
  },
};

const STATUS_SEMANTIC_MAP: Record<string, {icon: string; colorClass: string}> =
  {
    'RUNNING': {icon: 'check_circle', colorClass: 'text-green-600'},
    'MISSING': {icon: 'error', colorClass: 'text-red-600'},
  };

const MAX_VISIBLE_PASS_THROUGH_FLAGS = 4;

/**
 * Component for displaying an overview of a host, including its basic
 * information, lab server status, devices, daemon server status, and host
 * properties.
 */
@Component({
  selector: 'app-host-overview-page',
  templateUrl: './host_overview.ng.html',
  styleUrl: './host_overview.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    FormsModule,
    MatButtonModule,
    MatCheckboxModule,
    MatDividerModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatMenuModule,
    MatProgressBarModule,
    MatProgressSpinnerModule,
    MatTableModule,
    MatTooltipModule,
    MasterDetailLayout,
    InfoCard,
    NavLink,
    OverflowChipListComponent,
    ActionButton,
    DeviceBreakdown,
    KeyDescriptionTooltipDirective,
    TooltipIfTruncatedDirective,
  ],
  providers: [LabServerActionService],
})
export class HostOverviewPage {
  private readonly dialog = inject(MatDialog);
  private readonly hostService = inject(HOST_SERVICE);
  protected readonly deviceActions = useDeviceActions();
  private readonly destroyRef = inject(DestroyRef);
  private readonly snackBar = inject(SnackBarService);
  private readonly envUniverseService = inject(EnvUniverseService);
  private readonly featureEnablementService = inject(FeatureEnablementService);
  private readonly route = inject(ActivatedRoute, {optional: true});
  private readonly comingSoonService = inject(ComingSoonService);
  private readonly appData = inject(APP_DATA);
  private readonly actionService = inject(LabServerActionService);

  readonly DimensionList = DimensionList;
  readonly legacyFeUrl = getLegacyFeUrl(this.appData.applicationId ?? '');
  readonly versionDescription = DEVICE_VERSION_DESCRIPTION;

  readonly objectUtils = objectUtils;
  readonly dateUtils = dateUtils;

  readonly isGoogleInternal = this.envUniverseService.isGoogleInternal();
  readonly isGoogle1p = this.envUniverseService.isGoogle1P();
  readonly isAts = this.envUniverseService.isAts();

  /**
   * Configurations driving the UI for Device Actions and Lab Server Actions.
   *
   * NOTE: Following the "next-level" refactoring, these configurations separate
   * UI metadata (labels, icons) from component logic. This allows us to use
   * data-driven templates (using @for loops) instead of hardcoding buttons,
   * significantly improving maintainability and reducing HTML duplication.
   */
  protected readonly actionUiConfig = DEVICE_ACTION_UI_CONFIG;
  /**
   * Layout configuration for device actions available in the device list menu.
   * These correspond to actions that can be performed on individual devices.
   */
  protected readonly deviceActionsLayout: Array<keyof DeviceActions> = [
    'configuration',
    'reinitialize',
    'screenshot',
    'logcat',
    'remoteControl',
    'prepare',
    'flash',
    'quarantine',
    'decommission',
  ];

  protected readonly labServerActionUiConfig = LAB_SERVER_ACTION_UI_CONFIG;
  protected readonly labServerActionsLayout: Array<
    keyof typeof this.labServerActionUiConfig
  > = ['release', 'restart', 'start', 'stop'];

  readonly host = input.required<HostOverview>();
  readonly deviceSummaries$ =
    input<Observable<GetHostDeviceSummariesResponse>>();
  readonly refresh = output<void>();

  protected readonly localHost = linkedSignal(() => this.host());

  constructor() {
    effect(() => {
      const host = this.host();
      const prefetchedSummaries$ = this.deviceSummaries$();
      untracked(() => {
        this.expandedElement.set(null);
        this.passThroughFlags.set(host.labServer.passThroughFlags);
        this.loadDevices(prefetchedSummaries$);
      });
    });

    // A new request cancels the load in flight, so a late response for an
    // earlier load (for example of the previous host) cannot replace it.
    this.deviceListRequest$
      .pipe(
        switchMap((summaries$) =>
          summaries$.pipe(
            tap({
              complete: () => {
                this.isDeviceLoading.set(false);
              },
            }),
            catchError((err: unknown) => {
              this.snackBar.showError(
                `Failed to load devices: ${getErrorMessage(err)}`,
              );
              this.isDeviceLoading.set(false);
              return EMPTY;
            }),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((response) => {
        this.deviceDataSource.data = response.deviceSummaries ?? [];
        // A row selected while the load was in flight belongs to the list
        // that this response replaces, and its device may be gone.
        this.selection.clear();
        // An empty list has nothing to maximize, so a later list starts from
        // the resting card instead of maximizing on its own.
        if (this.deviceDataSource.data.length === 0) {
          this.devicesMaximized.set(false);
        }
        this.deviceHealthBreakdown.set(response.healthBreakdown);
        this.isDeviceLoading.set(false);
      });
  }

  readonly passThroughFlags = this.actionService.passThroughFlags;
  readonly flagsExpanded = linkedSignal({
    source: this.host,
    computation: () => false,
  });
  readonly parsedPassThroughFlags = computed<ParsedPassThroughFlag[]>(() =>
    parsePassThroughFlags(this.passThroughFlags()),
  );
  readonly visiblePassThroughFlags = computed<ParsedPassThroughFlag[]>(() =>
    this.flagsExpanded()
      ? this.parsedPassThroughFlags()
      : this.parsedPassThroughFlags().slice(0, MAX_VISIBLE_PASS_THROUGH_FLAGS),
  );
  readonly hasHiddenPassThroughFlags = computed(
    () => this.parsedPassThroughFlags().length > MAX_VISIBLE_PASS_THROUGH_FLAGS,
  );

  toggleFlagsExpanded(): void {
    this.flagsExpanded.update((expanded) => !expanded);
  }

  deviceDataSource = new MatTableDataSource<DeviceSummary>();
  selection = new SelectionModel<DeviceSummary>(true, []);

  readonly selectedDevices = toSignal(
    this.selection.changed.pipe(map(() => [...this.selection.selected])),
    {initialValue: [] as DeviceSummary[]},
  );

  readonly decommissionMissingCount = computed(
    () =>
      this.selectedDevices().filter(
        (device) => device.deviceStatus.status === 'MISSING',
      ).length,
  );

  readonly selectedDevicesInTableOrder = computed<DeviceSummary[]>(() => {
    const selected = this.selectedDevices();
    if (selected.length === 0) {
      return [];
    }
    const selectedSet = new Set(selected);
    const ordered = this.deviceDataSource.data.filter((row) =>
      selectedSet.has(row),
    );
    return ordered.length === selectedSet.size ? ordered : selected;
  });

  readonly showReinitializeToolbarButton = computed<boolean>(() =>
    this.selectedDevicesInTableOrder().some(
      (device) =>
        !!device.actions &&
        !!this.getAction(device.actions, 'reinitialize')?.visible,
    ),
  );

  readonly reinitializableSelectedDevices = computed<DeviceSummary[]>(() =>
    this.selectedDevicesInTableOrder().filter((device) => {
      const state = device.actions
        ? this.getAction(device.actions, 'reinitialize')
        : undefined;
      return !!state?.visible && !!state.enabled;
    }),
  );

  readonly reinitializeToolbarLabel = computed<string>(() => {
    const total = this.selectedDevicesInTableOrder().length;
    const eligible = this.reinitializableSelectedDevices().length;
    return eligible > 0 && eligible < total
      ? `Reinitialize (${eligible.toLocaleString()})`
      : 'Reinitialize';
  });

  readonly reinitializeToolbarTooltip = computed<string>(() => {
    const total = this.selectedDevicesInTableOrder().length;
    const eligible = this.reinitializableSelectedDevices().length;
    if (eligible === 0) {
      return total === 1
        ? "The selected device can't be reinitialized right now"
        : 'None of the selected devices can be reinitialized right now';
    }
    if (eligible === total) {
      return total === 1
        ? 'Reinitialize the selected device with its latest config'
        : 'Reinitialize the selected devices with their latest config';
    }
    return `Reinitialize ${eligible.toLocaleString()} of the selected devices with their latest config`;
  });

  private readonly routeUniverse = toSignal(
    this.route?.queryParamMap
      ? this.route.queryParamMap.pipe(map((params) => params.get('universe')))
      : of<string | null>(null),
    {initialValue: null},
  );

  readonly bulkConfig = useBulkConfigActions({
    isOwnFleetDevices: () => {
      if (!this.isGoogleInternal) return true;
      const universe = this.routeUniverse();
      return universe
        ? universe === 'google_1p'
        : !this.envUniverseService.isGoogleOEM();
    },
    hasSelection: () => this.selectedDevices().length > 0,
    getSelectedTargets: () => {
      const hostName = this.localHost().hostName;
      return this.selection.selected.map((d) =>
        hostName ? {deviceId: d.id, hostName} : {deviceId: d.id},
      );
    },
    onUpdated: () => {
      this.selection.clear();
      this.loadDevices();
    },
  });

  deviceFilterInput = '';
  deviceFilterValue = '';
  isDeviceLoading = signal(false);
  /**
   * The host's devices counted by health category, from the same response as
   * the rows of the Devices table, so the two always agree. It is undefined
   * until the first device list of the host arrives.
   */
  readonly deviceHealthBreakdown = signal<DeviceHealthBreakdown | undefined>(
    undefined,
  );
  /** The device summary streams to load, in the order of the requests. */
  private readonly deviceListRequest$ = new Subject<
    Observable<GetHostDeviceSummariesResponse>
  >();
  /** The host whose devices the table shows or is loading. */
  private deviceListHostName?: string;
  expandedElement = signal<DeviceSummary | null>(null);
  private readonly mountedSubDeviceRows = new WeakSet<DeviceSummary>();
  /**
   * Whether the Devices card is maximized. It stays on while the same host
   * refreshes and resets when the page shows another host.
   */
  readonly devicesMaximized = linkedSignal({
    source: computed(() => this.host().hostName),
    computation: () => false,
  });

  readonly isOpeningReleaseDialog = this.actionService.isOpeningReleaseDialog;
  readonly isOpeningUpgrade = this.actionService.isOpeningUpgrade;
  readonly isOpeningRelease = this.actionService.isOpeningRelease;

  displayedColumns: string[] = [
    ...(this.isGoogleInternal ||
    this.featureEnablementService.isBulkWifiConfigEnabled() ||
    this.featureEnablementService.isBulkDimensionConfigEnabled() ||
    this.featureEnablementService.isDeviceReinitializeEnabled()
      ? ['select']
      : []),
    'expand',
    'id',
    // ATS adds the ATS legacy host page's device columns at their places there:
    // the run target after the ID, and the build, SDK and battery at the end.
    ...(this.isAts ? ['runTarget'] : []),
    'health',
    'type',
    'status',
    'label',
    'requiredDims',
    'model',
    'version',
    ...(this.isAts ? ['buildAlias', 'sdkVersion', 'batteryLevel'] : []),
    'actions',
  ];

  subDeviceDisplayedColumns: string[] = [
    'id',
    'type',
    'model',
    'version',
    'battery',
    'wifi',
    'actions',
  ];

  readonly navList = computed<NavItem[]>(() => {
    const baseItems: NavItem[] = [
      {
        id: 'overview',
        label: 'Overview',
      },
      {
        id: 'lab-server',
        label: 'Lab Server',
      },
      {
        id: 'device-list',
        label: 'Devices',
      },
    ];

    if (this.isGoogle1p) {
      baseItems.push({
        id: 'daemon-server',
        label: 'Daemon Server',
      });
    }

    baseItems.push({
      id: 'host-properties',
      label: 'Host Properties',
    });

    return baseItems;
  });

  // --- Lab Server Card ---

  getDiagnosticLinks(
    category: 'OVERVIEW' | 'LAB_SERVER' | 'DAEMON_SERVER',
  ): DiagnosticLink[] {
    return (
      this.localHost().diagnosticLinks?.filter(
        (link) => link.category === category,
      ) ?? []
    );
  }

  getStatusSemantic(status: HostConnectivityStatus | DaemonServerStatus) {
    const config = STATUS_SEMANTIC_MAP[status.state];
    const duration =
      status.state === 'MISSING' && status.missingStartTime
        ? this.dateUtils.formatTimeAgo(status.missingStartTime)
        : '';

    return {
      icon: config?.icon ?? 'help_outline',
      colorClass: config?.colorClass ?? 'text-gray-700',
      text: status.title,
      duration,
      tooltip: status.tooltip,
    };
  }

  onUpgrade() {
    if (this.localHost().labServer.actions?.release?.isReady) {
      this.preflightAndOpenRelease({preSelectLatest: true}).subscribe({
        error: () => {},
      });
    } else {
      this.showComingSoonPopup('Release');
    }
  }

  isActionLoading(actionId: keyof LabServerActions): boolean {
    return this.actionService.isActionLoading(actionId);
  }

  onLabServerAction(actionId: keyof LabServerActions) {
    switch (actionId) {
      case 'release':
        this.onRelease();
        break;
      case 'start':
        this.onStart();
        break;
      case 'restart':
        this.onRestart();
        break;
      case 'stop':
        this.onStop();
        break;
      default:
        break;
    }
  }

  onRelease(
    options: {preSelectLatest?: boolean; preSelectCurrent?: boolean} = {},
  ) {
    this.preflightAndOpenRelease(options).subscribe({
      error: () => {},
    });
  }

  getReleaseStatusSemantic(releaseStatus: LabServerReleaseStatus) {
    const config = LAB_RELEASE_STATUS_SEMANTIC_MAP[releaseStatus.state];
    return {
      icon: config?.icon ?? 'help_outline',
      colorClass: config?.colorClass ?? 'text-gray-700',
      text: releaseStatus.title,
      isSpinning: config?.isSpinning ?? false,
      tooltip: releaseStatus.tooltip,
    };
  }

  /** Opens the dialog listing the errors reported for `element`. */
  openDeviceErrorDialog(element: DeviceSummary) {
    DeviceErrorDialog.open(this.dialog, {
      deviceId: element.id,
      hostName: this.localHost().hostName,
    });
  }

  // Flags editing
  openFlagsDialog() {
    const dialogRef = this.dialog.open(FlagsDialog, {
      data: {
        hostName: this.localHost().hostName,
        currentFlags: this.passThroughFlags(),
      },
      width: '72rem',
      maxHeight: '90vh',
      autoFocus: false,
    });

    dialogRef
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((result) => {
        if (
          typeof result === 'string' &&
          result !== 'close' &&
          result !== 'cancel'
        ) {
          this.passThroughFlags.set(result);
          this.localHost.update((host) => ({
            ...host,
            labServer: {
              ...host.labServer,
              passThroughFlags: result,
            },
          }));
          this.loadDevices();
          this.showReleaseConfirmDialog();
        }
      });
  }

  showReleaseConfirmDialog() {
    const dialogData = {
      title: 'Flags Updated',
      content: `Pass-through flags have been updated successfully. Would you like to perform a release now to apply these changes?`,
      customIcon: 'rocket_launch',
      primaryButtonLabel: 'Release Now',
      secondaryButtonLabel: 'Later',
      onConfirm: () => this.preflightAndOpenRelease(),
    };

    this.dialog.open(ConfirmDialog, {
      data: dialogData,
      panelClass: 'confirm-dialog-panel',
      disableClose: true,
    });
  }

  preflightAndOpenRelease(
    options: {preSelectLatest?: boolean; preSelectCurrent?: boolean} = {},
  ) {
    return this.actionService.preflightAndOpenRelease(
      this.localHost(),
      options,
    );
  }

  onStart() {
    this.actionService.start(this.localHost(), {
      onActionUnavailable: () => {
        this.refresh.emit();
      },
    });
  }

  onStop() {
    this.actionService.stop(this.localHost(), {
      onActionUnavailable: () => {
        this.refresh.emit();
      },
    });
  }

  onRestart() {
    this.actionService.restart(this.localHost(), {
      onActionUnavailable: () => {
        this.refresh.emit();
      },
    });
  }

  // --- Devices Card ---
  loadDevices(
    prefetchedSummaries$?: Observable<GetHostDeviceSummariesResponse>,
  ) {
    const hostName = this.localHost().hostName;
    // The rows and the Device Breakdown stay on screen while the same host
    // reloads. Another host starts from an empty card, so it never shows the
    // previous host's devices.
    if (hostName !== this.deviceListHostName) {
      this.deviceListHostName = hostName;
      this.deviceDataSource.data = [];
      this.deviceHealthBreakdown.set(undefined);
    }
    this.isDeviceLoading.set(true);
    this.selection.clear();
    this.deviceListRequest$.next(
      prefetchedSummaries$ ?? this.hostService.getHostDeviceSummaries(hostName),
    );
  }

  applyDeviceFilter() {
    const nextFilter = this.deviceFilterInput.trim().toLowerCase();
    if (nextFilter !== this.deviceFilterValue) {
      this.selection.clear();
    }
    this.deviceFilterValue = nextFilter;
    this.deviceDataSource.filter = this.deviceFilterValue;
  }

  clearDeviceFilter() {
    this.deviceFilterInput = '';
    this.applyDeviceFilter();
  }

  isAllSelected(): boolean {
    if (this.deviceDataSource.filteredData.length === 0) {
      return false;
    }
    return this.deviceDataSource.filteredData.every((row) =>
      this.selection.isSelected(row),
    );
  }

  isPartiallySelected(): boolean {
    const hasSelection = this.deviceDataSource.filteredData.some((row) =>
      this.selection.isSelected(row),
    );
    return hasSelection && !this.isAllSelected();
  }

  toggleAllRows() {
    if (this.isAllSelected()) {
      this.selection.deselect(...this.deviceDataSource.filteredData);
    } else {
      this.selection.select(...this.deviceDataSource.filteredData);
    }
  }

  checkboxLabel(row: DeviceSummary): string {
    return `${this.selection.isSelected(row) ? 'deselect' : 'select'} row ${
      row.id
    }`;
  }

  // device table actions - Remove missing devices
  decommission(devices: DeviceSummary | DeviceSummary[]) {
    const devicesList = Array.isArray(devices) ? devices : [devices];
    const devicesToDecommission = devicesList.filter(
      (device) => device.deviceStatus.status === 'MISSING',
    );

    if (devicesToDecommission.length === 0) {
      return;
    }

    const isSingle = devicesToDecommission.length === 1;
    const title = isSingle
      ? `Remove Missing Device ${devicesToDecommission[0].id}?`
      : `Remove ${devicesToDecommission.length} Missing Devices?`;

    const dialogData = {
      title,
      contentComponent: DecommissionContent,
      contentComponentInputs: {
        'deviceIds': devicesToDecommission.map((d) => d.id),
      },
      type: 'error',
      primaryButtonLabel: 'Remove',
      secondaryButtonLabel: 'Cancel',
      onConfirm: () => this.executeDecommission(devicesToDecommission),
    };

    this.dialog.open(ConfirmDialog, {
      panelClass: 'confirm-dialog-panel',
      data: dialogData,
      disableClose: true,
    });
  }

  private executeDecommission(devices: DeviceSummary[]) {
    const deviceLabel = devices.length === 1 ? 'device' : 'devices';
    return this.hostService
      .decommissionMissingDevices(
        this.localHost().hostName,
        devices.map((d) => d.id),
      )
      .pipe(
        tap(() => {
          this.snackBar.showSuccess(
            `${devices.length} ${deviceLabel} removed successfully.\nIt may take a few minutes to take effect on the UI side.`,
          );
          // Reload so that the table and the Device Breakdown show the devices
          // that the backend still lists.
          this.loadDevices();
        }),
        catchError((err: unknown) => {
          this.snackBar.showError(
            `Failed to remove ${devices.length} ${deviceLabel}: ${getErrorMessage(err)}`,
          );
          return throwError(() => err);
        }),
      );
  }

  /**
   * Shows the "Coming Soon" popup for a given action.
   *
   * NOTE: This method was unified during refactoring to handle device actions,
   * lab server actions, and legacy inline actions consistently. It uses the
   * centralized configurations to derive the correct feature flag, and delegates
   * to ComingSoonService.showForHost with custom contexts ('hostDevicesItem' for
   * row-level device actions, 'hostDevices' for bulk actions or others) to display
   * context-aware messaging and legacy links.
   */
  showComingSoonPopup(actionId: string, element?: DeviceSummary) {
    let feature: ActionBarAction | undefined;

    if (actionId in this.actionUiConfig) {
      feature = this.actionUiConfig[actionId as keyof DeviceActions]?.feature;
    } else if (actionId in this.labServerActionUiConfig) {
      feature =
        this.labServerActionUiConfig[
          actionId as keyof typeof this.labServerActionUiConfig
        ]?.feature;
    } else {
      const legacyMap: Record<string, ActionBarAction> = {
        'Remote Control': ActionBarAction.DEVICE_REMOTE_CONTROL,
        'Decommission': ActionBarAction.DEVICE_DECOMMISSION,
        'Release': ActionBarAction.HOST_RELEASE,
        'Pass Through Flags': ActionBarAction.HOST_RELEASE,
      };
      feature = legacyMap[actionId];
    }

    if (feature) {
      this.comingSoonService.showForHost(
        feature,
        this.legacyFeUrl,
        this.localHost().hostName,
        this.localHost().ip,
        element ? 'hostDevicesItem' : 'hostDevices',
      );
    } else {
      console.error(
        'showComingSoonPopup - feature is undefined for actionId:',
        actionId,
      );
    }
  }

  isDeviceActionReady(
    devices: DeviceSummary[],
    actionKey: keyof DeviceActions,
  ): boolean {
    return devices.every((d) => {
      if (actionKey === 'flash') {
        return d.actions?.flash?.state?.isReady || false;
      }
      if (actionKey === 'reinitialize') {
        return d.actions?.reinitialize?.state?.isReady || false;
      }
      const actions = d.actions as
        | Record<string, {isReady?: boolean}>
        | undefined;
      return actions?.[actionKey]?.isReady || false;
    });
  }

  // device table actions -  Multi-device remote control
  startRemoteControl(devices: DeviceSummary[]) {
    this.deviceActions.startRemoteControl(this.localHost().hostName, devices, {
      onSuccess: () => {
        this.loadDevices();
      },
    });
  }

  startSubDeviceRemoteControl(
    subDevice: SubDeviceInfo,
    parentDevice: DeviceSummary,
  ) {
    this.deviceActions.startRemoteControl(
      this.localHost().hostName,
      parentDevice,
      {
        isSubDevice: true,
        subDeviceOnly: subDevice,
        onSuccess: () => {
          this.loadDevices();
        },
      },
    );
  }

  toggleRow(element: DeviceSummary) {
    const next = this.expandedElement() === element ? null : element;
    if (next) {
      this.mountedSubDeviceRows.add(next);
    }
    this.expandedElement.set(next);
  }

  shouldRenderSubDevices(element: DeviceSummary): boolean {
    return (
      this.expandedElement() === element ||
      this.mountedSubDeviceRows.has(element)
    );
  }

  isTestbed(element: DeviceSummary): boolean {
    return (
      (element.types?.some((t) => t.type === 'TestbedDevice') ?? false) &&
      !!element.subDevices &&
      element.subDevices.length > 0
    );
  }

  // Health Column
  getHealthSemantic(state: HealthState) {
    return HEALTH_SEMANTIC_MAP[state] || DEFAULT_HEALTH_SEMANTIC;
  }

  getWifiSignalIcon(rssi: number | undefined): string {
    if (rssi === undefined) return '';
    if (rssi >= -67) return 'signal_wifi_4_bar';
    if (rssi >= -75) return 'network_wifi_3_bar';
    if (rssi >= -85) return 'network_wifi_2_bar';
    return 'network_wifi_1_bar';
  }

  getWifiQualityText(rssi: number | undefined): string {
    if (rssi === undefined) return '';
    if (rssi >= -67) return 'Excellent';
    if (rssi >= -75) return 'Good';
    if (rssi >= -85) return 'Okay';
    return 'Weak';
  }

  getVisibleDeviceActions(
    elementActions: DeviceActions,
  ): Array<keyof DeviceActions> {
    return this.deviceActionsLayout.filter(
      (actionId) => this.getAction(elementActions, actionId)?.visible,
    );
  }

  getAction(
    elementActions: DeviceActions,
    key: keyof DeviceActions,
  ): ActionButtonState | undefined {
    if (key === 'flash') {
      return elementActions.flash?.state;
    }
    if (key === 'reinitialize') {
      return this.featureEnablementService.isDeviceReinitializeEnabled()
        ? elementActions.reinitialize?.state
        : undefined;
    }
    // The device Configuration action is gated by FeatureEnablementService.
    if (
      key === 'configuration' &&
      !this.featureEnablementService.isDeviceConfigEnabled()
    ) {
      return undefined;
    }
    return (
      elementActions as unknown as Record<string, ActionButtonState | undefined>
    )[key];
  }

  onAction(actionId: keyof DeviceActions, element: DeviceSummary) {
    switch (actionId) {
      case 'configuration':
        this.configureDevice(element);
        break;
      case 'reinitialize':
        this.reinitializeDevice(element);
        break;
      case 'screenshot':
        this.takeScreenshot(element);
        break;
      case 'logcat':
        this.getLogcat(element);
        break;
      case 'remoteControl':
        this.startRemoteControl([element]);
        break;
      case 'prepare':
        this.prepareDevice(element);
        break;
      case 'flash':
        this.flashDevice(element);
        break;
      case 'quarantine':
        this.quarantineDevice(element);
        break;
      case 'decommission':
        this.decommission(element);
        break;
      default:
        break;
    }
  }

  /**
   * Takes a screenshot of the device.
   * @param element The summary of the device.
   */
  takeScreenshot(element: DeviceSummary): void {
    this.deviceActions.takeScreenshot(element.id, this.localHost().hostName);
  }

  /**
   * Retrieves logcat from the device.
   * @param element The summary of the device.
   */
  getLogcat(element: DeviceSummary): void {
    this.deviceActions.getLogcat(element.id, this.localHost().hostName);
  }

  flashDevice(element: DeviceSummary): void {
    this.deviceActions.flashDevice(
      element.id,
      this.localHost().hostName,
      element.actions?.flash?.params,
    );
  }

  /**
   * Quarantines the device.
   * @param element The summary of the device.
   */
  quarantineDevice(element: DeviceSummary): void {
    this.deviceActions.quarantineDevice(element.id, {
      onSuccess: () => {
        this.loadDevices();
      },
      hostName: this.localHost().hostName,
    });
  }

  configureDevice(element: DeviceSummary): void {
    this.deviceActions.configureDevice(
      element.id,
      this.localHost().hostName,
      this.localHost().ip,
      undefined,
      {
        onSuccess: () => {
          this.loadDevices();
        },
      },
    );
  }

  /**
   * Prepares the specified device.
   * Invokes the prepare device flow via device actions.
   *
   * @param element The summary of the device to prepare.
   */
  prepareDevice(element: DeviceSummary): void {
    this.deviceActions.prepareDevice(element.id, this.localHost().hostName, {
      onSuccess: () => {
        this.loadDevices();
      },
    });
  }

  /** Opens the Reinitialize confirmation dialog for a single device row. */
  reinitializeDevice(element: DeviceSummary): void {
    this.deviceActions.reinitializeDevices(
      {
        hostName: this.localHost().hostName,
        devices: [
          {
            id: element.id,
            factoryResetOnInitialize:
              element.actions?.reinitialize?.factoryResetOnInitialize ?? false,
          },
        ],
      },
      {
        onSuccess: () => {
          this.loadDevices();
        },
      },
    );
  }

  /**
   * Opens the Reinitialize confirmation dialog for the eligible selected
   * devices in table order, listing ineligible selected rows as skipped.
   */
  reinitializeSelectedDevices(): void {
    const selected = this.selectedDevicesInTableOrder();
    const devices: ReinitializeTargetDevice[] = [];
    const skippedDevices: SkippedReinitializeDevice[] = [];

    for (const device of selected) {
      const state = device.actions
        ? this.getAction(device.actions, 'reinitialize')
        : undefined;
      if (state?.visible && state.enabled) {
        devices.push({
          id: device.id,
          factoryResetOnInitialize:
            device.actions?.reinitialize?.factoryResetOnInitialize ?? false,
        });
      } else {
        skippedDevices.push({
          id: device.id,
          reason:
            state?.tooltip || "This device can't be reinitialized right now.",
        });
      }
    }

    if (devices.length === 0) {
      return;
    }

    this.deviceActions.reinitializeDevices(
      {
        hostName: this.localHost().hostName,
        devices,
        skippedDevices: skippedDevices.length > 0 ? skippedDevices : undefined,
        selectedDeviceIds: selected.map((device) => device.id),
      },
      {
        onSuccess: () => {
          this.selection.clear();
          this.loadDevices();
        },
      },
    );
  }
}
