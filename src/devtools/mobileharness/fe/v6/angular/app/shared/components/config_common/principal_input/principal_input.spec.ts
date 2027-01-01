import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigPrincipalInputComponent} from './principal_input';
import {
  getPrincipalError,
  getPrincipalLabel,
  isUnclaimedOwners,
  parsePrincipals,
  PLACEHOLDER_EXECUTOR,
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
    const live = support.querySelector('[aria-live="polite"]')!;
    expect(support.textContent?.trim()).toBe(
      'Use letters, numbers, dots, dashes and underscores.',
    );
    expect(live.textContent?.trim()).toBe(
      'Use letters, numbers, dots, dashes and underscores.',
    );
    expect(getInput(fixture).getAttribute('aria-invalid')).toBe('true');
  });

  it('strips placeholders by default and preserves them when keepPlaceholders is true', () => {
    const placeholders = [PLACEHOLDER_OWNER, PLACEHOLDER_EXECUTOR];
    const stripping = render({'values': placeholders});
    typeText(stripping, 'alice');
    expect(stripping.componentInstance.effectiveValues()).toEqual(['alice']);
    expect(stripping.componentInstance.commit()).toBeTrue();
    expect(stripping.componentInstance.values()).toEqual(['alice']);

    stripping.componentInstance.setValues(placeholders);
    stripping.componentInstance.add('bob');
    expect(stripping.componentInstance.values()).toEqual(['bob']);

    const keeping = render({'values': placeholders, 'keepPlaceholders': true});
    typeText(keeping, 'alice');
    expect(keeping.componentInstance.effectiveValues()).toEqual([
      PLACEHOLDER_OWNER,
      PLACEHOLDER_EXECUTOR,
      'alice',
    ]);
    expect(keeping.componentInstance.commit()).toBeTrue();
    expect(keeping.componentInstance.values()).toEqual([
      PLACEHOLDER_OWNER,
      PLACEHOLDER_EXECUTOR,
      'alice',
    ]);

    keeping.componentInstance.add('bob');
    expect(keeping.componentInstance.values()).toEqual([
      PLACEHOLDER_OWNER,
      PLACEHOLDER_EXECUTOR,
      'alice',
      'bob',
    ]);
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
    const live = support.querySelector('[aria-live="polite"]')!;
    expect(support.textContent?.trim()).toBe(
      '100 names. Added to each device.',
    );
    expect(live.textContent?.trim()).toBe('');

    typeText(fixture, 'user-100');

    expect(fixture.componentInstance.isOverLimit()).toBeTrue();
    expect(fixture.componentInstance.problem()).toBe(
      '101 names. The limit is 100.',
    );
    expect(support.textContent?.trim()).toBe('101 names. The limit is 100.');
    expect(support.querySelector('[aria-live="polite"]')).toBe(live);
    expect(live.textContent?.trim()).toBe('101 names. The limit is 100.');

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

  it('keeps commit errors when removing a chip until pending text changes', () => {
    const checkFixture = render({
      'values': ['alice'],
      'check': (name: string) =>
        name === 'bob' ? 'bob is not allowed.' : '',
    });
    typeText(checkFixture, 'bob ');
    expect(checkFixture.componentInstance.problem()).toBe(
      'bob is not allowed.',
    );

    (checkFixture.nativeElement as HTMLElement)
      .querySelector<HTMLButtonElement>('button[aria-label="Remove alice"]')!
      .click();
    checkFixture.detectChanges();

    expect(checkFixture.componentInstance.values()).toEqual([]);
    expect(checkFixture.componentInstance.problem()).toBe(
      'bob is not allowed.',
    );
    expect(getInput(checkFixture).getAttribute('aria-invalid')).toBe('true');

    const syntaxFixture = render({'values': ['alice']});
    typeText(syntaxFixture, 'bad!name ');
    (syntaxFixture.nativeElement as HTMLElement)
      .querySelector<HTMLButtonElement>('button[aria-label="Remove alice"]')!
      .click();
    syntaxFixture.detectChanges();

    expect(getInput(syntaxFixture).getAttribute('aria-invalid')).toBe('true');
    expect(
      (syntaxFixture.nativeElement as HTMLElement)
        .querySelector('.cpi-support')
        ?.textContent?.trim(),
    ).toBe('Use letters, numbers, dots, dashes and underscores.');

    typeText(syntaxFixture, 'carol');
    expect(syntaxFixture.componentInstance.problem()).toBe('');
    expect(getInput(syntaxFixture).getAttribute('aria-invalid')).toBeNull();
  });

  it('rejects autocomplete options that fail check validation', async () => {
    const fixture = render({
      'suggestions': [{name: 'blocked-user'}],
      'check': (name: string) =>
        name === 'blocked-user' ? 'blocked-user is missing.' : '',
    });
    const input = getInput(fixture);
    input.focus();
    input.dispatchEvent(new Event('focusin'));
    fixture.detectChanges();
    await fixture.whenStable();

    document.querySelector<HTMLElement>('.cpi-option')!.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.componentInstance.values()).toEqual([]);
    expect(fixture.componentInstance.pendingText()).toBe('blocked-user');
    expect(input.value).toBe('blocked-user');
    expect(fixture.componentInstance.problem()).toBe(
      'blocked-user is missing.',
    );
  });

  it('restores focus when removing a focused chip and renders duplicates', async () => {
    const fixture = render({'values': ['alice', 'bob', 'carol']});
    const root = fixture.nativeElement as HTMLElement;
    const removeButtons = () =>
      Array.from(
        root.querySelectorAll<HTMLButtonElement>('.cpi-chip-remove'),
      );

    removeButtons()[0].focus();
    removeButtons()[0].click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(document.activeElement).toBe(removeButtons()[0]);
    expect(removeButtons()[0].getAttribute('aria-label')).toBe('Remove bob');

    removeButtons()[1].focus();
    removeButtons()[1].click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(document.activeElement).toBe(removeButtons()[0]);

    removeButtons()[0].click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(document.activeElement).toBe(getInput(fixture));

    const dupFixture = render({'values': ['alice', 'alice']});
    expect(
      (dupFixture.nativeElement as HTMLElement).querySelectorAll('.cpi-chip')
        .length,
    ).toBe(2);
  });
});
