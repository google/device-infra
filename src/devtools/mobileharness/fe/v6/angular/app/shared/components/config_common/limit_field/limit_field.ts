/**
 * @fileoverview Outlined whole-number input with a Use default button and a
 * fixed-height supporting line for device reboot limits.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  ElementRef,
  inject,
  input,
  linkedSignal,
  model,
  untracked,
  viewChild,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatInput, MatInputModule} from '@angular/material/input';

import {formatCount, formatCountedNoun} from '../config_format_utils';

/** Largest int32 value accepted by the configuration service. */
export const MAX_REBOOT_LIMIT = 2147483647;

/** Default `max_consecutive_fail` reboot limit. */
export const DEFAULT_MAX_CONSECUTIVE_FAIL = 5;

/** Default `max_consecutive_test` reboot limit. */
export const DEFAULT_MAX_CONSECUTIVE_TEST = 10000;

/** Supported device reboot limit fields. */
export type RebootLimitKind = 'fails' | 'tests';

/** Display metadata and copy builders for one reboot limit. */
export interface RebootLimitSpec {
  readonly label: string;
  readonly name: string;
  readonly defaultValue: number;
  readonly describe: (value: number, defaultValue?: number) => string;
  readonly chip: (value: number) => string;
}

/** Metadata for `max_consecutive_fail` and `max_consecutive_test`. */
export const REBOOT_LIMITS: {
  readonly fails: RebootLimitSpec;
  readonly tests: RebootLimitSpec;
} = {
  fails: {
    label: 'Failed tests in a row',
    name: 'max_consecutive_fail',
    defaultValue: DEFAULT_MAX_CONSECUTIVE_FAIL,
    describe: (value, defaultValue = DEFAULT_MAX_CONSECUTIVE_FAIL) => {
      if (value === 0) return 'Reboots after every test, passed or failed.';
      if (value === defaultValue) {
        return (
          'Default. Reboots after ' +
          `${formatCountedNoun(defaultValue, 'failed test')} in a row.`
        );
      }
      return (
        `Reboots after ${formatCountedNoun(value, 'failed test')} ` +
        `in a row (default ${formatCount(defaultValue)}).`
      );
    },
    chip: (value) => `${formatCountedNoun(value, 'failed test')} in a row`,
  },
  tests: {
    label: 'Tests between reboots',
    name: 'max_consecutive_test',
    defaultValue: DEFAULT_MAX_CONSECUTIVE_TEST,
    describe: (value, defaultValue = DEFAULT_MAX_CONSECUTIVE_TEST) => {
      if (value <= 1) return 'Reboots after every test.';
      if (value === defaultValue) {
        return `Default. Reboots every ${formatCount(defaultValue)} tests.`;
      }
      return (
        `Reboots every ${formatCount(value)} tests ` +
        `(default ${formatCount(defaultValue)}).`
      );
    },
    chip: (value) => `${formatCountedNoun(value, 'test')} between reboots`,
  },
};

/** Optional bounds for {@link parseRebootLimit}. */
export interface ParseRebootLimitOptions {
  readonly minValue?: number;
  readonly maxValue?: number;
}

/** Result of parsing raw reboot-limit text. */
export type ParsedRebootLimit =
  | {readonly kind: 'empty'}
  | {readonly kind: 'valid'; readonly value: number}
  | {readonly kind: 'overflow'}
  | {readonly kind: 'invalid'};

const PLAIN_DIGITS_PATTERN = /^\d+$/;
const GROUPED_DIGITS_PATTERN = /^\d{1,3}([, ])\d{3}(?:\1\d{3})*$/;
const GROUP_SEPARATOR_PATTERN = /[, ]/g;

/**
 * Parses a non-negative whole number, accepting digits grouped in threes with
 * commas or spaces (such as `1,000,000`) and rejecting malformed grouping such
 * as `,,,` or `10,00`.
 */
export function parseRebootLimit(
  raw: string,
  options: ParseRebootLimitOptions = {},
): ParsedRebootLimit {
  const trimmed = raw.trim();
  if (!trimmed) return {kind: 'empty'};
  const isDigits =
    PLAIN_DIGITS_PATTERN.test(trimmed) || GROUPED_DIGITS_PATTERN.test(trimmed);
  if (!isDigits) return {kind: 'invalid'};
  const minValue = options.minValue ?? 0;
  const maxValue = options.maxValue ?? MAX_REBOOT_LIMIT;
  const parsed = Number(trimmed.replace(GROUP_SEPARATOR_PATTERN, ''));
  if (!Number.isSafeInteger(parsed) || parsed > maxValue) {
    return {kind: 'overflow'};
  }
  if (parsed < minValue) return {kind: 'invalid'};
  return {kind: 'valid', value: parsed};
}

/**
 * Renders an outlined 48px reboot-limit field with an always-floating label in
 * normal font, a 40px Use default text button disabled at the default, and a
 * fixed 16px supporting line spanning both columns.
 *
 * When the user types invalid text, `value` becomes `null` while `rawText`
 * keeps the typed characters and `hasProblem` is `true`. Call {@link set} to
 * reset an invalid field back to `null`.
 */
@Component({
  selector: 'app-config-limit-field',
  templateUrl: './limit_field.ng.html',
  styleUrl: './limit_field.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatFormFieldModule, MatInputModule],
  host: {'[class.clf-compact]': 'compact()'},
})
export class ConfigLimitFieldComponent {
  /** Which reboot limit this field edits. */
  readonly kind = input.required<RebootLimitKind>();
  /**
   * Current numeric value, cleared to `null` when user input is empty or
   * invalid. Programmatic bindings, {@link set}, and tightened bounds do not
   * clear `value` to `null`, so callers should read {@link parsedValue} and
   * gate submission on {@link hasProblem}.
   */
  readonly value = model<number | null>(null);
  /**
   * Supporting text shown when empty. When non-empty, an empty field is valid
   * and shows the "Keep current" placeholder (for batch wizards). Both a valid
   * empty field and invalid input emit `null` to {@link value}, so callers
   * must gate submission on {@link hasProblem}.
   */
  readonly emptyText = input('');
  /** Optional override for the value applied by Use default. */
  readonly defaultValue = input<number | undefined>(undefined);
  /** Minimum accepted whole number. */
  readonly minValue = input(0);
  /** Maximum accepted whole number. */
  readonly maxValue = input(MAX_REBOOT_LIMIT);
  /** Caps the field column at 320px for single-target dialogs. */
  readonly compact = input(false);
  /** Optional explicit ID for the underlying input element. */
  readonly inputId = input('');

  private readonly generatedId = inject(_IdGenerator).getId(
    'config-limit-field-',
  );
  private readonly limitInput =
    viewChild.required<ElementRef<HTMLInputElement>>('limitInput');
  private readonly matInput = viewChild.required(MatInput);

  /** Raw text shown in the input, preserving grouping and invalid drafts. */
  readonly rawText = linkedSignal<number | null, string>({
    source: this.value,
    computation: (next, previous) => {
      if (previous !== undefined) {
        const bounds = untracked(() => ({
          minValue: this.minValue(),
          maxValue: this.maxValue(),
        }));
        const parsed = parseRebootLimit(previous.value, bounds);
        if (parsed.kind === 'valid' && parsed.value === next) {
          return previous.value;
        }
        if (parsed.kind !== 'valid' && next === null) {
          return previous.value;
        }
      }
      return next === null ? '' : String(next);
    },
  });

  private readonly parsed = computed(() =>
    parseRebootLimit(this.rawText(), {
      minValue: this.minValue(),
      maxValue: this.maxValue(),
    }),
  );

  /** Parsed numeric value, or `null` when empty or invalid. */
  readonly parsedValue = computed<number | null>(() => {
    const result = this.parsed();
    return result.kind === 'valid' ? result.value : null;
  });

  /** Validation error message, or empty string when valid. */
  readonly problem = computed(() => {
    const result = this.parsed();
    switch (result.kind) {
      case 'empty':
        return this.emptyText() ? '' : 'Enter a number, or use the default.';
      case 'overflow':
        return `Enter a number up to ${formatCount(this.maxValue())}.`;
      case 'invalid':
        return (
          'Enter a whole number, ' +
          `${formatCount(Math.max(0, this.minValue()))} or higher.`
        );
      case 'valid':
        return '';
      default: {
        const exhaustive: never = result;
        return exhaustive;
      }
    }
  });

  /** Whether the field currently has a validation error. */
  readonly hasProblem = computed(() => this.problem() !== '');

  protected readonly resolvedId = computed(
    () => this.inputId() || this.generatedId,
  );
  protected readonly supportId = computed(() => `${this.resolvedId()}-support`);
  protected readonly spec = computed(() =>
    this.kind() === 'fails' ? REBOOT_LIMITS.fails : REBOOT_LIMITS.tests,
  );
  protected readonly fieldLabel = computed(
    () => `${this.spec().label} (${this.spec().name})`,
  );
  protected readonly placeholder = computed(() =>
    this.emptyText() ? 'Keep current' : '',
  );
  protected readonly resolvedDefault = computed(
    () => this.defaultValue() ?? this.spec().defaultValue,
  );
  protected readonly isAtDefault = computed(
    () => this.parsedValue() === this.resolvedDefault(),
  );

  protected readonly supportText = computed(() => {
    const err = this.problem();
    if (err) return err;
    const result = this.parsed();
    if (result.kind === 'empty') return this.emptyText();
    return result.kind === 'valid'
      ? this.spec().describe(result.value, this.resolvedDefault())
      : '';
  });

  constructor() {
    effect(() => {
      const input = this.matInput();
      const invalid = this.hasProblem();
      if (input.errorState !== invalid) {
        input.errorState = invalid;
        input.stateChanges.next();
      }
    });
  }

  /** Sets the field to `next` (or clears it when `null`), dropping drafts. */
  set(next: number | null): void {
    const text = next === null ? '' : String(next);
    this.value.set(next);
    this.rawText.set(text);
    const input = this.limitInput().nativeElement;
    if (input.value !== text) input.value = text;
  }

  /** Moves focus to the numeric input. */
  focus(): void {
    this.limitInput().nativeElement.focus();
  }

  protected onInput(raw: string): void {
    this.rawText.set(raw);
    const result = parseRebootLimit(raw, {
      minValue: this.minValue(),
      maxValue: this.maxValue(),
    });
    this.value.set(result.kind === 'valid' ? result.value : null);
  }

  protected useDefault(): void {
    this.set(this.resolvedDefault());
    this.focus();
  }
}
