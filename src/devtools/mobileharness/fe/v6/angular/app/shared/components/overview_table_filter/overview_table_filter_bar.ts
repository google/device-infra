import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  input,
  model,
  viewChild,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatIconButton} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

/**
 * Quick-filter toolbar for Overview entity tables (Job Child Tests, Test
 * Sub-tests, Session Child Jobs): a GM3 outlined pill search field with a
 * search icon and a clear button.
 */
@Component({
  selector: 'app-overview-table-filter-bar',
  imports: [FormsModule, MatIconButton, MatIconModule],
  templateUrl: './overview_table_filter_bar.ng.html',
  styleUrl: './overview_table_filter_bar.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OverviewTableFilterBar {
  /** Current text filter value. */
  readonly searchText = model('');

  /** Placeholder text for the text filter input. */
  readonly placeholder = input('Filter...');

  /** Accessible label for the text filter input. */
  readonly ariaLabel = input('Filter table');

  private readonly filterInput =
    viewChild.required<ElementRef<HTMLInputElement>>('filterInput');

  /** Clears the text filter and moves focus to the filter input. */
  clear(): void {
    this.searchText.set('');
    this.filterInput().nativeElement.focus();
  }

  /**
   * Escape clears a non-empty filter and marks the keypress handled, so an
   * enclosing maximized card stays maximized. With an empty filter, Escape is
   * left to the card, which restores.
   */
  protected onInputEscape(event: Event): void {
    if (!this.searchText()) {
      return;
    }
    event.preventDefault();
    this.searchText.set('');
  }
}
