/**
 * @fileoverview One dimension of the ATS dimension editor: its key, picked
 * from the recommended keys or typed as a new one, and its values.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  model,
  output,
  signal,
  viewChild,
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
  host: {
    '[class.dfm-stable]': 'stableLayout()',
    '[class.dfm-row-new]': 'isNew()',
  },
})
export class DimensionRowComponent {
  private readonly configService = inject(CONFIG_SERVICE);
  private readonly hostRef = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly keyInput =
    viewChild<ElementRef<HTMLInputElement>>('keyInput');
  private readonly valuesInput = viewChild(DimensionValuesInputComponent);

  /** Optional row identifier assigned by `DimensionFormComponent`. */
  readonly rowId = input<number | null>(null);
  /** Whether to render errors in the header line and keep row heights fixed. */
  readonly stableLayout = input(false);
  /** Whether the row was added in this editing session. */
  readonly isNew = input(false);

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
  /** Whether a missing-value error stays visible while focused (stable mode). */
  readonly flagged = signal(false);
  /** Whether the user moved on without giving the dimension a value. */
  readonly isMissingValues = computed(() => {
    if (!this.stableLayout()) {
      return this.valuesFocus() === 'left' && this.values().length === 0;
    }
    return (
      this.values().length === 0 &&
      !this.valueText().trim() &&
      (this.valuesFocus() === 'left' || this.flagged())
    );
  });

  /** Error message shown in the header line in `stableLayout` mode. */
  readonly headerError = computed(() => {
    if (!this.stableLayout()) return '';
    const keyErr = this.keyError();
    if (keyErr) return keyErr;
    const pasted = this.valuesInput()?.pasteError() ?? '';
    if (pasted) {
      return (
        `Nothing pasted. Correct the reserved value "${pasted}" ` +
        'and paste again.'
      );
    }
    const rejected = this.rejectedValue();
    if (rejected) {
      return (
        `"${rejected}" is reserved for job matching ` +
        "and can't be stored as a value."
      );
    }
    if (this.name() && this.isMissingValues()) {
      return 'Add at least one value, or click Remove to delete this dimension.';
    }
    return '';
  });

  /** Whether this row has a validation problem (regardless of focus/touch). */
  readonly hasProblem = computed(() => {
    if (!this.name()) return this.keyError() !== '';
    if (this.rejectedValue() !== '') return true;
    return this.values().length === 0 && !this.valueText().trim();
  });

  /** Whether this row holds uncommitted typed key or value text. */
  readonly hasPendingText = computed(() =>
    Boolean(this.valueText().trim() || (!this.name() && this.keyQuery().trim())),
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
    if (this.stableLayout() && this.isMissingValues()) {
      this.flagged.set(true);
    }
    this.valuesFocus.set('focused');
    this.hasFocusedValues.set(true);
  }

  /** Uses the key for the dimension and moves the focus to its values. */
  pickKey(key: string): void {
    this.focusesValues.set(true);
    this.name.set(key);
  }

  /** Returns the rendered row height in pixels. */
  getHeight(): number {
    return this.hostRef.nativeElement.offsetHeight;
  }

  /** Returns whether `element` sits inside this row. */
  containsElement(element: Element | null): boolean {
    return element !== null && this.hostRef.nativeElement.contains(element);
  }

  /** Commits any typed key or value draft and marks the row touched. */
  commitPending(): void {
    if (!this.name() && this.keyQuery().trim()) {
      this.commitTypedKey(true);
    }
    if (this.name()) {
      if (this.valueText().trim()) {
        this.valuesInput()?.commitTypedText();
      }
      this.valuesFocus.set('left');
    }
  }

  /** Flags this row's error so it stays visible and focuses its input. */
  flagAndFocus(): void {
    this.flagged.set(true);
    if (this.name()) this.valuesFocus.set('left');
    if (!this.name() || this.keyError()) {
      this.keyInput()?.nativeElement.focus();
    } else {
      this.valuesInput()?.focus();
    }
  }

  protected onValuesChange(next: readonly string[]): void {
    this.values.set(next);
    if (!this.stableLayout()) return;
    if (next.length > 0) {
      this.flagged.set(false);
    } else if (this.valuesFocus() !== 'focused') {
      this.valuesFocus.set('left');
    }
  }
}
