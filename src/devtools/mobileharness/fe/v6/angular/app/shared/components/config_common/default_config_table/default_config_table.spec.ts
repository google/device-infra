import {ComponentFixture, TestBed} from '@angular/core/testing';

import {DimensionList} from '../../../../core/models/device_config_models';
import {PLACEHOLDER_OWNER} from '../principal_input/principal_input_utils';
import {
  buildDefaultConfigItems,
  ConfigDefaultConfigTableComponent,
  DefaultConfigItem,
  hasSameConfigValues,
} from './default_config_table';

describe('default_config_table helpers', () => {
  it('builds ordered items with placeholders stripped and empty dimensions', () => {
    const empty = buildDefaultConfigItems({
      owners: [PLACEHOLDER_OWNER],
      maxConsecutiveFail: 5,
      maxConsecutiveTest: null,
    });
    expect(empty.map((item) => item.key)).toEqual([
      'owners',
      'executors',
      'wifi',
      'dimensions',
      'fails',
      'tests',
    ]);
    expect(empty[0].values).toEqual([]);
    expect(empty[0].hint).toBe('Same as host admins');
    expect(empty[2].none).toBe('Not set');
    expect(empty[4].values).toEqual(['5']);
    expect(empty[5].invalid).toBeTrue();
    expect(empty[5].none).toBe('Not a valid number');

    const populated = buildDefaultConfigItems({
      owners: ['alice'],
      wifi: {ssid: 'corp-lab', scanSsid: true},
      dimensions: [
        {
          name: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
          values: ['shared'],
        },
        {
          name: 'label',
          dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
          values: ['a', 'b'],
        },
      ],
      maxConsecutiveFail: 3,
      maxConsecutiveTest: 10000,
    });
    expect(populated.map((item) => item.key)).toEqual([
      'owners',
      'executors',
      'wifi',
      'supported:label',
      'required:pool',
      'fails',
      'tests',
    ]);
    expect(populated[2].values).toEqual(['corp-lab (hidden)']);
    expect(populated[6].values).toEqual(['10,000']);
    expect(hasSameConfigValues(['a', 'b'], ['b', 'a'])).toBeTrue();
    expect(hasSameConfigValues(['a', 'a'], ['a', 'b'])).toBeFalse();
    expect(hasSameConfigValues(['a', 'a'], ['a'])).toBeTrue();
    expect(hasSameConfigValues(['A'], ['a'])).toBeFalse();
  });

  it('treats wifi type none as unset, defaults undefined limits, and caps limits', () => {
    const unset = buildDefaultConfigItems({
      wifi: {type: 'none', ssid: 'GoogleGuest'},
    });
    expect(unset[2].values).toEqual([]);
    expect(unset[2].none).toBe('Not set');
    expect(unset[4].values).toEqual(['5']);
    expect(unset[4].invalid).toBeUndefined();
    expect(unset[5].values).toEqual(['10,000']);
    expect(unset[5].invalid).toBeUndefined();

    const bounds = buildDefaultConfigItems({
      maxConsecutiveFail: 2147483647,
      maxConsecutiveTest: 2147483648,
    });
    expect(bounds[4].values).toEqual(['2,147,483,647']);
    expect(bounds[4].invalid).toBeUndefined();
    expect(bounds[5].values).toEqual([]);
    expect(bounds[5].invalid).toBeTrue();
    expect(bounds[5].none).toBe('Not a valid number');
  });
});

describe('ConfigDefaultConfigTableComponent', () => {
  function render(
    inputs: Record<string, unknown>,
  ): ComponentFixture<ConfigDefaultConfigTableComponent> {
    const fixture = TestBed.createComponent(ConfigDefaultConfigTableComponent);
    for (const [key, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(key, value);
    }
    fixture.detectChanges();
    return fixture;
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ConfigDefaultConfigTableComponent],
    }).compileComponents();
  });

  it('truncates past 5 values to 4 and expands in place on +N more', async () => {
    const items: DefaultConfigItem[] = [
      {
        key: 'owners',
        label: 'Owners',
        values: ['u1', 'u2', 'u3', 'u4', 'u5'],
        now: 'owners',
      },
      {
        key: 'executors',
        label: 'Executors',
        values: ['e1', 'e2', 'e3', 'e4', 'e5', 'e6'],
        now: 'executors',
      },
    ];
    const fixture = render({
      'items': items,
      'compare': false,
      'valueTitle': 'Shared value',
    });
    const root = fixture.nativeElement as HTMLElement;
    const headers = Array.from(root.querySelectorAll('thead th'), (th) =>
      th.textContent?.trim(),
    );
    expect(headers).toEqual(['Setting', 'Shared value']);

    const rows = root.querySelectorAll('tbody tr');
    expect(rows[0].querySelector('.dct-more')).toBeNull();
    expect(
      rows[0].querySelector('.dct-text')?.getAttribute('title'),
    ).toBeNull();
    const more = rows[1].querySelector<HTMLButtonElement>('.dct-more')!;
    expect(more.textContent?.trim()).toBe('+2 more');
    expect(more.getAttribute('aria-label')).toBe('Show 2 more executors');
    expect(rows[1].querySelector('.dct-text')?.textContent).not.toContain('e5');
    expect(rows[1].querySelector('.dct-text')?.getAttribute('title')).toBe(
      'e1, e2, e3, e4, e5, e6',
    );

    more.focus();
    more.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(rows[1].querySelector('.dct-more')).toBeNull();
    expect(
      rows[1].querySelector('.dct-text')?.getAttribute('title'),
    ).toBeNull();
    expect(rows[1].querySelector('.dct-text')?.textContent).toContain('e6');
    expect(document.activeElement).toBe(rows[1].querySelector('.dct-text'));

    fixture.componentRef.setInput('items', [
      {...items[0]},
      {
        ...items[1],
        values: ['e1', 'e2', 'e3', 'e4', 'e5', 'e6'],
        changed: true,
      },
    ]);
    fixture.detectChanges();

    expect(rows[1].querySelector('.dct-more')).toBeNull();
    expect(rows[1].querySelector('.dct-text')?.textContent).toContain('e6');
    expect(
      rows[1].querySelector('.dct-text')?.getAttribute('title'),
    ).toBeNull();

    fixture.componentRef.setInput('items', [
      {...items[0]},
      {
        ...items[1],
        values: ['e1', 'e2', 'e3', 'e4', 'e5', 'e7'],
      },
    ]);
    fixture.detectChanges();

    expect(rows[1].querySelector('.dct-more')?.textContent?.trim()).toBe(
      '+2 more',
    );
    expect(rows[1].querySelector('.dct-text')?.textContent).not.toContain('e7');
  });

  it('cuts values past 80 characters to 60 and expands on Show all', async () => {
    const exact80 = 'a'.repeat(80);
    const over80 = `${'b'.repeat(60)}${'c'.repeat(21)}`;
    const items: DefaultConfigItem[] = [
      {
        key: 'supported:exact',
        label: 'exact',
        values: [exact80],
        now: 'exact values',
      },
      {
        key: 'supported:note',
        label: 'note',
        values: [over80],
        now: 'note values',
      },
    ];
    const fixture = render({'items': items, 'compare': false});
    const rows = (fixture.nativeElement as HTMLElement).querySelectorAll(
      'tbody tr',
    );
    const exactText = rows[0].querySelector('.dct-text')!;
    const noteText = rows[1].querySelector('.dct-text')!;

    expect(exactText.textContent?.trim()).toBe(exact80);
    expect(exactText.getAttribute('title')).toBeNull();
    expect(rows[0].querySelector('.dct-more')).toBeNull();

    expect(noteText.textContent?.trim()).toBe(`${'b'.repeat(60)}\u2026`);
    expect(noteText.getAttribute('title')).toBe(over80);
    const showAll = rows[1].querySelector<HTMLButtonElement>('.dct-more')!;
    expect(showAll.textContent?.trim()).toBe('Show all');
    expect(showAll.getAttribute('aria-label')).toBe('Show all note values');

    showAll.focus();
    showAll.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(rows[1].querySelector('.dct-more')).toBeNull();
    expect(noteText.textContent?.trim()).toBe(over80);
    expect(noteText.getAttribute('title')).toBeNull();
    expect(document.activeElement).toBe(noteText);

    fixture.componentRef.setInput('items', [
      {...items[0]},
      {...items[1], values: [over80], changed: true},
    ]);
    fixture.detectChanges();

    expect(rows[1].querySelector('.dct-more')).toBeNull();
    expect(noteText.textContent?.trim()).toBe(over80);

    const nextOver80 = `${'d'.repeat(60)}${'e'.repeat(21)}`;
    fixture.componentRef.setInput('items', [
      {...items[0]},
      {...items[1], values: [nextOver80]},
    ]);
    fixture.detectChanges();

    expect(rows[1].querySelector('.dct-more')?.textContent?.trim()).toBe(
      'Show all',
    );
    expect(noteText.textContent?.trim()).toBe(`${'d'.repeat(60)}\u2026`);
    expect(noteText.getAttribute('title')).toBe(nextOver80);
  });

  it('shows +N more for 6 values with a long first value and expands all in full', async () => {
    const longFirst = `${'x'.repeat(60)}${'y'.repeat(25)}`;
    const values = [longFirst, 'v2', 'v3', 'v4', 'v5', 'v6'];
    const fixture = render({
      'items': [
        {key: 'supported:pool', label: 'pool', values, now: 'pool values'},
      ],
      'compare': false,
    });
    const row = (fixture.nativeElement as HTMLElement).querySelector(
      'tbody tr',
    )!;
    const text = row.querySelector('.dct-text')!;
    const more = row.querySelector<HTMLButtonElement>('.dct-more')!;

    expect(
      Array.from(text.querySelectorAll('.dct-one'), (el) => el.textContent),
    ).toEqual([`${'x'.repeat(60)}\u2026,`, 'v2,', 'v3,', 'v4']);
    expect(text.getAttribute('title')).toBe(values.join(', '));
    expect(more.textContent?.trim()).toBe('+2 more');
    expect(more.getAttribute('aria-label')).toBe('Show 2 more pool values');

    more.focus();
    more.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(row.querySelector('.dct-more')).toBeNull();
    expect(
      Array.from(text.querySelectorAll('.dct-one'), (el) => el.textContent),
    ).toEqual([`${longFirst},`, 'v2,', 'v3,', 'v4,', 'v5,', 'v6']);
    expect(text.getAttribute('title')).toBeNull();
    expect(document.activeElement).toBe(text);
  });

  it('caps title at 2,400 chars, omits it when uncut, and puts dct-one on every value', () => {
    const first = 'm'.repeat(50);
    const second = 'n'.repeat(50);
    const huge = 'z'.repeat(2500);
    const fixture = render({
      'items': [
        {
          key: 'supported:medium',
          label: 'medium',
          values: [first, second],
          now: 'medium values',
        },
        {
          key: 'supported:huge',
          label: 'huge',
          values: [huge],
          now: 'huge values',
        },
      ],
      'compare': false,
    });
    const rows = (fixture.nativeElement as HTMLElement).querySelectorAll(
      'tbody tr',
    );
    const mediumText = rows[0].querySelector('.dct-text')!;
    const mediumSpans = Array.from(mediumText.querySelectorAll('span'));
    const hugeText = rows[1].querySelector('.dct-text')!;

    expect(mediumText.getAttribute('title')).toBeNull();
    expect(rows[0].querySelector('.dct-more')).toBeNull();
    expect(
      mediumSpans.every((span) => span.classList.contains('dct-one')),
    ).toBeTrue();
    expect(mediumSpans.map((span) => span.textContent)).toEqual([
      `${first},`,
      second,
    ]);
    expect(hugeText.getAttribute('title')).toBe(huge.slice(0, 2400));
    expect(hugeText.getAttribute('title')?.length).toBe(2400);
    expect(hugeText.querySelectorAll('span.dct-one').length).toBe(1);
  });

  it('renders drift states, emits openItem, and focuses a differing row', () => {
    const items: DefaultConfigItem[] = [
      {
        key: 'owners',
        label: 'Owners',
        values: ['alice'],
        now: 'owners',
        changed: true,
      },
      {
        key: 'executors',
        label: 'Executors',
        values: [],
        none: 'None',
        now: 'executors',
      },
      {key: 'wifi', label: 'Wi-Fi', values: ['lab'], now: 'Wi-Fi'},
      {
        key: 'supported:pool',
        label: 'pool',
        values: ['p1'],
        now: 'pool values',
      },
    ];
    const fixture = render({'items': items, 'drift': {state: 'loading'}});
    const root = fixture.nativeElement as HTMLElement;
    const states = () =>
      Array.from(root.querySelectorAll('td.dct-state'), (td) =>
        td.textContent?.replace(/\s+/g, ' ').trim(),
      );
    expect(states()).toEqual([
      'Not saved yet',
      '',
      'Comparing\u2026',
      'Comparing\u2026',
    ]);

    const opened =
      jasmine.createSpy<(item: DefaultConfigItem) => void>('opened');
    fixture.componentInstance.openItem.subscribe(opened);
    fixture.componentRef.setInput('drift', {
      state: 'ready',
      deviceCount: 3,
      differing: new Map([['supported:pool', 1]]),
    });
    fixture.detectChanges();

    expect(states()[2]).toBe('All 3 devices match');
    const btn = root.querySelector<HTMLButtonElement>(
      'button[aria-label="pool: 1 of 3 devices differs"]',
    )!;
    btn.click();
    expect(opened).toHaveBeenCalledOnceWith(items[3]);
    expect(fixture.componentInstance.focusItem('supported:pool')).toBeTrue();
    expect(document.activeElement).toBe(btn);
    expect(fixture.componentInstance.focusItem('wifi')).toBeFalse();
  });
});
