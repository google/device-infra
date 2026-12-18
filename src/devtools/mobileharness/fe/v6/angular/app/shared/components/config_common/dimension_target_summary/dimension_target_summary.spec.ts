import {ComponentFixture, TestBed} from '@angular/core/testing';

import {DimensionTargetSummaryComponent} from './dimension_target_summary';

describe('DimensionTargetSummaryComponent', () => {
  let fixture: ComponentFixture<DimensionTargetSummaryComponent>;

  function getText(): string {
    return (fixture.nativeElement.textContent as string).replace(/\s+/g, ' ');
  }

  function getChips(): string[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(
      root.querySelectorAll('mat-chip'),
      (chip) => chip.textContent?.trim() ?? '',
    );
  }

  function render(inputs: Record<string, unknown>): void {
    fixture = TestBed.createComponent(DimensionTargetSummaryComponent);
    for (const [name, value] of Object.entries(inputs)) {
      fixture.componentRef.setInput(name, value);
    }
    fixture.detectChanges();
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DimensionTargetSummaryComponent],
    }).compileComponents();
  });

  it('shows the key with the values that are kept, removed and added', () => {
    render({
      'name': 'recovery',
      'kept': ['none'],
      'removed': ['wipe'],
      'added': ['test_harness'],
    });

    expect(getText()).toContain('recovery');
    expect(getChips()).toEqual(['none', '\u2212wipe', '+test_harness']);
  });

  it('adds nothing about tests to a Supported dimension', () => {
    render({'name': 'recovery', 'added': ['wipe']});

    expect(getText()).not.toContain('Required dimension');
    expect(getText()).not.toContain('Tests must');
  });

  it('warns about what the values of a Required dimension mean for tests', () => {
    render({'name': 'pool', 'isRequired': true, 'added': ['shared']});

    expect(getText()).toContain('Required dimension');
    expect(getText()).toContain(
      'Tests must explicitly request matching pool values to use these devices.',
    );
  });

  it('warns that removing a Required dimension opens the devices to more tests', () => {
    render({
      'name': 'pool',
      'isRequired': true,
      'removed': ['shared'],
      'isRemoval': true,
    });

    expect(getText()).toContain(
      'Removing pool allows tests that don\u2019t specify pool to run on these devices.',
    );
  });
});
