/**
 * @fileoverview Progressive disclosure controls for long lists in config
 * dialogs: shows more items on demand and collapses back to the first slice.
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
  model,
  viewChild,
} from '@angular/core';
import {MatButton, MatButtonModule} from '@angular/material/button';

import {formatCount} from '../config_format_utils';

/**
 * Returns the initial number of visible items for a list of length `count`.
 * A list only one item longer than `first` shows in full so the pager never
 * opens with "Show 1 more".
 */
export function initialPageCount(count: number, first: number): number {
  return count > first + 1 ? first : count;
}

/**
 * Renders "Show N more" and "Show fewer" buttons for a list managed by the
 * parent's `visibleCount` signal. Hidden when `count <= first + 1` and no items
 * remain hidden. Callers should reset `visibleCount` with
 * {@link initialPageCount} when `count` changes so `first + 1` items open
 * expanded.
 */
@Component({
  selector: 'app-config-list-pager',
  templateUrl: './list_pager.ng.html',
  styleUrl: './list_pager.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule],
  host: {'[hidden]': '!isPaged()'},
})
export class ConfigListPagerComponent {
  /** Total number of items in the list. */
  readonly count = input.required<number>();
  /** Number of items shown in the initial slice. */
  readonly first = input.required<number>();
  /** Maximum number of additional items revealed per click. */
  readonly step = input(50);
  /** Number of items currently visible in the parent list. */
  readonly visibleCount = model.required<number>();

  private readonly hostRef = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly moreButton = viewChild('moreButton', {read: MatButton});
  private readonly fewerButton = viewChild('fewerButton', {read: MatButton});

  protected readonly remaining = computed(() =>
    Math.max(0, this.count() - this.visibleCount()),
  );
  protected readonly isPaged = computed(
    () => this.count() > this.first() + 1 || this.remaining() > 0,
  );
  protected readonly moreLabel = computed(
    () => `Show ${formatCount(Math.min(this.remaining(), this.step()))} more`,
  );
  protected readonly canShowFewer = computed(
    () => this.visibleCount() > this.first(),
  );

  /** Reveals up to `step` additional items, focusing Fewer on the last page. */
  protected showMore(): void {
    this.visibleCount.set(
      Math.min(this.count(), this.visibleCount() + this.step()),
    );
    if (this.remaining() <= 0 && this.isPaged()) {
      afterNextRender(
        () => {
          this.fewerButton()?.focus(undefined, {preventScroll: true});
        },
        {injector: this.injector},
      );
    }
  }

  /** Collapses back to `first`, scrolls the bar into view, and focuses More. */
  protected showFewer(): void {
    this.visibleCount.set(Math.min(this.count(), this.first()));
    afterNextRender(
      () => {
        this.hostRef.nativeElement.scrollIntoView({block: 'nearest'});
        this.moreButton()?.focus(undefined, {preventScroll: true});
      },
      {injector: this.injector},
    );
  }
}
