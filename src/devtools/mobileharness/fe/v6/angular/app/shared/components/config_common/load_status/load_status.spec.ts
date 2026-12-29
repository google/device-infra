import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ConfigLoadStatusComponent} from './load_status';

@Component({
  imports: [ConfigLoadStatusComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-config-load-status
      [error]="error()"
      [canRetry]="canRetry()"
      [showSpinner]="showSpinner()"
      (retry)="retried()"
    >
      Couldn't load the template.
    </app-config-load-status>
  `,
})
class TestHost {
  readonly error = signal<unknown>(undefined);
  readonly canRetry = signal(false);
  readonly showSpinner = signal(false);
  readonly retried = jasmine.createSpy<() => void>('retried');
}

@Component({
  imports: [ConfigLoadStatusComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <app-config-load-status>
      <span loading>Loading devices</span>
    </app-config-load-status>
  `,
})
class LoadingTextHost {}

describe('ConfigLoadStatusComponent', () => {
  let fixture: ComponentFixture<TestHost>;

  function getStatus(root: HTMLElement = fixture.nativeElement): HTMLElement {
    return root.querySelector<HTMLElement>('app-config-load-status')!;
  }

  function getText(root: HTMLElement = fixture.nativeElement): string {
    return (getStatus(root).textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [TestHost, LoadingTextHost],
    }).compileComponents();
    fixture = TestBed.createComponent(TestHost);
  });

  it('shows that the content is loading', () => {
    fixture.detectChanges();

    expect(getText()).toBe('Loading\u2026');
    expect(getStatus().hasAttribute('role')).toBeFalse();
  });

  it('shows the given text while loading', () => {
    const loadingFixture = TestBed.createComponent(LoadingTextHost);
    loadingFixture.detectChanges();

    expect(getText(loadingFixture.nativeElement)).toBe('Loading devices');
  });

  it('announces what could not be loaded and the reason', () => {
    fixture.componentInstance.error.set({
      error: {message: 'Request failed (503)'},
    });
    fixture.detectChanges();

    expect(getText()).toBe("Couldn't load the template. Request failed (503)");
    expect(getStatus().getAttribute('role')).toBe('alert');
  });

  it('gives a reason when the backend gives none', () => {
    fixture.componentInstance.error.set(new Error(''));
    fixture.detectChanges();

    expect(getText()).toContain("Couldn't load the template.");
    expect(getText().length).toBeGreaterThan(
      "Couldn't load the template.".length,
    );
  });

  it('shows a spinner with role status and a Try again button when opted in', () => {
    fixture.componentInstance.showSpinner.set(true);
    fixture.componentInstance.canRetry.set(true);
    fixture.detectChanges();

    expect(getStatus().getAttribute('role')).toBe('status');
    expect(getStatus().querySelector('.cls-spin')).not.toBeNull();

    fixture.componentInstance.error.set(new Error('Unavailable'));
    fixture.detectChanges();

    expect(getStatus().getAttribute('role')).toBe('alert');
    expect(getStatus().classList).toContain('cls-retry');
    getStatus().querySelector<HTMLButtonElement>('.cls-retry-btn')!.click();
    expect(fixture.componentInstance.retried).toHaveBeenCalledTimes(1);
  });
});
