/**
 * @fileoverview Composable managing bulk device configuration eligibility, lazy dimension catalog loading, and wizard dialog launches.
 */

import {
  computed,
  DestroyRef,
  inject,
  linkedSignal,
  signal,
  Type,
} from '@angular/core';
import {rxResource, takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatDialog} from '@angular/material/dialog';
import {of} from 'rxjs';

import {
  ConfigurableDimension,
  DeviceTarget,
  DimensionList,
  GetBatchConfigOptionsResponse,
} from '../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../core/services/config/config_service';
import {FeatureEnablementService} from '../../core/services/feature_enablement_service';
import {getErrorMessage} from '../../shared/utils/error_utils';
import {BulkConfigDimensionDialog} from './dimension_dialog/bulk_config_dimension_dialog';
import {BulkDimensionWizardDialog} from './dimension_wizard/bulk_dimension_wizard_dialog';
import {
  BulkConfigActionsOptions,
  BulkConfigDialogData,
  BulkConfigDialogResult,
  BulkConfigMenuItem,
  BulkDimensionConfigState,
  BulkDimensionWizardDialogData,
  BulkWifiWizardDialogData,
  InternalBulkConfigDeviceAction,
  InternalBulkConfigDialogRequest,
  MAX_INTERNAL_BULK_CONFIG_TARGETS,
} from './models/bulk_config_models';
import {BulkConfigWifiDialog} from './wifi_dialog/bulk_config_wifi_dialog';
import {BulkWifiWizardDialog} from './wifi_wizard/bulk_wifi_wizard_dialog';

/**
 * Composable encapsulating bulk device configuration menu state, reactive
 * dimension loading, and dialog orchestration across device table views
 * (Fleet Search Results and Host Detail Overview).
 */
export function useBulkConfigActions(options: BulkConfigActionsOptions) {
  const dialog = inject(MatDialog);
  const destroyRef = inject(DestroyRef);
  const configService = inject(CONFIG_SERVICE, {optional: true});
  const featureEnablementService = inject(FeatureEnablementService);

  /** Whether the bulk Wi-Fi configuration action is available. */
  const isWifiConfigAvailable = computed(
    () =>
      Boolean(configService) &&
      featureEnablementService.isBulkWifiConfigEnabled() &&
      options.isOwnFleetDevices(),
  );

  /** Whether the bulk dimension configuration action is available. */
  const isDimensionConfigAvailable = computed(
    () =>
      Boolean(configService) &&
      featureEnablementService.isBulkDimensionConfigEnabled() &&
      options.isOwnFleetDevices(),
  );

  /** Whether the bulk host Wi-Fi configuration action (ATS only) is available. */
  const isHostWifiConfigAvailable = computed(
    () =>
      Boolean(configService) &&
      featureEnablementService.isBulkHostWifiConfigEnabled() &&
      Boolean(options.isOwnFleetHosts?.()),
  );

  /** Whether 1P configuration v2 is enabled for own-fleet devices. */
  const isInternalDeviceConfigV2 = computed(
    () =>
      Boolean(configService) &&
      featureEnablementService.isInternalConfigV2Enabled() &&
      options.isOwnFleetDevices(),
  );

  /** Whether the 1P v2 device selection exceeds the 1,000-target batch cap. */
  const isDeviceSelectionOverLimit = computed(
    () =>
      isInternalDeviceConfigV2() &&
      (options.selectionCount?.() ?? 0) > MAX_INTERNAL_BULK_CONFIG_TARGETS,
  );

  /** Tooltip shown on the disabled 1P v2 device Configure trigger above 1,000. */
  const deviceSelectionLimitTooltip =
    'Configure is limited to 1,000 selected devices';

  /** Leading-icon actions shown above dimensions in the 1P v2 device menu. */
  const internalDeviceMenuItems = computed<
    ReadonlyArray<BulkConfigMenuItem<InternalBulkConfigDeviceAction>>
  >(() => {
    if (!isInternalDeviceConfigV2()) return [];
    const items: Array<BulkConfigMenuItem<InternalBulkConfigDeviceAction>> = [];
    if (isWifiConfigAvailable()) {
      items.push({id: 'wifi', label: 'Wi-Fi\u2026', icon: 'wifi'});
    }
    items.push(
      {id: 'owners', label: 'Owners\u2026', icon: 'manage_accounts'},
      {id: 'executors', label: 'Executors\u2026', icon: 'play_circle'},
      {
        id: 'stability',
        label: 'Stability & reboot\u2026',
        icon: 'restart_alt',
      },
    );
    return items;
  });

  /**
   * Bulk configuration availability is gated by `FeatureEnablementService`:
   * when it is disabled, no bulk configuration action is shown and no dimension
   * loading is triggered.
   */
  const isBulkConfigAvailable = computed(
    () => isWifiConfigAvailable() || isDimensionConfigAvailable(),
  );

  /**
   * Latches once at least one device is selected on the deployment's own fleet,
   * retaining the loaded dimension metadata across selection clear/re-select
   * and tab switches.
   */
  const shouldLoadDimensions = linkedSignal<boolean, boolean>({
    source: () => isBulkConfigAvailable() && options.hasSelection(),
    computation: (active, previous) => active || Boolean(previous?.value),
  });

  const dimensionsResource = rxResource<
    GetBatchConfigOptionsResponse | null,
    boolean
  >({
    params: shouldLoadDimensions,
    stream: ({params: shouldLoad}) =>
      shouldLoad && configService
        ? configService.getBatchConfigOptions()
        : of(null),
  });

  /** Consolidated dimension configuration state for the active view. */
  const dimensionConfig = computed<BulkDimensionConfigState>(() => {
    if (!isBulkConfigAvailable()) {
      return {
        isLoading: false,
        error: null,
        enabled: false,
        dimensions: [],
        allowCustom: false,
      };
    }
    const res = dimensionsResource.hasValue()
      ? dimensionsResource.value()
      : null;
    const err = dimensionsResource.error();
    return {
      isLoading: dimensionsResource.isLoading(),
      error: err ? getErrorMessage(err) : null,
      enabled: res === null ? true : Boolean(res.enabled),
      dimensions: res?.dimensions ?? [],
      allowCustom: Boolean(res?.allowCustomDimensions),
    };
  });

  /** Retries fetching configurable dimensions after an RPC failure. */
  const retryDimensions = (): void => {
    dimensionsResource.reload();
  };

  /** Opens a bulk configuration dialog for currently selected devices and refreshes the view if updated. */
  const openDialog = <T, D = BulkConfigDialogData>(
    dialogComponent: Type<T>,
    buildData: (devices: DeviceTarget[]) => D,
  ): void => {
    const dimConfig = dimensionConfig();
    if (!dimConfig.enabled || dimConfig.isLoading || dimConfig.error) {
      return;
    }
    const selected = options.getSelectedTargets();
    if (selected.length === 0) return;
    if (
      isInternalDeviceConfigV2() &&
      selected.length > MAX_INTERNAL_BULK_CONFIG_TARGETS
    ) {
      return;
    }

    dialog
      .open<T, D, BulkConfigDialogResult>(dialogComponent, {
        autoFocus: false,
        data: buildData(selected),
      })
      .afterClosed()
      .pipe(takeUntilDestroyed(destroyRef))
      .subscribe((res?: BulkConfigDialogResult) => {
        if (res?.updated) {
          options.onUpdated();
        }
      });
  };

  /** Opens the Bulk Wi-Fi configuration dialog for currently selected devices. */
  const openWifiDialog = (): void => {
    if (!isWifiConfigAvailable()) return;
    openDialog<BulkConfigWifiDialog>(BulkConfigWifiDialog, (devices) => ({
      devices,
    }));
  };

  /** Active 1P v2 batch dialog request mounted by a deferred dialog host. */
  const pendingInternalDialog = signal<InternalBulkConfigDialogRequest | null>(
    null,
  );

  /** Queues a lazily loaded 1P v2 batch dialog for currently selected devices. */
  const openInternalDeviceDialog = (
    buildRequest: (devices: DeviceTarget[]) => InternalBulkConfigDialogRequest,
  ): void => {
    if (pendingInternalDialog() !== null) return;
    const dimConfig = dimensionConfig();
    if (!dimConfig.enabled || dimConfig.isLoading || dimConfig.error) {
      return;
    }
    const selected = options.getSelectedTargets();
    if (
      selected.length === 0 ||
      selected.length > MAX_INTERNAL_BULK_CONFIG_TARGETS
    ) {
      return;
    }
    pendingInternalDialog.set(buildRequest(selected));
  };

  /** Clears the active 1P v2 deferred dialog request and refreshes on update. */
  const onInternalDialogClosed = (res?: BulkConfigDialogResult): void => {
    pendingInternalDialog.set(null);
    if (res?.updated) {
      options.onUpdated();
    }
  };

  /** Opens the 1P v2 device configuration action chosen from the Configure menu. */
  const openInternalDeviceAction = (
    action: InternalBulkConfigDeviceAction,
  ): void => {
    if (!isInternalDeviceConfigV2() || isDeviceSelectionOverLimit()) return;
    switch (action) {
      case 'wifi':
        if (!isWifiConfigAvailable()) return;
        openInternalDeviceDialog((devices) => ({
          kind: 'wifi',
          data: {devices},
        }));
        return;
      case 'owners':
      case 'executors':
        openInternalDeviceDialog((devices) => ({
          kind: 'access',
          data: {field: action, devices},
        }));
        return;
      case 'stability':
        openInternalDeviceDialog((devices) => ({
          kind: 'stability',
          data: {devices},
        }));
        return;
      default:
        checkExhaustive(action);
    }
  };

  /** Opens the Bulk Dimension configuration dialog for a curated dimension or custom dimension scope. */
  const openDimensionDialog = (
    target: ConfigurableDimension | 'supported' | 'required',
  ): void => {
    if (!isDimensionConfigAvailable()) return;
    const dimensionList =
      target === 'required'
        ? DimensionList.DIMENSION_LIST_REQUIRED
        : DimensionList.DIMENSION_LIST_SUPPORTED;
    if (isInternalDeviceConfigV2()) {
      openDialog<BulkDimensionWizardDialog, BulkDimensionWizardDialogData>(
        BulkDimensionWizardDialog,
        (devices) =>
          typeof target === 'object'
            ? {devices, dimension: target, internalV2: true}
            : {devices, customDimensionList: dimensionList, internalV2: true},
      );
      return;
    }
    if (featureEnablementService.isBulkDimensionWizardEnabled()) {
      openDialog<BulkDimensionWizardDialog, BulkDimensionWizardDialogData>(
        BulkDimensionWizardDialog,
        (devices) =>
          typeof target === 'object'
            ? {devices, dimension: target}
            : {devices, customDimensionList: dimensionList},
      );
      return;
    }
    openDialog<BulkConfigDimensionDialog>(
      BulkConfigDimensionDialog,
      (devices) =>
        typeof target === 'object'
          ? {devices, dimension: target}
          : {devices, dimensionList},
    );
  };

  /** Opens the bulk host Wi-Fi configuration dialog for the currently selected hosts. */
  const openHostWifiDialog = (): void => {
    if (!isHostWifiConfigAvailable()) return;
    const hostNames = options.getSelectedHostNames?.() ?? [];
    if (hostNames.length === 0) return;

    dialog
      .open<
        BulkWifiWizardDialog,
        BulkWifiWizardDialogData,
        BulkConfigDialogResult
      >(BulkWifiWizardDialog, {
        autoFocus: false,
        data: {hostNames},
      })
      .afterClosed()
      .pipe(takeUntilDestroyed(destroyRef))
      .subscribe((res?: BulkConfigDialogResult) => {
        if (res?.updated) {
          options.onUpdated();
        }
      });
  };

  return {
    dimensionConfig,
    isHostWifiConfigAvailable,
    openHostWifiDialog,
    isWifiConfigAvailable,
    isDimensionConfigAvailable,
    isInternalDeviceConfigV2,
    isDeviceSelectionOverLimit,
    deviceSelectionLimitTooltip,
    internalDeviceMenuItems,
    pendingInternalDialog,
    onInternalDialogClosed,
    openInternalDeviceAction,
    retryDimensions,
    openWifiDialog,
    openDimensionDialog,
  };
}

function checkExhaustive(value: never): never {
  throw new Error(`Unhandled bulk config action: ${String(value)}`);
}
