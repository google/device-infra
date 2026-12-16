/**
 * @fileoverview What a config dialog shows while it applies a change and once
 * the change is applied.
 */

import {ChangeDetectionStrategy, Component, input} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

/**
 * A centred status: a spinner while a change is applied, or a badge once it
 * is done, over a headline (`headline` attribute), a supporting line
 * (`support` attribute) and any other projected content.
 */
@Component({
  selector: 'app-apply-status',
  standalone: true,
  templateUrl: './apply_status.ng.html',
  styleUrl: './apply_status.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatProgressSpinnerModule],
})
export class ApplyStatusComponent {
  /**
   * `applying` shows a spinner, `ok` a check mark, and `none` a dash for a
   * change that was applied to nothing.
   */
  readonly kind = input.required<'applying' | 'ok' | 'none'>();
}
