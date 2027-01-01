import {ComponentFixture, TestBed} from '@angular/core/testing';

import {
  ConfigLimitFieldComponent,
  MAX_REBOOT_LIMIT,
  parseRebootLimit,
  REBOOT_LIMITS,
} from './limit_field';

describe('parseRebootLimit', () => {
  it('accepts plain and grouped-in-threes whole numbers up to int32 max', () => {
    expect(parseRebootLimit('  ')).toEqual({kind: 'empty'});
    expect(parseRebootLimit('0')).toEqual({kind: 'valid', value: 0});
    expect(parseRebootLimit('1,000,000')).toEqual({
      kind: 'valid',
      value: 1000000,
    });
    expect(parseRebootLimit('10 000')).toEqual({kind: 'valid', value: 10000});
    expect(parseRebootLimit('2,147,483,647')).toEqual({
      kind: 'valid',
      value: MAX_REBOOT_LIMIT,
    });
    expect(parseRebootLimit('2147483648')).toEqual({kind: 'overflow'});
    expect(parseRebootLimit(',,,')).toEqual({kind: 'invalid'});
    expect(parseRebootLimit('10,00')).toEqual({kind: 'invalid'});
    expect(parseRebootLimit('1,000 000')).toEqual({kind: 'invalid'});
    expect(parseRebootLimit('-1')).toEqual({kind: 'invalid'});
    expect(parseRebootLimit('1.5')).toEqual({kind: 'invalid'});
  });
});

describe('ConfigLimitFieldComponent', () => {
  function render(
    inputs: Record<string, unknown>,
  ): ComponentFixture<ConfigLimitFieldComponent> {
    const fixture = TestBed.createComponent(ConfigLimitFieldComponent);
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture;
  }

  function typeText(
    fixture: ComponentFixture<ConfigLimitFieldComponent>,
    text: string,
  ): void {
    const input = (fixture.nativeElement as HTMLElement).querySelector(
      'input',
    )!;
    input.value = text;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ConfigLimitFieldComponent],
    }).compileComponents();
  });

  it('shows exact labels, descriptions, and disables Use default at default', () => {
    const fixture = render({'kind': 'fails', 'value': 5});
    const root = fixture.nativeElement as HTMLElement;
    const support = root.querySelector('.clf-support')!;
    const reset = root.querySelector<HTMLButtonElement>('.clf-default')!;

    expect(root.querySelector('.clf-label')?.textContent?.trim()).toBe(
      'Failed tests in a row (max_consecutive_fail)',
    );
    expect(support.textContent?.trim()).toBe(
      'Default. Reboots after 5 failed tests in a row.',
    );
    expect(reset.disabled).toBeTrue();

    typeText(fixture, '0');
    expect(support.textContent?.trim()).toBe(
      'Reboots after every test, passed or failed.',
    );
    expect(reset.disabled).toBeFalse();

    typeText(fixture, '1');
    expect(support.textContent?.trim()).toBe(
      'Reboots after 1 failed test in a row (default 5).',
    );
    expect(REBOOT_LIMITS.fails.chip(2)).toBe('2 failed tests in a row');

    reset.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.value()).toBe(5);
    expect(reset.disabled).toBeTrue();
    expect(document.activeElement).toBe(root.querySelector('input'));
  });

  it('preserves grouped and invalid text and supports optional emptyText', () => {
    const fixture = render({
      'kind': 'tests',
      'value': null,
      'emptyText': 'Leave empty to keep current.',
    });
    const root = fixture.nativeElement as HTMLElement;
    const input = root.querySelector('input')!;
    const support = root.querySelector('.clf-support')!;
    const live = support.querySelector('[aria-live="polite"]')!;

    expect(root.querySelector('.clf-label')?.textContent?.trim()).toBe(
      'Tests between reboots (max_consecutive_test)',
    );
    expect(input.placeholder).toBe('Keep current');
    expect(fixture.componentInstance.hasProblem()).toBeFalse();
    expect(support.textContent?.trim()).toBe('Leave empty to keep current.');
    expect(live.textContent?.trim()).toBe('');

    typeText(fixture, '1,000');
    expect(fixture.componentInstance.value()).toBe(1000);
    expect(input.value).toBe('1,000');
    expect(support.textContent?.trim()).toBe(
      'Reboots every 1,000 tests (default 10,000).',
    );

    typeText(fixture, '10,00');
    expect(fixture.componentInstance.value()).toBeNull();
    expect(fixture.componentInstance.hasProblem()).toBeTrue();
    expect(input.value).toBe('10,00');
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(support.textContent?.trim()).toBe(
      'Enter a whole number, 0 or higher.',
    );
    expect(support.querySelector('[aria-live="polite"]')).toBe(live);
    expect(live.textContent?.trim()).toBe(
      'Enter a whole number, 0 or higher.',
    );

    typeText(fixture, '2,147,483,648');
    expect(support.textContent?.trim()).toBe(
      'Enter a number up to 2,147,483,647.',
    );

    fixture.componentInstance.set(null);
    fixture.detectChanges();
    expect(input.value).toBe('');
    expect(fixture.componentInstance.hasProblem()).toBeFalse();

    fixture.componentRef.setInput('emptyText', '');
    fixture.detectChanges();
    expect(fixture.componentInstance.hasProblem()).toBeTrue();
    expect(support.textContent?.trim()).toBe(
      'Enter a number, or use the default.',
    );
  });

  it('sets aria-invalid when mounted initially invalid and clears when valid', async () => {
    const fixture = render({'kind': 'fails', 'value': null});
    await fixture.whenStable();
    fixture.detectChanges();
    const input = (fixture.nativeElement as HTMLElement).querySelector(
      'input',
    )!;

    expect(input.getAttribute('aria-invalid')).toBe('true');

    typeText(fixture, '5');
    await fixture.whenStable();
    fixture.detectChanges();

    expect(input.getAttribute('aria-invalid')).toBe('false');
  });

  it('honors minValue, overridden defaultValue, and keeps grouping on maxValue change', () => {
    const fails = render({
      'kind': 'fails',
      'value': 3,
      'defaultValue': 3,
      'minValue': 1,
    });
    const failsRoot = fails.nativeElement as HTMLElement;
    const failsSupport = failsRoot.querySelector('.clf-support')!;
    const failsReset =
      failsRoot.querySelector<HTMLButtonElement>('.clf-default')!;

    expect(failsReset.disabled).toBeTrue();
    expect(failsSupport.textContent?.trim()).toBe(
      'Default. Reboots after 3 failed tests in a row.',
    );

    typeText(fails, '5');
    expect(failsReset.disabled).toBeFalse();
    expect(failsSupport.textContent?.trim()).toBe(
      'Reboots after 5 failed tests in a row (default 3).',
    );

    typeText(fails, '0');
    expect(failsSupport.textContent?.trim()).toBe(
      'Enter a whole number, 1 or higher.',
    );

    const tests = render({
      'kind': 'tests',
      'value': 500,
      'defaultValue': 500,
    });
    const testsRoot = tests.nativeElement as HTMLElement;
    expect(testsRoot.querySelector('.clf-support')?.textContent?.trim()).toBe(
      'Default. Reboots every 500 tests.',
    );

    typeText(tests, '1,000');
    expect(testsRoot.querySelector('.clf-support')?.textContent?.trim()).toBe(
      'Reboots every 1,000 tests (default 500).',
    );

    tests.componentRef.setInput('maxValue', 500);
    tests.detectChanges();

    expect(tests.componentInstance.rawText()).toBe('1,000');
    expect(testsRoot.querySelector('input')!.value).toBe('1,000');
    expect(tests.componentInstance.hasProblem()).toBeTrue();
    expect(tests.componentInstance.parsedValue()).toBeNull();
  });
});
