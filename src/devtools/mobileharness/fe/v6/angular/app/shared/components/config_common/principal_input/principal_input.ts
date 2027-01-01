/**
 * @fileoverview Chip-based text input for 1P config principal names (owners,
 * executors, and host admins), with optional custom parsing and validation for
 * device ID lists.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  model,
  signal,
  viewChild,
  viewChildren,
} from '@angular/core';
import {
  MatAutocompleteModule,
  MatAutocompleteSelectedEvent,
  MatAutocompleteTrigger,
} from '@angular/material/autocomplete';
import {MatIconModule} from '@angular/material/icon';

import {formatCount} from '../config_format_utils';

import {
  dedupePrincipals,
  DEFAULT_MAX_PRINCIPALS,
  getPrincipalError,
  getPrincipalLabel,
  getRealPrincipals,
  isPlaceholderPrincipal,
  parsePrincipals,
  PrincipalRole,
  PrincipalSuggestion,
  PrincipalSupport,
} from './principal_input_utils';

const MAX_SUGGESTIONS = 6;
const TRAILING_DELIMITER_PATTERN = /[\s,;]$/;
const LINE_BREAK_PATTERN = /[\r\n]/;

interface ChipView {
  readonly raw: string;
  readonly label: string;
  readonly title: string | null;
  readonly removeAriaLabel: string;
}

/**
 * Renders removable name chips beside a single text input, an autocomplete
 * menu anchored to the chip box, a space-preserving Clear values button, and a
 * fixed-height supporting line that announces only errors.
 */
@Component({
  selector: 'app-config-principal-input',
  templateUrl: './principal_input.ng.html',
  styleUrl: './principal_input.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatAutocompleteModule, MatIconModule],
})
export class ConfigPrincipalInputComponent {
  /** Accessible label of the text input. */
  readonly label = input.required<string>();
  /** Committed chip values. */
  readonly values = model<readonly string[]>([]);
  /** Placeholder text shown inside the input. */
  readonly placeholder = input('');
  /** Role used by the default ConfigVerifier validator. */
  readonly role = input<PrincipalRole>('owner');
  /** Candidate names offered in the autocomplete menu (up to 6 shown). */
  readonly suggestions = input<readonly PrincipalSuggestion[]>([]);
  /** Supporting line shown when there is no commit or limit error. */
  readonly support = input<PrincipalSupport | null>(null);
  /** Optional extra check run on commit (for example, membership in Remove). */
  readonly check = input<((name: string) => string) | null>(null);
  /** Splits raw input text into candidate tokens. */
  readonly parse = input<(raw: string) => string[]>(parsePrincipals);
  /** Overrides the default ConfigVerifier validator when provided. */
  readonly validate = input<((name: string) => string) | null>(null);
  /**
   * Maximum allowed names including valid pending text; null removes the cap.
   * `ConfigVerifier.verifyPrincipals` enforces the 100-principal limit across
   * owners and executors combined (and host admins plus default executors on
   * hosts), so dual-field dialogs should pass a shared remaining budget.
   */
  readonly maxNames = input<number | null>(DEFAULT_MAX_PRINCIPALS);
  /** Prepends "N names." to non-error supporting text above this count. */
  readonly showCountAbove = input<number | null>(null);
  /** Caps the chip box at 196px and scrolls inside (for batch wizards). */
  readonly bounded = input(false);
  /**
   * Keeps default owner and executor placeholders when real names are entered
   * or added (for example, in batch Remove mode).
   */
  readonly keepPlaceholders = input(false);
  /** Optional explicit ID for the underlying input element. */
  readonly inputId = input('');

  /** Raw text currently in the input that has not become chips yet. */
  readonly pendingText = signal('');

  private readonly injector = inject(Injector);
  private readonly generatedId = inject(_IdGenerator).getId(
    'config-principal-input-',
  );
  private readonly textInput =
    viewChild.required<ElementRef<HTMLInputElement>>('textInput');
  private readonly chipRemoveButtons =
    viewChildren<ElementRef<HTMLButtonElement>>('chipRemove');
  private readonly autocompleteTrigger = viewChild(MatAutocompleteTrigger);

  private readonly commitError = signal('');

  private readonly pendingNames = computed(() =>
    this.parse()(this.pendingText()),
  );

  /** Committed chips plus valid uncommitted names, deduplicated. */
  readonly effectiveValues = computed<readonly string[]>(() => {
    const extra = this.pendingNames().filter(
      (name) => !this.validateName(name, true),
    );
    const hasRealExtra = extra.some((name) => !isPlaceholderPrincipal(name));
    const base =
      hasRealExtra && !this.keepPlaceholders()
        ? getRealPrincipals(this.values())
        : this.values();
    return dedupePrincipals([...base, ...extra]);
  });

  private readonly overLimitError = computed(() => {
    const max = this.maxNames();
    const count = this.effectiveValues().length;
    if (max === null || count <= max) return '';
    return `${formatCount(count)} names. The limit is ${formatCount(max)}.`;
  });

  /** Whether `effectiveValues` exceeds `maxNames`. */
  readonly isOverLimit = computed(() => this.overLimitError() !== '');

  /** Active validation error from commit, pending syntax, or `maxNames`. */
  readonly problem = computed(() => {
    const committed = this.commitError();
    if (committed) return committed;
    for (const name of this.pendingNames()) {
      const err = this.validateName(name, false);
      if (err) return err;
    }
    return this.overLimitError();
  });

  protected readonly resolvedId = computed(
    () => this.inputId() || this.generatedId,
  );
  protected readonly supportId = computed(() => `${this.resolvedId()}-support`);

  protected readonly chipViews = computed<readonly ChipView[]>(() =>
    this.values().map((raw) => {
      const label = getPrincipalLabel(raw);
      return {
        raw,
        label,
        title: isPlaceholderPrincipal(raw) ? raw : null,
        removeAriaLabel: `Remove ${label}`,
      };
    }),
  );

  protected readonly canClear = computed(() => this.values().length > 1);

  protected readonly filteredSuggestions = computed<
    readonly PrincipalSuggestion[]
  >(() => {
    const query = this.pendingText().trim().toLowerCase();
    const taken = new Set(this.values().map((value) => value.toLowerCase()));
    return this.suggestions()
      .filter(
        (item) =>
          !taken.has(item.name.toLowerCase()) &&
          (!query || item.name.toLowerCase().includes(query)),
      )
      .slice(0, MAX_SUGGESTIONS);
  });

  protected readonly resolvedSupport = computed<Required<PrincipalSupport>>(
    () => {
      const committed = this.commitError();
      if (committed) return {text: committed, tone: 'error'};
      const overLimit = this.overLimitError();
      if (overLimit) return {text: overLimit, tone: 'error'};
      const base = this.support();
      const tone = base?.tone ?? '';
      const text = base?.text ?? '';
      const threshold = this.showCountAbove();
      const count = this.effectiveValues().length;
      if (tone !== 'error' && threshold !== null && count > threshold) {
        const prefix = `${formatCount(count)} names.`;
        return {text: text ? `${prefix} ${text}` : prefix, tone};
      }
      return {text, tone};
    },
  );

  protected readonly isInvalid = computed(
    () => this.resolvedSupport().tone === 'error',
  );

  /** Keeps the input empty when an autocomplete option is selected. */
  protected readonly displayNoOption = (): string => '';

  /**
   * Turns pending text into chips, stopping at the first invalid name and
   * leaving it plus any remaining names in the input.
   */
  commit(): boolean {
    const names = this.pendingNames();
    let next = [...this.values()];
    let changed = false;

    for (let i = 0; i < names.length; i++) {
      const name = names[i];
      const err = this.validateName(name, true);
      if (err) {
        if (changed) this.values.set(next);
        this.commitError.set(err);
        this.setPendingText(names.slice(i).join(' '));
        return false;
      }
      if (!this.keepPlaceholders() && !isPlaceholderPrincipal(name)) {
        const real = getRealPrincipals(next);
        if (real.length !== next.length) {
          next = real;
          changed = true;
        }
      }
      if (!hasIgnoreCase(next, name)) {
        next.push(name);
        changed = true;
      }
    }

    if (changed) this.values.set(next);
    if (names.length > 0 || this.pendingText()) {
      this.commitError.set('');
      this.setPendingText('');
    }
    return true;
  }

  /**
   * Adds `name` as a chip, replacing placeholders when `name` is real unless
   * `keepPlaceholders` is true.
   */
  add(name: string): void {
    const current = this.values();
    if (!hasIgnoreCase(current, name)) {
      const base =
        this.keepPlaceholders() || isPlaceholderPrincipal(name)
          ? current
          : getRealPrincipals(current);
      this.values.set([...base, name]);
    }
    if (!this.pendingText()) this.commitError.set('');
  }

  /** Replaces all chips and clears pending text and commit errors. */
  setValues(values: readonly string[]): void {
    this.values.set([...values]);
    this.commitError.set('');
    this.setPendingText('');
  }

  /** Moves focus to the text input. */
  focus(): void {
    this.textInput().nativeElement.focus();
  }

  protected onBoxMouseDown(event: MouseEvent, box: HTMLElement): void {
    if (event.target === box) {
      event.preventDefault();
      this.focus();
    }
  }

  protected onInput(raw: string): void {
    this.commitError.set('');
    this.pendingText.set(raw);
    if (TRAILING_DELIMITER_PATTERN.test(raw) && raw.trim()) {
      this.commit();
    }
  }

  protected onPaste(event: ClipboardEvent, input: HTMLInputElement): void {
    const pasted = event.clipboardData?.getData('text/plain');
    if (!pasted || !LINE_BREAK_PATTERN.test(pasted)) return;
    // A single-line input strips line breaks, so parse multi-line pastes here.
    event.preventDefault();
    const start = input.selectionStart ?? input.value.length;
    const end = input.selectionEnd ?? start;
    this.setPendingText(
      input.value.slice(0, start) + pasted + input.value.slice(end),
    );
    this.commit();
  }

  protected onBlur(): void {
    this.commit();
    this.autocompleteTrigger()?.closePanel();
  }

  protected onKeydown(event: KeyboardEvent): void {
    if (event.isComposing) return;
    if (event.key === 'Enter') {
      const trigger = this.autocompleteTrigger();
      if (trigger?.panelOpen && trigger.activeOption) return;
      if (this.pendingText().trim()) event.preventDefault();
      this.commit();
      trigger?.closePanel();
      return;
    }
    if (
      event.key === 'Backspace' &&
      !this.pendingText() &&
      this.values().length > 0
    ) {
      this.values.update((current) => current.slice(0, -1));
    }
  }

  protected onOptionSelected(event: MatAutocompleteSelectedEvent): void {
    const name = String(event.option.value ?? '');
    event.option.deselect(false);
    const err = this.validateName(name, true);
    if (err) {
      this.setPendingText(name);
      this.commitError.set(err);
      return;
    }
    this.setPendingText('');
    this.add(name);
  }

  protected removeAt(index: number): void {
    const wasFocused =
      this.chipRemoveButtons()[index]?.nativeElement === document.activeElement;
    this.values.update((current) => current.filter((_, i) => i !== index));
    if (wasFocused) {
      afterNextRender(
        () => {
          const buttons = this.chipRemoveButtons();
          const target = buttons[index] ?? buttons[index - 1];
          if (target) {
            target.nativeElement.focus();
          } else {
            this.focus();
          }
        },
        {injector: this.injector},
      );
    }
  }

  protected clearAll(): void {
    this.setValues([]);
    this.focus();
  }

  private validateName(name: string, includeCheck: boolean): string {
    const custom = this.validate();
    const syntaxError = custom
      ? custom(name)
      : getPrincipalError(name, this.role());
    if (syntaxError || !includeCheck) return syntaxError;
    const extraCheck = this.check();
    return extraCheck ? extraCheck(name) : '';
  }

  private setPendingText(text: string): void {
    this.pendingText.set(text);
    const input = this.textInput().nativeElement;
    if (input.value !== text) input.value = text;
  }
}

function hasIgnoreCase(list: readonly string[], candidate: string): boolean {
  const target = candidate.toLowerCase();
  return list.some((item) => item.toLowerCase() === target);
}
