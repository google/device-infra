/**
 * @fileoverview One dimension of the ATS dimension editor: its key, picked
 * from the recommended keys or typed as a new one, and its values.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  model,
  output,
  signal,
} from '@angular/core';
import {rxResource} from '@angular/core/rxjs-interop';
import {FormsModule} from '@angular/forms';
import {MatAutocompleteModule} from '@angular/material/autocomplete';
import {MatIconModule} from '@angular/material/icon';
import {of} from 'rxjs';
import {catchError, map} from 'rxjs/operators';

import {DimensionList} from '../../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../../core/services/config/config_service';
import {AutofocusDirective} from '../../../directives/autofocus/autofocus';
import {PluralPipe} from '../../../pipes/plural_pipe';

import {DimensionKeyOption, VALID_KEY_PATTERN} from './dimension_form_utils';
import {DimensionValuesInputComponent} from './dimension_values_input';

/** A dimension in the dimension editor. */
@Component({
  selector: 'app-dimension-row',
  templateUrl: './dimension_row.ng.html',
  styleUrl: './dimension_row.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    AutofocusDirective,
    PluralPipe,
    FormsModule,
    MatAutocompleteModule,
    DimensionValuesInputComponent,
    MatIconModule,
  ],
})
export class DimensionRowComponent {
  private readonly configService = inject(CONFIG_SERVICE);

  /** The dimension list this dimension belongs to. */
  readonly dimensionList = input.required<DimensionList>();
  /** Keys that the key picker offers. */
  readonly keyOptions = input<readonly DimensionKeyOption[]>([]);
  /** Keys that cannot be picked, each with the reason shown to the user. */
  readonly unavailableKeys = input<ReadonlyMap<string, string>>(new Map());
  /** The device that the dimension belongs to, if any. */
  readonly targetDeviceId = input<string>();
  /** The dimension key; empty until a key is picked. */
  readonly name = model('');
  readonly values = model<readonly string[]>([]);
  /**
   * The typed value that cannot be stored; empty once the user corrects the
   * typed text. The dimension cannot be saved meanwhile.
   */
  readonly rejectedValue = model('');
  /** Emits when the user removes the dimension. */
  readonly removed = output<void>();

  /** Text typed into the key input. */
  readonly keyQuery = signal('');
  /** Text typed into the values input that is not a value yet. */
  readonly valueText = signal('');
  /**
   * Whether the values input takes the focus when it appears: only after the
   * user picked the key, not for a saved dimension or a key that was taken
   * over because the user left the key input.
   */
  readonly focusesValues = signal(false);
  /** Whether the user has not been in the values input, is in it or left it. */
  readonly valuesFocus = signal<'none' | 'focused' | 'left'>('none');
  /** Whether the user has been in the values input. */
  private readonly hasFocusedValues = signal(false);
  /** Whether the user moved on without giving the dimension a value. */
  readonly isMissingValues = computed(
    () => this.valuesFocus() === 'left' && this.values().length === 0,
  );

  /** The typed key in the form it is stored in. */
  readonly typedKey = computed(() => this.keyQuery().trim().toLowerCase());

  /** Why the typed key cannot be used; empty when it can. */
  readonly keyError = computed(() => {
    const key = this.typedKey();
    if (this.name() || !key) return '';
    if (!VALID_KEY_PATTERN.test(key)) {
      return 'Use lowercase letters, digits, underscores, dashes, or dots.';
    }
    return this.unavailableKeys().get(key) ?? '';
  });

  /** The offered keys of the dimension list that match the typed text. */
  readonly matchingKeyOptions = computed(() => {
    const key = this.typedKey();
    const dimensionList = this.dimensionList();
    const unavailableKeys = this.unavailableKeys();
    return this.keyOptions().filter(
      (option) =>
        option.dimensionList === dimensionList &&
        !unavailableKeys.has(option.dimensionName) &&
        option.dimensionName.includes(key),
    );
  });

  /** Whether the typed key is usable and not one of the offered keys. */
  readonly isNewKey = computed(() => {
    const key = this.typedKey();
    return (
      key !== '' &&
      !this.keyError() &&
      !this.matchingKeyOptions().some((option) => option.dimensionName === key)
    );
  });

  /**
   * Value sets that devices of the controller use for the key, loaded once
   * the user is in the values input.
   */
  private readonly valueSuggestions = rxResource({
    params: () =>
      this.hasFocusedValues() ? this.name() || undefined : undefined,
    stream: ({params: dimensionName}) =>
      this.configService
        .getDimensionValueSuggestions({
          dimensionName,
          dimensionList: this.dimensionList(),
          targetDeviceId: this.targetDeviceId(),
        })
        .pipe(
          map((response) => response.candidateValues ?? []),
          catchError(() => of([])),
        ),
    defaultValue: [],
  });

  /**
   * Whether the value picker offers the value sets used on devices: while
   * the dimension has no values and nothing is typed.
   */
  private readonly offersValueSets = computed(
    () => !this.valueText().trim() && this.values().length === 0,
  );

  /** The value sets used on devices that the value picker offers. */
  readonly valueSets = computed(() =>
    this.offersValueSets()
      ? this.valueSuggestions
          .value()
          .filter((candidate) => candidate.values.length > 0)
      : [],
  );

  /** Whether the value picker is still waiting for the value sets. */
  readonly isLoadingValueOptions = computed(
    () => this.valueSuggestions.isLoading() && this.offersValueSets(),
  );

  /**
   * Uses the typed key as the key of the dimension, if it is usable. When the
   * user is leaving the key input, the values input does not take the focus.
   */
  commitTypedKey(isLeaving: boolean): void {
    const key = this.typedKey();
    if (!this.name() && key && !this.keyError()) {
      if (isLeaving) {
        this.valuesFocus.set('left');
        this.name.set(key);
      } else {
        this.pickKey(key);
      }
    }
  }

  /** Notes that the user is in the values input. */
  focusValues(): void {
    this.valuesFocus.set('focused');
    this.hasFocusedValues.set(true);
  }

  /** Uses the key for the dimension and moves the focus to its values. */
  pickKey(key: string): void {
    this.focusesValues.set(true);
    this.name.set(key);
  }
}
