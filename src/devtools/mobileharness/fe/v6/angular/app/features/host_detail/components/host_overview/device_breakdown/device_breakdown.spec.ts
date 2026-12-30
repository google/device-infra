import {Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatTooltip} from '@angular/material/tooltip';
import {By} from '@angular/platform-browser';

import {UiState} from '../../../../../core/models/device_overview';
import {
  DeviceHealthBreakdown,
  DeviceHealthBucket,
  DeviceHealthStatusBreakdown,
} from '../../../../../core/models/host_overview';

import {DeviceBreakdown} from './device_breakdown';

function bucket(
  title: string,
  count: number,
  uiState: UiState | undefined,
  percent?: number,
  statusBreakdown?: readonly DeviceHealthStatusBreakdown[],
): DeviceHealthBucket {
  return {title, count, uiState, percent, statusBreakdown};
}

const BREAKDOWN: DeviceHealthBreakdown = {
  total: 14,
  buckets: [
    bucket('In Service', 9, 'HEALTHY', (9 * 100) / 14, [
      {status: 'IDLE', count: 6},
      {status: 'BUSY', count: 3},
    ]),
    bucket('In Transition', 2, 'TRANSITIONING', (2 * 100) / 14, [
      {status: 'INIT', count: 1},
      {status: 'DIRTY', count: 1},
    ]),
    bucket('Needs Manual Repair', 3, 'ERROR', (3 * 100) / 14, [
      {status: 'MISSING', count: 2},
      {status: 'FAILED', count: 1},
    ]),
  ],
};

@Component({
  template: `
    <div [style.width.px]="width()">
      <app-device-breakdown [breakdown]="breakdown()" [mode]="mode()" />
    </div>
  `,
  imports: [DeviceBreakdown],
})
class TestHost {
  readonly breakdown = signal<DeviceHealthBreakdown | undefined>(BREAKDOWN);
  readonly width = signal(900);
  readonly mode = signal<'card' | 'compact'>('card');
}

describe('DeviceBreakdown', () => {
  let fixture: ComponentFixture<TestHost>;

  function render(breakdown: DeviceHealthBreakdown | undefined, width = 900) {
    fixture.componentInstance.breakdown.set(breakdown);
    fixture.componentInstance.width.set(width);
    fixture.detectChanges();
  }

  function query(selector: string): HTMLElement | null {
    return fixture.nativeElement.querySelector(selector);
  }

  function queryAll(selector: string): HTMLElement[] {
    return Array.from(fixture.nativeElement.querySelectorAll(selector));
  }

  function textOf(element: HTMLElement) {
    return element.textContent!.replace(/\s+/g, ' ').trim();
  }

  beforeEach(() => {
    fixture = TestBed.createComponent(TestHost);
  });

  it('shows a loading state without a bar until it gets a breakdown', () => {
    render(undefined);

    expect(textOf(query('.device-breakdown-loading')!)).toBe(
      'Loading devices…',
    );
    expect(query('.device-breakdown-loading mat-progress-bar')).not.toBeNull();
    expect(query('.device-breakdown-empty')).toBeNull();
    expect(query('.device-breakdown-total')).toBeNull();
    expect(query('.device-breakdown-bar')).toBeNull();
  });

  it('announces the loading text only, not the progress bar', () => {
    render(undefined);

    expect(query('.device-breakdown-loading')!.getAttribute('role')).toBe(
      'status',
    );
    expect(
      query('.device-breakdown-loading mat-progress-bar')!.getAttribute(
        'aria-hidden',
      ),
    ).toBe('true');
  });

  it('is as tall while loading as with a one-line legend', () => {
    render(undefined);
    const loadingHeight = query('app-device-breakdown')!.offsetHeight;

    render(BREAKDOWN);

    expect(query('app-device-breakdown')!.offsetHeight).toBe(loadingHeight);
  });

  it('shows the muted empty text when total is omitted in proto3 JSON', () => {
    render({});

    expect(textOf(query('.device-breakdown-empty')!)).toBe('No devices');
    expect(query('.device-breakdown-total')).toBeNull();
    expect(query('.device-breakdown-bar')).toBeNull();
  });

  it('leaves the card-mode labels without an aria label, since they show the title', () => {
    render(BREAKDOWN);

    expect(
      queryAll('.device-breakdown-label').map((label) =>
        label.hasAttribute('aria-label'),
      ),
    ).toEqual([false, false, false]);
  });

  it('shows the total', () => {
    render(BREAKDOWN);

    expect(textOf(query('.device-breakdown-total')!)).toBe('14 total');
    expect(query('.device-breakdown-empty')).toBeNull();
  });

  it('draws a segment per category in proportion to its count', () => {
    render(BREAKDOWN);

    expect(
      queryAll('.device-breakdown-segment').map(
        (segment) => segment.style.flexGrow,
      ),
    ).toEqual(['9', '2', '3']);
  });

  it('lists the categories with their counts in the order of the breakdown', () => {
    render(BREAKDOWN);

    expect(queryAll('.device-breakdown-item').map(textOf)).toEqual([
      '9 In Service',
      '2 In Transition',
      '3 Needs Manual Repair',
    ]);
  });

  it('shows a muted empty text without a bar for a host without devices', () => {
    render({total: 0, buckets: []});

    expect(textOf(query('.device-breakdown-empty')!)).toBe('No devices');
    expect(query('.device-breakdown-total')).toBeNull();
    expect(query('.device-breakdown-bar')).toBeNull();
    expect(query('.device-breakdown-legend')).toBeNull();
  });

  it('formats the tooltip of each category on its segment and legend item', () => {
    render(BREAKDOWN);
    const tooltips = (selector: string) =>
      fixture.debugElement
        .queryAll(By.css(selector))
        .map((element) => element.injector.get(MatTooltip).message);
    const expected = [
      'In Service: 9 of 14 (64%), 6 Idle, 3 Busy',
      'In Transition: 2 of 14 (14%), 1 Init, 1 Dirty',
      'Needs Manual Repair: 3 of 14 (21%), 2 Missing, 1 Failed',
    ];

    expect(tooltips('.device-breakdown-segment')).toEqual(expected);
    expect(tooltips('.device-breakdown-label')).toEqual(expected);
  });

  it('formats small shares as <1%, unknown statuses, and grouped numbers in tooltips', () => {
    render({
      total: 1200,
      buckets: [
        bucket('In Service', 1198, 'HEALTHY', (1198 * 100) / 1200, [
          {status: 'IDLE', count: 1198},
        ]),
        bucket('Needs Manual Repair', 1, 'ERROR', (1 * 100) / 1200),
        bucket('Unknown', 1, 'UI_STATE_UNSPECIFIED', (1 * 100) / 1200, [
          {status: 'UNRECOGNIZED', count: 1},
        ]),
      ],
    });
    const tooltips = fixture.debugElement
      .queryAll(By.css('.device-breakdown-segment'))
      .map((element) => element.injector.get(MatTooltip).message);

    expect(tooltips).toEqual([
      'In Service: 1,198 of 1,200 (100%), 1,198 Idle',
      'Needs Manual Repair: 1 of 1,200 (<1%)',
      'Unknown: 1 of 1,200 (<1%), 1 Unknown',
    ]);
  });

  it('colors a category by its presentation intent, like the device page', () => {
    render({
      total: 7,
      buckets: [
        bucket('In Service', 1, 'HEALTHY'),
        bucket('In Transition', 1, 'TRANSITIONING'),
        bucket('In Auto Recovery', 1, 'RECOVERING'),
        bucket('Needs Manual Repair', 1, 'ERROR'),
        bucket('Quarantined', 1, 'BLOCKED'),
        bucket('Unknown', 1, 'UI_STATE_UNSPECIFIED'),
        bucket('Busy', 1, 'BUSY'),
      ],
    });
    const colors = (selector: string) =>
      queryAll(selector).map(
        (element) => getComputedStyle(element).backgroundColor,
      );
    const green = 'rgb(20, 108, 46)';
    const darkAmber = 'rgb(176, 96, 0)';
    const lightAmber = 'rgb(240, 160, 48)';
    const darkRed = 'rgb(179, 38, 30)';
    const lightRed = 'rgb(232, 128, 122)';
    const gray = 'rgb(116, 119, 117)';
    const blue = 'rgb(11, 87, 208)';

    const segmentColors = colors('.device-breakdown-segment');

    expect(segmentColors).toEqual([
      green,
      darkAmber,
      lightAmber,
      darkRed,
      lightRed,
      gray,
      blue,
    ]);
    // The dot of a legend item has the color of its segment.
    expect(colors('.device-breakdown-dot')).toEqual(segmentColors);
  });

  it('colors a category gray when proto3 JSON omits its unspecified intent', () => {
    render({total: 1, buckets: [bucket('Unknown', 1, undefined)]});
    const gray = 'rgb(116, 119, 117)';

    const segment = query('.device-breakdown-segment')!;

    expect(segment.hasAttribute('data-ui-state')).toBeFalse();
    expect(getComputedStyle(segment).backgroundColor).toBe(gray);
    expect(
      getComputedStyle(query('.device-breakdown-dot')!).backgroundColor,
    ).toBe(gray);
  });

  it('lets the keyboard focus each legend label, which opens its tooltip', () => {
    render(BREAKDOWN);

    expect(
      queryAll('.device-breakdown-label').map((label) => label.tabIndex),
    ).toEqual([0, 0, 0]);
  });

  describe('compact mode', () => {
    beforeEach(() => {
      fixture.componentInstance.mode.set('compact');
    });

    it('leaves out the total and lists only the counts', () => {
      render(BREAKDOWN, 240);

      expect(query('app-device-breakdown')!.classList).toContain('compact');
      expect(query('.device-breakdown-total')).toBeNull();
      expect(queryAll('.device-breakdown-item').map(textOf)).toEqual([
        '9',
        '2',
        '3',
      ]);
    });

    it('names the category of each count in its label and tooltip', () => {
      render(BREAKDOWN, 240);

      const labels = fixture.debugElement.queryAll(
        By.css('.device-breakdown-label'),
      );
      expect(
        labels.map((label) => label.nativeElement.getAttribute('aria-label')),
      ).toEqual(['9 In Service', '2 In Transition', '3 Needs Manual Repair']);
      expect(
        labels.map((label) => label.injector.get(MatTooltip).message),
      ).toEqual([
        'In Service: 9 of 14 (64%), 6 Idle, 3 Busy',
        'In Transition: 2 of 14 (14%), 1 Init, 1 Dirty',
        'Needs Manual Repair: 3 of 14 (21%), 2 Missing, 1 Failed',
      ]);
    });

    it('draws a thinner bar and keeps the legend on one line in a table cell', () => {
      render(BREAKDOWN, 216);

      expect(query('.device-breakdown-bar')!.offsetHeight).toBe(6);
      const tops = queryAll('.device-breakdown-label').map(
        (label) => label.getBoundingClientRect().top,
      );
      expect(new Set(tops).size).toBe(1);
    });

    it('shows the muted empty text for a host without devices', () => {
      render({}, 240);

      expect(textOf(query('.device-breakdown-empty')!)).toBe('No devices');
      expect(query('.device-breakdown-bar')).toBeNull();
    });
  });

  describe('legend layout', () => {
    function lefts(selector: string): number[] {
      return queryAll(selector).map(
        (element) => element.getBoundingClientRect().left,
      );
    }

    function labelRects(): DOMRect[] {
      return queryAll('.device-breakdown-label').map((label) =>
        label.getBoundingClientRect(),
      );
    }

    it('starts each legend item under its segment when the labels fit', () => {
      render({
        total: 10,
        buckets: [
          bucket('In Service', 4, 'HEALTHY'),
          bucket('In Transition', 3, 'TRANSITIONING'),
          bucket('Needs Manual Repair', 3, 'ERROR'),
        ],
      });

      const segmentLefts = lefts('.device-breakdown-segment');
      const labelLefts = lefts('.device-breakdown-label');

      expect(labelLefts.length).toBe(3);
      labelLefts.forEach((left, index) => {
        expect(left).toBeCloseTo(segmentLefts[index], 0);
      });
    });

    it('keeps the labels apart and inside the bar when one is wider than its segment', () => {
      render(
        {
          total: 42,
          buckets: [
            bucket('In Transition', 1, 'TRANSITIONING'),
            bucket('In Service', 40, 'HEALTHY'),
            bucket('Needs Manual Repair', 1, 'ERROR'),
          ],
        },
        600,
      );

      const bar = query('.device-breakdown-bar')!.getBoundingClientRect();
      const [first, second, third] = labelRects();

      // All three labels stay on one line.
      expect(second.top).toBe(first.top);
      expect(third.top).toBe(first.top);
      // The first label is wider than its segment, so the second gives way.
      expect(second.left).toBeGreaterThanOrEqual(first.right + 15);
      // The last label does not fit under its segment, so it ends at the bar.
      expect(third.left).toBeGreaterThanOrEqual(second.right + 15);
      expect(third.right).toBeLessThanOrEqual(bar.right + 1);
    });

    it('wraps the legend inside the bar when the labels do not fit on one line', () => {
      render(BREAKDOWN, 240);

      const bar = query('.device-breakdown-bar')!.getBoundingClientRect();
      const rects = labelRects();

      expect(rects[rects.length - 1].top).toBeGreaterThan(rects[0].top);
      for (const rect of rects) {
        expect(rect.left).toBeGreaterThanOrEqual(bar.left - 1);
        expect(rect.right).toBeLessThanOrEqual(bar.right + 1);
      }
    });
  });
});
