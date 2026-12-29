import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigPrincipalInputComponent} from './principal_input';
import {
  getPrincipalError,
  getPrincipalLabel,
  isUnclaimedOwners,
  parsePrincipals,
  PLACEHOLDER_OWNER,
  PrincipalSuggestion,
} from './principal_input_utils';

describe('principal_input_utils', () => {
  it('parses delimiters, strips @google.com, and identifies unclaimed owners', () => {
    expect(
      parsePrincipals(' alice@google.com, bob; mdb:team-1\ncarol@GOOGLE.COM '),
    ).toEqual(['alice', 'bob', 'mdb:team-1', 'carol']);
    expect(isUnclaimedOwners([])).toBeFalse();
    expect(isUnclaimedOwners([PLACEHOLDER_OWNER])).toBeTrue();
    expect(isUnclaimedOwners([PLACEHOLDER_OWNER, 'alice'])).toBeFalse();
    expect(getPrincipalLabel(PLACEHOLDER_OWNER)).toBe('Unclaimed');
  });

  it('validates length, characters, slash prefixes, and reserved public name', () => {
    expect(getPrincipalError('user:alice_1.test-2')).toBe('');
    expect(getPrincipalError('a'.repeat(128))).toBe('');
    expect(getPrincipalError('a'.repeat(129))).toBe(
      'Names can have up to 128 characters.',
    );
    expect(getPrincipalError('mdb/lab-team')).toBe(
      'Write mdb: instead of mdb/, or leave the prefix out.',
    );
    expect(getPrincipalError('user/public')).toBe(
      'Use letters, numbers, dots, dashes and underscores.',
    );
    expect(getPrincipalError('bad!name')).toBe(
      'Use letters, numbers, dots, dashes and underscores.',
    );
    expect(getPrincipalError('PUBLIC', 'owner')).toBe(
      '"public" can\u2019t be an owner. Leave Owners empty instead.',
    );
    expect(getPrincipalError('user:public', 'executor')).toBe(
      '"public" can\u2019t be an executor.',
    );
    expect(getPrincipalError('mdb:Public', 'host_admin')).toBe(
      '"public" can\u2019t be a host admin. Leave Host admins empty instead.',
    );
  });
});

describe('ConfigPrincipalInputComponent', () => {
  function render(
    inputs: Record<string, unknown> = {},
  ): ComponentFixture<ConfigPrincipalInputComponent> {
    const fixture = TestBed.createComponent(ConfigPrincipalInputComponent);
    fixture.componentRef.setInput('label', 'owners');
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture;
  }

  function getInput(
    fixture: ComponentFixture<ConfigPrincipalInputComponent>,
  ): HTMLInputElement {
    return (fixture.nativeElement as HTMLElement).querySelector('input')!;
  }

  function typeText(
    fixture: ComponentFixture<ConfigPrincipalInputComponent>,
    text: string,
  ): void {
    const input = getInput(fixture);
    input.value = text;
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ConfigPrincipalInputComponent],
    }).compileComponents();
  });

  it('commits on delimiter, replaces placeholder, and stops at first invalid name', () => {
    const fixture = render({'values': [PLACEHOLDER_OWNER]});
    const root = fixture.nativeElement as HTMLElement;
    const chip = root.querySelector('.cpi-chip')!;
    expect(chip.getAttribute('title')).toBe(PLACEHOLDER_OWNER);
    expect(chip.textContent).toContain('Unclaimed');

    typeText(fixture, 'alice@google.com bad!name bob ');

    expect(fixture.componentInstance.values()).toEqual(['alice']);
    expect(getInput(fixture).value).toBe('bad!name bob');
    const support = root.querySelector('.cpi-support')!;
    expect(support.textContent?.trim()).toBe(
      'Use letters, numbers, dots, dashes and underscores.',
    );
    expect(support.getAttribute('aria-live')).toBe('polite');
    expect(getInput(fixture).getAttribute('aria-invalid')).toBe('true');
  });

  it('deduplicates case-insensitively, pops on Backspace, and keeps Clear space', () => {
    const fixture = render({'values': ['Alice']});
    const root = fixture.nativeElement as HTMLElement;
    const clearBtn = root.querySelector<HTMLButtonElement>('.cpi-clear')!;
    expect(clearBtn.getAttribute('aria-hidden')).toBe('true');
    expect(clearBtn.getAttribute('tabindex')).toBe('-1');

    typeText(fixture, 'alice, bob');
    getInput(fixture).dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter'}),
    );
    fixture.detectChanges();

    expect(fixture.componentInstance.values()).toEqual(['Alice', 'bob']);
    expect(clearBtn.getAttribute('aria-hidden')).toBeNull();

    getInput(fixture).dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Backspace'}),
    );
    fixture.detectChanges();
    expect(fixture.componentInstance.values()).toEqual(['Alice']);

    fixture.componentInstance.add('carol');
    fixture.detectChanges();
    clearBtn.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.values()).toEqual([]);
  });

  it('enforces the 100-name cap including pending text and allows uncapped mode', () => {
    const hundred = Array.from({length: 100}, (_, i) => `user-${i}`);
    const fixture = render({
      'values': hundred,
      'showCountAbove': 10,
      'support': {text: 'Added to each device.'},
    });
    const support = (fixture.nativeElement as HTMLElement).querySelector(
      '.cpi-support',
    )!;
    expect(support.textContent?.trim()).toBe(
      '100 names. Added to each device.',
    );
    expect(support.getAttribute('aria-live')).toBe('off');

    typeText(fixture, 'user-100');

    expect(fixture.componentInstance.isOverLimit()).toBeTrue();
    expect(fixture.componentInstance.problem()).toBe(
      '101 names. The limit is 100.',
    );
    expect(support.textContent?.trim()).toBe('101 names. The limit is 100.');
    expect(support.getAttribute('aria-live')).toBe('polite');

    fixture.componentRef.setInput('maxNames', null);
    fixture.detectChanges();
    expect(fixture.componentInstance.isOverLimit()).toBeFalse();
    expect(fixture.componentInstance.problem()).toBe('');
  });

  it('runs custom check and validate hooks and commits multi-line pastes', () => {
    const fixture = render({
      'check': (name: string) =>
        name === 'alice' ? '' : `${name} is missing.`,
    });
    const input = getInput(fixture);
    const data = new DataTransfer();
    data.setData('text/plain', 'alice\nbob');
    input.dispatchEvent(
      new ClipboardEvent('paste', {clipboardData: data, cancelable: true}),
    );
    fixture.detectChanges();

    expect(fixture.componentInstance.values()).toEqual(['alice']);
    expect(input.value).toBe('bob');
    expect(fixture.componentInstance.problem()).toBe('bob is missing.');
  });

  it('filters up to 6 untaken suggestions and applies bounded height class', async () => {
    const suggestions: PrincipalSuggestion[] = Array.from(
      {length: 8},
      (_, i) => ({name: `team-${i}`, meta: `${i + 1} devices`}),
    );
    const fixture = render({
      'values': ['TEAM-0'],
      'suggestions': suggestions,
      'bounded': true,
    });
    const input = getInput(fixture);
    input.focus();
    input.dispatchEvent(new Event('focusin'));
    fixture.detectChanges();
    await fixture.whenStable();

    const options = Array.from(
      document.querySelectorAll<HTMLElement>('.cpi-option'),
    );
    expect(options.length).toBe(6);
    expect(options[0].textContent).toContain('team-1');
    expect(options[0].textContent).toContain('2 devices');
    expect(
      (fixture.nativeElement as HTMLElement)
        .querySelector('.cpi-chipbox')
        ?.classList.contains('cpi-bounded'),
    ).toBeTrue();

    options[0].click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(fixture.componentInstance.values()).toEqual(['TEAM-0', 'team-1']);
    expect(input.value).toBe('');
  });
});
