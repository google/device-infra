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

  it('should render segmented text cell with emphasis on emphasized segments', () => {
    host.cell = {
      text: {
        value: '4 Needs Manual Repair, 2 In Service (Idle)',
        segments: [
          {text: '4', emphasized: true},
          {text: ' Needs Manual Repair, '},
          {text: '2', emphasized: true},
          {text: ' In Service (Idle)'},
        ],
      },
    };
    host.column = {
      key: 'host_field::device_breakdown',
      displayName: 'Device Breakdown',
    };
    fixture.detectChanges();

    const span = fixture.nativeElement.querySelector(
      '.cell-text',
    ) as HTMLElement;
    expect(span).toBeTruthy();
    expect(span.textContent).toBe('4 Needs Manual Repair, 2 In Service (Idle)');

    const segEls = Array.from(span.querySelectorAll('span'));
    expect(segEls.length).toBe(4);
    expect(segEls.map((el) => el.textContent)).toEqual([
      '4',
      ' Needs Manual Repair, ',
      '2',
      ' In Service (Idle)',
    ]);
    expect(
      segEls.map((el) => el.classList.contains('cell-emphasis')),
    ).toEqual([true, false, true, false]);
  });

  it('should fall back to plain value when text segments are empty', () => {
    host.cell = {text: {value: 'No devices', segments: []}};
    host.column = {
      key: 'host_field::device_breakdown',
      displayName: 'Device Breakdown',
    };
    fixture.detectChanges();

    const span = fixture.nativeElement.querySelector(
      '.cell-text',
    ) as HTMLElement;
    expect(span).toBeTruthy();
    expect(span.textContent?.trim()).toBe('No devices');
    expect(span.querySelectorAll('span').length).toBe(0);
  });

  it('should render empty dash when text value and segments are empty', () => {
    host.cell = {text: {value: '', segments: []}};
    host.column = {
      key: 'host_field::device_breakdown',
      displayName: 'Device Breakdown',
    };
    fixture.detectChanges();

    const empty = fixture.nativeElement.querySelector(
      '.rt-empty',
    ) as HTMLElement;
    expect(empty).toBeTruthy();
    expect(empty.textContent?.trim()).toBe('-');
    expect(fixture.nativeElement.querySelector('.cell-text')).toBeNull();
  });

  describe('segmented text cell tooltip', () => {
    /** Renders a segmented text cell `width` wide and hovers `.cell-text`. */
    function hoverSegmentedText(width: string) {
      const root = fixture.nativeElement as HTMLElement;
      root.style.display = 'block';
      root.style.width = width;
      host.cell = {
        text: {
          value: '4 Needs Manual Repair, 1 Quarantined, 2 In Service (Idle)',
          segments: [
            {text: '4', emphasized: true},
            {text: ' Needs Manual Repair, '},
            {text: '1', emphasized: true},
            {text: ' Quarantined, '},
            {text: '2', emphasized: true},
            {text: ' In Service (Idle)'},
          ],
        },
      };
      host.column = {
        key: 'host_field::device_breakdown',
        displayName: 'Device Breakdown',
      };
      fixture.detectChanges();
      const cellText = fixture.debugElement.query(By.css('.cell-text'));
      cellText.nativeElement.dispatchEvent(new MouseEvent('mouseenter'));
      return cellText;
    }

    it('shows the full plain value when truncated', () => {
      const cellText = hoverSegmentedText('120px');

      const tooltip = cellText.injector.get(MatTooltip);
      expect(tooltip.message).toBe(
        '4 Needs Manual Repair, 1 Quarantined, 2 In Service (Idle)',
      );
      expect(tooltip.disabled).toBeFalse();
    });

    it('stays off when the segmented text fits', () => {
      const cellText = hoverSegmentedText('600px');

      expect(cellText.injector.get(MatTooltip).disabled).toBeTrue();
    });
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
