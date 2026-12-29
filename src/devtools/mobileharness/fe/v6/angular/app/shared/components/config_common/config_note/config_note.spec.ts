import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigNoteComponent} from './config_note';

@Component({
  imports: [ConfigNoteComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-config-note [text]="text()">
      @if (hasAction()) {
        <button actions type="button">Switch to per-device config</button>
      }
    </app-config-note>
  `,
})
class TestHost {
  readonly text = signal('All 9 devices on this host use this config.');
  readonly hasAction = signal(true);
}

describe('ConfigNoteComponent', () => {
  let fixture: ComponentFixture<TestHost>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
  });

  it('renders the note role, text, and projected action', () => {
    const note = fixture.nativeElement.querySelector(
      'app-config-note',
    ) as HTMLElement;
    const actions = note.querySelector('.cn-actions') as HTMLElement;

    expect(note.getAttribute('role')).toBe('note');
    expect(note.querySelector('.cn-text')?.textContent?.trim()).toBe(
      'All 9 devices on this host use this config.',
    );
    expect(actions.textContent?.trim()).toBe('Switch to per-device config');
    expect(getComputedStyle(actions).display).toBe('flex');
  });

  it('hides the actions container when no action is projected', () => {
    fixture.componentInstance.hasAction.set(false);
    fixture.detectChanges();

    const actions = fixture.nativeElement.querySelector(
      '.cn-actions',
    ) as HTMLElement;
    expect(getComputedStyle(actions).display).toBe('none');
  });
});
