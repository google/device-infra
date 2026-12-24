import {ChangeDetectionStrategy, Component, input} from '@angular/core';
import {MatIconButton} from '@angular/material/button';
import {MatPseudoCheckbox} from '@angular/material/core';
import {MatDivider} from '@angular/material/divider';
import {MatIconModule} from '@angular/material/icon';
import {MatMenuModule} from '@angular/material/menu';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  OverviewTableColumn,
  OverviewTableColumns,
} from './overview_table_columns';

/**
 * Columns button and menu of an Overview entity table card (Job Child Tests,
 * Test Sub-tests, Session Child Jobs). Projected into the card header's
 * `[operations]` slot, the button sits just left of Maximize. The menu lists
 * a checkbox row for each column in table order (the locked ID column checked,
 * disabled, and with a lock), then Reset to default. It stays open while the
 * user toggles columns; Escape or a click outside closes it and returns focus
 * to the button. The menu takes focus, so Escape closes only the menu, also
 * over a maximized card.
 */
@Component({
  selector: 'app-overview-table-columns-menu',
  imports: [
    MatDivider,
    MatIconButton,
    MatIconModule,
    MatMenuModule,
    MatPseudoCheckbox,
    MatTooltipModule,
  ],
  templateUrl: './overview_table_columns_menu.ng.html',
  styleUrl: './overview_table_columns_menu.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OverviewTableColumnsMenu {
  /** The table's columns, and which of them show. */
  readonly columns = input.required<OverviewTableColumns>();

  /**
   * Shows or hides a column. The click stops at the row, so the menu stays
   * open. Enter and Space on a row click it too.
   */
  protected toggleColumn(event: Event, column: OverviewTableColumn): void {
    event.stopPropagation();
    const columns = this.columns();
    columns.setShown(column.id, !columns.isShown(column.id));
  }

  /**
   * Shows the default columns again. The click stops at the row, so the menu
   * stays open.
   */
  protected resetColumns(event: Event): void {
    event.stopPropagation();
    if (this.columns().isDefault()) {
      return;
    }
    this.columns().reset();
  }
}
