/**
 * @fileoverview The values of a dimension as chips, with a text input and an
 * autocomplete of value sets to take over.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  input,
  model,
  output,
  signal,
  viewChild,
} from '@angular/core';
import {
  MatAutocompleteModule,
  MatAutocompleteTrigger,
} from '@angular/material/autocomplete';
import {MatChipsModule} from '@angular/material/chips';
import {MatIconModule} from '@angular/material/icon';

import {DimensionValueSuggestion} from '../../../../core/models/device_config_models';
import {AutofocusDirective} from '../../../directives/autofocus/autofocus';
import {PluralPipe} from '../../../pipes/plural_pipe';

import {
  formatDimensionValues,
  isReservedDimensionValue,
  parseDimensionValues,
} from './dimension_form_utils';

/**
 * An outlined box with the values as chips and a text input. Typed or pasted
 * text becomes values on Enter, a comma or a semicolon outside quotes, or when
 * the input is left, unless one of the values cannot be stored: the text then
 * stays and `rejectedValue` tells which value it is, until the text is edited.
 *
 * Suggested sets replace the chips. The Add option appends typed values.
 */
@Component({
  selector: 'app-dimension-values-input',
  templateUrl: './dimension_values_input.ng.html',
  styleUrl: './dimension_values_input.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    AutofocusDirective,
    MatAutocompleteModule,
    MatChipsModule,
    MatIconModule,
    PluralPipe,
  ],
  host: {'[class.dfm-stable]': 'stableLayout()'},
})
export class DimensionValuesInputComponent {
  readonly values = model.required<readonly string[]>();
  /** Text typed into the input that is not a value yet. */
  readonly typedText = model('');
  /** The typed value that cannot be stored; empty once the text is edited. */
  readonly rejectedValue = model('');

  /** Names the values for assistive technology. */
  readonly ariaLabel = input.required<string>();
  readonly placeholder = input('Add value');
  readonly formatValues = formatDimensionValues;
  readonly pasteError = signal('');
  /** Whether the box is marked as invalid, besides while a value is rejected. */
  readonly isInvalid = input(false);
  /**
   * The value sets that the autocomplete offers, as the backend suggests
   * them, with how many devices use each.
   */
  readonly options = input<
    ReadonlyArray<DimensionValueSuggestion & {deviceCount?: number}>
  >([]);
  /**
   * The values of the device config template, offered first, if the backend
   * suggests them.
   */
  readonly templateOption = input<DimensionValueSuggestion>();
  /** Editors offer Add; only the template counts all devices. */
  readonly mode = input.required<'template' | 'single' | 'bulk'>();
  /** Whether the autocomplete is still waiting for its options. */
  readonly isLoadingOptions = input(false);
  /** Whether the input takes the focus when it appears. */
  readonly focusesOnShow = input(false);
  /** Whether to keep Clear values in layout and use the 1P field outline. */
  readonly stableLayout = input(false);
  /** Whether the parent renders paste and rejected-value errors instead. */
  readonly hideInlineError = input(false);

  /** Emits when the user enters the input. */
  readonly focused = output<void>();
  /** Emits when the user leaves the input. */
  readonly blurred = output<void>();

  /**
   * Empty so `onKeydown` is the single handler for Enter, comma, and
   * semicolon (protecting IME composition and active autocomplete options).
   */
  readonly separatorKeyCodes: readonly number[] = [];

  private readonly autocompleteTrigger = viewChild(MatAutocompleteTrigger);
  private readonly valueInput =
    viewChild<ElementRef<HTMLInputElement>>('valueInput');

  /** Offer Add only for valid text that would introduce at least one chip. */
  readonly canAddTypedValues = computed(() => {
    if (this.mode() === 'bulk') return false;
    const {values} = parseDimensionValues(this.typedText());
    const current = this.values();
    return (
      !values.some(isReservedDimensionValue) &&
      values.some((value) => !current.includes(value))
    );
  });

  /**
   * Keeps the input empty when an option is picked; the autocomplete would
   * otherwise write the option into the input.
   */
  readonly displayNoOption = (): string => '';

  /** Notes the typed text, which is not rejected yet. */
  setTypedText(text: string): void {
    this.pasteError.set('');
    this.typedText.set(text);
    this.rejectedValue.set('');
    // The value binding skips a write when the text returns, within one
    // frame, to what was last rendered; keep the input element in step.
    const input = this.valueInput()?.nativeElement;
    if (input && input.value !== text) input.value = text;
  }

  /** Validate the entire draft before appending any chips. */
  commitTypedText(text = this.typedText()): void {
    // Leaving an empty input commits nothing and keeps a paste error shown.
    if (!text && !this.typedText()) return;
    const {values} = parseDimensionValues(text);
    const rejected = values.find(isReservedDimensionValue);
    // Show the rejected draft on one line, unless flattening its line breaks
    // would change the parsed tokens.
    if (rejected) {
      const flattened = text.replace(/\r\n?|\n/g, ', ');
      const {values: flatValues} = parseDimensionValues(flattened);
      const sameTokens =
        flatValues.length === values.length &&
        flatValues.every((v, i) => v === values[i]);
      if (!sameTokens) {
        this.pasteError.set(rejected);
        return;
      }
      this.setTypedText(flattened);
      this.rejectedValue.set(rejected);
      return;
    }

    const current = this.values();
    if (values.some((value) => !current.includes(value))) {
      this.replaceValues([...current, ...values]);
      return;
    }
    this.setTypedText('');
  }

  /**
   * Turns the typed text into values on Enter (when not composing or picking an
   * autocomplete option) or on a comma/semicolon outside quotes.
   */
  onKeydown(event: KeyboardEvent, input: HTMLInputElement): void {
    if (event.defaultPrevented || event.isComposing || event.repeat) return;

    const hasShortcutModifier = event.ctrlKey || event.metaKey || event.altKey;
    if (event.key === 'Enter') {
      const trigger = this.autocompleteTrigger();
      const isPickingOption = Boolean(
        trigger?.panelOpen && trigger.activeOption,
      );
      if (hasShortcutModifier || event.shiftKey || isPickingOption) return;

      event.preventDefault();
      this.commitTypedText(input.value);
      return;
    }

    if (hasShortcutModifier || (event.key !== ',' && event.key !== ';')) return;
    const start = input.selectionStart ?? input.value.length;
    const end = input.selectionEnd ?? start;
    if (parseDimensionValues(input.value.slice(0, start)).hasOpenQuote) return;

    event.preventDefault();
    this.commitTypedText(
      input.value.slice(0, start) + event.key + input.value.slice(end),
    );
  }

  /**
   * Turns pasted text into values. The clipboard is read here because the
   * single-line input would drop the line breaks that separate values.
   */
  onPaste(event: ClipboardEvent, input: HTMLInputElement): void {
    const pasted = event.clipboardData?.getData('text/plain');
    if (!pasted) return;
    event.preventDefault();
    const start = input.selectionStart ?? input.value.length;
    const end = input.selectionEnd ?? start;
    this.commitTypedText(
      input.value.slice(0, start) + pasted + input.value.slice(end),
    );
  }

  /** Moves focus to the values text input. */
  focus(): void {
    this.valueInput()?.nativeElement.focus();
  }

  /** Replaces the chips and clears any draft and validation feedback. */
  replaceValues(values: readonly string[]): void {
    this.values.set([...new Set(values)]);
    this.setTypedText('');
  }

  removeValue(value: string): void {
    this.values.update((current) =>
      current.filter((existing) => existing !== value),
    );
  }
}
