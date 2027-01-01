/**
 * @fileoverview What a config dialog shows in place of its content while the
 * content loads, and when it could not be loaded.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  output,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

import {getErrorMessage} from '../../../utils/error_utils';

/**
 * Shows "Loading…" while the content of a dialog loads, and what could not be
 * loaded followed by the reason once loading failed, which is when `error` is
 * set. The projected content says what could not be loaded; content with the
 * `loading` attribute replaces "Loading…".
 */
@Component({
  selector: 'app-config-load-status',
  templateUrl: './load_status.ng.html',
  styleUrl: './load_status.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatProgressSpinnerModule],
  host: {
    '[attr.role]': 'hasFailed() ? "alert" : (showSpinner() ? "status" : null)',
    '[class.cls-spinner]': '!hasFailed() && showSpinner()',
    '[class.cls-retry]': 'hasFailed() && canRetry()',
  },
})
export class ConfigLoadStatusComponent {
  /** Why loading failed; not set while the content loads. */
  readonly error = input<unknown>();
  /** Whether to show a Try again button stacked below a failed load. */
  readonly canRetry = input(false);
  /** Whether to show a 16px spinner and `role="status"` while loading. */
  readonly showSpinner = input(false);
  /** Emits when the user clicks Try again. */
  readonly retry = output<void>();

  /** Whether loading failed. */
  readonly hasFailed = computed(() => this.error() != null);

  /** The reason loading failed, as the backend words it. */
  readonly errorMessage = computed(() =>
    getErrorMessage(this.error(), 'Request failed.'),
  );
}
