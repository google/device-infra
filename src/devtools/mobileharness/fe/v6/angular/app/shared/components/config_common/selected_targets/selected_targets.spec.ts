import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ClipboardService} from '../../../services/clipboard_service';
import {SnackBarService} from '../../../services/snackbar_service';
import {ConfigSelectedTargetsComponent} from './selected_targets';

describe('ConfigSelectedTargetsComponent', () => {
  let fixture: ComponentFixture<ConfigSelectedTargetsComponent>;

  function query(selector: string): HTMLElement {
    const root: HTMLElement = fixture.nativeElement;
    return root.querySelector<HTMLElement>(selector)!;
  }

  function getText(selector: string): string {
    return (query(selector).textContent ?? '').replace(/\s+/g, ' ').trim();
  }

  function render(ids: string[], noun?: 'device' | 'host'): void {
    fixture = TestBed.createComponent(ConfigSelectedTargetsComponent);
    fixture.componentRef.setInput('ids', ids);
    if (noun) {
      fixture.componentRef.setInput('noun', noun);
    }
    fixture.detectChanges();
  }

  let mockClipboard: jasmine.SpyObj<ClipboardService>;

  beforeEach(async () => {
    mockClipboard = jasmine.createSpyObj<ClipboardService>('ClipboardService', [
      'copyToClipboard',
    ]);
    mockClipboard.copyToClipboard.and.returnValue(true);
    const mockSnackBar = jasmine.createSpyObj<SnackBarService>(
      'SnackBarService',
      ['showSuccess', 'showError'],
    );
    await TestBed.configureTestingModule({
      imports: [ConfigSelectedTargetsComponent],
      providers: [
        {provide: ClipboardService, useValue: mockClipboard},
        {provide: SnackBarService, useValue: mockSnackBar},
      ],
    }).compileComponents();
  });

  it('tells how many devices are selected and keeps their IDs closed', () => {
    render(['d1', 'd2']);

    expect(getText('.cst-row')).toMatch(/^For/);
    expect(getText('.cst-toggle span')).toBe('2 selected devices');
    expect(query('.cst-toggle').getAttribute('aria-expanded')).toBe('false');
    expect(query('.cst-drawer').hidden).toBeTrue();
    expect(query('.cst-drawer').getAttribute('aria-label')).toBe(
      'Selected devices',
    );
  });

  it('lists both devices when two hosts report the same device ID', () => {
    render(['d1', 'd1']);
    query('.cst-toggle').click();
    fixture.detectChanges();
    expect(query('.cst-drawer').querySelectorAll('.cst-chip').length).toBe(2);
  });

  it('words one selected host', () => {
    render(['host-a'], 'host');

    expect(getText('.cst-toggle span')).toBe('1 selected host');
    expect(query('.cst-drawer').getAttribute('aria-label')).toBe(
      'Selected hosts',
    );
  });

  it('lists the IDs when the count is clicked, and hides them again', () => {
    render(['host-a', 'host-b'], 'host');
    const toggle = query('.cst-toggle');
    const drawer = query('.cst-drawer');

    toggle.click();
    fixture.detectChanges();

    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    expect(toggle.getAttribute('aria-controls')).toBe(drawer.id);
    expect(drawer.hidden).toBeFalse();
    expect(
      Array.from(drawer.querySelectorAll('.cst-chip'), (chip) =>
        chip.textContent?.trim(),
      ),
    ).toEqual(['host-a', 'host-b']);

    toggle.click();
    fixture.detectChanges();

    expect(drawer.hidden).toBeTrue();
  });

  it('disambiguates repeated device IDs with hostNames and keeps unique IDs concise', () => {
    fixture = TestBed.createComponent(ConfigSelectedTargetsComponent);
    fixture.componentRef.setInput('ids', ['d1', 'd1', 'd2']);
    fixture.componentRef.setInput('hostNames', ['host-a', 'host-b', 'host-c']);
    fixture.detectChanges();
    query('.cst-toggle').click();
    fixture.detectChanges();
    const chips = Array.from(query('.cst-drawer').querySelectorAll('.cst-chip'));
    expect(chips.map((c) => c.textContent?.trim())).toEqual([
      'd1 (host-a)',
      'd1 (host-b)',
      'd2',
    ]);
    expect(chips[2].getAttribute('title')).toBe('d2 (host-c)');
  });

  it('does not append hostNames when noun is host', () => {
    fixture = TestBed.createComponent(ConfigSelectedTargetsComponent);
    fixture.componentRef.setInput('ids', ['host-a', 'host-a']);
    fixture.componentRef.setInput('hostNames', ['host-x', 'host-y']);
    fixture.componentRef.setInput('noun', 'host');
    fixture.detectChanges();
    query('.cst-toggle').click();
    fixture.detectChanges();
    const chips = Array.from(query('.cst-drawer').querySelectorAll('.cst-chip'));
    expect(chips.map((c) => c.textContent?.trim())).toEqual([
      'host-a',
      'host-a',
    ]);
  });

  it('lazily renders grid items and shows a copy button when opted in', () => {
    fixture = TestBed.createComponent(ConfigSelectedTargetsComponent);
    fixture.componentRef.setInput('ids', ['d1', 'd2']);
    fixture.componentRef.setInput('layout', 'grid');
    fixture.componentRef.setInput('showCopy', true);
    fixture.detectChanges();

    const drawer = query('.cst-drawer');
    expect(drawer.classList).toContain('cst-drawer-grid');
    expect(drawer.querySelectorAll('.cst-id').length).toBe(0);
    expect(
      (fixture.nativeElement as HTMLElement).querySelector('.cst-copy-bar'),
    ).toBeNull();

    query('.cst-toggle').click();
    fixture.detectChanges();

    expect(drawer.querySelectorAll('.cst-id').length).toBe(2);
    const copyBtn = (
      fixture.nativeElement as HTMLElement
    ).querySelector<HTMLButtonElement>('.cst-copy-bar button')!;
    expect(copyBtn.textContent).toContain('Copy 2 device IDs');
    copyBtn.click();
    expect(mockClipboard.copyToClipboard).toHaveBeenCalledOnceWith('d1\nd2');
  });
});
