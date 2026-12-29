import {ComponentFixture, TestBed} from '@angular/core/testing';

import {PrincipalUsage} from '../../../../core/models/device_config_models';
import {PLACEHOLDER_OWNER} from '../principal_input/principal_input_utils';
import {ConfigPrincipalsTableComponent} from './principals_table';

describe('ConfigPrincipalsTableComponent', () => {
  function render(
    inputs: Record<string, unknown>,
  ): ComponentFixture<ConfigPrincipalsTableComponent> {
    const fixture = TestBed.createComponent(ConfigPrincipalsTableComponent);
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ConfigPrincipalsTableComponent],
    }).compileComponents();
  });

  it('renders the empty sentence when no target has a principal', () => {
    const fixture = render({'usages': [], 'totalCount': 4, 'emptyCount': 4});
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('.cpt-intro')?.textContent?.trim()).toBe(
      'None of the 4 devices has owners.',
    );
    expect(root.querySelector('.cpt-table')).toBeNull();

    const zero = render({'usages': [], 'totalCount': 0, 'emptyCount': 0});
    expect(
      (zero.nativeElement as HTMLElement)
        .querySelector('.cpt-intro')
        ?.textContent?.trim(),
    ).toBe('');
  });

  it('uses singular empty copy for one selected target without blocked peers', () => {
    const fixture = render({'usages': [], 'totalCount': 1, 'emptyCount': 1});
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('.cpt-intro')?.textContent?.trim()).toBe(
      'The selected device has no owners.',
    );
  });

  it('uses updatable singular empty copy when other selected targets are blocked', () => {
    const fixture = render({
      'usages': [],
      'totalCount': 1,
      'emptyCount': 1,
      'hasBlocked': true,
      'noun': 'host',
      'plural': 'host admins',
    });
    const root = fixture.nativeElement as HTMLElement;

    expect(root.querySelector('.cpt-intro')?.textContent?.trim()).toBe(
      'The host that can be updated has no host admins.',
    );
  });

  it('orders empty and Unclaimed first and disables no-op rows in add mode', () => {
    const usages: PrincipalUsage[] = [
      {principal: 'alice', targetCount: 5},
      {principal: 'bob', targetCount: 2},
      {principal: PLACEHOLDER_OWNER, targetCount: 1},
    ];
    const fixture = render({
      'usages': usages,
      'totalCount': 5,
      'emptyCount': 1,
      'unclaimedCount': 1,
      'mode': 'add',
    });
    const root = fixture.nativeElement as HTMLElement;
    const rows = Array.from(root.querySelectorAll('.cpt-row')).slice(1);
    expect(
      rows.map((row) => row.firstElementChild?.textContent?.trim()),
    ).toEqual(['No owners', 'Unclaimed', 'alice', 'bob']);
    expect(rows[1].getAttribute('title')).toBe(PLACEHOLDER_OWNER);
    expect(rows[1].getAttribute('aria-disabled')).toBe('true');
    expect(rows[2].getAttribute('aria-disabled')).toBe('true');
    expect(rows[3].getAttribute('aria-disabled')).toBe('false');
    expect(root.querySelector('.cpt-use-all')?.getAttribute('aria-hidden')).toBe(
      'true',
    );

    (rows[2] as HTMLButtonElement).click();
    (rows[3] as HTMLButtonElement).click();
    fixture.detectChanges();

    expect(fixture.componentInstance.selectedValues()).toEqual(['bob']);
    expect(rows[3].getAttribute('aria-pressed')).toBe('true');
    expect(rows[3].querySelector('.cpt-use')?.textContent?.trim()).toBe('check');

    (rows[3] as HTMLButtonElement).click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedValues()).toEqual([]);
  });

  it('enables Unclaimed and Use all in remove mode and omits Unclaimed when hidden', () => {
    const usages: PrincipalUsage[] = [
      {principal: 'alice', targetCount: 3},
      {principal: 'bob', targetCount: 2},
    ];
    const fixture = render({
      'usages': usages,
      'totalCount': 3,
      'unclaimedCount': 1,
      'mode': 'remove',
      'noun': 'host',
      'singular': 'host admin',
      'plural': 'host admins',
    });
    const root = fixture.nativeElement as HTMLElement;
    expect(root.querySelector('.cpt-head')?.textContent).toContain('Host admin');
    expect(root.querySelector('.cpt-head')?.textContent).toContain('Hosts');

    const buttons = Array.from(
      root.querySelectorAll<HTMLButtonElement>('button.cpt-row'),
    );
    buttons[0].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedValues()).toEqual([
      PLACEHOLDER_OWNER,
    ]);

    buttons[1].click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedValues()).toEqual(['alice']);

    const useAll = root.querySelector<HTMLButtonElement>('.cpt-use-all')!;
    expect(useAll.getAttribute('aria-hidden')).toBeNull();
    useAll.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.selectedValues()).toEqual(['alice', 'bob']);

    fixture.componentRef.setInput('showUnclaimed', false);
    fixture.detectChanges();
    expect(root.querySelectorAll('button.cpt-row').length).toBe(2);
  });

  it('adds fixed-height scroll, filter, and live count above 8 rows', () => {
    const usages: PrincipalUsage[] = Array.from({length: 8}, (_, i) => ({
      principal: `user-${i}`,
      targetCount: 1,
    }));
    const fixture = render({
      'usages': usages,
      'totalCount': 10,
      'emptyCount': 2,
    });
    const root = fixture.nativeElement as HTMLElement;
    const note = root.querySelector('.cpt-note')!;
    expect(
      root.querySelector('.cpt-body')?.classList.contains('cpt-scroll'),
    ).toBeTrue();
    expect(note.getAttribute('aria-live')).toBe('polite');
    expect(note.textContent?.trim()).toBe('8 owners');

    const filter = root.querySelector<HTMLInputElement>(
      'input[aria-label="Filter owners"]',
    )!;
    filter.value = 'no owners';
    filter.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(note.textContent?.trim()).toBe('1 match');

    filter.value = 'zzz';
    filter.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(note.textContent?.trim()).toBe('0 matches');
    expect(
      (root.querySelector('.cpt-empty') as HTMLElement).hidden,
    ).toBeFalse();
  });
});
