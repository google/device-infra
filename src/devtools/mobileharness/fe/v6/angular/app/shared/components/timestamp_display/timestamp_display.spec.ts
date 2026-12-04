import {OverlayContainer} from '@angular/cdk/overlay';
import {Component, provideZonelessChangeDetection, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {TimestampInfo} from '../../composables/timestamp_info';

import {TimestampDisplay} from './timestamp_display';

const VALID_TIMESTAMP: TimestampInfo = {
  rawValue: '2025-07-09T10:11:15Z',
  displayValue: 'Jul 9, 2025, 3:11:15 AM PDT',
  durationText: '(+35s)',
  localStr: 'Wed, Jul 9, 2025, 06:11:15 PM GMT+8',
  utcStr: 'Wed, Jul 9, 2025, 10:11:15 AM UTC',
  elapsedHtml: '35s after Create Time',
};

const NA_TIMESTAMP: TimestampInfo = {
  rawValue: '',
  displayValue: 'N/A',
  durationText: '',
  localStr: '',
  utcStr: '',
  elapsedHtml: '',
};

@Component({
  imports: [TimestampDisplay],
  template: `<app-timestamp-display [info]="info()" />`,
})
class TestHost {
  readonly info = signal<TimestampInfo>(VALID_TIMESTAMP);
}

describe('TimestampDisplay', () => {
  let fixture: ComponentFixture<TestHost>;
  let overlayContainer: OverlayContainer;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideZonelessChangeDetection()],
    });
    fixture = TestBed.createComponent(TestHost);
    overlayContainer = TestBed.inject(OverlayContainer);
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture.destroy();
  });

  it('renders N/A without an interactive popover trigger', () => {
    fixture.componentInstance.info.set(NA_TIMESTAMP);
    fixture.detectChanges();

    const na = fixture.nativeElement.querySelector('.timestamp-na');
    expect(na?.textContent.trim()).toBe('N/A');
    expect(
      fixture.nativeElement.querySelector('.timestamp-interactive'),
    ).toBeNull();
  });

  it('renders the formatted timestamp, duration text, and Time Zone Details overlay on click', () => {
    const trigger: HTMLElement = fixture.nativeElement.querySelector(
      '.timestamp-interactive',
    );
    expect(trigger.textContent.trim()).toBe(VALID_TIMESTAMP.displayValue);
    expect(
      fixture.nativeElement
        .querySelector('.timestamp-duration-text')
        ?.textContent.trim(),
    ).toBe('(+35s)');

    trigger.click();
    fixture.detectChanges();

    const panel = overlayContainer
      .getContainerElement()
      .querySelector('.timezone-details-panel');
    expect(panel).not.toBeNull();
    expect(panel!.textContent).toContain('Time Zone Details');
    expect(panel!.textContent).toContain(VALID_TIMESTAMP.localStr);
    expect(panel!.textContent).toContain(VALID_TIMESTAMP.utcStr);
    expect(panel!.textContent).toContain(VALID_TIMESTAMP.elapsedHtml);
  });

  it('omits the Elapsed row when elapsedHtml is empty', () => {
    fixture.componentInstance.info.set({
      ...VALID_TIMESTAMP,
      durationText: '(base)',
      elapsedHtml: '',
    });
    fixture.detectChanges();

    const trigger: HTMLElement = fixture.nativeElement.querySelector(
      '.timestamp-interactive',
    );
    trigger.click();
    fixture.detectChanges();

    const panel = overlayContainer
      .getContainerElement()
      .querySelector('.timezone-details-panel');
    expect(panel).not.toBeNull();
    expect(panel!.textContent).not.toContain('Elapsed');
  });
});
