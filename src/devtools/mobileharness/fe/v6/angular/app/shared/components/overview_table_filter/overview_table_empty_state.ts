import {ChangeDetectionStrategy, Component, input, output} from '@angular/core';
import {MatButton} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

/**
 * Filtered empty state rendered inside an Overview entity table scroll box
 * when no rows match the active quick filters. Stays pinned to `left: 0` so
 * it remains in view when a wide table scrolls horizontally.
 */
@Component({
  selector: 'app-overview-table-empty-state',
  imports: [MatButton, MatIconModule],
  templateUrl: './overview_table_empty_state.ng.html',
  styleUrl: './overview_table_empty_state.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OverviewTableEmptyState {
  /** Empty-state message shown under the `search_off` icon. */
  readonly message = input('No items match your filters.');

  /** Label for the action button that clears all active filters. */
  readonly clearLabel = input('Clear filters');

  /** Emits when the user clicks the clear-filters button. */
  readonly clearFilters = output<void>();
}
