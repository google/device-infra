import {
  ChangeDetectionStrategy,
  Component,
  forwardRef,
  input,
  model,
  output,
} from '@angular/core';
import {ControlValueAccessor, NG_VALUE_ACCESSOR} from '@angular/forms';
import {MatIconModule} from '@angular/material/icon';

/** GM3 toggle switch supporting both signal bindings and ControlValueAccessor. */
@Component({
  selector: 'toggle-switch',
  templateUrl: './toggle_switch.ng.html',
  styleUrl: './toggle_switch.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule],
  providers: [
    {
      provide: NG_VALUE_ACCESSOR,
      useExisting: forwardRef(() => ToggleSwitch),
      multi: true,
    },
  ],
})
export class ToggleSwitch implements ControlValueAccessor {
  readonly checked = model(false);
  readonly disabled = model(false);
  readonly size = input<'small' | 'medium' | 'large'>('medium');
  readonly color = input('');
  readonly label = input('');
  readonly labelPosition = input<'left' | 'right'>('right');
  readonly inputId = input<string | undefined>(undefined);
  readonly ariaLabel = input<string | undefined>(undefined);

  readonly toggle = output<boolean>();

  private onChange = (value: boolean) => {};
  private onTouched = () => {};

  writeValue(value: boolean): void {
    this.checked.set(Boolean(value));
  }

  registerOnChange(fn: (value: boolean) => void): void {
    this.onChange = fn;
  }

  registerOnTouched(fn: () => void): void {
    this.onTouched = fn;
  }

  setDisabledState(isDisabled: boolean): void {
    this.disabled.set(isDisabled);
  }

  onToggle(): void {
    if (this.disabled()) {
      return;
    }

    const next = !this.checked();
    this.checked.set(next);
    this.onChange(next);
    this.onTouched();
    this.toggle.emit(next);
  }

  protected onTrackClick(event: MouseEvent): void {
    // Real clicks land on the full-bleed <input> overlay and trigger its native
    // (change). Only handle synthetic clicks dispatched directly on the track,
    // and prevent an enclosing <label> from re-activating the <input>.
    if (event.target !== event.currentTarget) {
      return;
    }
    event.preventDefault();
    this.onToggle();
  }
}
