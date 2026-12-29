/**
 * @fileoverview Models and state contracts for bulk device configuration wizard dialogs (Wi-Fi and dimensions).
 */

import {Signal} from '@angular/core';
import {Observable} from 'rxjs';

import {
  ConfigurableDimension,
  DeviceTarget,
  DeviceWifi,
  DimensionList,
} from '../../../core/models/device_config_models';

/** Input data structure passed into bulk device configuration dialogs. */
export interface BulkConfigDialogData {
  devices: DeviceTarget[];
  dimension?: ConfigurableDimension;
  dimensionList?: DimensionList;
}

/**
 * Input data of the bulk dimension wizard: the dimension to configure, or the
 * list of the custom dimension whose key the user chooses first.
 */
export type BulkDimensionWizardDialogData = {
  readonly devices: readonly DeviceTarget[];
  /** Enables 1P configuration v2 layout, paging, and blocked-target views. */
  readonly internalV2?: boolean;
} & (
  | {
      readonly dimension: ConfigurableDimension;
      readonly customDimensionList?: never;
    }
  | {readonly customDimensionList: DimensionList; readonly dimension?: never}
);

/**
 * Input data passed into the bulk Wi-Fi configuration wizard dialog, which
 * configures hosts.
 */
export interface BulkWifiWizardDialogData {
  readonly hostNames: readonly string[];
}

/** Principal field configured by the 1P v2 batch access wizard. */
export type BulkAccessField = 'owners' | 'executors' | 'host_admins';

/** Input data passed into the 1P v2 batch access wizard dialog. */
export type BulkAccessWizardDialogData =
  | {
      readonly field: 'owners' | 'executors';
      readonly devices: readonly DeviceTarget[];
    }
  | {
      readonly field: 'host_admins';
      readonly hostNames: readonly string[];
    };

/** Input data passed into the 1P v2 batch Wi-Fi wizard dialog. */
export type BulkV2WifiWizardDialogData =
  | {
      readonly devices: readonly DeviceTarget[];
      /** Optional network used to prefill Step 1 when opened as a follow-up. */
      readonly presetWifi?: DeviceWifi;
      readonly hostNames?: never;
    }
  | {
      readonly hostNames: readonly string[];
      readonly devices?: never;
      readonly presetWifi?: never;
    };

/** Input data passed into the 1P v2 batch stability and reboot wizard dialog. */
export interface BulkStabilityWizardDialogData {
  readonly devices: readonly DeviceTarget[];
}

/** Input data passed into the 1P v2 batch host property wizard dialog. */
export interface BulkHostPropertyWizardDialogData {
  readonly hostNames: readonly string[];
}

/** Action chosen in a bulk wizard's "Choose action" step. */
export type BulkConfigActionMode = 'set' | 'remove';

/** Standard result returned when a bulk device configuration dialog closes. */
export interface BulkConfigDialogResult {
  updated: boolean;
  /** Optional 1P v2 batch dialog to open immediately after this one closes. */
  readonly followUp?: InternalBulkConfigDialogRequest;
}

/** Consolidated counts and formatted labels for the bulk configuration review step. */
export interface BulkConfigReviewSummary {
  willUpdateCount: number;
  willUpdateLabel: string;
  alreadyMatchCount: number;
  alreadyMatchLabel: string;
  readOnlyCount: number;
  readOnlyLabel: string;
}

/** Per-device failure entry from a batch configuration update. */
export interface BulkApplyError {
  deviceId: string;
  reason: string;
}

/** Cancellable, retryable async task tracker returned by `useInlineTask`. */
export interface BulkInlineTask {
  readonly isLoading: Signal<boolean>;
  readonly hasLoaded: Signal<boolean>;
  readonly error: Signal<string | null>;
  run: <TResponse>(
    createRequest: () => Observable<TResponse>,
    onSuccess: (res: TResponse) => void,
    fallbackErrorMessage?: string,
  ) => void;
  retry: () => void;
  cancel: () => void;
}

/** Discriminated union representing the mutually exclusive states of the batch apply mutation. */
export type BulkApplyState =
  | {readonly status: 'idle'}
  | {readonly status: 'applying'}
  | {readonly status: 'rpc_error'; readonly message: string}
  | {readonly status: 'success'}
  | {readonly status: 'errors'; readonly errors: readonly BulkApplyError[]};

/** Consolidated dimension configuration state for the active Fleet results view. */
export interface BulkDimensionConfigState {
  readonly isLoading: boolean;
  readonly error: string | null;
  readonly enabled: boolean;
  readonly dimensions: readonly ConfigurableDimension[];
  readonly allowCustom: boolean;
}

/** Maximum number of targets accepted by 1P v2 batch configuration RPCs. */
export const MAX_INTERNAL_BULK_CONFIG_TARGETS = 1000;

/** Leading-icon device actions offered in the 1P v2 Configure menu. */
export type InternalBulkConfigDeviceAction =
  | 'wifi'
  | 'owners'
  | 'executors'
  | 'stability';

/** Leading-icon host actions offered in the 1P v2 Configure menu. */
export type InternalBulkConfigHostAction =
  | 'host_admins'
  | 'default_wifi'
  | 'host_property';

/** Request describing a 1P v2 batch configuration dialog to open lazily. */
export type InternalBulkConfigDialogRequest =
  | {readonly kind: 'access'; readonly data: BulkAccessWizardDialogData}
  | {readonly kind: 'wifi'; readonly data: BulkV2WifiWizardDialogData}
  | {readonly kind: 'stability'; readonly data: BulkStabilityWizardDialogData}
  | {
      readonly kind: 'host_property';
      readonly data: BulkHostPropertyWizardDialogData;
    };

/** One leading-icon action item shown at the top of a 1P v2 Configure menu. */
export interface BulkConfigMenuItem<T extends string = string> {
  readonly id: T;
  readonly label: string;
  readonly icon: string;
}

/** Configuration callbacks for binding `useBulkConfigActions` to a device table view. */
export interface BulkConfigActionsOptions {
  /** Reactive predicate indicating whether the active view is for devices on the deployment's own fleet. */
  readonly isOwnFleetDevices: () => boolean;
  /** Reactive predicate indicating whether at least one device is currently selected. */
  readonly hasSelection: () => boolean;
  /**
   * Reactive count of currently selected targets, used to disable 1P v2
   * Configure above {@link MAX_INTERNAL_BULK_CONFIG_TARGETS}.
   */
  readonly selectionCount?: () => number;
  /** Extracts the currently selected `DeviceTarget` items when launching a bulk config dialog. */
  readonly getSelectedTargets: () => DeviceTarget[];
  /**
   * Reactive predicate indicating whether the active view is for hosts on the
   * deployment's own fleet. Omit in views that never list hosts.
   */
  readonly isOwnFleetHosts?: () => boolean;
  /** Extracts the currently selected host names when launching the host Wi-Fi dialog. */
  readonly getSelectedHostNames?: () => string[];
  /** Callback invoked when a bulk configuration dialog closes with `{updated: true}`. */
  readonly onUpdated: () => void;
}
