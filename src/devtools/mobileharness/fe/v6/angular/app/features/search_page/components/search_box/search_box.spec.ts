import {Component, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {provideNoopAnimations} from '@angular/platform-browser/animations';

import {HeaderSearchDockDirective} from '../../../../shared/directives/header_search_dock/header_search_dock';
import {ValuePickerConfig} from '../../models/filter_picker_models';
import {SearchPageStore} from '../../services/search_page_store';
import {SearchBox} from './search_box';
import {SearchInput} from './search_input/search_input';

@Component({
  selector: 'app-search-input',
  standalone: true,
  template: '',
  providers: [{provide: SearchInput, useExisting: StubSearchInput}],
})
class StubSearchInput {
  readonly focusInput = jasmine.createSpy('focusInput');
}

@Component({
  selector: 'app-filter-presets',
  standalone: true,
  template: '',
})
class StubFilterPresets {}

@Component({
  selector: 'app-filter-value-picker',
  standalone: true,
  template: '<div class="stub-value-picker"></div>',
})
class StubFilterValuePicker {}

class FakeSearchPageStore {
  readonly isLandingState = signal(true);
  readonly pickerAnchor = signal<HTMLElement | null>(null);
  readonly pickerConfig = signal<ValuePickerConfig | null>(null);
}

describe('SearchBox', () => {
  let fixture: ComponentFixture<SearchBox>;
  let component: SearchBox;
  let mockStore: FakeSearchPageStore;

  beforeEach(async () => {
    mockStore = new FakeSearchPageStore();

    await TestBed.configureTestingModule({
      imports: [SearchBox],
      providers: [
        provideNoopAnimations(),
        {provide: SearchPageStore, useValue: mockStore},
      ],
    })
      .overrideComponent(SearchBox, {
        set: {
          imports: [
            HeaderSearchDockDirective,
            StubFilterPresets,
            StubSearchInput,
            StubFilterValuePicker,
          ],
        },
      })
      .compileComponents();

    fixture = TestBed.createComponent(SearchBox);
    component = fixture.componentInstance;
  });

  it('does not render built-in value picker when pickerAnchor is null', () => {
    mockStore.pickerConfig.set({key: 'state', type: 'list'});
    fixture.detectChanges();

    expect(
      fixture.nativeElement.querySelector('app-filter-value-picker'),
    ).toBeNull();
  });

  it('renders built-in value picker for built-in picker types', () => {
    mockStore.pickerAnchor.set(document.createElement('div'));
    for (const type of ['list', 'range', 'namedPair', 'text'] as const) {
      mockStore.pickerConfig.set({key: 'state', type});
      fixture.detectChanges();

      expect(
        fixture.nativeElement.querySelector('app-filter-value-picker'),
      ).not.toBeNull();
    }
  });

  it('omits built-in value picker when pickerConfig type is custom', () => {
    mockStore.pickerAnchor.set(document.createElement('div'));
    mockStore.pickerConfig.set({key: 'device_specs', type: 'custom'});
    fixture.detectChanges();

    expect(
      fixture.nativeElement.querySelector('app-filter-value-picker'),
    ).toBeNull();
  });

  it('switches cleanly between built-in and custom picker types', () => {
    mockStore.pickerAnchor.set(document.createElement('div'));
    mockStore.pickerConfig.set({key: 'state', type: 'list'});
    fixture.detectChanges();
    expect(
      fixture.nativeElement.querySelector('app-filter-value-picker'),
    ).not.toBeNull();

    mockStore.pickerConfig.set({key: 'device_specs', type: 'custom'});
    fixture.detectChanges();
    expect(
      fixture.nativeElement.querySelector('app-filter-value-picker'),
    ).toBeNull();
  });

  it('delegates focusInput to SearchInput', () => {
    fixture.detectChanges();

    component.focusInput();

    const searchInput = component.searchInputComponent();
    expect(searchInput?.focusInput).toHaveBeenCalled();
  });
});
