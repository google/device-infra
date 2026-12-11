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
  standalone: true,
  templateUrl: './dimension_section_head.ng.html',
  styleUrl: './dimension_section_head.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatTooltipModule],
})
export class DimensionSectionHeadComponent {
  readonly title = input.required<string>();
  readonly helpText = input.required<string>();
}
