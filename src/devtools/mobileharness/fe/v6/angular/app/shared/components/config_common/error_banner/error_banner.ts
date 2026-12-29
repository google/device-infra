/**
 * @fileoverview What failed in a config dialog, shown above the content it
 * concerns or docked above the footer.
 */

import {ChangeDetectionStrategy, Component, input} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

/**
 * An error banner: an icon, a headline (`headline` attribute), the other
 * projected content as the detail under it, and an optional trailing control
 * (`action` attribute). Any of the slots can be left out.
 */
@Component({
  selector: 'app-config-error-banner',
  templateUrl: './error_banner.ng.html',
  styleUrl: './error_banner.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule],
  host: {
    'role': 'alert',
    '[class.ceb-docked]': 'docked()',
  },
})
export class ConfigErrorBannerComponent {
  /** Whether to dock the banner above a dialog footer with 24px side margins. */
  readonly docked = input(false);
}
