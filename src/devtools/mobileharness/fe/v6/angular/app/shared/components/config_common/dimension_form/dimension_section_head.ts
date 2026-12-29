/**
 * @fileoverview Heading of a dimension section: its title and a help icon
 * explaining how tests match the dimensions of that list.
 */

import {ChangeDetectionStrategy, Component, input} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatTooltipModule} from '@angular/material/tooltip';

/** Heading of the Supported or Required dimensions section. */
@Component({
  selector: 'app-dimension-section-head',
  templateUrl: './dimension_section_head.ng.html',
  styleUrl: './dimension_section_head.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatTooltipModule],
  host: {'[class.dfm-compact]': 'compact()'},
})
export class DimensionSectionHeadComponent {
  readonly title = input.required<string>();
  readonly helpText = input.required<string>();
  /** Whether to render the polite row-count label at the end of the line. */
  readonly showCount = input(false);
  /** Row-count text shown when `showCount` is true. */
  readonly countText = input('');
  /** Whether to use the 14px subheading sizing for 1P section panes. */
  readonly compact = input(false);
}
