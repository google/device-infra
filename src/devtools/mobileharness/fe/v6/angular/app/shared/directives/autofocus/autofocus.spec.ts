import {Component, signal} from '@angular/core';
import {TestBed} from '@angular/core/testing';

import {AutofocusDirective} from './autofocus';

@Component({
  standalone: true,
  imports: [AutofocusDirective],
  template: `
    <input class="first" />
    @if (showSecond()) {
      <input class="second" appAutofocus />
    }
    @if (showThird()) {
      <input class="third" [appAutofocus]="false" />
    }
  `,
})
class TestHostComponent {
  readonly showSecond = signal(false);
  readonly showThird = signal(false);
}

describe('AutofocusDirective', () => {
  it('focuses its element when the element is created', () => {
    const fixture = TestBed.createComponent(TestHostComponent);
    fixture.detectChanges();
    const first: HTMLInputElement =
      fixture.nativeElement.querySelector('.first');
    first.focus();

    fixture.componentInstance.showSecond.set(true);
    fixture.detectChanges();

    expect(document.activeElement).toBe(
      fixture.nativeElement.querySelector('.second'),
    );
  });

  it('leaves the focus where it is when turned off', () => {
    const fixture = TestBed.createComponent(TestHostComponent);
    fixture.detectChanges();
    const first: HTMLInputElement =
      fixture.nativeElement.querySelector('.first');
    first.focus();

    fixture.componentInstance.showThird.set(true);
    fixture.detectChanges();

    expect(document.activeElement).toBe(first);
  });
});
