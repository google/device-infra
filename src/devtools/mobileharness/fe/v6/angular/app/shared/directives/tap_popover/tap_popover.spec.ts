import {OverlayContainer} from '@angular/cdk/overlay';
import {Component, provideZonelessChangeDetection, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {TapPopover} from './tap_popover';

@Component({
  imports: [TapPopover],
  styles: `
    /*
     * Pinned to the top of the viewport, so that the room around the trigger
     * does not depend on what other tests leave in the document.
     */
    :host {
      position: fixed;
      top: 0;
      left: 0;
      right: 0;
    }
    .trigger {
      display: inline-block;
      width: 100px;
      height: 20px;
    }
    .panel {
      width: 200px;
      height: 40px;
    }
  `,
  template: `
    <span
      class="trigger"
      [appTapPopover]="panelTpl"
      [popoverPreferredPosition]="preferredPosition()"
      [style.margin-left.px]="triggerOffset()"
    >
      Nov 24, 2026
    </span>
    <ng-template #panelTpl>
      <div class="panel">
        <button type="button" class="inside">Copy</button>
      </div>
    </ng-template>
    <button type="button" class="outside">Outside</button>
  `,
})
class TestHost {
  readonly preferredPosition = signal<'right' | 'below-end'>('right');
  readonly triggerOffset = signal(0);
}

describe('TapPopover', () => {
  let fixture: ComponentFixture<TestHost>;
  let root: HTMLElement;
  let trigger: HTMLElement;
  let overlayContainer: OverlayContainer;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideZonelessChangeDetection()],
    });
    fixture = TestBed.createComponent(TestHost);
    overlayContainer = TestBed.inject(OverlayContainer);
    root = fixture.nativeElement;
    document.body.appendChild(root);
    fixture.detectChanges();
    trigger = root.querySelector<HTMLElement>('.trigger')!;
  });

  afterEach(() => {
    fixture.destroy();
    root.remove();
  });

  function getPanel(): HTMLElement | null {
    return overlayContainer.getContainerElement().querySelector('.panel');
  }

  function getPopoverPanel(): HTMLElement {
    return overlayContainer
      .getContainerElement()
      .querySelector<HTMLElement>('.tap-popover-panel')!;
  }

  function click(el: HTMLElement) {
    el.click();
    fixture.detectChanges();
  }

  it('opens the overlay panel on click and closes it on a second click', () => {
    expect(trigger.getAttribute('role')).toBe('button');
    expect(trigger.getAttribute('tabindex')).toBe('0');
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();

    click(trigger);
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();

    click(trigger);
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();
  });

  it('opens again on a third click after the second click closed it', () => {
    click(trigger);
    click(trigger);
    expect(getPanel()).toBeNull();

    click(trigger);

    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('toggles the panel with Enter and Space keys', () => {
    trigger.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
    );
    fixture.detectChanges();
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();

    trigger.dispatchEvent(
      new KeyboardEvent('keydown', {key: ' ', bubbles: true}),
    );
    fixture.detectChanges();
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();
  });

  it('closes a keyboard-pinned panel on desktop mouse click', () => {
    trigger.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
    );
    fixture.detectChanges();
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();

    trigger.dispatchEvent(
      new PointerEvent('pointerdown', {pointerType: 'mouse'}),
    );
    click(trigger);
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();
  });

  it('stays open when clicking inside the overlay panel', () => {
    click(trigger);
    const inside = overlayContainer
      .getContainerElement()
      .querySelector<HTMLElement>('.inside')!;

    click(inside);

    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('closes when clicking outside the trigger and panel', () => {
    click(trigger);
    const outside = root.querySelector<HTMLElement>('.outside')!;

    click(outside);

    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();
  });

  it('closes on Escape and can reopen afterwards', () => {
    click(trigger);

    document.body.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', keyCode: 27, bubbles: true}),
    );
    fixture.detectChanges();

    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();

    click(trigger);
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('closes when focus moves outside the host and panel', () => {
    click(trigger);
    const outside = root.querySelector<HTMLElement>('.outside')!;

    trigger.dispatchEvent(new FocusEvent('focusout', {relatedTarget: outside}));
    fixture.detectChanges();

    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();
  });

  it('stays open when focus moves into the overlay panel', () => {
    click(trigger);
    const inside = overlayContainer
      .getContainerElement()
      .querySelector<HTMLElement>('.inside')!;

    trigger.dispatchEvent(new FocusEvent('focusout', {relatedTarget: inside}));
    fixture.detectChanges();

    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('opens on mouse hover and stays open when pointer enters the panel', () => {
    jasmine.clock().install();
    try {
      trigger.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      fixture.detectChanges();
      expect(getPanel()).not.toBeNull();

      const popoverPanel = getPopoverPanel();
      trigger.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'mouse'}),
      );
      popoverPanel.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();
      expect(getPanel()).not.toBeNull();

      popoverPanel.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'mouse'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();
      expect(getPanel()).toBeNull();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('does not pin on desktop mouse click and closes when mouse leaves', () => {
    jasmine.clock().install();
    try {
      trigger.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      fixture.detectChanges();
      expect(getPanel()).not.toBeNull();

      trigger.dispatchEvent(
        new PointerEvent('pointerdown', {pointerType: 'mouse'}),
      );
      click(trigger);
      expect(getPanel()).not.toBeNull();

      trigger.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'mouse'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();
      expect(getPanel()).toBeNull();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('ignores hover events from touch pointers', () => {
    trigger.dispatchEvent(
      new PointerEvent('pointerenter', {pointerType: 'touch'}),
    );
    fixture.detectChanges();

    expect(getPanel()).toBeNull();
  });

  it('keeps the panel within the viewport when the trigger is near the right edge', () => {
    const viewportWidth = document.documentElement.clientWidth;
    fixture.componentInstance.triggerOffset.set(
      Math.max(0, viewportWidth - 110),
    );
    fixture.detectChanges();

    click(trigger);

    const panelRect = getPanel()!.getBoundingClientRect();
    expect(panelRect.right).toBeLessThanOrEqual(viewportWidth);
    expect(panelRect.left).toBeGreaterThanOrEqual(0);
  });

  it('positions the panel below and end-aligned when preferredPosition is below-end', () => {
    fixture.componentInstance.preferredPosition.set('below-end');
    fixture.componentInstance.triggerOffset.set(200);
    fixture.detectChanges();

    click(trigger);

    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    const triggerRect = trigger.getBoundingClientRect();
    const panelRect = getPanel()!.getBoundingClientRect();
    expect(panelRect.top).toBeGreaterThanOrEqual(triggerRect.bottom);
    expect(panelRect.right).toBeCloseTo(triggerRect.right, 0);
  });

  it('disposes the overlay when the host is destroyed', () => {
    click(trigger);
    expect(getPanel()).not.toBeNull();

    fixture.destroy();
    expect(getPanel()).toBeNull();
  });

  it('resets last pointer type on pointercancel so a subsequent click toggles open', () => {
    trigger.dispatchEvent(
      new PointerEvent('pointerdown', {pointerType: 'mouse'}),
    );
    trigger.dispatchEvent(
      new PointerEvent('pointercancel', {pointerType: 'mouse'}),
    );
    click(trigger);

    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('pins an already hover-opened panel when activated with Enter', () => {
    jasmine.clock().install();
    try {
      trigger.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      fixture.detectChanges();
      expect(getPanel()).not.toBeNull();

      trigger.dispatchEvent(
        new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
      );
      fixture.detectChanges();
      expect(trigger.getAttribute('aria-expanded')).toBe('true');
      expect(getPanel()).not.toBeNull();

      trigger.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'mouse'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();
      expect(trigger.getAttribute('aria-expanded')).toBe('true');
      expect(getPanel()).not.toBeNull();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('handles focusout from the overlay panel when moving to the trigger or outside', () => {
    click(trigger);
    const popoverPanel = getPopoverPanel();
    const outside = root.querySelector<HTMLElement>('.outside')!;

    popoverPanel.dispatchEvent(
      new FocusEvent('focusout', {relatedTarget: trigger}),
    );
    fixture.detectChanges();
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();

    popoverPanel.dispatchEvent(
      new FocusEvent('focusout', {relatedTarget: outside}),
    );
    fixture.detectChanges();
    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();
  });

  it('ignores focus leaving the pane of a popover that was already closed', () => {
    click(trigger);
    const closedPanel = getPopoverPanel();
    click(trigger);
    click(trigger);
    const outside = root.querySelector<HTMLElement>('.outside')!;

    closedPanel.dispatchEvent(
      new FocusEvent('focusout', {relatedTarget: outside}),
    );
    fixture.detectChanges();

    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('clears mouse pointer type after click so a subsequent synthetic click opens the panel', () => {
    trigger.dispatchEvent(
      new PointerEvent('pointerdown', {pointerType: 'mouse'}),
    );
    click(trigger);
    expect(getPanel()).toBeNull();

    click(trigger);
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('resets pointer state on close even when no overlay is open', () => {
    const outside = root.querySelector<HTMLElement>('.outside')!;
    trigger.dispatchEvent(
      new PointerEvent('pointerdown', {pointerType: 'mouse'}),
    );
    trigger.dispatchEvent(new FocusEvent('focusout', {relatedTarget: outside}));

    click(trigger);
    expect(trigger.getAttribute('aria-expanded')).toBe('true');
    expect(getPanel()).not.toBeNull();
  });

  it('clears any pending hover-close timer when the host is destroyed', () => {
    const clearTimeoutSpy = spyOn(window, 'clearTimeout').and.callThrough();
    trigger.dispatchEvent(
      new PointerEvent('pointerenter', {pointerType: 'mouse'}),
    );
    fixture.detectChanges();
    trigger.dispatchEvent(
      new PointerEvent('pointerleave', {pointerType: 'mouse'}),
    );
    clearTimeoutSpy.calls.reset();

    fixture.destroy();
    expect(clearTimeoutSpy).toHaveBeenCalled();
  });

  it('prevents the default action of Enter and Space on the trigger', () => {
    const enter = new KeyboardEvent('keydown', {
      key: 'Enter',
      bubbles: true,
      cancelable: true,
    });
    const space = new KeyboardEvent('keydown', {
      key: ' ',
      bubbles: true,
      cancelable: true,
    });

    trigger.dispatchEvent(enter);
    trigger.dispatchEvent(space);

    expect(enter.defaultPrevented).toBeTrue();
    expect(space.defaultPrevented).toBeTrue();
  });

  it('lets the panel take focus, so that clicking its text keeps focus in the popover', () => {
    click(trigger);
    const popoverPanel = getPopoverPanel();

    popoverPanel.focus();

    expect(document.activeElement).toBe(popoverPanel);
  });

  it('stays closed when focus leaves the trigger after the popover closed', () => {
    click(trigger);
    document.body.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', keyCode: 27, bubbles: true}),
    );
    fixture.detectChanges();
    expect(getPanel()).toBeNull();
    const outside = root.querySelector<HTMLElement>('.outside')!;

    // Fails with an uncaught error if the component still reads the detached
    // overlay.
    trigger.dispatchEvent(new FocusEvent('focusout', {relatedTarget: outside}));
    fixture.detectChanges();

    expect(trigger.getAttribute('aria-expanded')).toBe('false');
    expect(getPanel()).toBeNull();
  });

  it('keeps a pinned panel pinned when the mouse passes over the trigger', () => {
    jasmine.clock().install();
    try {
      trigger.dispatchEvent(
        new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
      );
      fixture.detectChanges();

      trigger.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      trigger.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'mouse'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();

      expect(trigger.getAttribute('aria-expanded')).toBe('true');
      expect(getPanel()).not.toBeNull();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('stays open when the mouse comes back to the trigger before the close delay', () => {
    jasmine.clock().install();
    try {
      trigger.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      fixture.detectChanges();
      trigger.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'mouse'}),
      );
      jasmine.clock().tick(50);

      trigger.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();

      expect(trigger.getAttribute('aria-expanded')).toBe('true');
      expect(getPanel()).not.toBeNull();
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('keeps a hover-opened panel open when a touch pointer leaves the trigger or the panel', () => {
    jasmine.clock().install();
    try {
      trigger.dispatchEvent(
        new PointerEvent('pointerenter', {pointerType: 'mouse'}),
      );
      fixture.detectChanges();
      const popoverPanel = getPopoverPanel();

      trigger.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'touch'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();
      expect(getPanel()).not.toBeNull();

      popoverPanel.dispatchEvent(
        new PointerEvent('pointerleave', {pointerType: 'touch'}),
      );
      jasmine.clock().tick(200);
      fixture.detectChanges();
      expect(getPanel()).not.toBeNull();
    } finally {
      jasmine.clock().uninstall();
    }
  });
});
