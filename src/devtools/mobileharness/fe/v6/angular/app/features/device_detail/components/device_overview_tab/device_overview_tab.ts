import {CommonModule} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  Input,
  OnChanges,
  OnDestroy,
  OnInit,
  output,
  signal,
  SimpleChanges,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {MatDialog} from '@angular/material/dialog';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';
import {MatTooltipModule} from '@angular/material/tooltip';
import {ActivatedRoute} from '@angular/router';
import {Subject} from 'rxjs';
import {debounceTime, distinctUntilChanged, takeUntil} from 'rxjs/operators';
import {DEVICE_VERSION_DESCRIPTION} from '../../../../core/constants/device_version_constants';
import type {ActionButtonState} from '../../../../core/models/action_common';
import type {DeviceOverview} from '../../../../core/models/device_overview';
import {
  DEVICE_CONFIG_DIMENSION_SOURCE,
  DeviceDimension,
  DimensionSourceGroup,
  HealthAndActivityInfo,
  HealthState,
  SubDeviceInfo,
  TestbedConfig,
  UiState,
} from '../../../../core/models/device_overview';
import {DEVICE_SERVICE} from '../../../../core/services/device/device_service';
import {UNIVERSE_GOOGLE_1P} from '../../../../core/services/env_universe_service';
import {Environment} from '../../../../core/services/environment';
import {FeatureEnablementService} from '../../../../core/services/feature_enablement_service';
import {DeviceErrorDialog} from '../../../../shared/components/device_error_dialog/device_error_dialog';
import {
  deviceDiagnosePrompt,
  DiagnoseInAssistant,
} from '../../../../shared/components/diagnose_in_assistant/diagnose_in_assistant';
import {InfoCard} from '../../../../shared/components/info_card/info_card';
import {
  MasterDetailLayout,
  NavItem,
} from '../../../../shared/components/master_detail_layout/master_detail_layout';
import {useDeviceActions} from '../../../../shared/composables/device_actions';
import {KeyDescriptionTooltipDirective} from '../../../../shared/directives/key_description_tooltip/key_description_tooltip';
import {dateUtils} from '../../../../shared/utils/date_utils';
import {objectUtils} from '../../../../shared/utils/object_utils';
import {DeviceConfigV2DialogHost} from '../device_config/device_config_v2/device_config_v2_dialog_host';
import type {
  DeviceConfigV2DialogData,
  DeviceConfigV2DialogResult,
} from '../device_config/device_config_v2/device_config_v2_models';
import {TestbedConfigViewer} from '../testbed_config_viewer/testbed_config_viewer';

interface HealthStateUI {
  icon: string;
  iconColorClass: string;
  iconBgColorClass: string;
  isSpinning: boolean;
}

interface DimensionItem {
  section: 'supported' | 'required';
  source: string;
  key: string;
  value: string;
  keyLower: string; // Cached lowercased key for searching
  valueLower: string; // Cached lowercased value for searching
}

/**
 * Component for displaying an overview of a device, including its health,
 * dimensions, and other key information.
 */
@Component({
  selector: 'app-device-overview-tab',
  standalone: true,
  imports: [
    CommonModule,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatTooltipModule,
    FormsModule,
    MasterDetailLayout,
    DiagnoseInAssistant,
    InfoCard,
    KeyDescriptionTooltipDirective,
    DeviceConfigV2DialogHost,
  ],
  templateUrl: './device_overview_tab.ng.html',
  styleUrl: './device_overview_tab.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DeviceOverviewTab implements OnInit, OnDestroy, OnChanges {
  private readonly dialog = inject(MatDialog);
  private readonly deviceService = inject(DEVICE_SERVICE);
  private readonly environment = inject(Environment);
  private readonly featureEnablementService = inject(FeatureEnablementService);
  private readonly route = inject(ActivatedRoute);

  protected readonly deviceActions = useDeviceActions();
  protected readonly deviceConfigV2Data =
    signal<DeviceConfigV2DialogData | null>(null);

  @Input({required: true}) device!: DeviceOverview;
  @Input() isGoogle1p = true;
  @Input() configurationAction?: ActionButtonState;

  /** Emits when an action changed the device so that its data is stale. */
  readonly deviceChanged = output<void>();

  /** The source of the dimensions that come from the device configuration. */
  readonly DEVICE_CONFIG_SOURCE = DEVICE_CONFIG_DIMENSION_SOURCE;
  /** Whether the dimensions of the device configuration have an Edit button. */
  readonly canEditDimensions =
    this.featureEnablementService.isDeviceDimensionsConfigEnabled();

  navList: NavItem[] = [];

  readonly objectUtils = objectUtils;
  readonly dateUtils = dateUtils;
  readonly versionDescription = DEVICE_VERSION_DESCRIPTION;

  // Dimensions filtering
  dimensionsSearchTerm = '';
  private readonly searchSubject = new Subject<string>();

  flatDimensions: DimensionItem[] = [];
  filteredDimensions = signal<DimensionItem[]>([]);

  readonly DIMENSION_TYPE_SUPPORTED = 'supported';
  readonly DIMENSION_TYPE_REQUIRED = 'required';

  readonly groupedSupportedDimensions = computed(() =>
    this.getGroupedData('supported'),
  );
  readonly groupedRequiredDimensions = computed(() =>
    this.getGroupedData('required'),
  );

  // Capabilities filtering
  driversSearchTerm = '';
  decoratorsSearchTerm = '';
  private readonly driversSearchSubject = new Subject<string>();
  private readonly decoratorsSearchSubject = new Subject<string>();
  filteredDrivers = signal<string[]>([]);
  filteredDecorators = signal<string[]>([]);

  testbedConfig = signal<TestbedConfig | undefined>(undefined);

  // Sub-device filtering
  subDeviceDimensionSearchTerms: Record<string, string> = {};

  private readonly destroy$ = new Subject<void>();

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['device'] && this.device) {
      this.navList = this.getNavList();

      this.initCapabilities();
      this.initFlatDimensions();
      this.filteredDimensions.set(
        this.filterDimensions(this.dimensionsSearchTerm),
      );

      if (this.device.subDevices && this.device.subDevices.length > 0) {
        this.loadTestbedConfig();
      }
    } else if (changes['isGoogle1p'] && this.device) {
      this.navList = this.getNavList();
    }
  }

  ngOnInit(): void {
    this.navList = this.getNavList();

    this.searchSubject
      .pipe(debounceTime(100), distinctUntilChanged(), takeUntil(this.destroy$))
      .subscribe((searchTerm) => {
        const filtered = this.filterDimensions(searchTerm);
        this.filteredDimensions.set([...filtered]);
      });

    this.driversSearchSubject
      .pipe(debounceTime(100), distinctUntilChanged(), takeUntil(this.destroy$))
      .subscribe((searchTerm) => {
        this.filterDrivers(searchTerm);
      });

    this.decoratorsSearchSubject
      .pipe(debounceTime(100), distinctUntilChanged(), takeUntil(this.destroy$))
      .subscribe((searchTerm) => {
        this.filterDecorators(searchTerm);
      });
  }

  /** Opens the dialog listing the errors reported for this device. */
  openDeviceErrorDialog() {
    DeviceErrorDialog.open(this.dialog, {
      deviceId: this.device.id,
      hostName: this.device.host.name,
    });
  }

  getNavList(): NavItem[] {
    const list: NavItem[] = [
      {
        id: 'overview-health',
        label: 'Health & Activity',
      },
      {
        id: 'overview-system',
        label: 'Basic Information',
      },
    ];
    // Add sub-devices nav item if there are sub-devices.
    if (this.device.subDevices && this.device.subDevices.length > 0) {
      list.push({
        id: 'overview-subdevices',
        label: 'Sub-Devices',
      });
    }

    list.push(
      {
        id: 'overview-capabilities',
        label: 'Capabilities',
      },
      {
        id: 'overview-dimensions',
        label: 'Dimensions',
      },
      {
        id: 'overview-properties',
        label: 'Properties',
      },
    );
    return list;
  }

  ngOnDestroy(): void {
    this.searchSubject.complete();
    this.driversSearchSubject.complete();
    this.decoratorsSearchSubject.complete();
    this.destroy$.next();
    this.destroy$.complete();
  }

  // Map HealthState to UI properties
  getHealthStateUI(state: HealthState): HealthStateUI {
    switch (state) {
      case 'IN_SERVICE_IDLE':
        return {
          icon: 'check_circle',
          iconColorClass: 'text-green-600',
          iconBgColorClass: 'bg-green-100',
          isSpinning: false,
        };
      case 'IN_SERVICE_BUSY':
        return {
          icon: 'sync',
          iconColorClass: 'text-blue-600',
          iconBgColorClass: 'bg-blue-100',
          isSpinning: true,
        };
      case 'OUT_OF_SERVICE_RECOVERING':
        return {
          icon: 'autorenew',
          iconColorClass: 'text-amber-600',
          iconBgColorClass: 'bg-amber-100',
          isSpinning: true,
        };
      case 'OUT_OF_SERVICE_TEMP_MAINT':
        return {
          icon: 'warning',
          iconColorClass: 'text-amber-600',
          iconBgColorClass: 'bg-amber-100',
          isSpinning: false,
        };
      case 'IDLE_BUT_QUARANTINED':
        return {
          icon: 'block',
          iconColorClass: 'text-red-600',
          iconBgColorClass: 'bg-red-100',
          isSpinning: false,
        };
      case 'OUT_OF_SERVICE_NEEDS_FIXING':
      default:
        return {
          icon: 'error',
          iconColorClass: 'text-red-600',
          iconBgColorClass: 'bg-red-100',
          isSpinning: false,
        };
    }
  }

  /**
   * Resolves the card's icon/color treatment. Prefers the presentation-only
   * `uiState`; falls back to the transitional `state` when talking to an older
   * backend that does not set `uiState`.
   */
  getHealthUI(health: HealthAndActivityInfo): HealthStateUI {
    if (health.uiState && health.uiState !== 'UI_STATE_UNSPECIFIED') {
      return this.getUiStateUI(health.uiState);
    }
    return this.getHealthStateUI(health.state);
  }

  /**
   * Whether the device is actively serving (idle or busy). Used to hide the
   * "Last in service" timestamp for serving devices.
   */
  isInService(health: HealthAndActivityInfo): boolean {
    if (health.uiState && health.uiState !== 'UI_STATE_UNSPECIFIED') {
      return health.uiState === 'HEALTHY' || health.uiState === 'BUSY';
    }
    return (
      health.state === 'IN_SERVICE_IDLE' || health.state === 'IN_SERVICE_BUSY'
    );
  }

  getDiagnosePrompt(): string {
    return deviceDiagnosePrompt(this.device);
  }

  // Map UiState (presentation intent) to UI properties.
  private getUiStateUI(uiState: UiState): HealthStateUI {
    switch (uiState) {
      case 'HEALTHY':
        return {
          icon: 'check_circle',
          iconColorClass: 'text-green-600',
          iconBgColorClass: 'bg-green-100',
          isSpinning: false,
        };
      case 'BUSY':
        return {
          icon: 'sync',
          iconColorClass: 'text-blue-600',
          iconBgColorClass: 'bg-blue-100',
          isSpinning: true,
        };
      case 'TRANSITIONING':
        return {
          icon: 'warning',
          iconColorClass: 'text-amber-600',
          iconBgColorClass: 'bg-amber-100',
          isSpinning: false,
        };
      case 'RECOVERING':
        return {
          icon: 'autorenew',
          iconColorClass: 'text-amber-600',
          iconBgColorClass: 'bg-amber-100',
          isSpinning: true,
        };
      case 'BLOCKED':
        return {
          icon: 'block',
          iconColorClass: 'text-red-600',
          iconBgColorClass: 'bg-red-100',
          isSpinning: false,
        };
      case 'ERROR':
      case 'UI_STATE_UNSPECIFIED':
      default:
        return {
          icon: 'error',
          iconColorClass: 'text-red-600',
          iconBgColorClass: 'bg-red-100',
          isSpinning: false,
        };
    }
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

  // Dimension related functions
  private initFlatDimensions(): void {
    this.flatDimensions = [];
    this.flattenDimensions(this.device.dimensions?.supported, 'supported');
    this.flattenDimensions(this.device.dimensions?.required, 'required');
  }

  private flattenDimensions(
    items: Record<string, DimensionSourceGroup> | undefined,
    section: 'supported' | 'required',
  ): void {
    if (!items) return;

    const sectionItems = Object.entries(items).flatMap(([source, group]) =>
      (group.dimensions || []).map((dimension) => {
        const key = dimension.name || '';
        const value = dimension.value || '';
        return {
          section,
          source,
          key,
          value,
          keyLower: key.toLowerCase(),
          valueLower: value.toLowerCase(),
        };
      }),
    );
    this.flatDimensions.push(...sectionItems);
  }

  private filterDimensions(searchTerm: string): DimensionItem[] {
    const searchTermLower = searchTerm.toLowerCase().trim();

    if (!searchTermLower) return this.flatDimensions;
    return this.flatDimensions.filter(
      (item) =>
        item.keyLower.includes(searchTermLower) ||
        item.valueLower.includes(searchTermLower),
    );
  }

  getGroupedData(
    section: 'supported' | 'required',
  ): Record<string, DimensionItem[]> {
    const grouped = this.filteredDimensions()
      .filter((item) => item.section === section)
      .reduce(
        (groups, item) => {
          const groupKey = item.source;
          groups[groupKey] = groups[groupKey] || [];
          groups[groupKey].push(item);
          return groups;
        },
        {} as Record<string, DimensionItem[]>,
      );
    return grouped;
  }

  trackByKeyAndValue(index: number, item: DimensionItem): string {
    return `${item.key}-${item.value}-${index}`;
  }

  onDimensionsSearchChange(): void {
    this.searchSubject.next(this.dimensionsSearchTerm);
  }

  // Capabilities related functions
  private initCapabilities(): void {
    if (this.device && this.device.capabilities) {
      // Re-apply filter if search term exists
      if (this.driversSearchTerm) {
        this.filterDrivers(this.driversSearchTerm);
      } else {
        this.filteredDrivers.set([
          ...(this.device.capabilities.supportedDrivers || []),
        ]);
      }

      if (this.decoratorsSearchTerm) {
        this.filterDecorators(this.decoratorsSearchTerm);
      } else {
        this.filteredDecorators.set([
          ...(this.device.capabilities.supportedDecorators || []),
        ]);
      }
    }
  }

  private filterDrivers(searchTerm: string): void {
    const lowerTerm = searchTerm.toLowerCase();
    if (!this.device || !this.device.capabilities) return;

    this.filteredDrivers.set(
      (this.device.capabilities.supportedDrivers || []).filter((d) =>
        d.toLowerCase().includes(lowerTerm),
      ),
    );
  }

  private filterDecorators(searchTerm: string): void {
    const lowerTerm = searchTerm.toLowerCase();
    if (!this.device || !this.device.capabilities) return;

    this.filteredDecorators.set(
      (this.device.capabilities.supportedDecorators || []).filter((d) =>
        d.toLowerCase().includes(lowerTerm),
      ),
    );
  }

  onDriversSearchChange(): void {
    this.driversSearchSubject.next(this.driversSearchTerm);
  }

  onDecoratorsSearchChange(): void {
    this.decoratorsSearchSubject.next(this.decoratorsSearchTerm);
  }

  /**
   * Loads the testbed configuration for the device.
   * Calls the device service to get the testbed configuration and updates the `testbedConfig` signal.
   */
  loadTestbedConfig() {
    this.deviceService
      .getTestbedConfig(this.device.id, this.device.host.name)
      .subscribe((config) => {
        this.testbedConfig.set(config);
      });
  }

  showTestbedConfig(event: MouseEvent) {
    event.stopPropagation();
    const config = this.testbedConfig();
    if (config && config.yamlContent) {
      this.dialog.open(TestbedConfigViewer, {
        width: '800px',
        data: {
          deviceId: this.device.id,
          yamlContent: config.yamlContent,
          codeSearchLink: config.codeSearchLink,
        },
        autoFocus: false,
        panelClass: 'testbed-config-dialog-panel',
      });
    }
  }

  getFilteredSubDeviceDimensions(sub: SubDeviceInfo): DeviceDimension[] {
    const term =
      this.subDeviceDimensionSearchTerms[sub.id]?.toLowerCase() || '';
    const dims = sub.dimensions || [];
    if (!term) return dims;
    return dims.filter(
      (d) =>
        (d.name?.toLowerCase() || '').includes(term) ||
        (d.value?.toLowerCase() || '').includes(term),
    );
  }

  get isGoogleInternal(): boolean {
    return this.environment.isGoogleInternal();
  }

  getStackdriverLogUrl(): string {
    return '';
  }

  get universe() {
    return this.route.snapshot.queryParamMap.get('universe') || '';
  }

  /** Opens the Device configuration dialog to edit the dimensions. */
  onEditDimensions(): void {
    this.deviceActions.configureDevice(
      this.device.id,
      this.device.host.name,
      this.device.host.ip,
      this.universe,
      {
        onSuccess: () => {
          this.deviceChanged.emit();
        },
      },
    );
  }

  onEditPermission(event: MouseEvent) {
    event.stopPropagation();
    if (this.isInternalConfigV2Active()) {
      if (!this.deviceConfigV2Data()) {
        this.deviceConfigV2Data.set({
          deviceId: this.device.id,
          hostName: this.device.host.name,
          initialSection: 'permissions',
        });
      }
      return;
    }
    this.deviceActions.configureDevice(
      this.device.id,
      this.device.host.name,
      this.device.host.ip,
      this.universe,
    );
  }

  protected onDeviceConfigV2Closed(
    result: DeviceConfigV2DialogResult | undefined,
  ): void {
    this.deviceConfigV2Data.set(null);
    if (result === 'saved') {
      this.deviceChanged.emit();
    }
  }

  private isInternalConfigV2Active(): boolean {
    if (
      !this.isGoogle1p ||
      !this.environment.isGoogleInternal() ||
      !this.featureEnablementService.isInternalConfigV2Enabled()
    ) {
      return false;
    }
    const universe = this.route.snapshot?.queryParamMap?.get('universe') || '';
    return !universe || universe === UNIVERSE_GOOGLE_1P;
  }
}
