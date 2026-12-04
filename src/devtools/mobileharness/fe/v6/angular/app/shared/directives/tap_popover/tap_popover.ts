import {
  CdkConnectedOverlay,
  CdkOverlayOrigin,
  ConnectedPosition,
} from '@angular/cdk/overlay';
import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  input,
  signal,
  TemplateRef,
  viewChild,
} from '@angular/core';

/** Delay before closing a hover-opened popover so the pointer can cross the gap. */
const HOVER_CLOSE_DELAY_MS = 120;

/** Space kept between the overlay panel and the viewport edges. */
const VIEWPORT_MARGIN_PX = 8;

/** Gap between the trigger and the connected overlay panel. */
const OVERLAY_OFFSET_PX = 8;

const RIGHT_PREFERRED_POSITIONS: ConnectedPosition[] = [
  {
    originX: 'end',
    originY: 'center',
    overlayX: 'start',
    overlayY: 'center',
    offsetX: OVERLAY_OFFSET_PX,
  },
  {
    originX: 'start',
    originY: 'bottom',
    overlayX: 'start',
    overlayY: 'top',
    offsetY: OVERLAY_OFFSET_PX,
  },
  {
    originX: 'start',
    originY: 'top',
    overlayX: 'start',
    overlayY: 'bottom',
    offsetY: -OVERLAY_OFFSET_PX,
  },
  {
    originX: 'start',
    originY: 'center',
    overlayX: 'end',
    overlayY: 'center',
    offsetX: -OVERLAY_OFFSET_PX,
  },
];

const BELOW_END_PREFERRED_POSITIONS: ConnectedPosition[] = [
  {
    originX: 'end',
    originY: 'bottom',
    overlayX: 'end',
    overlayY: 'top',
    offsetY: OVERLAY_OFFSET_PX,
  },
  {
    originX: 'start',
    originY: 'bottom',
    overlayX: 'start',
    overlayY: 'top',
    offsetY: OVERLAY_OFFSET_PX,
  },
  {
    originX: 'end',
    originY: 'top',
    overlayX: 'end',
    overlayY: 'bottom',
    offsetY: -OVERLAY_OFFSET_PX,
  },
  {
    originX: 'start',
    originY: 'top',
    overlayX: 'start',
    overlayY: 'bottom',
    offsetY: -OVERLAY_OFFSET_PX,
  },
];

/**
 * Displays a template-backed popover anchored to its host using
 * `@angular/cdk/overlay` (`CdkOverlayOrigin` + `CdkConnectedOverlay`).
 *
 * On desktop mouse pointers, behaves like a tooltip: hovering the trigger opens
 * the panel, moving the pointer into the panel keeps it open, leaving closes it
 * after a short hover-intent delay, and mouse clicks do not pin it open. On
 * touch pointers and keyboard (`Enter` / `Space`), activation toggles the panel
 * open until tapped again, tapped outside, dismissed with `Escape`, or focus
 * leaves.
 */
@Component({
  selector: '[appTapPopover]',
  changeDetection: ChangeDetectionStrategy.OnPush,
  hostDirectives: [CdkOverlayOrigin],
  imports: [CdkConnectedOverlay, NgTemplateOutlet],
  styles: `
    .tap-popover-panel {
      outline: none;
    }
  `,
  template: `
    <ng-content />
    <ng-template
      cdkConnectedOverlay
      [cdkConnectedOverlayOrigin]="origin"
      [cdkConnectedOverlayOpen]="isOpen()"
      [cdkConnectedOverlayPositions]="positions()"
      [cdkConnectedOverlayViewportMargin]="viewportMargin"
      [cdkConnectedOverlayPush]="true"
      [cdkConnectedOverlayLockPosition]="false"
      cdkConnectedOverlayPanelClass="tap-popover-overlay-pane"
      (overlayOutsideClick)="close()"
      (detach)="close()"
    >
      <div
        #panel
        class="tap-popover-panel"
        tabindex="-1"
        (pointerenter)="onPanelPointerEnter()"
        (pointerleave)="onPanelPointerLeave($event)"
        (focusout)="onFocusOut($event)"
      >
        <ng-container [ngTemplateOutlet]="popoverTemplate()" />
      </div>
    </ng-template>
  `,
  host: {
    'role': 'button',
    'tabindex': '0',
    '[attr.aria-expanded]': 'isOpen()',
    '(pointerdown)': 'onHostPointerDown($event)',
    '(pointercancel)': 'onHostPointerCancel()',
    '(click)': 'onHostClick()',
    '(keydown.enter)': 'onHostKeydown($event)',
    '(keydown.space)': 'onHostKeydown($event)',
    '(pointerenter)': 'onHostPointerEnter($event)',
    '(pointerleave)': 'onHostPointerLeave($event)',
    '(focusout)': 'onFocusOut($event)',
  },
})
export class TapPopover {
  /** Template rendered inside the CDK overlay when the popover is open. */
  readonly popoverTemplate = input.required<TemplateRef<unknown>>({
    alias: 'appTapPopover',
  });

  /** Preferred placement relative to the trigger before CDK fallback flips. */
  readonly preferredPosition = input<'right' | 'below-end'>('right', {
    alias: 'popoverPreferredPosition',
  });

  protected readonly origin = inject(CdkOverlayOrigin);
  protected readonly viewportMargin = VIEWPORT_MARGIN_PX;

  /** Whether the popover overlay is currently open. */
  protected readonly isOpen = signal(false);

  protected readonly positions = computed(() =>
    this.preferredPosition() === 'below-end'
      ? BELOW_END_PREFERRED_POSITIONS
      : RIGHT_PREFERRED_POSITIONS,
  );

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly panel = viewChild<ElementRef<HTMLElement>>('panel');
  private readonly destroyRef = inject(DestroyRef);

  private hoverCloseTimer?: ReturnType<typeof setTimeout>;
  private lastPointerType: string | null = null;
  private pinned = false;

  constructor() {
    this.destroyRef.onDestroy(() => {
      clearTimeout(this.hoverCloseTimer);
    });
  }

  protected onHostPointerDown(event: PointerEvent): void {
    this.lastPointerType = event.pointerType;
  }

  protected onHostPointerCancel(): void {
    this.lastPointerType = null;
  }

  protected onHostClick(): void {
    const pointerType = this.lastPointerType;
    this.lastPointerType = null;
    // Desktop mouse behaves strictly like a tooltip: clicks do not pin it open,
    // though clicking a keyboard-pinned popover still dismisses it.
    if (pointerType === 'mouse') {
      if (this.pinned) {
        this.close();
      }
      return;
    }
    this.togglePinned();
  }

  protected onHostKeydown(event: Event): void {
    event.preventDefault();
    this.togglePinned();
  }

  protected onHostPointerEnter(event: PointerEvent): void {
    if (event.pointerType === 'touch') return;
    clearTimeout(this.hoverCloseTimer);
    if (!this.isOpen()) {
      this.open(/* pinned= */ false);
    }
  }

  protected onHostPointerLeave(event: PointerEvent): void {
    if (event.pointerType === 'touch') return;
    this.scheduleHoverClose();
  }

  protected onPanelPointerEnter(): void {
    clearTimeout(this.hoverCloseTimer);
  }

  protected onPanelPointerLeave(event: PointerEvent): void {
    if (event.pointerType === 'touch') return;
    this.scheduleHoverClose();
  }

  protected onFocusOut(event: FocusEvent): void {
    const nextTarget = event.relatedTarget;
    if (
      nextTarget instanceof Node &&
      (this.host.nativeElement.contains(nextTarget) ||
        this.panel()?.nativeElement.contains(nextTarget))
    ) {
      return;
    }
    this.close();
  }

  protected close(): void {
    clearTimeout(this.hoverCloseTimer);
    this.pinned = false;
    this.lastPointerType = null;
    this.isOpen.set(false);
  }

  private togglePinned(): void {
    if (this.pinned) {
      this.close();
    } else {
      this.open(/* pinned= */ true);
    }
  }

  private open(pinned: boolean): void {
    this.pinned = pinned;
    this.isOpen.set(true);
  }

  /**
   * Closes the popover shortly after the pointer left it, unless the pointer
   * comes back first. A pinned popover stays open.
   */
  private scheduleHoverClose(): void {
    this.hoverCloseTimer = setTimeout(() => {
      if (!this.pinned) {
        this.close();
      }
    }, HOVER_CLOSE_DELAY_MS);
  }
}
