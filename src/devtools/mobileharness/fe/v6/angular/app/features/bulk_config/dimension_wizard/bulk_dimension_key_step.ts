/**
 * @fileoverview "Dimension key" step of the bulk dimension wizard: the key of the custom dimension to configure.
 */

import {NgTemplateOutlet} from '@angular/common';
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

import {DimensionKeySuggestion} from '../../../core/models/device_config_models';
import {PluralPipe} from '../../../shared/pipes/plural_pipe';
import {BulkPanelStatus, PanelStatus} from '../common/bulk_panel_status';

import {DimensionKeyProblem} from './dimension_values';

/** Number of keys that the autocomplete lists at most. */
const MAX_KEY_OPTIONS = 50;

/**
 * Presentational "Dimension key" step of the bulk dimension wizard: the key
 * input with the keys used on other devices in its autocomplete, and the
 * dimensions that the selected devices have, to take a key over.
 */
@Component({
  selector: 'app-bulk-dimension-key-step',
  templateUrl: './bulk_dimension_key_step.ng.html',
  styleUrl: './bulk_dimension_key_step.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {'[class.bd-1p]': 'internalV2()'},
  imports: [
    BulkPanelStatus,
    FormsModule,
    MatAutocompleteModule,
    MatIconModule,
    MatTableModule,
    NgTemplateOutlet,
    PluralPipe,
  ],
})
export class BulkDimensionKeyStep {
  /** The typed or chosen key. */
  readonly keyText = model.required<string>();

  /** Whether the key is of a required dimension, not a supported one. */
  readonly isRequired = input.required<boolean>();
  /** Number of selected devices. */
  readonly deviceCount = input.required<number>();
  /** The keys that the backend knows, with how many devices have each. */
  readonly suggestions = input.required<readonly DimensionKeySuggestion[]>();
  /** Loading, error and retry of the keys. */
  readonly status = input.required<PanelStatus>();
  /** Why the typed key cannot be configured; empty if it can. */
  readonly problem = input.required<DimensionKeyProblem>();
  /** Whether to apply 1P configuration v2 field sizing and action styling. */
  readonly internalV2 = input(false);

  /** Emits when the user presses Enter in the key input. */
  readonly proceed = output<void>();

  onKeydown(event: KeyboardEvent): void {
    if (
      event.key === 'Enter' &&
      !event.defaultPrevented &&
      !event.isComposing
    ) {
      this.proceed.emit();
    }
  }

  /** Columns of the table of the dimensions on the selected devices. */
  readonly columns: readonly string[] = ['dimension', 'devices'];

  /** The typed key as it is compared with the known keys. */
  readonly query = computed(() => this.keyText().trim().toLowerCase());

  /** The dimensions that selected devices have, as the backend orders them. */
  readonly selectedKeys = computed(() =>
    this.suggestions().filter((key) => key.selectedDeviceCount > 0),
  );

  readonly trackKey = (_: number, key: DimensionKeySuggestion) =>
    key.dimensionName;

  protected isSelected(key: DimensionKeySuggestion): boolean {
    return key.dimensionName.toLowerCase() === this.query();
  }

  /** The keys that only devices outside the selection have. */
  readonly otherKeys = computed(() =>
    this.suggestions().filter(
      (key) => !key.selectedDeviceCount && key.fleetDeviceCount > 0,
    ),
  );

  /**
   * The keys that match the typed text; the keys of other devices while
   * nothing is typed.
   */
  private readonly matchingKeys = computed(() => {
    const query = this.query();
    if (!query) return this.otherKeys();
    return this.suggestions().filter(
      (key) =>
        (key.selectedDeviceCount > 0 || key.fleetDeviceCount > 0) &&
        key.dimensionName.toLowerCase().includes(query),
    );
  });

  /** The matching keys that the autocomplete lists. */
  readonly options = computed(() =>
    this.matchingKeys().slice(0, MAX_KEY_OPTIONS),
  );

  /** Number of matching keys that the autocomplete does not list. */
  readonly hiddenOptionCount = computed(
    () => this.matchingKeys().length - this.options().length,
  );
}
