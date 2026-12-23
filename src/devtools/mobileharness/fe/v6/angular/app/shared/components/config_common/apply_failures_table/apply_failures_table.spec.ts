import {ComponentFixture, TestBed} from '@angular/core/testing';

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

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ApplyFailuresTableComponent],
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
});
