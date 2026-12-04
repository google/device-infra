import {ChangeDetectionStrategy, Component, input} from '@angular/core';

import {TimestampInfo} from '../../composables/timestamp_info';
import {TapPopover} from '../../directives/tap_popover/tap_popover';

/**
 * Displays a formatted execution timestamp with an optional relative duration
 * and a Time Zone Details popover anchored via `@angular/cdk/overlay`.
 */
@Component({
  selector: 'app-timestamp-display',
  imports: [TapPopover],
  templateUrl: './timestamp_display.ng.html',
  styleUrl: './timestamp_display.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TimestampDisplay {
  readonly info = input.required<TimestampInfo>();
}
