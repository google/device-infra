import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigErrorBannerComponent} from './error_banner';

@Component({
  standalone: true,
  imports: [ConfigErrorBannerComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-config-error-banner [docked]="docked()">
      @if (hasHeadline()) {
        <span headline>The headline</span>
      }
      The detail
      @if (hasAction()) {
        <button action type="button">Retry</button>
      }
    </app-config-error-banner>
  `,
})
class TestHost {
  readonly hasHeadline = signal(true);
  readonly docked = signal(false);
  readonly hasAction = signal(false);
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

  it('supports docked layout and a projected trailing action', () => {
    fixture.componentInstance.docked.set(true);
    fixture.componentInstance.hasAction.set(true);
    fixture.detectChanges();

    expect(query('app-config-error-banner').classList).toContain('ceb-docked');
    expect(query('.ceb-action').textContent?.trim()).toBe('Retry');
  });
});
