import {
  afterNextRender,
  booleanAttribute,
  Directive,
  ElementRef,
  inject,
  input,
} from '@angular/core';

/**
 * Moves the focus to its element when the element is created, unless it is
 * turned off with `[appAutofocus]="false"`.
 */
@Directive({
  selector: '[appAutofocus]',
  standalone: true,
})
export class AutofocusDirective {
  readonly appAutofocus = input(true, {transform: booleanAttribute});

  constructor() {
    const element = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    afterNextRender(() => {
      if (this.appAutofocus()) {
        element.focus();
      }
    });
  }
}
