import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {Stability} from './stability';

describe('Stability Component', () => {
  let fixture: ComponentFixture<Stability>;
  let component: Stability;
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [
        Stability,
        NoopAnimationsModule, // This makes test faster and more stable.
      ],
      providers: [provideRouter([])],
    }).compileComponents();

    fixture = TestBed.createComponent(Stability);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should be created', () => {
    expect(component).toBeTruthy();
  });

  describe('Editability', () => {
    it('should enable inputs when editable is true', async () => {
      fixture.componentRef.setInput('uiStatus', {
        visible: true,
        editability: {editable: true},
      });
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();

      const inputs = fixture.nativeElement.querySelectorAll('input');
      expect(inputs.length).toBe(2);
      inputs.forEach((input: HTMLInputElement) => {
        expect(input.disabled).toBeFalse();
      });
    });

    it('should disable inputs when editable is false', async () => {
      fixture.componentRef.setInput('uiStatus', {
        visible: true,
        editability: {editable: false},
      });
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();

      const inputs = fixture.nativeElement.querySelectorAll('input');
      expect(inputs.length).toBe(2);
      inputs.forEach((input: HTMLInputElement) => {
        expect(input.disabled).toBeTrue();
      });
    });

    it('should disable inputs when editable is undefined (omitted)', async () => {
      fixture.componentRef.setInput('uiStatus', {
        visible: true,
        editability: {}, // editable is undefined
      });
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();

      const inputs = fixture.nativeElement.querySelectorAll('input');
      expect(inputs.length).toBe(2);
      inputs.forEach((input: HTMLInputElement) => {
        expect(input.disabled).toBeTrue();
      });
    });
  });

  describe('Change emissions', () => {
    it('should emit settingsChange when numeric inputs change', async () => {
      const initialSettings = {
        maxConsecutiveFail: 5,
        maxConsecutiveTest: 10000,
      };
      component.settings = initialSettings;
      fixture.componentRef.setInput('uiStatus', {
        visible: true,
        editability: {editable: true},
      });
      fixture.changeDetectorRef.markForCheck();
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();

      const emitSpy = spyOn(component.settingsChange, 'emit');
      const inputs = fixture.nativeElement.querySelectorAll(
        'input',
      ) as NodeListOf<HTMLInputElement>;

      inputs[0].value = '8';
      inputs[0].dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(emitSpy).toHaveBeenCalledWith({
        maxConsecutiveFail: 8,
        maxConsecutiveTest: 10000,
      });
      expect(initialSettings.maxConsecutiveFail).toBe(5);

      inputs[1].value = '20000';
      inputs[1].dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(emitSpy).toHaveBeenCalledWith({
        maxConsecutiveFail: 8,
        maxConsecutiveTest: 20000,
      });

      inputs[0].value = '0';
      inputs[0].dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(emitSpy).toHaveBeenCalledWith({
        maxConsecutiveFail: 0,
        maxConsecutiveTest: 20000,
      });

      inputs[0].value = '';
      inputs[0].dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(emitSpy).toHaveBeenCalledWith({
        maxConsecutiveFail: undefined,
        maxConsecutiveTest: 20000,
      });

      inputs[0].value = '-1';
      inputs[0].dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(emitSpy).toHaveBeenCalledWith({
        maxConsecutiveFail: -1,
        maxConsecutiveTest: 20000,
      });

      inputs[1].value = '';
      inputs[1].dispatchEvent(new Event('input'));
      fixture.detectChanges();
      expect(emitSpy).toHaveBeenCalledWith({
        maxConsecutiveFail: -1,
        maxConsecutiveTest: undefined,
      });
    });
  });
});
