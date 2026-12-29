import {ChangeDetectionStrategy, Component} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigFilterFieldComponent} from './filter_field';

@Component({
  imports: [ConfigFilterFieldComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div (keydown.escape)="parentEscapes = parentEscapes + 1">
      <app-config-filter-field
        label="Filter owners"
        (queryChange)="queries.push($event)"
      />
    </div>
  `,
})
class TestHost {
  readonly queries: string[] = [];
  parentEscapes = 0;
}

describe('ConfigFilterFieldComponent', () => {
  let fixture: ComponentFixture<TestHost>;

  function getInput(): HTMLInputElement {
    return fixture.nativeElement.querySelector(
      'input[aria-label="Filter owners"]',
    )!;
  }

  function getClearButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector(
      'button[aria-label="Clear filter"]',
    )!;
  }

  function typeText(text: string): void {
    const input = getInput();
    input.value = text;
    input.dispatchEvent(new Event('input', {bubbles: true}));
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
  });

  it('keeps the clear button hidden in place when empty and emits normalized queries', () => {
    const clear = getClearButton();
    expect(getInput().placeholder).toBe('Filter owners');
    expect(clear.getAttribute('aria-hidden')).toBe('true');
    expect(clear.getAttribute('tabindex')).toBe('-1');
    expect(getComputedStyle(clear).visibility).toBe('hidden');

    typeText('  Alice-Team ');

    expect(fixture.componentInstance.queries).toEqual(['alice-team']);
    expect(clear.hasAttribute('aria-hidden')).toBeFalse();
    expect(clear.hasAttribute('tabindex')).toBeFalse();
    expect(getComputedStyle(clear).visibility).toBe('visible');
  });

  it('clears the input and focuses it when clicking Clear filter', () => {
    typeText('bob');

    getClearButton().click();
    fixture.detectChanges();

    expect(getInput().value).toBe('');
    expect(fixture.componentInstance.queries).toEqual(['bob', '']);
    expect(document.activeElement).toBe(getInput());
  });

  it('consumes Escape to clear non-empty text and propagates Escape when empty', () => {
    typeText('bob');
    const firstEscape = new KeyboardEvent('keydown', {
      key: 'Escape',
      bubbles: true,
      cancelable: true,
    });

    getInput().dispatchEvent(firstEscape);
    fixture.detectChanges();

    expect(firstEscape.defaultPrevented).toBeTrue();
    expect(getInput().value).toBe('');
    expect(fixture.componentInstance.parentEscapes).toBe(0);

    const secondEscape = new KeyboardEvent('keydown', {
      key: 'Escape',
      bubbles: true,
      cancelable: true,
    });
    getInput().dispatchEvent(secondEscape);
    fixture.detectChanges();

    expect(secondEscape.defaultPrevented).toBeFalse();
    expect(fixture.componentInstance.parentEscapes).toBe(1);
  });
});
