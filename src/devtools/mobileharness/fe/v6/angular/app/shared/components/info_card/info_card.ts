import {CdkTrapFocus} from '@angular/cdk/a11y';
import {DOCUMENT} from '@angular/common';
import {
  afterRenderEffect,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  input,
  model,
  signal,
  viewChild,
} from '@angular/core';
import {MatIconButton} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';
import {MatTooltipModule} from '@angular/material/tooltip';

/**
 * Component for displaying a collapsible panel with a title and content.
 * Supports an optional in-place maximized view (`maximizable`) that expands the
 * existing card to fill the detail workspace without moving or cloning DOM, so
 * table selection, expanded rows, sort, filters, and column state carry over.
 * The workspace insets and the page scroll lock come from the app shell's
 * styles (`app.scss`), so the component never measures or styles its
 * ancestors. A maximized card always shows its content without changing
 * `expanded`, so Restore returns a collapsed card to its collapsed state. While
 * maximized, the card keeps Tab focus inside it (`cdkTrapFocus`) and restores
 * on Escape.
 */
@Component({
  selector: 'app-info-card',
  standalone: true,
  templateUrl: './info_card.ng.html',
  styleUrl: './info_card.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CdkTrapFocus, MatIconButton, MatIconModule, MatTooltipModule],
  host: {
    'class': 'info-card',
    '[class.is-maximized]': 'isMaximized()',
    '[style.min-height.px]': 'isMaximized() ? restingHeightPx() : null',
  },
})
export class InfoCard {
  private readonly elementRef = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);

  readonly expanded = model(true);
  readonly cardTitle = input('');
  readonly icon = input('');
  readonly collapsible = input(true);

  /** Whether the card header shows a Maximize / Restore icon button. */
  readonly maximizable = input(false);

  /**
   * Whether the card is maximized for the current page view. Kept strictly in
   * memory (never persisted in storage). Setting it programmatically applies
   * the same layout as the header button.
   */
  readonly maximized = model(false);

  /** Accessible label and tooltip for the Maximize button while at rest. */
  readonly maximizeLabel = input('Maximize table');

  /** Accessible label and tooltip for the Restore button while maximized. */
  readonly restoreLabel = input('Restore table');

  /** Whether the card is actively rendered in the maximized state. */
  readonly isMaximized = computed(() => this.maximizable() && this.maximized());

  /**
   * The card's latest height in the page flow, recorded while it is at rest. A
   * maximized card keeps it as its `min-height`, so the page behind it does not
   * shift.
   */
  protected readonly restingHeightPx = signal<number | null>(null);

  protected readonly maximizeActionLabel = computed(() =>
    this.isMaximized() ? this.restoreLabel() : this.maximizeLabel(),
  );

  private readonly maximizeButton = viewChild('maximizeButton', {
    read: ElementRef<HTMLButtonElement>,
  });

  constructor() {
    // While the card is at rest, records its height in the page flow.
    afterRenderEffect((onCleanup) => {
      if (!this.maximizable() || this.isMaximized()) {
        return;
      }
      const observer = new ResizeObserver(([entry]) => {
        this.restingHeightPx.set(entry.contentRect.height);
      });
      observer.observe(this.elementRef.nativeElement);
      onCleanup(() => {
        observer.disconnect();
      });
    });

    // Keyboard users start inside a maximized card even when focus was
    // elsewhere, such as after a programmatic `[(maximized)]` change or a
    // click in a browser that does not focus clicked buttons.
    afterRenderEffect(() => {
      if (
        this.isMaximized() &&
        !this.elementRef.nativeElement.contains(this.document.activeElement)
      ) {
        this.maximizeButton()?.nativeElement.focus();
      }
    });
  }

  /** Toggles collapsed state when the card is collapsible and not maximized. */
  toggle(): void {
    if (!this.collapsible() || this.isMaximized()) {
      return;
    }
    this.expanded.update((exp) => !exp);
  }

  /** Toggles the in-place maximized state from the card header button. */
  protected toggleMaximized(event: MouseEvent): void {
    event.stopPropagation();
    this.maximized.update((maximized) => !maximized);
  }

  /**
   * Restores a maximized card on Escape pressed inside it. Escape that a
   * control already handled (`preventDefault()`) or that belongs to the open
   * popup of the focused control (such as an open `mat-select`, whose panel
   * closes on the same keypress) is left alone. Menus, dialogs, and the
   * navigation drawer take focus, so their Escape never reaches the card.
   */
  protected onEscape(event: Event): void {
    const target = event.target;
    if (
      !this.isMaximized() ||
      event.defaultPrevented ||
      (target instanceof Element &&
        target.matches('[aria-haspopup][aria-expanded="true"]'))
    ) {
      return;
    }
    event.preventDefault();
    this.maximized.set(false);
    this.maximizeButton()?.nativeElement.focus();
  }
}
