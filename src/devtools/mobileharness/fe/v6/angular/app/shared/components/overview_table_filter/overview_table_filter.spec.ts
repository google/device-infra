import {HarnessLoader} from '@angular/cdk/testing';
import {TestbedHarnessEnvironment} from '@angular/cdk/testing/testbed';
import {Component, signal, viewChild} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatButtonHarness} from '@angular/material/button/testing';
import {provideNoopAnimations} from '@angular/platform-browser/animations';

import {OverviewTableEmptyState} from './overview_table_empty_state';
import {
  createOverviewTableFilter,
  matchesTableFilter,
} from './overview_table_filter';
import {OverviewTableFilterBar} from './overview_table_filter_bar';

interface SampleRow {
  readonly id: string;
  readonly name: string;
  readonly status: string;
}

@Component({
  imports: [OverviewTableFilterBar, OverviewTableEmptyState],
  template: `
    <app-overview-table-filter-bar
      #filterBar
      [(searchText)]="filter.searchText"
      placeholder="Filter tests"
      ariaLabel="Filter child tests"
    />
    @if (filter.isActive() && filter.filteredItems().length === 0) {
      <app-overview-table-empty-state
        message="No tests match your filters."
        (clearFilters)="filterBar.clear()"
      />
    }
  `,
})
class FilterHost {
  readonly filterBar = viewChild.required(OverviewTableFilterBar);
  readonly entityId = signal('job-1');
  readonly rows = signal<readonly SampleRow[]>([
    {id: 't-1', name: 'CameraVideoTest', status: 'Pass'},
    {id: 't-2', name: 'CameraCaptureTest', status: 'Fail'},
    {id: 't-3', name: 'AudioPlaybackTest', status: 'Error'},
    {id: 't-4', name: 'CameraHdrTest', status: 'Pass'},
  ]);
  readonly filter = createOverviewTableFilter(this.rows, {
    getSearchText: (row) => `${row.id} ${row.name} ${row.status}`,
    itemNoun: 'tests',
    resetKey: this.entityId,
  });
}

describe('matchesTableFilter', () => {
  it('matches all whitespace-separated search tokens case-insensitively', () => {
    expect(
      matchesTableFilter('t-2 CameraCaptureTest Fail', '  CAMERA   fail '),
    ).toBeTrue();
    expect(
      matchesTableFilter('t-2 CameraCaptureTest Fail', 'camera pass'),
    ).toBeFalse();
    expect(matchesTableFilter('t-2 CameraCaptureTest Fail', '   ')).toBeTrue();
  });
});

describe('createOverviewTableFilter', () => {
  it('resets the search text when resetKey changes', () => {
    const entityId = signal('job-a');
    const items = signal<readonly SampleRow[]>([
      {id: '1', name: 'Alpha', status: 'Pass'},
      {id: '2', name: 'Beta', status: 'Fail'},
    ]);
    const filter = createOverviewTableFilter(items, {
      getSearchText: (row) => `${row.id} ${row.name}`,
      itemNoun: 'tests',
      resetKey: entityId,
    });

    expect(filter.filteredItems()).toBe(items());

    filter.searchText.set('alpha');
    expect(filter.showingLabel()).toBe('Showing 1 of 2 tests');

    entityId.set('job-b');

    expect(filter.searchText()).toBe('');
    expect(filter.isActive()).toBeFalse();
    expect(filter.showingLabel()).toBe('');
  });

  it('works without resetKey and ignores whitespace-only text', () => {
    const items = signal<readonly SampleRow[]>([
      {id: '1', name: 'Alpha', status: 'Pass'},
      {id: '2', name: 'Beta', status: 'Fail'},
    ]);
    const filter = createOverviewTableFilter(items, {
      getSearchText: (row) => `${row.id} ${row.name}`,
      itemNoun: 'tests',
    });

    expect(filter.filteredItems()).toBe(items());

    filter.searchText.set('   ');
    expect(filter.isActive()).toBeFalse();
    expect(filter.filteredItems()).toBe(items());

    filter.searchText.set('beta');
    expect(filter.filteredItems().map((row) => row.id)).toEqual(['2']);
    expect(filter.isActive()).toBeTrue();
    expect(filter.showingLabel()).toBe('Showing 1 of 2 tests');
  });
});

describe('OverviewTableFilterBar and OverviewTableEmptyState', () => {
  let fixture: ComponentFixture<FilterHost>;
  let host: FilterHost;
  let loader: HarnessLoader;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [FilterHost],
      providers: [provideNoopAnimations()],
    }).compileComponents();

    fixture = TestBed.createComponent(FilterHost);
    host = fixture.componentInstance;
    loader = TestbedHarnessEnvironment.loader(fixture);
    fixture.detectChanges();
  });

  function clearTextBtnElement(): HTMLButtonElement {
    return fixture.nativeElement.querySelector(
      'button[aria-label="Clear filter"]',
    ) as HTMLButtonElement;
  }

  function filterInput(): HTMLInputElement {
    return fixture.nativeElement.querySelector(
      'input[aria-label="Filter child tests"]',
    ) as HTMLInputElement;
  }

  /** Types into the filter field the way a user would. */
  function typeFilterText(text: string): void {
    const inputEl = filterInput();
    inputEl.focus();
    inputEl.value = text;
    inputEl.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('renders a GM3 pill search field with a visible search icon', () => {
    const field = fixture.nativeElement.querySelector(
      '.filter-field',
    ) as HTMLElement;
    const icon = field.querySelector('.search-icon') as HTMLElement;

    expect(icon.textContent).toBe('search');
    expect(icon.getBoundingClientRect().width).toBe(20);
    expect(field.getBoundingClientRect().height).toBe(40);
    expect(getComputedStyle(field).borderTopLeftRadius).toBe('20px');
  });

  it('filters rows by search text and returns focus to the input on Clear filter', async () => {
    const clearTextBtn = await loader.getHarness(
      MatButtonHarness.with({selector: '[aria-label="Clear filter"]'}),
    );
    expect(await clearTextBtn.isDisabled()).toBeTrue();
    typeFilterText('camera fail');
    const inputEl = filterInput();

    expect(host.filter.filteredItems().map((row) => row.id)).toEqual(['t-2']);
    expect(host.filter.showingLabel()).toBe('Showing 1 of 4 tests');
    expect(await clearTextBtn.isDisabled()).toBeFalse();

    await clearTextBtn.focus();
    expect(document.activeElement).not.toBe(inputEl);
    await clearTextBtn.click();
    fixture.detectChanges();

    expect(host.filter.searchText()).toBe('');
    expect(document.activeElement).toBe(inputEl);
    expect(await clearTextBtn.isDisabled()).toBeTrue();

    typeFilterText('hdr');
    clearTextBtnElement().focus();
    expect(document.activeElement).toBe(clearTextBtnElement());
    host.filterBar().clear();
    fixture.detectChanges();

    expect(host.filter.searchText()).toBe('');
    expect(document.activeElement).toBe(inputEl);
  });

  it('clears non-empty text on Escape and marks the keypress handled, then leaves Escape alone when empty', () => {
    typeFilterText('camera');
    const inputEl = filterInput();

    const escapeWithText = new KeyboardEvent('keydown', {
      key: 'Escape',
      bubbles: true,
      cancelable: true,
    });
    inputEl.dispatchEvent(escapeWithText);
    fixture.detectChanges();

    expect(escapeWithText.defaultPrevented).toBeTrue();
    expect(host.filter.searchText()).toBe('');

    const escapeWhenEmpty = new KeyboardEvent('keydown', {
      key: 'Escape',
      bubbles: true,
      cancelable: true,
    });
    inputEl.dispatchEvent(escapeWhenEmpty);
    fixture.detectChanges();

    expect(escapeWhenEmpty.defaultPrevented).toBeFalse();
    expect(host.filter.searchText()).toBe('');
  });

  it('shows the empty state when no rows match and clears all filters on click', async () => {
    typeFilterText('nonexistent');

    const emptyStatus = fixture.nativeElement.querySelector(
      '[role="status"]',
    ) as HTMLElement;
    expect(emptyStatus.textContent).toContain('No tests match your filters.');
    expect(emptyStatus.querySelector('.empty-icon')?.textContent).toBe(
      'search_off',
    );
    expect(
      getComputedStyle(
        emptyStatus.querySelector('.clear-filters-button') as HTMLElement,
      ).letterSpacing,
    ).toBe('normal');

    const inputEl = filterInput();
    const clearFiltersBtn = await loader.getHarness(
      MatButtonHarness.with({text: 'Clear filters'}),
    );
    await clearFiltersBtn.focus();
    expect(document.activeElement).not.toBe(inputEl);
    await clearFiltersBtn.click();
    fixture.detectChanges();

    expect(host.filter.isActive()).toBeFalse();
    expect(host.filter.filteredItems().length).toBe(4);
    expect(fixture.nativeElement.querySelector('[role="status"]')).toBeNull();
    expect(document.activeElement).toBe(inputEl);
  });
});
