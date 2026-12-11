/**
 * @fileoverview One dimension of the ATS dimension editor: its key, picked
 * from the recommended keys or typed as a new one, and its values.
 */

import {COMMA, ENTER, SEMICOLON} from '@angular/cdk/keycodes';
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
import {MatChipsModule} from '@angular/material/chips';
import {MatIconModule} from '@angular/material/icon';
import {of} from 'rxjs';
import {catchError, map} from 'rxjs/operators';

import {DimensionList} from '../../../../core/models/device_config_models';
import {CONFIG_SERVICE} from '../../../../core/services/config/config_service';
import {AutofocusDirective} from '../../../directives/autofocus/autofocus';
import {
  DimensionKeyOption,
  DimensionValueOption,
  formatPlural,
  parseDimensionValues,
} from './dimension_form_utils';

/** Characters allowed in a dimension key. */
const VALID_KEY_PATTERN = /^[a-z0-9_.-]+$/;

/** A dimension in the dimension editor. */
@Component({
  selector: 'app-dimension-row',
  standalone: true,
  templateUrl: './dimension_row.ng.html',
  styleUrl: './dimension_row.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    AutofocusDirective,
    FormsModule,
    MatAutocompleteModule,
    MatChipsModule,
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
  /** Whether the user moved on without giving the dimension a value. */
  readonly isMissingValues = computed(
    () => this.valuesFocus() === 'left' && this.values().length === 0,
  );

  /** Keys that turn the text typed into the values input into values. */
  readonly valueSeparatorKeyCodes = [ENTER, COMMA, SEMICOLON];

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
        !unavailableKeys.has(option.name) &&
        option.name.includes(key),
    );
  });

  /** Whether the typed key is usable and not one of the offered keys. */
  readonly isNewKey = computed(() => {
    const key = this.typedKey();
    return (
      key !== '' &&
      !this.keyError() &&
      !this.matchingKeyOptions().some((option) => option.name === key)
    );
  });

  /**
   * Value sets that devices of the controller use for the key, loaded once
   * the user gets to the values.
   */
  private readonly valueSuggestions = rxResource({
    params: () =>
      this.valuesFocus() === 'none' ? undefined : this.name() || undefined,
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

  /** The typed text without surrounding spaces. */
  readonly typedValueText = computed(() => this.valueText().trim());

  /** The typed values that the dimension does not have yet. */
  readonly typedValues = computed(() =>
    this.getNewValues(parseDimensionValues(this.typedValueText())),
  );

  /**
   * Value sets used on devices, which the value picker offers while the
   * dimension has no values and nothing is typed.
   */
  readonly valueSets = computed<DimensionValueOption[]>(() => {
    if (this.typedValueText() || this.values().length > 0) return [];
    return this.valueSuggestions
      .value()
      .filter((suggestion) => suggestion.values.length > 0)
      .map((suggestion) => ({
        label: suggestion.values.join(', '),
        values: suggestion.values,
        deviceCountLabel: `Used on ${formatPlural(
          suggestion.usedOnOtherDevicesCount ?? 0,
          this.targetDeviceId() ? 'other device' : 'device',
        )}`,
      }));
  });

  /** Whether the value picker is still waiting for the value sets. */
  readonly isLoadingValueOptions = computed(
    () =>
      this.valueSuggestions.isLoading() &&
      !this.typedValueText() &&
      this.values().length === 0,
  );

  readonly valuesLabel = computed(() => `Values for ${this.name()}`);

  /**
   * Keeps the values input empty when a value option is picked; the
   * autocomplete would otherwise write the option into the input.
   */
  readonly displayNoValueOption = (): string => '';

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

  /** Uses the key for the dimension and moves the focus to its values. */
  pickKey(key: string): void {
    this.focusesValues.set(true);
    this.name.set(key);
  }

  /** Adds values that the dimension does not have yet and clears the input. */
  addValues(values: readonly string[]): void {
    const newValues = this.getNewValues(values);
    if (newValues.length > 0) {
      this.values.update((current) => [...current, ...newValues]);
    }
    this.valueText.set('');
  }

  /** Adds the typed text to the values; commas and semicolons separate values. */
  addTypedValues(text: string): void {
    this.addValues(parseDimensionValues(text));
  }

  removeValue(value: string): void {
    this.values.update((current) =>
      current.filter((existing) => existing !== value),
    );
  }

  clearValues(): void {
    this.values.set([]);
    this.valueText.set('');
  }

  /** Returns the given values that the dimension does not have, ignoring case. */
  private getNewValues(values: readonly string[]): string[] {
    const seen = new Set(this.values().map((value) => value.toLowerCase()));
    const newValues: string[] = [];
    for (const value of values) {
      if (!seen.has(value.toLowerCase())) {
        seen.add(value.toLowerCase());
        newValues.push(value);
      }
    }
    return newValues;
  }
}
