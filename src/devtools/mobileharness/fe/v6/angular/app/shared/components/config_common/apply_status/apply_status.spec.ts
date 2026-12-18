import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ApplyStatusComponent} from './apply_status';

@Component({
  standalone: true,
  imports: [ApplyStatusComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-apply-status [kind]="kind()">
      <span headline>The headline</span>
      <p class="test-extra">More</p>
      @if (hasSupport()) {
        <span support>The support</span>
      }
    </app-apply-status>
  `,
})
class TestHost {
  readonly kind = signal<'applying' | 'ok' | 'none'>('applying');
  readonly hasSupport = signal(true);
}

describe('ApplyStatusComponent', () => {
  let fixture: ComponentFixture<TestHost>;

  function query(selector: string): HTMLElement | null {
    const root: HTMLElement = fixture.nativeElement;
    return root.querySelector<HTMLElement>(selector);
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
    fixture.detectChanges();
  });

  it('shows a spinner over the headline and the support while applying', () => {
    expect(query('mat-spinner')).not.toBeNull();
    expect(query('.cas-badge')).toBeNull();
    expect(query('.cas-headline')?.textContent).toContain('The headline');
    expect(query('.cas-support')?.textContent).toContain('The support');
    expect(query('.test-extra')?.textContent).toBe('More');
  });

  it('shows a check mark once the change is applied', () => {
    fixture.componentInstance.kind.set('ok');
    fixture.detectChanges();

    expect(query('mat-spinner')).toBeNull();
    expect(query('.cas-badge.cas-ok mat-icon')?.textContent?.trim()).toBe(
      'check',
    );
  });

  it('shows a dash when the change was applied to nothing', () => {
    fixture.componentInstance.kind.set('none');
    fixture.detectChanges();

    expect(query('.cas-badge.cas-ok')).toBeNull();
    expect(query('.cas-badge mat-icon')?.textContent?.trim()).toBe('remove');
  });

  it('leaves the support empty when there is none', () => {
    fixture.componentInstance.hasSupport.set(false);
    fixture.detectChanges();

    expect(query('.cas-support')?.textContent?.trim()).toBe('');
  });
});
