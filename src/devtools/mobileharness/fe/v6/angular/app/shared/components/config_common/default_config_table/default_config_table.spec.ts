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

  it('truncates past 5 values to 4 and expands in place on +N more', () => {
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
    const more = rows[1].querySelector<HTMLButtonElement>('.dct-more')!;
    expect(more.textContent?.trim()).toBe('+2 more');
    expect(more.getAttribute('aria-label')).toBe('Show 2 more executors');
    expect(rows[1].querySelector('.dct-text')?.textContent).not.toContain('e5');

    more.click();
    fixture.detectChanges();

    expect(rows[1].querySelector('.dct-more')).toBeNull();
    expect(rows[1].querySelector('.dct-text')?.classList).toContain('dct-all');
    expect(rows[1].querySelector('.dct-text')?.textContent).toContain('e6');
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

  it('includes cell padding inside fixed column widths', () => {
    const items: DefaultConfigItem[] = [
      {
        key: 'executors',
        label: 'Executors',
        values: ['android-qa-runners'],
        now: 'executors',
      },
    ];
    const fixture = render({'items': items});
    const root = fixture.nativeElement as HTMLElement;

    root.style.width = '632px';
    const headers = Array.from(
      root.querySelectorAll<HTMLTableCellElement>('thead th'),
    );
    const cell = root.querySelector<HTMLTableCellElement>('tbody td')!;

    expect(getComputedStyle(headers[0]).boxSizing).toBe('border-box');
    expect(getComputedStyle(cell).boxSizing).toBe('border-box');
    expect(
      headers.map((th) => Math.round(th.getBoundingClientRect().width)),
    ).toEqual([188, 202, 240]);
  });
});
