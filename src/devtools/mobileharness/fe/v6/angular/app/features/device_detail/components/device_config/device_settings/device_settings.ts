import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  input,
  linkedSignal,
  signal,
} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatButtonModule} from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogRef,
  MatDialogState,
} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';
import {MatMenuModule} from '@angular/material/menu';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {finalize} from 'rxjs/operators';

import {
  type CheckDeviceConfigPermissionResult,
  ConfigSection,
  type DeviceConfig,
  type DeviceConfigUiStatus,
  UpdateDeviceConfigRequest,
} from '../../../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {DeviceConfigStateService} from '../../../../../core/services/config/device_config_state_service';
import {
  clearEmptyDimensions,
  hasEmptyDimensions,
  normalizeDeviceConfig,
  normalizeDeviceConfigUiStatus,
} from '../../../../../core/utils/device_config_utils';
import {ActionErrorContent} from '../../../../../shared/components/action_error_content/action_error_content';
import {Footer} from '../../../../../shared/components/config_common/footer/footer';
import {ConfirmDialog} from '../../../../../shared/components/confirm_dialog/confirm_dialog';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useConfigDialogActions} from '../../../../../shared/composables/config_dialog_actions';
import {useSaveInterceptors} from '../../../../../shared/composables/save_interceptors';
import {
  formatErrorDetails,
  getErrorMessage,
} from '../../../../../shared/utils/error_utils';
import {objectUtils} from '../../../../../shared/utils/object_utils';
import {Dimensions} from '../steps/dimensions/dimensions';
import {Permissions} from '../steps/permissions/permissions';
import {Stability} from '../steps/stability/stability';
import {Wifi} from '../steps/wifi/wifi';

/**
 * Component for displaying the device configuration settings dialog.
 *
 * It is used to configure the device's dimensions, owners, and other
 * properties.
 */
@Component({
  selector: 'app-device-settings',
  templateUrl: './device_settings.ng.html',
  styleUrl: './device_settings.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    MatProgressSpinnerModule,
    MatButtonModule,
    MatMenuModule,
    MatIconModule,
    Dialog,
    Footer,
    Permissions,
    Wifi,
    Dimensions,
    Stability,
  ],
})
export class DeviceSettings {
  readonly ConfigSection = ConfigSection;

  private readonly dialog = inject(MatDialog); // to open confirm dialog
  private readonly dialogRef = inject(MatDialogRef<DeviceSettings>);
  private readonly destroyRef = inject(DestroyRef);

  // Tracks if the current save operation is a self-lockout override.
  private isSavingSelfLockout = false;

  // Shared dialog actions for save success, errors, and self-lockout warnings.
  readonly dialogActions = useConfigDialogActions({
    onCancelSelfLockout: () => {
      // If user cancels self-lockout, take them back to the permissions section.
      this.activeSection.set(ConfigSection.PERMISSIONS);
    },
    onSubmitOverride: () => {
      // If user proceeds anyway, force-save with selfLockout override enabled.
      this.save(true);
    },
    onSuccessClose: () => {
      if (this.isSavingSelfLockout) {
        // If they successfully saved a self-lockout, close the settings dialog.
        this.closeDialogIfOpen(true);
      }
    },
  });

  private readonly saveInterceptors = useSaveInterceptors();
  private readonly dialogData = inject(MAT_DIALOG_DATA, {optional: true}) as {
    deviceId: string;
    config?: DeviceConfig;
    universe?: string;
    hostName?: string;
    onSuccess?: () => void;
  } | null;

  private readonly configService = inject(CONFIG_SERVICE);
  private readonly deviceConfigStateService = inject(DeviceConfigStateService);

  readonly deviceIdInput = input<string>('', {alias: 'deviceId'});
  readonly universeInput = input<string>('', {alias: 'universe'});
  readonly hostNameInput = input<string>('', {alias: 'hostName'});

  readonly deviceId = computed(
    () => this.dialogData?.deviceId || this.deviceIdInput(),
  );
  readonly universe = computed(
    () => this.dialogData?.universe || this.universeInput(),
  );
  readonly hostName = computed(
    () => this.dialogData?.hostName || this.hostNameInput(),
  );

  /**
   * Input for the device configuration.
   * If any of the main sections are missing, they are filled with defaults.
   */
  readonly configInput = input<Partial<DeviceConfig> | undefined>(undefined, {
    alias: 'config',
  });

  readonly config = computed<DeviceConfig>(() =>
    normalizeDeviceConfig(
      this.dialogData?.config ?? this.configInput() ?? null,
    ),
  );

  /**
   * Input for configuring the UI visibility/editability status of each section.
   * When omitted, falls back to the cached status from DeviceConfigStateService.
   */
  readonly uiStatusInput = input<Partial<DeviceConfigUiStatus> | undefined>(
    undefined,
    {alias: 'uiStatus'},
  );

  private readonly baseUiStatus = computed<DeviceConfigUiStatus>(() => {
    const inputStatus = this.uiStatusInput();
    if (inputStatus !== undefined) {
      return normalizeDeviceConfigUiStatus(inputStatus);
    }
    return this.deviceConfigStateService.getUiStatus(this.deviceId());
  });

  readonly uiStatus = computed<DeviceConfigUiStatus>(() => {
    const hasPerm = this.hasPermission();
    const internal = this.baseUiStatus();

    if (this.saving()) {
      const savingStatus = {
        editable: false,
        reason: 'Saving in progress...',
      };
      return {
        permissions: {
          visible: internal.permissions.visible,
          editability: savingStatus,
        },
        wifi: {
          visible: internal.wifi.visible,
          editability: savingStatus,
        },
        dimensions: {
          visible: internal.dimensions.visible,
          editability: savingStatus,
        },
        settings: {
          visible: internal.settings.visible,
          editability: savingStatus,
        },
      };
    }

    return {
      permissions: {
        visible: internal.permissions.visible,
        editability: {editable: hasPerm},
      },
      wifi: {
        visible: internal.wifi.visible,
        editability: {editable: hasPerm},
      },
      dimensions: {
        visible: internal.dimensions.visible,
        editability: {editable: hasPerm},
      },
      settings: {
        visible: internal.settings.visible,
        editability: {editable: hasPerm},
      },
    };
  });

  private readonly allNavItems = [
    {
      id: ConfigSection.PERMISSIONS,
      icon: 'security',
      label: 'Permissions',
    },
    {
      id: ConfigSection.WIFI,
      icon: 'wifi',
      label: 'Wi-Fi',
    },
    {
      id: ConfigSection.DIMENSIONS,
      icon: 'category',
      label: 'Dimensions',
    },
    {
      id: ConfigSection.STABILITY,
      icon: 'autorenew',
      label: 'Stability & Reboot',
    },
  ];

  readonly navList = computed(() => {
    const status = this.uiStatus();
    return this.allNavItems.filter((nav) => {
      switch (nav.id) {
        case ConfigSection.PERMISSIONS:
          return status.permissions.visible;
        case ConfigSection.WIFI:
          return status.wifi.visible;
        case ConfigSection.DIMENSIONS:
          return status.dimensions.visible;
        case ConfigSection.STABILITY:
          return status.settings.visible;
        default:
          return true;
      }
    });
  });

  readonly activeSection = linkedSignal<
    Array<{id: ConfigSection; icon: string; label: string}>,
    ConfigSection
  >({
    source: this.navList,
    computation: (visibleSections, previous) => {
      const current = previous?.value ?? ConfigSection.PERMISSIONS;
      if (
        visibleSections.length > 0 &&
        !visibleSections.some((nav) => nav.id === current)
      ) {
        return visibleSections[0].id;
      }
      return current;
    },
  });

  private readonly originalConfig = linkedSignal<DeviceConfig>(
    () => objectUtils.deepCopy(this.config()) as DeviceConfig,
  );
  readonly newConfig = linkedSignal<DeviceConfig>(
    () => objectUtils.deepCopy(this.config()) as DeviceConfig,
  );
  readonly isActiveCategoryDirty = computed(() =>
    this.isCategoryDirty(this.activeSection()),
  );

  updatePermissions(permissions: DeviceConfig['permissions']) {
    this.newConfig.update((c) => ({...c, permissions}));
  }

  updateWifi(wifi: unknown) {
    this.newConfig.update((c) => ({...c, wifi: wifi as DeviceConfig['wifi']}));
  }

  updateDimensions(dimensions: DeviceConfig['dimensions']) {
    this.newConfig.update((c) => ({...c, dimensions}));
  }

  updateSettings(settings: DeviceConfig['settings']) {
    this.newConfig.update((c) => ({...c, settings}));
  }

  // used for dimensions step duplicate check
  hasError = false;

  saving = signal<boolean>(false);
  hasPermission = signal<boolean>(false);

  setActiveSection(event: Event, section: string | ConfigSection) {
    const targetSection = section as ConfigSection;
    event.preventDefault();

    if (this.saving()) {
      return;
    }

    if (
      targetSection !== this.activeSection() &&
      this.isActiveCategoryDirty()
    ) {
      const dialogData = {
        title: 'Unsaved Changes',
        content:
          'You have unsaved changes. Are you sure you want to discard them?',
        type: 'warning',
        primaryButtonLabel: 'Discard and Switch',
        secondaryButtonLabel: 'Stay Here',
      };
      const unsaveDialogRef = this.dialog.open(ConfirmDialog, {
        data: dialogData,
        disableClose: true,
      });
      unsaveDialogRef
        .afterClosed()
        .pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((result) => {
          if (result === 'primary') {
            this.newConfig.set(
              objectUtils.deepCopy(this.originalConfig()) as DeviceConfig,
            );
            this.activeSection.set(targetSection);
          }
        });
    } else {
      this.activeSection.set(targetSection);
    }
  }

  private closeDialogIfOpen(result?: unknown) {
    if (this.dialogRef && this.dialogRef.getState() === MatDialogState.OPEN) {
      this.dialogRef.close(result);
    }
  }

  reset() {
    this.closeDialogIfOpen({
      action: 'reset',
      deviceId: this.deviceId(),
      universe: this.universe(),
    });
  }

  isCategoryDirty(category: ConfigSection) {
    const original = this.originalConfig();
    const current = this.newConfig();
    const newDimensions = {
      supported: current.dimensions?.supported,
      required: current.dimensions?.required,
    };

    const originalMap: Partial<Record<ConfigSection, unknown>> = {
      [ConfigSection.PERMISSIONS]: original.permissions,
      [ConfigSection.WIFI]: original.wifi,
      [ConfigSection.DIMENSIONS]: original.dimensions,
      [ConfigSection.STABILITY]: original.settings,
    };
    const newMap: Partial<Record<ConfigSection, unknown>> = {
      [ConfigSection.PERMISSIONS]: current.permissions,
      [ConfigSection.WIFI]: current.wifi,
      [ConfigSection.DIMENSIONS]: newDimensions,
      [ConfigSection.STABILITY]: current.settings,
    };

    return (
      JSON.stringify(originalMap[category]) !== JSON.stringify(newMap[category])
    );
  }

  handlePermissionChange(result: CheckDeviceConfigPermissionResult) {
    this.hasPermission.set(result.hasPermission);
  }

  save(selfLockout = false, forceSave = false) {
    const section = this.activeSection();

    if (
      section === ConfigSection.DIMENSIONS &&
      !forceSave &&
      hasEmptyDimensions(this.newConfig().dimensions)
    ) {
      this.saveInterceptors.promptEmptyData('dimensions', () => {
        const cleared = clearEmptyDimensions(this.newConfig().dimensions);
        this.updateDimensions(cleared);
        if (!this.isCategoryDirty(section)) {
          this.originalConfig.set(
            objectUtils.deepCopy(this.newConfig()) as DeviceConfig,
          );
          return;
        }
        this.save(selfLockout, true);
      });
      return;
    }

    this.saving.set(true);
    this.isSavingSelfLockout = selfLockout;

    const deviceConfig = {...this.newConfig()};
    if (deviceConfig.wifi && deviceConfig.wifi.type === 'none') {
      deviceConfig.wifi = undefined;
    }

    const request: UpdateDeviceConfigRequest = {
      id: this.deviceId(),
      config: deviceConfig,
      section,
      options: {overrideSelfLockout: selfLockout},
      universe: this.universe(),
    };

    this.configService
      .updateDeviceConfig(request)
      .pipe(
        finalize(() => {
          this.saving.set(false);
        }),
      )
      .subscribe({
        next: (result) => {
          // we used to also return 200 OK for failures, and put the error in the
          // response body.
          // But now, because of b/535368215, we prefer to throw an error in the
          // case of failure at backend.
          if (!result.success) {
            this.dialogActions.error(result.error?.code);
            return;
          }

          this.originalConfig.set(
            objectUtils.deepCopy(this.newConfig()) as DeviceConfig,
          );
          this.dialogData?.onSuccess?.();

          this.dialogActions.success({
            showPermissionsHint: section === ConfigSection.PERMISSIONS,
          });
        },
        error: (err) => {
          this.dialog.open(ActionErrorContent, {
            data: {
              errorMessage: getErrorMessage(err),
              errorDetails: formatErrorDetails(err),
              errorTitle: `Failed to update ${this.getSectionTitle(section)}`,
            },
          });
        },
      });
  }

  private getSectionTitle(section: ConfigSection): string {
    switch (section) {
      case ConfigSection.PERMISSIONS:
        return 'Owner/Executor';
      case ConfigSection.WIFI:
        return 'Wi-Fi';
      case ConfigSection.DIMENSIONS:
        return 'Dimensions';
      case ConfigSection.STABILITY:
        return 'Stability & Reboot';
      default:
        return 'Configuration';
    }
  }

  discard() {
    this.newConfig.set(
      objectUtils.deepCopy(this.originalConfig()) as DeviceConfig,
    );
  }
}
