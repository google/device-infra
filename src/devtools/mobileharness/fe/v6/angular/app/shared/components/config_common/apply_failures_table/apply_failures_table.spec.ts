import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ClipboardService} from '../../../services/clipboard_service';
import {SnackBarService} from '../../../services/snackbar_service';
import {ApplyFailuresTableComponent} from './apply_failures_table';

describe('ApplyFailuresTableComponent', () => {
  let fixture: ComponentFixture<ApplyFailuresTableComponent>;

  function getCells(selector: string): string[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(
      root.querySelectorAll(selector),
      (cell) => cell.textContent?.trim() ?? '',
    );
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
      imports: [ApplyFailuresTableComponent],
      providers: [
        {provide: ClipboardService, useValue: mockClipboard},
        {provide: SnackBarService, useValue: mockSnackBar},
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(ApplyFailuresTableComponent);
    fixture.componentRef.setInput('failures', [
      {id: 'd1', dimensionName: 'recovery', reason: 'Device not found'},
      {id: 'd2', dimensionName: 'pool', reason: 'No permission'},
    ]);
  });

  it('lists what could not be updated with the reason', () => {
    fixture.detectChanges();

    expect(getCells('th')).toEqual(['Device ID', 'Reason']);
    expect(getCells('td')).toEqual([
      'd1',
      'Device not found',
      'd2',
      'No permission',
    ]);
  });

  it('names the dimension when asked to, and words the table for hosts', () => {
    fixture.componentRef.setInput('showsDimension', true);
    fixture.componentRef.setInput('noun', 'host');
    fixture.detectChanges();

    const table = fixture.nativeElement.querySelector('table') as HTMLElement;
    expect(table.getAttribute('aria-label')).toBe(
      'Hosts that could not be updated',
    );
    expect(getCells('th')).toEqual(['Host Name', 'Dimension', 'Reason']);
    expect(getCells('td').slice(0, 3)).toEqual([
      'd1',
      'recovery',
      'Device not found',
    ]);
  });

  it('shows Host Name column when device failures include hostName', () => {
    fixture.componentRef.setInput('failures', [
      {id: 'd1', hostName: 'host-a', reason: 'Device not found'},
      {id: 'd1', hostName: 'host-b', reason: 'No permission'},
    ]);
    fixture.detectChanges();

    expect(getCells('th')).toEqual(['Device ID', 'Host Name', 'Reason']);
    expect(getCells('td')).toEqual([
      'd1',
      'host-a',
      'Device not found',
      'd1',
      'host-b',
      'No permission',
    ]);
  });

  it('shows a dash for a failure without a host name', () => {
    fixture.componentRef.setInput('failures', [
      {id: 'd1', hostName: 'host-a', reason: 'Device not found'},
      {id: 'd2', reason: 'No permission'},
    ]);
    fixture.detectChanges();

    expect(getCells('td')).toEqual([
      'd1',
      'host-a',
      'Device not found',
      'd2',
      '\u2014',
      'No permission',
    ]);
  });

  it('adds no second Host Name column for hosts', () => {
    fixture.componentRef.setInput('noun', 'host');
    fixture.componentRef.setInput('failures', [
      {id: 'host-1', hostName: 'host-1', reason: 'No permission'},
    ]);
    fixture.detectChanges();

    expect(getCells('th')).toEqual(['Host Name', 'Reason']);
  });

  it('supports withHost, custom host labels, paging, and copying all IDs', () => {
    const many = Array.from({length: 55}, (_, i) => ({
      id: `d-${i}`,
      reason: 'Unavailable',
    }));
    fixture.componentRef.setInput('failures', many);
    fixture.componentRef.setInput('withHost', true);
    fixture.componentRef.setInput('hostHeader', 'Host name');
    fixture.componentRef.setInput('missingHostText', 'Not reported');
    fixture.componentRef.setInput('pageSize', 50);
    fixture.componentRef.setInput('showCopy', true);
    fixture.detectChanges();

    const root = fixture.nativeElement as HTMLElement;
    expect(getCells('th')).toEqual(['Device ID', 'Host name', 'Reason']);
    expect(getCells('td').slice(0, 3)).toEqual([
      'd-0',
      'Not reported',
      'Unavailable',
    ]);
    expect(root.querySelectorAll('tbody tr').length).toBe(50);
    expect(root.textContent).toContain('Show 5 more');

    root.querySelector<HTMLButtonElement>('.aft-copy-bar button')!.click();
    expect(mockClipboard.copyToClipboard).toHaveBeenCalledOnceWith(
      many.map((item) => item.id).join('\n'),
    );

    fixture.componentRef.setInput('withHost', false);
    fixture.detectChanges();
    expect(getCells('th')).toEqual(['Device ID', 'Reason']);
  });
});
