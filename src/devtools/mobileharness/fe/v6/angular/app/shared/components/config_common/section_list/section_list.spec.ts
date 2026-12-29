import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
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
      (fixProblem)="fixed.push($event)"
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
  readonly undone: string[] = [];
  readonly fixed: string[] = [];
  saves = 0;
  cancels = 0;
}

describe('ConfigSectionListComponent', () => {
  let fixture: ComponentFixture<TestHost>;
  let root: HTMLElement;

  function railItems(): HTMLButtonElement[] {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('.csl-rail-item'));
  }

  function findButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (btn) => btn.textContent?.includes(label),
    );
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
        {id: 'c', label: 'C', icon: 'x', dirty: true},
      ]).text,
    ).toBe('Unsaved changes in 3 sections');
    expect(
      formatSectionStatus([{id: 'a', label: 'A', icon: 'x'}], {
        startsDirty: true,
      }),
    ).toEqual({kind: 'unsaved', text: 'Not saved yet'});
  });

  it('renders active, dirty, and locked rail states and switches sections', () => {
    const [permissions, wifi, properties] = railItems();
    expect(permissions.getAttribute('aria-current')).toBe('true');
    expect(wifi.querySelector('.csl-dot')).not.toBeNull();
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
  });

  it('disables Save on problems and jumps to the first invalid section', () => {
    fixture.componentInstance.sections.set([
      {id: 'permissions', label: 'Permissions', icon: 'group'},
      {id: 'wifi', label: 'Wi-Fi', icon: 'wifi', dirty: true, problemCount: 2},
    ]);
    fixture.detectChanges();

    const saveBtn = findButton('Save')!;
    const fixBtn = findButton('Fix 2 problems in Wi-Fi')!;
    expect(saveBtn.disabled).toBeTrue();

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
    expect(root.querySelector('.csl-spinner')).not.toBeNull();
    expect(root.querySelector('.csl-dock')?.textContent?.trim()).toBe(
      'Save error',
    );

    fixture.componentInstance.saving.set(false);
    fixture.componentInstance.readOnly.set(true);
    fixture.detectChanges();

    expect(findButton('Save')).toBeUndefined();
    expect(railItems()[2].querySelector('.csl-rail-lock')).toBeNull();
    findButton('Close')!.click();
    expect(fixture.componentInstance.cancels).toBe(1);
  });
});
