/**
 * @fileoverview The values of a list before and after a change, as chips.
 */

import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  linkedSignal,
} from '@angular/core';
import {MatChipsModule} from '@angular/material/chips';

import {formatCount, formatCountedNoun} from '../config_format_utils';

const KEPT_SUMMARY_THRESHOLD = 3;
const TOOLTIP_LENGTH_THRESHOLD = 40;

type ChipKind = 'kept' | 'removed' | 'added';

interface ChipItem {
  readonly value: string;
  readonly title: string | null;
}

interface ChipGroupView {
  readonly items: readonly ChipItem[];
  readonly moreLabel: string;
  readonly moreAriaLabel: string;
}

/**
 * Chips for what a change does to a list of values: values that
 * stay are neutral, removed values are struck through, added values carry a
 * plus sign.
 */
@Component({
  selector: 'app-diff-chips',
  templateUrl: './diff_chips.ng.html',
  styleUrl: './diff_chips.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatChipsModule],
  host: {'[class.dc-clamp]': 'clampLines()'},
})
export class DiffChipsComponent {
  /** Values that the change keeps. */
  readonly kept = input<readonly string[]>([]);
  /** Values that the change removes. */
  readonly removed = input<readonly string[]>([]);
  /** Values that the change adds. */
  readonly added = input<readonly string[]>([]);
  /**
   * Optional cap per chip kind before showing `+N more` (applied when a list
   * exceeds `maxPerKind + 1`). `null` renders every chip.
   */
  readonly maxPerKind = input<number | null>(null);
  /**
   * Whether to clamp long chip values to two lines with a baseline-aligned
   * sign and show the full value as the tooltip past 40 characters.
   */
  readonly clampLines = input(false);
  /**
   * Optional singular noun (such as "owner"). When set and more than three
   * values stay, renders "N <word>s stay" instead of kept chips.
   */
  readonly keptWord = input('');
  /** Optional per-value tooltip overrides, checked before default titles. */
  readonly tooltips = input<ReadonlyMap<string, string> | null>(null);

  private readonly hostRef = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  private readonly resetSource = computed(() => ({
    kept: this.kept(),
    removed: this.removed(),
    added: this.added(),
    max: this.maxPerKind(),
  }));

  private readonly expandedKinds = linkedSignal<unknown, ReadonlySet<ChipKind>>({
    source: this.resetSource,
    computation: () => new Set<ChipKind>(),
  });

  protected readonly keptSummary = computed(() => {
    const word = this.keptWord();
    const count = this.kept().length;
    if (!word || count <= KEPT_SUMMARY_THRESHOLD) return '';
    return `${formatCountedNoun(count, word)} stay`;
  });

  protected readonly keptView = computed(() =>
    this.buildGroup(this.kept(), 'kept', null),
  );
  protected readonly removedView = computed(() =>
    this.buildGroup(this.removed(), 'removed', 'Removed'),
  );
  protected readonly addedView = computed(() =>
    this.buildGroup(this.added(), 'added', 'Added'),
  );

  protected expand(kind: ChipKind, firstRevealedIndex: number): void {
    this.expandedKinds.update((current) => {
      const next = new Set(current);
      next.add(kind);
      return next;
    });
    afterNextRender(
      () => {
        const chips = this.hostRef.nativeElement.querySelectorAll<HTMLElement>(
          `[data-dc-kind="${kind}"]`,
        );
        const first = chips[firstRevealedIndex];
        if (!first) return;
        first.tabIndex = -1;
        first.focus({preventScroll: true});
      },
      {injector: this.injector},
    );
  }

  private buildGroup(
    values: readonly string[],
    kind: ChipKind,
    defaultTitle: string | null,
  ): ChipGroupView {
    const max = this.maxPerKind();
    const clamp = this.clampLines();
    const tooltips = this.tooltips();
    const isCapped =
      max !== null &&
      values.length > max + 1 &&
      !this.expandedKinds().has(kind);
    const shown = isCapped ? values.slice(0, max) : values;
    const rest = isCapped ? values.length - max : 0;
    const restText = rest > 0 ? formatCount(rest) : '';
    return {
      items: shown.map((value) => ({
        value,
        title:
          tooltips?.get(value) ??
          (clamp
            ? value.length > TOOLTIP_LENGTH_THRESHOLD
              ? value
              : null
            : defaultTitle),
      })),
      moreLabel: rest > 0 ? `+${restText} more` : '',
      moreAriaLabel: rest > 0 ? `Show ${restText} more ${kind}` : '',
    };
  }
}
