/**
 * @fileoverview Composable managing bulk device configuration eligibility, lazy dimension catalog loading, and wizard dialog launches.
 */

import {computed, DestroyRef, inject, linkedSignal, Type} from '@angular/core';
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
  BulkDimensionConfigState,
  BulkDimensionWizardDialogData,
  BulkWifiWizardDialogData,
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

  /** Opens the Bulk Dimension configuration dialog for a curated dimension or custom dimension scope. */
  const openDimensionDialog = (
    target: ConfigurableDimension | 'supported' | 'required',
  ): void => {
    if (!isDimensionConfigAvailable()) return;
    // In ATS, a known dimension is configured in the wizard; custom
    // dimensions keep the dialog, which lets the user choose the key.
    if (
      typeof target === 'object' &&
      featureEnablementService.isBulkDimensionWizardEnabled()
    ) {
      openDialog<BulkDimensionWizardDialog, BulkDimensionWizardDialogData>(
        BulkDimensionWizardDialog,
        (devices) => ({devices, dimension: target}),
      );
      return;
    }
    openDialog<BulkConfigDimensionDialog>(
      BulkConfigDimensionDialog,
      (devices) =>
        typeof target === 'object'
          ? {devices, dimension: target}
          : {
              devices,
              dimensionList:
                target === 'required'
                  ? DimensionList.DIMENSION_LIST_REQUIRED
                  : DimensionList.DIMENSION_LIST_SUPPORTED,
            },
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
    retryDimensions,
    openWifiDialog,
    openDimensionDialog,
  };
}
