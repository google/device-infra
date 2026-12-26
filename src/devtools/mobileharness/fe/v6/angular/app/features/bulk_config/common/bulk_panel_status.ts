/**
 * @fileoverview Shared non-blocking inline loading spinner and retryable error row for Step 1 suggestion panels in bulk configuration wizards.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  ResourceRef,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

import {getErrorMessage} from '../../../shared/utils/error_utils';
import {BulkInlineTask} from '../models/bulk_config_models';

/** Common status consumed by both the legacy inline tasks and resource-backed steps. */
export type PanelStatus = Pick<BulkInlineTask, 'isLoading' | 'error' | 'retry'>;

/** Adapts an Angular resource without duplicating its loading or retry state. */
export function toPanelStatus(
  resource: Pick<ResourceRef<unknown>, 'isLoading' | 'error' | 'reload'>,
  fallback: string,
): PanelStatus {
  return {
    isLoading: resource.isLoading,
    error: computed(() => {
      const error = resource.error();
      return error ? getErrorMessage(error, fallback) : null;
    }),
    retry: () => {
      resource.reload();
    },
  };
}

/**
 * Shared non-blocking inline status row for Step 1 suggestion panels in bulk
 * configuration wizard dialogs. Renders an inline loading spinner while the
 * panel task is in flight, or an inline error alert with a Retry button if the
 * task fails.
 */
@Component({
  selector: 'app-bulk-panel-status',
  standalone: true,
  templateUrl: './bulk_panel_status.ng.html',
  styleUrl: './bulk_panel_status.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatProgressSpinnerModule],
})
export class BulkPanelStatus {
  /** Loading and retry state of the panel. */
  readonly task = input.required<PanelStatus>();

  /** Status text displayed next to the spinner while the task is loading. */
  readonly loadingText = input.required<string>();
}
