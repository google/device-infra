import {ChangeDetectionStrategy, Component, signal} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';

import {BulkHostPropertyKeyStepComponent} from './bulk_host_property_key_step';
import {HostPropertyKeyRow} from './bulk_host_property_utils';

@Component({
  template: `
    <app-bulk-host-property-key-step
      [(keyText)]="keyText"
      [problem]="problem()"
      [rows]="rows()"
      [otherKeys]="otherKeys()"
      heading="Current host properties on selected hosts"
      emptyText="No host properties are currently set on the selected host."
      (submitted)="submittedCount += 1"
    />
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [BulkHostPropertyKeyStepComponent],
})
class KeyStepHost {
  readonly keyText = signal('');
  readonly problem = signal('');
  readonly rows = signal<readonly HostPropertyKeyRow[]>([]);
  readonly otherKeys = signal<readonly string[]>([]);
  submittedCount = 0;
}

describe('BulkHostPropertyKeyStepComponent', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [KeyStepHost, NoopAnimationsModule],
    }).compileComponents();
  });

  it('renders empty state, validation errors, row selection, and Enter submit', async () => {
    const fixture = TestBed.createComponent(KeyStepHost);
    const host = fixture.componentInstance;
    const root: HTMLElement = fixture.nativeElement;
    fixture.detectChanges();
    await fixture.whenStable();

    const input = root.querySelector<HTMLInputElement>('#bhp-key-input')!;
    expect(input.placeholder).toBe('Enter a property key');
    expect(root.textContent).toContain('Keys are case-sensitive.');
    expect(root.textContent).toContain(
      'No host properties are currently set on the selected host.',
    );

    host.otherKeys.set(['zone']);
    host.problem.set('host_ip is detected automatically and can\u2019t be set here.');
    host.rows.set(
      Array.from({length: 6}, (_, i) => ({
        key: `prop_${i}`,
        selectedHostCount: 2,
        meta: 'On all 2 hosts',
        isSelected: false,
      })),
    );
    fixture.detectChanges();
    await fixture.whenStable();

    expect(input.placeholder).toBe('Enter or choose a property key');
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(root.textContent).toContain('6 properties');
    expect(root.querySelector('[role="alert"]')?.textContent).toContain(
      'host_ip is detected automatically',
    );

    root.querySelector<HTMLButtonElement>('button[aria-label="Use prop_1"]')!.click();
    fixture.detectChanges();
    expect(host.keyText()).toBe('prop_1');

    input.dispatchEvent(new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}));
    expect(host.submittedCount).toBe(1);
  });

  it('filters suggestions case-insensitively and preserves exact key case', async () => {
    const fixture = TestBed.createComponent(KeyStepHost);
    const host = fixture.componentInstance;
    const root: HTMLElement = fixture.nativeElement;
    host.rows.set([
      {
        key: 'LabTier',
        selectedHostCount: 2,
        meta: 'On all 2 hosts',
        isSelected: false,
      },
    ]);
    host.otherKeys.set(['RackZone']);
    fixture.detectChanges();
    await fixture.whenStable();

    const input = root.querySelector<HTMLInputElement>('#bhp-key-input')!;
    input.focus();
    input.dispatchEvent(new Event('focusin'));
    input.value = 'labtier';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const options = Array.from(
      document.querySelectorAll<HTMLElement>('[role="option"]'),
    );
    expect(options.length).toBe(1);
    expect(options[0].textContent).toContain('LabTier');
    expect(options[0].textContent).toContain('On all 2 hosts');

    options[0].click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(host.keyText()).toBe('LabTier');

    host.keyText.set('labtier');
    fixture.detectChanges();
    root
      .querySelector<HTMLButtonElement>('button[aria-label="Use LabTier"]')!
      .click();
    fixture.detectChanges();
    expect(host.keyText()).toBe('LabTier');

    input.value = 'RACK';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const otherOptions = Array.from(
      document.querySelectorAll<HTMLElement>('[role="option"]'),
    );
    expect(otherOptions.map((opt) => opt.textContent?.trim())).toEqual([
      'RackZone',
    ]);
    otherOptions[0].click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(host.keyText()).toBe('RackZone');
  });

  it('does not emit submitted when Enter is already defaultPrevented', async () => {
    const fixture = TestBed.createComponent(KeyStepHost);
    const host = fixture.componentInstance;
    const root: HTMLElement = fixture.nativeElement;
    fixture.detectChanges();
    await fixture.whenStable();

    const input = root.querySelector<HTMLInputElement>('#bhp-key-input')!;
    const event = new KeyboardEvent('keydown', {
      key: 'Enter',
      bubbles: true,
      cancelable: true,
    });
    event.preventDefault();
    input.dispatchEvent(event);

    expect(host.submittedCount).toBe(0);
  });
});
