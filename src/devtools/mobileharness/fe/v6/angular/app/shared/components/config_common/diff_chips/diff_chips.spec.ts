import {ComponentFixture, TestBed} from '@angular/core/testing';

import {DiffChipsComponent} from './diff_chips';

describe('DiffChipsComponent', () => {
  function render(
    inputs: Record<string, unknown>,
  ): ComponentFixture<DiffChipsComponent> {
    const fixture = TestBed.createComponent(DiffChipsComponent);
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DiffChipsComponent],
    }).compileComponents();
  });

  it('renders all chips with default Removed and Added titles', () => {
    const fixture = render({
      'kept': ['a'],
      'removed': ['b'],
      'added': ['c'],
    });
    const root = fixture.nativeElement as HTMLElement;
    const chips = Array.from(root.querySelectorAll('[data-dc-kind]'));

    expect(chips.map((chip) => chip.textContent?.trim())).toEqual([
      'a',
      '\u2212b',
      '+c',
    ]);
    expect(chips.map((chip) => chip.getAttribute('title'))).toEqual([
      null,
      'Removed',
      'Added',
    ]);
  });

  it('caps each kind past maxPerKind + 1 and focuses the first revealed chip', async () => {
    const added = Array.from({length: 8}, (_, i) => `v${i}`);
    const fixture = render({
      'kept': ['k1', 'k2', 'k3', 'k4', 'k5', 'k6', 'k7'],
      'added': added,
      'maxPerKind': 6,
    });
    const root = fixture.nativeElement as HTMLElement;
    expect(root.querySelectorAll('[data-dc-kind="kept"]').length).toBe(7);
    expect(root.querySelectorAll('[data-dc-kind="added"]').length).toBe(6);

    const more = root.querySelector<HTMLButtonElement>(
      'button[aria-label="Show 2 more added"]',
    )!;
    expect(more.textContent?.trim()).toBe('+2 more');
    more.click();
    fixture.detectChanges();
    await fixture.whenStable();

    const revealed = root.querySelectorAll<HTMLElement>(
      '[data-dc-kind="added"]',
    );
    expect(revealed.length).toBe(8);
    expect(root.querySelector('.dc-more')).toBeNull();
    expect(document.activeElement).toBe(revealed[6]);
  });

  it('summarizes kept values above 3 with keptWord and sets long-value tooltips', () => {
    const longValue = 'x'.repeat(41);
    const fixture = render({
      'kept': ['a', 'b', 'c', 'd'],
      'removed': ['short'],
      'added': [longValue],
      'keptWord': 'owner',
      'clampLines': true,
    });
    const root = fixture.nativeElement as HTMLElement;

    expect(root.classList).toContain('dc-clamp');
    expect(root.querySelector('.dc-kept-text')?.textContent?.trim()).toBe(
      '4 owners stay',
    );
    expect(root.querySelectorAll('[data-dc-kind="kept"]').length).toBe(0);
    expect(
      root.querySelector('[data-dc-kind="removed"]')?.getAttribute('title'),
    ).toBeNull();
    expect(
      root.querySelector('[data-dc-kind="added"]')?.getAttribute('title'),
    ).toBe(longValue);
  });

  it('prefers opt-in per-value tooltips over clamped and default titles', () => {
    const longValue = 'x'.repeat(41);
    const tooltips = new Map([
      ['Unclaimed', 'mobileharness-device-default-owner'],
    ]);
    const clamped = render({
      'removed': ['Unclaimed', 'short'],
      'added': [longValue],
      'clampLines': true,
      'tooltips': tooltips,
    });
    const clampedTitles = Array.from(
      (clamped.nativeElement as HTMLElement).querySelectorAll('[data-dc-kind]'),
      (chip) => chip.getAttribute('title'),
    );
    expect(clampedTitles).toEqual([
      'mobileharness-device-default-owner',
      null,
      longValue,
    ]);

    const plain = render({
      'kept': ['Unclaimed'],
      'added': ['alice'],
      'tooltips': tooltips,
    });
    const plainTitles = Array.from(
      (plain.nativeElement as HTMLElement).querySelectorAll('[data-dc-kind]'),
      (chip) => chip.getAttribute('title'),
    );
    expect(plainTitles).toEqual([
      'mobileharness-device-default-owner',
      'Added',
    ]);
  });
});
