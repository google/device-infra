/**
 * @fileoverview What failed in a config dialog, shown above the content it
 * concerns.
 */

import {ChangeDetectionStrategy, Component} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

/**
 * An error banner: an icon, a headline (`headline` attribute) and the other
 * projected content as the detail under it. Either of the two can be left
 * out.
 */
@Component({
  selector: 'app-config-error-banner',
  standalone: true,
  templateUrl: './error_banner.ng.html',
  styleUrl: './error_banner.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule],
  host: {'role': 'alert'},
})
export class ConfigErrorBannerComponent {}
