import {HarnessLoader} from '@angular/cdk/testing';
import {TestbedHarnessEnvironment} from '@angular/cdk/testing/testbed';
import {Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatButtonHarness} from '@angular/material/button/testing';
import {MatSidenavModule} from '@angular/material/sidenav';
import {MatTooltip} from '@angular/material/tooltip';
import {By} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {InfoCard} from './info_card';

@Component({
  imports: [InfoCard],
  template: `
    <app-info-card cardTitle="Error Details">
      <span titleAction class="projected-title-action">Action</span>
    </app-info-card>
  `,
})
class TitleActionHost {}

@Component({
  imports: [InfoCard],
  template: `
    <div
      class="workspace-scroll"
      style="position: fixed; top: 64px; left: 256px; right: 24px; bottom: 16px; overflow-y: auto;"
    >
      <app-info-card
        cardTitle="Child Tests"
        [collapsible]="collapsible()"
        [(expanded)]="expanded"
        [maximizable]="maximizable()"
        [(maximized)]="maximized"
      >
        <button operations type="button" aria-label="Configure columns">
          Columns
        </button>
        <div class="table-body">
          <input type="text" aria-label="Filter tests" />
          <button type="button">Row action</button>
        </div>
      </app-info-card>
    </div>
  `,
})
class MaximizableHost {
  readonly collapsible = signal(true);
  readonly expanded = signal(true);
  readonly maximizable = signal(true);
  readonly maximized = signal(false);
}

/**
 * Mirrors the detail pages: the app shell declares the workspace insets on the
 * page's scroll container (`main` in `app.scss`), and the sheet is a
 * `detail-sheet` inline-size query container that clips horizontal overflow.
 */
@Component({
  imports: [InfoCard],
  template: `
    <div
      class="workspace-scroll"
      style="position: fixed; top: 64px; left: 256px; right: 0; bottom: 0; overflow-y: auto; --info-card-max-top: 64px;"
      [style.--info-card-max-left]="workspaceLeft()"
    >
      <div
        class="detail-sheet"
        style="container: detail-sheet / inline-size; overflow-x: clip; margin: 120px 0 0 160px;"
      >
        <app-info-card
          cardTitle="Child Tests"
          [maximizable]="true"
          [(maximized)]="maximized"
        >
          <div class="table-body">Rows</div>
        </app-info-card>
      </div>
    </div>
  `,
})
class DetailSheetHost {
  readonly maximized = signal(false);
  readonly workspaceLeft = signal('256px');
}

/** Mirrors the app shell below 768px, where the sidenav slides over the page. */
@Component({
  imports: [InfoCard, MatSidenavModule],
  template: `
    <mat-sidenav-container style="position: fixed; inset: 0;">
      <mat-sidenav mode="over" [opened]="navOpened()" style="width: 200px;">
        <a href="#nav">Navigation</a>
      </mat-sidenav>
      <mat-sidenav-content>
        <div class="workspace-scroll" style="height: 100%; overflow-y: auto;">
          <app-info-card
            cardTitle="Child Tests"
            [maximizable]="true"
            [(maximized)]="maximized"
          >
            <div class="table-body">Rows</div>
          </app-info-card>
        </div>
      </mat-sidenav-content>
    </mat-sidenav-container>
  `,
})
class OverlaySidenavHost {
  readonly navOpened = signal(false);
  readonly maximized = signal(false);
}

/** Every `FakeResizeObserver` created since the current spec started. */
const fakeResizeObservers: FakeResizeObserver[] = [];

/**
 * Stands in for `ResizeObserver` so that specs decide when size observations
 * arrive; browsers only deliver them on their next rendering step.
 */
class FakeResizeObserver {
  readonly targets = new Set<Element>();

  constructor(private readonly callback: ResizeObserverCallback) {
    fakeResizeObservers.push(this);
  }

  observe(target: Element): void {
    this.targets.add(target);
  }

  unobserve(target: Element): void {
    this.targets.delete(target);
  }

  disconnect(): void {
    this.targets.clear();
  }

  /** Reports the current size of every observed element. */
  deliver(): void {
    if (this.targets.size === 0) {
      return;
    }
    const entries = Array.from(
      this.targets,
      (target) =>
        ({
          target,
          contentRect: target.getBoundingClientRect(),
        }) as unknown as ResizeObserverEntry,
    );
    this.callback(entries, this as unknown as ResizeObserver);
  }
}

/** Delivers size observations the way the browser's next rendering step does. */
function deliverResizeObservations(): void {
  for (const observer of fakeResizeObservers) {
    observer.deliver();
  }
}

describe('InfoCard Component', () => {
  let component: InfoCard;
  let fixture: ComponentFixture<InfoCard>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [InfoCard],
      // Noop animations make the test faster and more stable.
      providers: [provideNoopAnimations(), provideRouter([])],
    }).compileComponents();

    fixture = TestBed.createComponent(InfoCard);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should be created', () => {
    expect(component).toBeTruthy();
  });

  it('should render the card title', () => {
    fixture.componentRef.setInput('cardTitle', 'Test Card Title');
    fixture.detectChanges();
    const headerEl =
      fixture.debugElement.nativeElement.querySelector('.panel-header span');
    expect(headerEl.textContent).toContain('Test Card Title');
  });

  it('should not set title attribute on host element', () => {
    fixture.componentRef.setInput('cardTitle', 'Test Card Title');
    fixture.detectChanges();
    expect(fixture.debugElement.nativeElement.getAttribute('title')).toBeNull();
  });

  it('should expand the panel by default', () => {
    expect(component.expanded()).toBeTrue();
  });

  it('should collapse the panel when collapsible and clicked', () => {
    fixture.componentRef.setInput('collapsible', true);
    fixture.debugElement.nativeElement.querySelector('.panel-header').click();
    expect(component.expanded()).toBeFalse();
  });

  it('should not collapse the panel when not collapsible and clicked', () => {
    fixture.componentRef.setInput('collapsible', false);
    fixture.debugElement.nativeElement.querySelector('.panel-header').click();
    expect(component.expanded()).toBeTrue();
  });

  it('projects titleAction inside title-container', () => {
    const hostFixture = TestBed.createComponent(TitleActionHost);
    hostFixture.detectChanges();

    const action = hostFixture.nativeElement.querySelector(
      '.title-container .projected-title-action',
    );
    expect(action?.textContent).toBe('Action');
  });

  it('hides the maximize button by default', () => {
    const button = fixture.nativeElement.querySelector(
      'button[aria-label="Maximize table"]',
    );
    expect(button).toBeNull();
  });
});

describe('InfoCard maximize behavior', () => {
  let hostFixture: ComponentFixture<MaximizableHost>;
  let hostComponent: MaximizableHost;
  let loader: HarnessLoader;
  let originalResizeObserver: typeof ResizeObserver;

  beforeEach(async () => {
    originalResizeObserver = window.ResizeObserver;
    fakeResizeObservers.length = 0;
    window.ResizeObserver =
      FakeResizeObserver as unknown as typeof ResizeObserver;

    await TestBed.configureTestingModule({
      imports: [MaximizableHost, DetailSheetHost, OverlaySidenavHost],
      providers: [provideNoopAnimations(), provideRouter([])],
    }).compileComponents();

    hostFixture = TestBed.createComponent(MaximizableHost);
    hostComponent = hostFixture.componentInstance;
    loader = TestbedHarnessEnvironment.loader(hostFixture);
    hostFixture.detectChanges();
    deliverResizeObservations();
  });

  afterEach(() => {
    hostFixture.destroy();
    window.ResizeObserver = originalResizeObserver;
  });

  function query(selector: string): HTMLElement {
    return hostFixture.nativeElement.querySelector(selector) as HTMLElement;
  }

  /** Returns the inline `min-height` of `cardEl` in pixels, or 0 when unset. */
  function minHeightPx(cardEl: HTMLElement): number {
    return Number(cardEl.style.minHeight.replace(/px$/, ''));
  }

  async function clickMaximize(): Promise<void> {
    const maximizeBtn = await loader.getHarness(
      MatButtonHarness.with({selector: '[aria-label="Maximize table"]'}),
    );
    await maximizeBtn.click();
    hostFixture.detectChanges();
  }

  /** Dispatches an Escape keydown on `target`, as if it had focus. */
  function pressEscape(target: Element): KeyboardEvent {
    const escape = new KeyboardEvent('keydown', {
      key: 'Escape',
      bubbles: true,
      cancelable: true,
    });
    target.dispatchEvent(escape);
    hostFixture.detectChanges();
    return escape;
  }

  it('places the maximize button after operations and before the collapse chevron', () => {
    const children = Array.from(query('.header-right').children);

    expect(children.length).toBe(3);
    expect(children[0].getAttribute('aria-label')).toBe('Configure columns');
    expect(children[1].getAttribute('aria-label')).toBe('Maximize table');
    expect(children[2].textContent?.trim()).toBe('expand_more');
  });

  it('maximizes in place without cloning DOM and does not persist to localStorage', async () => {
    const storageSpy = spyOn(Storage.prototype, 'setItem');
    const filterInput = query(
      'input[aria-label="Filter tests"]',
    ) as HTMLInputElement;
    filterInput.value = 'camera';

    await clickMaximize();

    const cardEl = query('app-info-card');
    const restoreBtnEl = hostFixture.debugElement.query(
      By.css('button[aria-label="Restore table"]'),
    );
    const sameInput = query(
      'input[aria-label="Filter tests"]',
    ) as HTMLInputElement;

    expect(hostComponent.maximized()).toBeTrue();
    expect(cardEl.classList).toContain('is-maximized');
    expect(minHeightPx(cardEl)).toBeGreaterThan(0);
    expect(sameInput).toBe(filterInput);
    expect(sameInput.value).toBe('camera');
    expect(query('.expand-icon')).toBeNull();
    expect(restoreBtnEl.injector.get(MatTooltip).message).toBe('Restore table');
    expect(restoreBtnEl.nativeElement.getAttribute('aria-pressed')).toBe(
      'true',
    );
    expect(storageSpy).not.toHaveBeenCalled();
  });

  it('restores via the Restore button without collapsing a collapsible card and clears placeholder height', async () => {
    await clickMaximize();

    const restoreBtn = await loader.getHarness(
      MatButtonHarness.with({selector: '[aria-label="Restore table"]'}),
    );
    await restoreBtn.click();
    hostFixture.detectChanges();

    const cardEl = query('app-info-card');

    expect(hostComponent.maximized()).toBeFalse();
    expect(hostComponent.expanded()).toBeTrue();
    expect(cardEl.style.minHeight).toBe('');
  });

  it('does not maximize when maximizable is false even if maximized is set', () => {
    hostComponent.maximizable.set(false);
    hostComponent.maximized.set(true);
    hostFixture.detectChanges();

    expect(query('app-info-card').classList).not.toContain('is-maximized');
    expect(query('.card-shell').classList).not.toContain('is-maximized');
  });

  it('shows a collapsed card while maximized, ignores header clicks, and restores it collapsed', async () => {
    hostComponent.expanded.set(false);
    hostFixture.detectChanges();

    await clickMaximize();

    query('.panel-header').click();
    hostFixture.detectChanges();
    const panelContent = query('.panel-content');

    expect(hostComponent.maximized()).toBeTrue();
    expect(hostComponent.expanded()).toBeFalse();
    expect(panelContent.classList).toContain('expanded');

    const restoreBtn = await loader.getHarness(
      MatButtonHarness.with({selector: '[aria-label="Restore table"]'}),
    );
    await restoreBtn.click();
    hostFixture.detectChanges();

    expect(hostComponent.maximized()).toBeFalse();
    expect(hostComponent.expanded()).toBeFalse();
    expect(panelContent.classList).not.toContain('expanded');
  });

  it('keeps the latest resting height in the page flow for programmatic [(maximized)] changes', () => {
    const cardEl = query('app-info-card');
    const shellEl = query('.card-shell');
    const tableBody = query('.table-body');

    tableBody.style.height = '320px';
    deliverResizeObservations();
    const restingHeight = cardEl.getBoundingClientRect().height;

    hostComponent.maximized.set(true);
    hostFixture.detectChanges();

    expect(restingHeight).toBeGreaterThan(320);
    expect(cardEl.classList).toContain('is-maximized');
    expect(shellEl.classList).toContain('is-maximized');
    expect(minHeightPx(cardEl)).toBeCloseTo(restingHeight, 1);
    expect(cardEl.getBoundingClientRect().height).toBeCloseTo(restingHeight, 1);

    hostComponent.maximized.set(false);
    hostFixture.detectChanges();

    expect(cardEl.classList).not.toContain('is-maximized');
    expect(shellEl.classList).not.toContain('is-maximized');
    expect(cardEl.style.minHeight).toBe('');

    tableBody.style.height = '480px';
    deliverResizeObservations();
    const tallerRestingHeight = cardEl.getBoundingClientRect().height;
    hostComponent.maximized.set(true);
    hostFixture.detectChanges();

    expect(tallerRestingHeight).toBeGreaterThan(restingHeight);
    expect(minHeightPx(cardEl)).toBeCloseTo(tallerRestingHeight, 1);
  });

  it('moves focus to the Restore button when maximized while focus is outside the card', () => {
    const outsideButton = document.createElement('button');
    hostFixture.nativeElement.appendChild(outsideButton);

    outsideButton.focus();
    hostComponent.maximized.set(true);
    hostFixture.detectChanges();

    expect(document.activeElement).toBe(
      query('button[aria-label="Restore table"]'),
    );
  });

  it('keeps focus on a control inside the card when the card is maximized', () => {
    const filterInput = query('input[aria-label="Filter tests"]');
    filterInput.focus();

    hostComponent.maximized.set(true);
    hostFixture.detectChanges();

    expect(document.activeElement).toBe(filterInput);
  });

  it('keeps an open overlay sidenav and its backdrop above a maximized card', async () => {
    const navFixture = TestBed.createComponent(OverlaySidenavHost);
    navFixture.detectChanges();

    try {
      navFixture.componentInstance.maximized.set(true);
      navFixture.detectChanges();
      navFixture.componentInstance.navOpened.set(true);
      navFixture.detectChanges();
      await navFixture.whenStable();

      const shellEl = navFixture.nativeElement.querySelector(
        '.card-shell',
      ) as HTMLElement;
      const drawerEl = navFixture.nativeElement.querySelector(
        'mat-sidenav',
      ) as HTMLElement;
      const shellRect = shellEl.getBoundingClientRect();
      const drawerRect = drawerEl.getBoundingClientRect();
      const probeY = shellRect.top + shellRect.height / 2;
      const hitInDrawer = document.elementFromPoint(
        drawerRect.left + drawerRect.width / 2,
        probeY,
      );
      const hitBesideDrawer = document.elementFromPoint(
        drawerRect.right + 40,
        probeY,
      ) as HTMLElement;

      expect(shellEl.classList).toContain('is-maximized');
      expect(drawerRect.right).toBeGreaterThan(shellRect.left);
      expect(drawerEl.contains(hitInDrawer)).toBeTrue();
      expect(hitBesideDrawer.classList).toContain('mat-drawer-backdrop');
    } finally {
      navFixture.destroy();
    }
  });

  it('restores on Escape inside the card, clears placeholder height, and returns focus to the maximize button', async () => {
    const cardEl = query('app-info-card');
    await clickMaximize();
    expect(minHeightPx(cardEl)).toBeGreaterThan(0);

    const filterInput = query('input[aria-label="Filter tests"]');
    filterInput.focus();
    const escape = pressEscape(filterInput);

    expect(escape.defaultPrevented).toBeTrue();
    expect(hostComponent.maximized()).toBeFalse();
    expect(cardEl.style.minHeight).toBe('');
    expect(document.activeElement).toBe(
      query('button[aria-label="Maximize table"]'),
    );
  });

  it('lets a maximized card take focus itself so that Escape restores it after a click on plain content', async () => {
    const shellEl = query('.card-shell');
    expect(shellEl.hasAttribute('tabindex')).toBeFalse();

    await clickMaximize();
    expect(shellEl.getAttribute('tabindex')).toBe('-1');

    // A click on plain table text focuses the nearest focusable ancestor.
    shellEl.focus();
    expect(document.activeElement).toBe(shellEl);
    pressEscape(shellEl);

    expect(hostComponent.maximized()).toBeFalse();
    expect(shellEl.hasAttribute('tabindex')).toBeFalse();
  });

  it('ignores Escape that a control inside the card already handled, and other keys', async () => {
    await clickMaximize();

    const filterInput = query('input[aria-label="Filter tests"]');
    filterInput.addEventListener('keydown', (event) => {
      event.preventDefault();
    });
    pressEscape(filterInput);
    query('.card-shell').dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
    );
    hostFixture.detectChanges();

    expect(hostComponent.maximized()).toBeTrue();
  });

  it('leaves Escape to the open popup of the focused control', async () => {
    await clickMaximize();

    const popupTrigger = query('.table-body button');
    popupTrigger.setAttribute('aria-haspopup', 'listbox');
    popupTrigger.setAttribute('aria-expanded', 'true');
    const escapeWithPopupOpen = pressEscape(popupTrigger);

    expect(escapeWithPopupOpen.defaultPrevented).toBeFalse();
    expect(hostComponent.maximized()).toBeTrue();

    popupTrigger.setAttribute('aria-expanded', 'false');
    pressEscape(popupTrigger);

    expect(hostComponent.maximized()).toBeFalse();
  });

  it('restores on Escape from an expanded disclosure control', async () => {
    await clickMaximize();

    const disclosure = query('.table-body button');
    disclosure.setAttribute('aria-expanded', 'true');
    pressEscape(disclosure);

    expect(hostComponent.maximized()).toBeFalse();
  });

  it('does not restore on Escape pressed outside the card, such as in a menu, dialog, or drawer', async () => {
    await clickMaximize();

    const outsideEscape = pressEscape(document.body);

    expect(outsideEscape.defaultPrevented).toBeFalse();
    expect(hostComponent.maximized()).toBeTrue();
  });

  it('traps Tab focus inside a maximized card with CDK focus trap anchors', async () => {
    const cardEl = query('app-info-card');
    const anchors = () =>
      Array.from(
        cardEl.querySelectorAll<HTMLElement>('.cdk-focus-trap-anchor'),
      );
    expect(anchors().length).toBe(2);
    expect(
      anchors().some((anchor) => anchor.hasAttribute('tabindex')),
    ).toBeFalse();

    await clickMaximize();
    const [startAnchor, endAnchor] = anchors();
    expect(startAnchor.getAttribute('tabindex')).toBe('0');
    expect(endAnchor.getAttribute('tabindex')).toBe('0');

    // Tab past the last control focuses the end anchor, which wraps to the
    // first control; Shift+Tab before the first control wraps to the last.
    // The focus events are dispatched directly because the browser holds them
    // back while the test window itself is not focused.
    endAnchor.dispatchEvent(new FocusEvent('focus'));
    expect(document.activeElement).toBe(
      query('button[aria-label="Configure columns"]'),
    );
    startAnchor.dispatchEvent(new FocusEvent('focus'));
    expect(document.activeElement).toBe(query('.table-body button'));

    const restoreBtn = await loader.getHarness(
      MatButtonHarness.with({selector: '[aria-label="Restore table"]'}),
    );
    await restoreBtn.click();
    hostFixture.detectChanges();

    expect(
      anchors().some((anchor) => anchor.hasAttribute('tabindex')),
    ).toBeFalse();
  });

  it('fills the workspace that the app shell declares, also inside a detail-sheet query container', async () => {
    const sheetFixture = TestBed.createComponent(DetailSheetHost);
    sheetFixture.detectChanges();
    const sheetLoader = TestbedHarnessEnvironment.loader(sheetFixture);
    const shellRect = () =>
      (
        sheetFixture.nativeElement.querySelector('.card-shell') as HTMLElement
      ).getBoundingClientRect();

    try {
      const maximizeBtn = await sheetLoader.getHarness(
        MatButtonHarness.with({selector: '[aria-label="Maximize table"]'}),
      );
      await maximizeBtn.click();
      sheetFixture.detectChanges();

      // The test browser is wider than 640px, so the maximized card keeps its
      // 12px inset from the declared workspace (top 64px, left 256px) instead
      // of following the sheet's 120px and 160px offsets.
      expect(sheetFixture.componentInstance.maximized()).toBeTrue();
      expect(shellRect().top).toBe(76);
      expect(shellRect().left).toBe(268);
      expect(shellRect().right).toBe(document.documentElement.clientWidth - 12);
      expect(shellRect().bottom).toBe(
        document.documentElement.clientHeight - 12,
      );

      // The app shell moves the left inset when the drawer becomes the rail.
      sheetFixture.componentInstance.workspaceLeft.set('72px');
      sheetFixture.detectChanges();

      expect(shellRect().left).toBe(84);
    } finally {
      sheetFixture.destroy();
    }
  });

  it('fills the window with a 12px inset when no workspace insets are declared', async () => {
    await clickMaximize();

    const shellRect = query('.card-shell').getBoundingClientRect();
    const backdropRect = query('.maximize-backdrop').getBoundingClientRect();

    expect(shellRect.top).toBe(12);
    expect(shellRect.left).toBe(12);
    expect(shellRect.right).toBe(document.documentElement.clientWidth - 12);
    expect(shellRect.bottom).toBe(document.documentElement.clientHeight - 12);
    expect(backdropRect.top).toBe(0);
    expect(backdropRect.left).toBe(0);
  });
});
