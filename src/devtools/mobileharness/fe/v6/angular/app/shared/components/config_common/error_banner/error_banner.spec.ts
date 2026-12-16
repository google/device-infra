import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigErrorBannerComponent} from './error_banner';

@Component({
  standalone: true,
  imports: [ConfigErrorBannerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-config-error-banner>
      @if (hasHeadline()) {
        <span headline>The headline</span>
      }
      The detail
    </app-config-error-banner>
  `,
})
class TestHost {
  readonly hasHeadline = signal(true);
}

describe('ConfigErrorBannerComponent', () => {
  let fixture: ComponentFixture<TestHost>;

  function query(selector: string): HTMLElement {
    const root: HTMLElement = fixture.nativeElement;
    return root.querySelector<HTMLElement>(selector)!;
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
  });

  it('announces the headline and the detail as an alert', () => {
    expect(query('app-config-error-banner').getAttribute('role')).toBe('alert');
    expect(query('.ceb-headline').textContent?.trim()).toBe('The headline');
    expect(query('.ceb-detail').textContent?.trim()).toBe('The detail');
  });

  it('shows the detail alone without a headline', () => {
    fixture.componentInstance.hasHeadline.set(false);
    fixture.detectChanges();

    expect(query('.ceb-headline').textContent).toBe('');
    expect(query('.ceb-detail').textContent?.trim()).toBe('The detail');
  });
});
