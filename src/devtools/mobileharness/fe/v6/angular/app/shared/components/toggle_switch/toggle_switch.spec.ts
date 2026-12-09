import {ChangeDetectionStrategy, Component} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {FormControl, FormGroup, ReactiveFormsModule} from '@angular/forms';
import {provideNoopAnimations} from '@angular/platform-browser/animations';

import {ToggleSwitch} from './toggle_switch';

@Component({
  imports: [ToggleSwitch, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <form [formGroup]="form">
      <label class="outer-row">
        <span>Enable setting</span>
        <toggle-switch
          inputId="test-toggle"
          ariaLabel="Enable setting"
          formControlName="toggle"
        />
      </label>
    </form>
  `,
})
class TestHostComponent {
  form = new FormGroup({
    toggle: new FormControl(false),
  });
}

describe('ToggleSwitch Component', () => {
  let component: ToggleSwitch;
  let fixture: ComponentFixture<ToggleSwitch>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ToggleSwitch],
      providers: [provideNoopAnimations()],
    }).compileComponents();

    fixture = TestBed.createComponent(ToggleSwitch);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should be created', () => {
    expect(component).toBeTruthy();
  });

  it('should update form control value on track click, input click, and programmatic write', async () => {
    TestBed.resetTestingModule();
    await TestBed.configureTestingModule({
      imports: [TestHostComponent],
      providers: [provideNoopAnimations()],
    }).compileComponents();

    const hostFixture = TestBed.createComponent(TestHostComponent);
    const hostComponent = hostFixture.componentInstance;
    hostFixture.detectChanges();

    const toggleEl: HTMLElement =
      hostFixture.nativeElement.querySelector('.toggle-switch');
    const inputEl: HTMLInputElement =
      hostFixture.nativeElement.querySelector('#test-toggle');

    expect(hostComponent.form.get('toggle')?.value).toBeFalse();
    expect(hostComponent.form.get('toggle')?.touched).toBeFalse();
    expect(inputEl.getAttribute('aria-label')).toBe('Enable setting');

    toggleEl.click();
    hostFixture.detectChanges();
    expect(hostComponent.form.get('toggle')?.value).toBeTrue();
    expect(hostComponent.form.get('toggle')?.touched).toBeTrue();
    expect(toggleEl.classList.contains('toggle-switch--checked')).toBeTrue();

    // Clicking the native checkbox inside an outer <label> toggles once.
    inputEl.click();
    hostFixture.detectChanges();
    expect(hostComponent.form.get('toggle')?.value).toBeFalse();
    expect(toggleEl.classList.contains('toggle-switch--checked')).toBeFalse();

    // Clicking the outer <label> text toggles once via the native checkbox.
    hostFixture.nativeElement.querySelector('.outer-row > span').click();
    hostFixture.detectChanges();
    expect(hostComponent.form.get('toggle')?.value).toBeTrue();
    expect(toggleEl.classList.contains('toggle-switch--checked')).toBeTrue();

    // Programmatic FormControl updates reflect under OnPush.
    hostComponent.form.controls.toggle.setValue(false);
    hostFixture.detectChanges();
    expect(toggleEl.classList.contains('toggle-switch--checked')).toBeFalse();

    // Disabling the FormControl updates disabled state and blocks toggles.
    hostComponent.form.controls.toggle.disable();
    hostFixture.detectChanges();
    expect(toggleEl.classList.contains('toggle-switch--disabled')).toBeTrue();
    expect(inputEl.disabled).toBeTrue();
    toggleEl.click();
    hostFixture.detectChanges();
    expect(hostComponent.form.controls.toggle.value).toBeFalse();

    hostComponent.form.controls.toggle.enable();
    hostFixture.detectChanges();
    expect(toggleEl.classList.contains('toggle-switch--disabled')).toBeFalse();
    expect(inputEl.disabled).toBeFalse();
  });
});
