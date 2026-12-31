/**
 * @fileoverview Outlined 40px filter input for narrowing a list in place.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  model,
  output,
  viewChild,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

/**
 * Renders a 40px outlined search input whose clear button keeps its space when
 * empty. Pressing Escape clears non-empty text and stops propagation so an
 * enclosing dialog stays open; pressing Escape on an empty field propagates.
 * Pressing Escape during IME composition stops propagation without clearing
 * text or canceling the event.
 */
@Component({
  selector: 'app-config-filter-field',
  templateUrl: './filter_field.ng.html',
  styleUrl: './filter_field.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule],
  host: {'(keydown.escape)': 'onEscape($event)'},
})
export class ConfigFilterFieldComponent {
  /** Placeholder and accessible label of the input. */
  readonly label = input.required<string>();
  /** Optional explicit ID for the underlying input element. */
  readonly inputId = input('');
  /** Raw text currently in the input. */
  readonly value = model('');
  /** Emits the trimmed, lowercased query when the input changes or clears. */
  readonly queryChange = output<string>();

  /** Trimmed, lowercased filter query. */
  readonly query = computed(() => this.value().trim().toLowerCase());

  private readonly generatedId = inject(_IdGenerator).getId(
    'config-filter-field-',
  );
  private readonly filterInput =
    viewChild.required<ElementRef<HTMLInputElement>>('filterInput');

  protected readonly hasValue = computed(() => this.value().length > 0);
  protected readonly resolvedId = computed(
    () => this.inputId() || this.generatedId,
  );

  /** Clears the input if non-empty and returns whether anything was cleared. */
  clear(): boolean {
    if (!this.value()) return false;
    this.value.set('');
    this.filterInput().nativeElement.value = '';
    this.queryChange.emit('');
    return true;
  }

  /** Moves focus to the filter input. */
  focus(): void {
    this.filterInput().nativeElement.focus();
  }

  protected onInput(raw: string): void {
    this.value.set(raw);
    this.queryChange.emit(raw.trim().toLowerCase());
  }

  protected onClearClick(): void {
    this.clear();
    this.focus();
  }

  protected onEscape(event: Event): void {
    if (event instanceof KeyboardEvent && event.isComposing) {
      event.stopPropagation();
      return;
    }
    if (event.defaultPrevented) {
      return;
    }
    if (this.clear()) {
      this.focus();
      event.preventDefault();
      event.stopPropagation();
    }
  }
}
