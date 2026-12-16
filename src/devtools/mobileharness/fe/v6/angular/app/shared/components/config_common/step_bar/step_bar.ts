/**
 * @fileoverview The steps of a config dialog, on one row under its title.
 */

import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  contentChild,
  effect,
  input,
  output,
  TemplateRef,
} from '@angular/core';
import {FormControl, Validators} from '@angular/forms';
import {MatIconModule} from '@angular/material/icon';
import {MatStepperModule} from '@angular/material/stepper';

/**
 * Shows the steps of a dialog and which one the user is in. A step that the
 * user has reached shows a check mark and opens again on click; a later step
 * cannot be opened. The steps stay on one row: while not all of them fit, the
 * row scrolls and tells the position of the current step.
 *
 * Only the header of the Material stepper is used; the dialog renders the
 * content of the current step. An optional `#subLabel` template renders a
 * second line under the label of a step, given the index of the step.
 */
@Component({
  selector: 'app-config-step-bar',
  standalone: true,
  templateUrl: './step_bar.ng.html',
  styleUrl: './step_bar.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatStepperModule, NgTemplateOutlet],
})
export class ConfigStepBarComponent {
  /** Labels of the steps, in order. */
  readonly steps = input.required<readonly string[]>();
  /** Index of the current step. */
  readonly activeIndex = input.required<number>();
  /** Index of the furthest step that the user has reached. */
  readonly reachedIndex = input.required<number>();

  /** The index of a reached step that the user opens from the steps. */
  readonly stepSelected = output<number>();

  /** Renders the second line of a step, given its index. */
  readonly subLabel =
    contentChild<TemplateRef<{$implicit: number}>>('subLabel');

  /**
   * Per step, whether the user has moved on from it. The stepper opens a step
   * from its header only when every step before it is complete. These are
   * form controls because the stepper checks them at the moment the current
   * step changes, before the inputs of its steps are updated.
   */
  readonly stepControls = computed(() =>
    this.steps().map(
      () => new FormControl(false, {validators: Validators.requiredTrue}),
    ),
  );

  constructor() {
    // Runs before the template is refreshed, so that the steps before a new
    // current step are complete when the stepper moves to it.
    effect(() => {
      const reachedIndex = this.reachedIndex();
      this.stepControls().forEach((control, index) => {
        control.setValue(index < reachedIndex);
      });
    });
  }

  /**
   * Reports a step that the user opened from the steps. The stepper also
   * reports the step it is moved to through `activeIndex`, which is not
   * passed on.
   */
  selectStep(index: number): void {
    if (index !== this.activeIndex()) {
      this.stepSelected.emit(index);
    }
  }
}
