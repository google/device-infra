import {
  ChangeDetectionStrategy,
  Component,
  provideZonelessChangeDetection,
  signal,
} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';

import {ConfigStepBarComponent} from './step_bar';

@Component({
  standalone: true,
  imports: [ConfigStepBarComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-config-step-bar
      [steps]="steps"
      [activeIndex]="activeIndex()"
      [reachedIndex]="reachedIndex()"
      (stepSelected)="selected.push($event)"
    >
      <ng-template #subLabel let-index>
        @if (index === 0 && activeIndex() > 0) {
          3 devices
        }
      </ng-template>
    </app-config-step-bar>
  `,
})
class TestHost {
  readonly steps = ['recovery', 'pool', 'Review'];
  readonly activeIndex = signal(0);
  readonly reachedIndex = signal(0);
  readonly selected: number[] = [];
}

describe('ConfigStepBarComponent', () => {
  let fixture: ComponentFixture<TestHost>;

  function getHeaders(): HTMLElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLElement>('mat-step-header'));
  }

  /** Returns the number or icon, the label and the second line of each step. */
  function getSteps(): string[] {
    return getHeaders().map((step) =>
      Array.from(
        step.querySelectorAll(
          '.mat-step-icon-content, .csb-step-name, .csb-step-sub',
        ),
        (part) => part.textContent?.trim() ?? '',
      )
        .filter(Boolean)
        .join(' '),
    );
  }

  /** Moves to a step the way a dialog does on Next. */
  function goTo(index: number): void {
    fixture.componentInstance.activeIndex.set(index);
    fixture.componentInstance.reachedIndex.update((reached) =>
      Math.max(reached, index),
    );
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost, NoopAnimationsModule],
      providers: [provideZonelessChangeDetection()],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
  });

  it('numbers the steps and marks the current one', () => {
    expect(getSteps()).toEqual(['1 recovery', '2 pool', '3 Review']);
    expect(getHeaders()[0].getAttribute('aria-selected')).toBe('true');
    expect(fixture.nativeElement.textContent).toContain('Step 1 of 3');
  });

  it('shows a check mark and the second line on a step that was left', () => {
    goTo(1);

    expect(getSteps()).toEqual([
      'check recovery 3 devices',
      '2 pool',
      '3 Review',
    ]);
    expect(getHeaders()[1].getAttribute('aria-selected')).toBe('true');
    expect(fixture.nativeElement.textContent).toContain('Step 2 of 3');
  });

  it('does not open a step that has not been reached', () => {
    getHeaders()[1].click();
    getHeaders()[2].click();
    fixture.detectChanges();

    expect(fixture.componentInstance.selected).toEqual([]);
  });

  it('reopens a visited step on click but keeps Review locked after Back', () => {
    goTo(1);
    goTo(0);

    expect(getHeaders()[0].getAttribute('aria-selected')).toBe('true');
    expect(getHeaders()[2].getAttribute('aria-disabled')).toBe('true');
    getHeaders()[2].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selected).toEqual([]);
    getHeaders()[1].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selected).toEqual([1]);
    goTo(1);
    expect(getHeaders()[1].getAttribute('aria-selected')).toBe('true');
    expect(getSteps()).toEqual([
      'check recovery 3 devices',
      '2 pool',
      '3 Review',
    ]);
  });

  it('opens a step that has been reached', () => {
    goTo(1);

    getHeaders()[0].click();
    fixture.detectChanges();
    getHeaders()[2].click();
    fixture.detectChanges();

    expect(fixture.componentInstance.selected).toEqual([0]);
  });
});
