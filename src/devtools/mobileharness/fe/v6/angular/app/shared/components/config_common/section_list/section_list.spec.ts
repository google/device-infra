import {
  ChangeDetectionStrategy,
  Component,
  signal,
  viewChild,
} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {
  ConfigSectionItem,
  ConfigSectionListComponent,
  formatSectionStatus,
} from './section_list';

@Component({
  imports: [ConfigSectionListComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-config-section-list
      [sections]="sections()"
      [(activeSectionId)]="activeId"
      [readOnly]="readOnly()"
      [startsDirty]="startsDirty()"
      [saving]="saving()"
      (undoSection)="undone.push($event)"
      (fixProblem)="handleFixProblem($event)"
      (save)="saves = saves + 1"
      (cancel)="cancels = cancels + 1"
    >
      <div note>Section note</div>
      <div class="body-content">Active: {{ activeId() }}</div>
      @if (dockText()) {
        <div dock>{{ dockText() }}</div>
      }
    </app-config-section-list>
  `,
})
class TestHost {
  readonly sections = signal<readonly ConfigSectionItem[]>([
    {id: 'permissions', label: 'Permissions', icon: 'group'},
    {id: 'wifi', label: 'Wi-Fi', icon: 'wifi', dirty: true},
    {id: 'properties', label: 'Host properties', icon: 'list_alt', locked: true},
  ]);
  readonly activeId = signal('permissions');
  readonly readOnly = signal(false);
  readonly startsDirty = signal(false);
  readonly saving = signal(false);
  readonly dockText = signal('');
  readonly sectionList = viewChild.required(ConfigSectionListComponent);
  readonly undone: string[] = [];
  readonly fixed: string[] = [];
  onFixProblem?: (sectionId: string) => void;
  saves = 0;
  cancels = 0;

  handleFixProblem(sectionId: string): void {
    this.fixed.push(sectionId);
    this.onFixProblem?.(sectionId);
  }
}

describe('ConfigSectionListComponent', () => {
  let fixture: ComponentFixture<TestHost>;
  let root: HTMLElement;

  function railItems(): HTMLButtonElement[] {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('.csl-rail-item'));
  }

  function findButton(
    label: string,
    container: HTMLElement = root,
  ): HTMLButtonElement | undefined {
    return Array.from(
      container.querySelectorAll<HTMLButtonElement>('button'),
    ).find((btn) => btn.textContent?.includes(label));
  }

  function scrollPaneTo(top: number): HTMLElement {
    const pane = root.querySelector<HTMLElement>('.csl-pane')!;
    const content = root.querySelector<HTMLElement>('.body-content')!;
    pane.style.height = '100px';
    pane.style.maxHeight = '100px';
    content.style.height = '600px';
    pane.scrollTop = top;
    pane.dispatchEvent(new Event('scroll'));
    fixture.detectChanges();
    return pane;
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
    root = fixture.nativeElement as HTMLElement;
  });

  it('formats status across problems, dirty sections, and startsDirty', () => {
    expect(
      formatSectionStatus([
        {id: 'a', label: 'Permissions', icon: 'group', problemCount: 1},
        {id: 'b', label: 'Dimensions', icon: 'tune', problemCount: 2},
      ]),
    ).toEqual({
      kind: 'problem',
      text: 'Fix 3 problems in Permissions and Dimensions',
      firstProblemSectionId: 'a',
    });
    expect(
      formatSectionStatus([
        {id: 'a', label: 'A', icon: 'x', problemCount: 1},
        {id: 'b', label: 'B', icon: 'x', problemCount: 2},
        {id: 'c', label: 'C', icon: 'x', problemCount: 2},
      ]).text,
    ).toBe('Fix 5 problems in 3 sections');
    expect(
      formatSectionStatus([
        {id: 'a', label: 'A', icon: 'x', dirty: true},
        {id: 'b', label: 'B', icon: 'x', dirty: true},
      ]),
    ).toEqual({kind: 'dirty', text: 'Unsaved changes in A and B'});
    expect(
      formatSectionStatus([
        {id: 'a', label: 'A', icon: 'x', dirty: true},
        {id: 'b', label: 'B', icon: 'x', dirty: true},
        {id: 'c', label: 'C', icon: 'x', dirty: true},
      ]),
    ).toEqual({kind: 'dirty', text: 'Unsaved changes in 3 sections'});
    expect(
      formatSectionStatus([{id: 'a', label: 'A', icon: 'x'}], {
        startsDirty: true,
      }),
    ).toEqual({kind: 'unsaved', text: 'Not saved yet'});
    expect(
      formatSectionStatus([{id: 'a', label: 'A', icon: 'x'}], {
        readOnly: true,
        startsDirty: true,
      }),
    ).toEqual({kind: 'idle', text: ''});
    expect(
      formatSectionStatus([{id: 'a', label: 'A', icon: 'x', locked: true}], {
        startsDirty: true,
      }),
    ).toEqual({kind: 'idle', text: ''});
  });

  it('renders active, dirty, and locked rail states and switches sections', () => {
    const [permissions, wifi, properties] = railItems();
    expect(permissions.getAttribute('aria-current')).toBe('true');
    expect(permissions.getAttribute('aria-label')).toBeNull();
    expect(wifi.querySelector('.csl-dot')).not.toBeNull();
    expect(wifi.getAttribute('aria-label')).toBe('Wi-Fi, unsaved changes');
    expect(properties.getAttribute('aria-label')).toBe(
      'Host properties, managed by Config Pusher',
    );
    expect(properties.querySelector('.csl-rail-lock')).not.toBeNull();
    expect(root.querySelector('[role="status"]')?.textContent?.trim()).toBe(
      'Unsaved changes in Wi-Fi',
    );

    wifi.click();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('wifi');
    expect(wifi.getAttribute('aria-current')).toBe('true');
    expect(root.querySelector('h3')?.textContent?.trim()).toBe('Wi-Fi');
  });

  it('keeps Undo changes hidden when clean and focuses the heading when clicked', () => {
    const cleanUndo = root.querySelector<HTMLButtonElement>('.csl-undo')!;
    expect(getComputedStyle(cleanUndo).visibility).toBe('hidden');
    expect(cleanUndo.getAttribute('aria-hidden')).toBe('true');

    railItems()[1].click();
    fixture.detectChanges();
    const dirtyUndo = root.querySelector<HTMLButtonElement>('.csl-undo')!;
    expect(getComputedStyle(dirtyUndo).visibility).toBe('visible');

    dirtyUndo.click();
    fixture.detectChanges();

    expect(fixture.componentInstance.undone).toEqual(['wifi']);
    expect(document.activeElement).toBe(root.querySelector('h3'));

    railItems()[2].click();
    fixture.detectChanges();
    expect(root.querySelector('.csl-undo')).toBeNull();

    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group'},
      {id: 'wifi', label: 'Wi-Fi', icon: 'wifi', dirty: true},
      {
        id: 'properties',
        label: 'Host properties',
        icon: 'list_alt',
        locked: true,
        dirty: true,
      },
    ]);
    fixture.detectChanges();
    expect(root.querySelector('.csl-undo')).toBeNull();
  });

  it('disables Save on problems and jumps to the first invalid section', () => {
    const statusEl = root.querySelector<HTMLElement>('[role="status"]')!;
    expect(getComputedStyle(statusEl).position).toBe('static');

    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group'},
      {id: 'wifi', label: 'Wi-Fi', icon: 'wifi', dirty: true, problemCount: 2},
    ]);
    fixture.detectChanges();

    const saveBtn = findButton('Save')!;
    const fixBtn = findButton('Fix 2 problems in Wi-Fi')!;
    const footStatus = root.querySelector<HTMLElement>('.csl-foot-status')!;
    expect(saveBtn.disabled).toBeTrue();
    expect(footStatus.hasAttribute('role')).toBeFalse();
    expect(root.querySelectorAll('[role="status"]').length).toBe(1);
    expect(root.querySelector('[role="status"]')).toBe(statusEl);
    expect(statusEl.textContent?.trim()).toBe('Fix 2 problems in Wi-Fi');
    expect(fixBtn.closest('[role="status"]')).toBeNull();
    expect(fixBtn.parentElement).toBe(footStatus);
    expect(getComputedStyle(statusEl).position).toBe('absolute');
    expect(statusEl.getBoundingClientRect().width).toBeLessThanOrEqual(1);
    expect(statusEl.getBoundingClientRect().height).toBeLessThanOrEqual(1);
    expect(railItems()[1].getAttribute('aria-label')).toBe(
      'Wi-Fi, 2 problems, unsaved changes',
    );

    fixture.componentInstance.saving.set(true);
    fixture.detectChanges();
    expect(fixBtn.disabled).toBeTrue();

    fixture.componentInstance.saving.set(false);
    fixture.detectChanges();
    expect(fixBtn.disabled).toBeFalse();

    fixBtn.click();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('wifi');
    expect(fixture.componentInstance.fixed).toEqual(['wifi']);
  });

  it('shows a spinner while saving and renders only Close when read-only', () => {
    fixture.componentInstance.saving.set(true);
    fixture.componentInstance.dockText.set('Save error');
    fixture.detectChanges();

    expect(findButton('Save')!.disabled).toBeTrue();
    expect(findButton('Cancel')!.disabled).toBeTrue();
    expect(root.querySelector('.csl-body')?.hasAttribute('inert')).toBeTrue();
    const saveLabel = root.querySelector<HTMLElement>('.csl-save-label')!;
    expect(getComputedStyle(saveLabel).opacity).toBe('0');
    expect(getComputedStyle(saveLabel).visibility).not.toBe('hidden');
    expect(root.querySelector('.csl-spinner')).not.toBeNull();
    expect(root.querySelector('.csl-dock')?.textContent?.trim()).toBe(
      'Save error',
    );

    fixture.componentInstance.saving.set(false);
    fixture.componentInstance.readOnly.set(true);
    fixture.detectChanges();

    expect(root.querySelector('.csl-body')?.hasAttribute('inert')).toBeFalse();
    expect(root.querySelector('.csl-undo')).toBeNull();
    expect(findButton('Save')).toBeUndefined();
    expect(railItems()[1].getAttribute('aria-label')).toBeNull();
    expect(railItems()[2].getAttribute('aria-label')).toBeNull();
    expect(railItems()[2].querySelector('.csl-rail-lock')).toBeNull();
    findButton('Close')!.click();
    expect(fixture.componentInstance.cancels).toBe(1);
  });

  it('renders only Close when every section is locked', () => {
    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group', locked: true},
      {
        id: 'properties',
        label: 'Host properties',
        icon: 'list_alt',
        locked: true,
      },
    ]);
    fixture.detectChanges();

    expect(findButton('Save')).toBeUndefined();
    expect(findButton('Cancel')).toBeUndefined();
    expect(root.querySelector('.csl-undo')).toBeNull();
    const closeBtn = findButton('Close');
    expect(closeBtn).toBeDefined();

    closeBtn!.click();

    expect(fixture.componentInstance.cancels).toBe(1);
  });

  it('enables Save and emits save when a section is dirty', () => {
    const saveBtn = findButton('Save')!;
    expect(saveBtn.disabled).toBeFalse();

    saveBtn.click();

    expect(fixture.componentInstance.saves).toBe(1);
  });

  it('disables Save when editable sections are clean unless startsDirty is set', () => {
    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group'},
      {id: 'wifi', label: 'Wi-Fi', icon: 'wifi'},
    ]);
    fixture.detectChanges();

    expect(findButton('Save')!.disabled).toBeTrue();

    fixture.componentInstance.startsDirty.set(true);
    fixture.detectChanges();

    expect(findButton('Save')!.disabled).toBeFalse();
  });

  it('resets pane scroll only when switching to a different section', () => {
    const pane = root.querySelector<HTMLElement>('.csl-pane')!;
    const content = root.querySelector<HTMLElement>('.body-content')!;
    pane.style.height = '100px';
    pane.style.maxHeight = '100px';
    content.style.height = '600px';
    pane.scrollTop = 120;
    pane.dispatchEvent(new Event('scroll'));
    fixture.detectChanges();

    expect(pane.scrollTop).toBe(120);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    railItems()[0].click();
    fixture.detectChanges();

    expect(pane.scrollTop).toBe(120);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    railItems()[1].click();
    expect(pane.scrollTop).toBe(0);
    fixture.detectChanges();

    expect(pane.scrollTop).toBe(0);
    expect(pane.classList.contains('csl-scrolled')).toBeFalse();
  });

  it('toggles the scrolled divider at the zero scrollTop boundary', () => {
    const pane = scrollPaneTo(1);
    expect(pane.scrollTop).toBe(1);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    scrollPaneTo(0);
    expect(pane.scrollTop).toBe(0);
    expect(pane.classList.contains('csl-scrolled')).toBeFalse();
  });

  it('keeps the sticky pane header aligned with the pane top when scrolled', () => {
    const pane = root.querySelector<HTMLElement>('.csl-pane')!;
    const head = root.querySelector<HTMLElement>('.csl-pane-head')!;
    const content = root.querySelector<HTMLElement>('.body-content')!;
    pane.style.height = '200px';
    pane.style.maxHeight = '200px';
    content.style.height = '600px';

    pane.scrollTop = 120;
    pane.dispatchEvent(new Event('scroll'));
    fixture.detectChanges();

    const paneRect = pane.getBoundingClientRect();
    const headRect = head.getBoundingClientRect();
    expect(pane.scrollTop).toBeGreaterThan(0);
    expect(Math.abs(headRect.top - paneRect.top)).toBeLessThanOrEqual(1);
    expect(Math.abs(headRect.height - 60)).toBeLessThanOrEqual(1);
  });

  it('resets inherited scrollbar-color and keeps an 8px pane scrollbar', () => {
    root.style.scrollbarColor = 'transparent transparent';
    const pane = scrollPaneTo(0);

    expect(getComputedStyle(pane).scrollbarColor).toBe('auto');
    expect(pane.offsetWidth - pane.clientWidth).toBe(8);
  });

  it('falls back to the first section on initial mount when activeSectionId is unmatched', async () => {
    const fresh = TestBed.createComponent(TestHost);
    fresh.componentInstance.activeId.set('missing');

    expect(() => {
      fresh.detectChanges();
    }).not.toThrow();
    await fresh.whenStable();
    fresh.detectChanges();

    expect(fresh.componentInstance.activeId()).toBe('permissions');
    expect(
      (fresh.nativeElement as HTMLElement)
        .querySelector('.body-content')
        ?.textContent?.trim(),
    ).toBe('Active: permissions');
  });

  it('syncs activeSectionId to the first section when unmatched or removed', async () => {
    fixture.componentInstance.activeId.set('missing');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('permissions');
    expect(root.querySelector('.body-content')?.textContent?.trim()).toBe(
      'Active: permissions',
    );

    const pane = root.querySelector<HTMLElement>('.csl-pane')!;
    const content = root.querySelector<HTMLElement>('.body-content')!;
    pane.style.height = '100px';
    pane.style.maxHeight = '100px';
    content.style.height = '600px';
    pane.scrollTop = 120;
    pane.dispatchEvent(new Event('scroll'));
    fixture.detectChanges();
    expect(pane.scrollTop).toBe(120);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    fixture.componentInstance.sections.set([
      {id: 'wifi', label: 'Wi-Fi', icon: 'wifi', problemCount: 1},
    ]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('wifi');
    expect(pane.scrollTop).toBe(0);
    expect(pane.classList.contains('csl-scrolled')).toBeFalse();
    expect(railItems()[0].getAttribute('aria-label')).toBe('Wi-Fi, 1 problem');
  });

  it('resets pane scroll on programmatic section changes only', async () => {
    const pane = scrollPaneTo(120);

    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group', dirty: true},
      {id: 'wifi', label: 'Wi-Fi', icon: 'wifi', dirty: true},
      {
        id: 'properties',
        label: 'Host properties',
        icon: 'list_alt',
        locked: true,
      },
    ]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(pane.scrollTop).toBe(120);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    fixture.componentInstance.activeId.set('missing');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('permissions');
    expect(pane.scrollTop).toBe(120);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    fixture.componentInstance.sectionList().selectSection('missing');
    expect(pane.scrollTop).toBe(120);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('permissions');
    expect(pane.scrollTop).toBe(120);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    fixture.componentInstance.activeId.set('wifi');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(pane.scrollTop).toBe(0);
    expect(pane.classList.contains('csl-scrolled')).toBeFalse();

    scrollPaneTo(120);
    fixture.componentInstance.sectionList().selectSection('missing');
    expect(pane.scrollTop).toBe(0);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('permissions');
    expect(pane.scrollTop).toBe(0);
    expect(pane.classList.contains('csl-scrolled')).toBeFalse();
  });

  it('resets pane scroll when sections clear and restore the same section', async () => {
    const pane = scrollPaneTo(120);

    expect(() => {
      fixture.componentInstance.sections.set([]);
      fixture.detectChanges();
    }).not.toThrow();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(pane.scrollTop).toBeGreaterThan(0);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();

    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group'},
    ]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(pane.scrollTop).toBe(0);
    expect(pane.classList.contains('csl-scrolled')).toBeFalse();
  });

  it('mounts without throwing when sections is empty', async () => {
    const fresh = TestBed.createComponent(TestHost);
    fresh.componentInstance.sections.set([]);

    expect(() => {
      fresh.detectChanges();
    }).not.toThrow();
    await fresh.whenStable();
    fresh.detectChanges();

    const freshRoot = fresh.nativeElement as HTMLElement;
    expect(freshRoot.querySelector('h3')).toBeNull();
    expect(freshRoot.querySelector('.csl-undo')).toBeNull();
    expect(findButton('Save', freshRoot)).toBeUndefined();
    expect(findButton('Cancel', freshRoot)).toBeUndefined();
    expect(findButton('Close', freshRoot)).toBeDefined();
  });

  it('preserves synchronous scroll applied by a fixProblem listener', async () => {
    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group'},
      {id: 'wifi', label: 'Wi-Fi', icon: 'wifi', dirty: true, problemCount: 2},
    ]);
    const pane = scrollPaneTo(120);
    fixture.componentInstance.onFixProblem = () => {
      pane.scrollTop = 200;
      pane.dispatchEvent(new Event('scroll'));
    };

    findButton('Fix 2 problems in Wi-Fi')!.click();
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.componentInstance.activeId()).toBe('wifi');
    expect(fixture.componentInstance.fixed).toEqual(['wifi']);
    expect(pane.scrollTop).toBe(200);
    expect(pane.classList.contains('csl-scrolled')).toBeTrue();
  });
});
