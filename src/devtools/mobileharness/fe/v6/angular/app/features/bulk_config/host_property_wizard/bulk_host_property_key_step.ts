/**
 * @fileoverview Step 1 (Property key) of the 1P v2 batch host property wizard.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  model,
  output,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatAutocompleteModule} from '@angular/material/autocomplete';
import {MatIconModule} from '@angular/material/icon';
import {MatTableModule} from '@angular/material/table';

import {
  formatHostPropertyCount,
  HOST_PROPERTY_KEY_HINT,
  HostPropertyKeyRow,
  MAX_HOST_PROPERTY_OPTIONS,
  normalizeHostPropertyKey,
} from './bulk_host_property_utils';

interface KeyOption {
  readonly key: string;
  readonly meta: string;
}

/**
 * Renders the 48px outlined property-key input with autocomplete, fixed-height
 * validation/hint line, and scrollable current host properties table.
 */
@Component({
  selector: 'app-bulk-host-property-key-step',
  templateUrl: './bulk_host_property_key_step.ng.html',
  styleUrl: './bulk_host_property_key_step.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, MatAutocompleteModule, MatIconModule, MatTableModule],
})
export class BulkHostPropertyKeyStepComponent {
  /** Current raw text in the property-key field. */
  readonly keyText = model('');
  /** Active validation error for `keyText`, or empty when valid. */
  readonly problem = input('');
  /** Sorted rows for keys currently set on at least one updatable host. */
  readonly rows = input.required<readonly HostPropertyKeyRow[]>();
  /** Suggested keys not set on any updatable selected host. */
  readonly otherKeys = input<readonly string[]>([]);
  /** Heading for the current host properties table. */
  readonly heading = input.required<string>();
  /** Message shown when `rows` is empty. */
  readonly emptyText = input.required<string>();
  /** Emits when the user presses Enter without picking an autocomplete option. */
  readonly submitted = output<void>();

  protected readonly keyHint = HOST_PROPERTY_KEY_HINT;
  protected readonly columns: readonly string[] = ['property', 'hosts'];
  protected readonly trackKeyRow = (_: number, row: HostPropertyKeyRow) =>
    row.key;

  protected readonly placeholder = computed(() =>
    this.otherKeys().length > 0
      ? 'Enter or choose a property key'
      : 'Enter a property key',
  );
  protected readonly countLabel = computed(() =>
    formatHostPropertyCount(this.rows().length),
  );
  protected readonly options = computed<readonly KeyOption[]>(() => {
    const query = normalizeHostPropertyKey(this.keyText()).toLowerCase();
    const others = this.otherKeys().map((key) => ({key, meta: ''}));
    if (!query) return others.slice(0, MAX_HOST_PROPERTY_OPTIONS);
    const matching: KeyOption[] = [];
    for (const row of this.rows()) {
      if (row.key.toLowerCase().includes(query)) {
        matching.push({key: row.key, meta: row.meta});
      }
    }
    for (const item of others) {
      if (item.key.toLowerCase().includes(query)) matching.push(item);
    }
    return matching.slice(0, MAX_HOST_PROPERTY_OPTIONS);
  });

  protected selectKey(key: string): void {
    this.keyText.set(normalizeHostPropertyKey(key));
  }

  protected onEnter(event: Event): void {
    if (event.defaultPrevented) return;
    event.preventDefault();
    this.submitted.emit();
  }
}
