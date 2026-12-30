import {Component} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatTooltip} from '@angular/material/tooltip';
import {By} from '@angular/platform-browser';
import {provideNoopAnimations} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {Cell, Column, Indicator} from '../../../../../../core/models/search';
import {CommonParamsService} from '../../../../../../core/services/common_params_service';
import {UrlService} from '../../../../../../core/services/url_service';
import {getNavLinkConfig, SearchCellComponent} from './search_cell';

@Component({
  standalone: true,
  imports: [SearchCellComponent],
  template: `
    <app-search-cell [cell]="cell" [column]="column"></app-search-cell>
  `,
})
class TestHostComponent {
  cell: Cell | null | undefined = null;
  column: Column | undefined = undefined;
}

describe('SearchCellComponent', () => {
  let fixture: ComponentFixture<TestHostComponent>;
  let host: TestHostComponent;
  let urlService: UrlService;
  let commonParamsService: CommonParamsService;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHostComponent],
      providers: [provideNoopAnimations(), provideRouter([])],
    }).compileComponents();

    urlService = TestBed.inject(UrlService);
    spyOn(urlService, 'notifyNavigated');
    commonParamsService = TestBed.inject(CommonParamsService);
    spyOn(commonParamsService, 'isEmbeddedMode').and.returnValue(true);

    fixture = TestBed.createComponent(TestHostComponent);
    host = fixture.componentInstance;
  });

  it('builds NavLinkConfig for device, host, job, session, test, and undefined targets', () => {
    expect(getNavLinkConfig({device: {id: 'd1', hostName: 'h1'}})).toEqual({
      type: 'device',
      deviceId: 'd1',
      hostName: 'h1',
      hostIp: '',
    });
    expect(
      getNavLinkConfig({host: {hostName: 'h1', hostIp: '1.2.3.4'}}),
    ).toEqual({
      type: 'host',
      hostName: 'h1',
      hostIp: '1.2.3.4',
    });
    expect(getNavLinkConfig({job: {jobId: 'j1'}})).toEqual({
      type: 'job',
      jobId: 'j1',
    });
    expect(getNavLinkConfig({session: {sessionId: 's1'}})).toEqual({
      type: 'session',
      sessionId: 's1',
    });
    expect(getNavLinkConfig({test: {jobId: 'j1', testId: 't1'}})).toEqual({
      type: 'test',
      jobId: 'j1',
      testId: 't1',
    });
    expect(getNavLinkConfig(undefined)).toBeNull();
  });

  it('should render empty dash when cell is null or empty', () => {
    host.cell = null;
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent?.trim()).toBe('-');
  });

  it('should render plain text with truncation tooltip', () => {
    host.cell = {text: {value: 'Pixel 9 Pro XL'}};
    host.column = {key: 'model', displayName: 'Model'};
    fixture.detectChanges();

    const span = fixture.nativeElement.querySelector('.cell-text');
    expect(span).toBeTruthy();
    expect(span.textContent.trim()).toBe('Pixel 9 Pro XL');
  });

  it('should render link cell with routerLink and truncation tooltip', () => {
    host.cell = {
      link: {
        text: 'device-12345',
        target: {
          device: {id: 'device-12345', hostName: 'host1', universe: 'vivo'},
        },
      },
    };
    host.column = {key: 'id', displayName: 'Device ID'};
    fixture.detectChanges();

    const anchor = fixture.nativeElement.querySelector(
      'a.device-link',
    ) as HTMLAnchorElement;
    expect(anchor).toBeTruthy();
    expect(anchor.textContent.trim()).toBe('device-12345');
    expect(anchor.getAttribute('href')).toBe(
      '/devices/device-12345?host_name=host1&universe=vivo',
    );
  });

  it('should render status cell with status dot and text', () => {
    host.cell = {
      status: {text: 'IDLE', indicator: Indicator.INDICATOR_OK},
    };
    host.column = {key: 'status', displayName: 'Status'};
    fixture.detectChanges();

    const statusCell = fixture.nativeElement.querySelector('.status-cell');
    expect(statusCell).toBeTruthy();
    const dot = statusCell.querySelector('.rt-dot');
    expect(dot).toBeTruthy();
    expect(dot.classList).toContain('status-ok');
    expect(statusCell.querySelector('.status-text').textContent.trim()).toBe(
      'IDLE',
    );
  });

  it('should render a warning status cell with an amber dot', () => {
    host.cell = {
      status: {
        text: 'In Auto Recovery',
        indicator: Indicator.INDICATOR_WARNING,
      },
    };
    host.column = {key: 'device_field::health', displayName: 'Health'};
    fixture.detectChanges();

    const statusCell = fixture.nativeElement.querySelector('.status-cell');
    const dot = statusCell.querySelector('.rt-dot');
    expect(dot.classList).toContain('status-warning');
    expect(statusCell.querySelector('.status-text').textContent.trim()).toBe(
      'In Auto Recovery',
    );
  });

  describe('status cell tooltip', () => {
    /** Renders a status cell `width` wide and hovers its text. */
    function hoverStatusText(text: string, width: string) {
      const root = fixture.nativeElement as HTMLElement;
      root.style.display = 'block';
      root.style.width = width;
      host.cell = {status: {text, indicator: Indicator.INDICATOR_WARNING}};
      host.column = {key: 'device_field::health', displayName: 'Health'};
      fixture.detectChanges();
      const statusText = fixture.debugElement.query(By.css('.status-text'));
      statusText.nativeElement.dispatchEvent(new MouseEvent('mouseenter'));
      return statusText;
    }

    it('sits on the status text, which the ellipsis cuts, not on the outer cell', () => {
      const statusText = hoverStatusText(
        'In Transition (Shutting Down)',
        '120px',
      );

      expect(statusText.providerTokens).toContain(MatTooltip);
      expect(
        fixture.debugElement.query(By.css('.status-cell')).providerTokens,
      ).not.toContain(MatTooltip);
    });

    it('shows the full text when it is cut next to the dot', () => {
      const statusText = hoverStatusText(
        'In Transition (Shutting Down)',
        '120px',
      );

      const tooltip = statusText.injector.get(MatTooltip);
      expect(tooltip.message).toBe('In Transition (Shutting Down)');
      expect(tooltip.disabled).toBeFalse();
    });

    it('stays off when the text fits', () => {
      const statusText = hoverStatusText('In Service (Idle)', '400px');

      expect(statusText.injector.get(MatTooltip).disabled).toBeTrue();
    });
  });

  it('should render chips cell with overflow chip list', () => {
    host.cell = {
      chips: {values: ['wifi', 'bluetooth', 'nfc']},
    };
    host.column = {key: 'features', displayName: 'Features'};
    fixture.detectChanges();

    const chipList = fixture.nativeElement.querySelector(
      'app-overflow-chip-list',
    );
    expect(chipList).toBeTruthy();
  });

  it('should render utilization cell as the mini utilization bar', () => {
    host.cell = {utilization: {busy: 7, idle: 4, others: 1}};
    host.column = {
      key: 'host_field::device_utilization',
      displayName: 'Device Utilization',
    };
    fixture.detectChanges();

    const bar = fixture.nativeElement.querySelector(
      'app-utilization-bar.utilization-cell',
    ) as HTMLElement;
    expect(bar).toBeTruthy();
    expect(bar.querySelector('.progress-container.mini-bar')).toBeTruthy();
    const items = Array.from(bar.querySelectorAll('.util-legend-item'));
    expect(items.map((item) => item.textContent?.trim())).toEqual([
      '7 (58%)',
      '4 (33%)',
      '1 (9%)',
    ]);
    // No drill-downs, so the counts are plain text.
    expect(
      items.every((item) => item.classList.contains('not-drillable')),
    ).toBeTrue();
  });

  it('should render utilization cell with omitted zero counts as zeros', () => {
    // ESF omits zero counts, so a host without devices arrives as `{}`.
    host.cell = {utilization: {}};
    host.column = {
      key: 'host_field::device_utilization',
      displayName: 'Device Utilization',
    };
    fixture.detectChanges();

    const items = Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll(
        'app-utilization-bar .util-legend-item',
      ),
    );
    expect(items.map((item) => item.textContent?.trim())).toEqual([
      '0 (0%)',
      '0 (0%)',
      '0 (0%)',
    ]);
  });

  it('should render device breakdown cell as the compact device breakdown', () => {
    host.cell = {
      deviceBreakdown: {
        total: 12,
        buckets: [
          {
            title: 'In Service',
            count: 9,
            uiState: 'HEALTHY',
            percent: 75,
            statusBreakdown: [
              {status: 'IDLE', count: 6},
              {status: 'BUSY', count: 3},
            ],
          },
          {
            title: 'Needs Manual Repair',
            count: 3,
            uiState: 'ERROR',
            percent: 25,
            statusBreakdown: [{status: 'MISSING', count: 3}],
          },
        ],
      },
    };
    host.column = {
      key: 'host_field::device_breakdown',
      displayName: 'Device Breakdown',
    };
    fixture.detectChanges();

    const breakdown = fixture.nativeElement.querySelector(
      'app-device-breakdown.device-breakdown-cell.compact',
    ) as HTMLElement;
    expect(breakdown).toBeTruthy();
    expect(breakdown.querySelectorAll('.device-breakdown-segment').length).toBe(
      2,
    );
    // The legend shows the counts; their labels and tooltips name the categories.
    const labels = Array.from(
      breakdown.querySelectorAll('.device-breakdown-label'),
    );
    expect(labels.map((label) => label.textContent?.trim())).toEqual([
      '9',
      '3',
    ]);
    expect(labels.map((label) => label.getAttribute('aria-label'))).toEqual([
      '9 In Service',
      '3 Needs Manual Repair',
    ]);
    expect(
      fixture.debugElement
        .queryAll(By.css('.device-breakdown-label'))
        .map((label) => label.injector.get(MatTooltip).message),
    ).toEqual([
      'In Service: 9 of 12 (75%), 6 Idle, 3 Busy',
      'Needs Manual Repair: 3 of 12 (25%), 3 Missing',
    ]);
    // The total is the Device Count column's job.
    expect(breakdown.querySelector('.device-breakdown-total')).toBeNull();
  });

  it('should render device breakdown cell of a host without devices as such', () => {
    // proto3 JSON prints the breakdown of a host without devices as `{}`.
    host.cell = {deviceBreakdown: {}};
    host.column = {
      key: 'host_field::device_breakdown',
      displayName: 'Device Breakdown',
    };
    fixture.detectChanges();

    const breakdown = fixture.nativeElement.querySelector(
      'app-device-breakdown',
    ) as HTMLElement;
    expect(
      breakdown.querySelector('.device-breakdown-empty')?.textContent?.trim(),
    ).toBe('No devices');
    expect(breakdown.querySelector('.device-breakdown-bar')).toBeNull();
  });

  it('should render multilink cell as multilink-list with individual links', () => {
    host.cell = {
      multiLink: {
        entries: [
          {text: 'Host A', target: {host: {hostName: 'host-a'}}},
          {text: 'Host B', target: {host: {hostName: 'host-b'}}},
        ],
      },
    };
    host.column = {key: 'hosts', displayName: 'Hosts'};
    fixture.detectChanges();

    const list = fixture.nativeElement.querySelector('.multilink-list');
    expect(list).toBeTruthy();
    const links = fixture.nativeElement.querySelectorAll('a.device-link');
    expect(links.length).toBe(2);
    expect(links[0].textContent.trim()).toBe('Host A');
    expect(links[0].getAttribute('href')).toBe('/hosts/host-a');
    expect(links[1].textContent.trim()).toBe('Host B');
    expect(links[1].getAttribute('href')).toBe('/hosts/host-b');
  });

  it('should notify UrlService when device link is clicked', () => {
    host.cell = {
      link: {
        text: 'device-12345',
        target: {device: {id: 'device-12345'}},
      },
    };
    host.column = {key: 'id', displayName: 'Device ID'};
    fixture.detectChanges();

    const anchor = fixture.nativeElement.querySelector(
      'a.device-link',
    ) as HTMLAnchorElement;
    anchor.click();

    expect(urlService.notifyNavigated).toHaveBeenCalledWith(
      'device_details',
      jasmine.objectContaining({
        'uuid': 'device-12345',
      }),
    );
  });

  it('should notify UrlService when host link is clicked', () => {
    host.cell = {
      link: {
        text: 'host-1',
        target: {host: {hostName: 'host-1'}},
      },
    };
    host.column = {key: 'host', displayName: 'Host'};
    fixture.detectChanges();

    const anchor = fixture.nativeElement.querySelector(
      'a.device-link',
    ) as HTMLAnchorElement;
    anchor.click();

    expect(urlService.notifyNavigated).toHaveBeenCalledWith(
      'host_details',
      jasmine.objectContaining({
        'host_name': 'host-1',
      }),
    );
  });
});
