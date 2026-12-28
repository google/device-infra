import {OverlayContainer} from '@angular/cdk/overlay';
import {computed, signal} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';

import {
  createInitialValuePickerState,
  PickerValueItem,
  ValuePickerConfig,
  ValuePickerState,
} from '../../models';
import {SearchPageStore} from '../../services/search_page_store';

import {FilterValuePicker} from './filter_value_picker';

class FakeSearchPageStore {
  readonly isTjs = signal<boolean>(false);
  readonly showValuePicker = signal<boolean>(true);
  readonly pickerAnchor = signal<HTMLElement | null>(
    document.createElement('div'),
  );
  readonly pickerConfig = signal<ValuePickerConfig | null>({
    key: 'status',
    title: 'Device Status',
    type: 'list',
    canUseAdvanced: true,
  });
  readonly pickerState = signal<ValuePickerState>(
    createInitialValuePickerState(),
  );
  readonly pickerKey = computed(() => this.pickerConfig()?.key || '');
  readonly pickerTitle = computed(() => this.pickerConfig()?.title || '');
  readonly effectivePickerState = signal<ValuePickerState>({
    ...createInitialValuePickerState(),
    values: [
      {value: 'IDLE', displayLabel: 'Idle', filtered: 10, total: 100},
      {value: 'BUSY', displayLabel: 'Busy', filtered: 20, total: 200},
      {value: 'INIT', displayLabel: 'Initializing', filtered: 5, total: 50},
      {value: 'DYING', displayLabel: 'Dying', filtered: 0, total: 10},
    ],
    selectedValues: new Set(['IDLE']),
  });

  closeValuePicker = jasmine.createSpy('closeValuePicker');
  applyValuePicker = jasmine.createSpy('applyValuePicker');
}

describe('FilterValuePicker', () => {
  let fixture: ComponentFixture<FilterValuePicker>;
  let component: FilterValuePicker;
  let mockStore: FakeSearchPageStore;
  let overlayContainer: OverlayContainer;
  let overlayContainerElement: HTMLElement;

  beforeEach(async () => {
    mockStore = new FakeSearchPageStore();

    await TestBed.configureTestingModule({
      imports: [FilterValuePicker, NoopAnimationsModule],
      providers: [{provide: SearchPageStore, useValue: mockStore}],
    }).compileComponents();

    overlayContainer = TestBed.inject(OverlayContainer);
    overlayContainerElement = overlayContainer.getContainerElement();

    fixture = TestBed.createComponent(FilterValuePicker);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create the component and open the overlay', () => {
    expect(component).toBeTruthy();
    const pickerEl = overlayContainerElement.querySelector('.value-picker');
    expect(pickerEl).not.toBeNull();
  });

  it('should display title and polarity toggle', () => {
    const titleEl = overlayContainerElement.querySelector('.vp-title');
    expect(titleEl?.textContent?.trim()).toBe('Device Status');

    const polarityBtn = overlayContainerElement.querySelector(
      '.vp-polarity-btn',
    ) as HTMLButtonElement;
    expect(polarityBtn).not.toBeNull();
    expect(polarityBtn.textContent).toContain('is');
  });

  it('renders .vp-title-info only when pickerConfig().description is set', () => {
    expect(overlayContainerElement.querySelector('.vp-title-info')).toBeNull();

    mockStore.pickerConfig.set({
      key: 'device_field::version',
      title: 'Version',
      description: 'The device OS version.',
      type: 'list',
    });
    fixture.detectChanges();

    const infoIcon = overlayContainerElement.querySelector(
      '.vp-title-info',
    ) as HTMLElement | null;
    expect(infoIcon).not.toBeNull();
    expect(infoIcon?.getAttribute('aria-label')).toBe('The device OS version.');
  });

  it('should toggle polarity menu and negate selection', () => {
    const polarityBtn = overlayContainerElement.querySelector(
      '.vp-polarity-btn',
    ) as HTMLButtonElement;
    polarityBtn.click();
    fixture.detectChanges();

    const menuItems = overlayContainerElement.querySelectorAll('.vp-pm-item');
    expect(menuItems.length).toBe(2);

    // Select 'is not'
    (menuItems[1] as HTMLElement).click();
    fixture.detectChanges();

    expect(component.isNegated()).toBeTrue();
  });

  it('closes polarity menu when search input is focused', () => {
    const polarityBtn = overlayContainerElement.querySelector(
      '.vp-polarity-btn',
    ) as HTMLButtonElement;
    polarityBtn.click();
    fixture.detectChanges();

    expect(component.showPolarityMenu()).toBeTrue();
    expect(
      overlayContainerElement.querySelector('.vp-polarity-menu.open'),
    ).not.toBeNull();

    const searchInput = overlayContainerElement.querySelector(
      '.vp-search input',
    ) as HTMLInputElement;
    searchInput.focus();
    fixture.detectChanges();

    expect(component.showPolarityMenu()).toBeFalse();
    expect(
      overlayContainerElement.querySelector('.vp-polarity-menu.open'),
    ).toBeNull();
  });

  it('should toggle item selection when clicked', () => {
    expect(component.selectedSet().has('IDLE')).toBeTrue();
    expect(component.selectedSet().has('BUSY')).toBeFalse();

    component.toggleValue({value: 'BUSY', displayLabel: 'Busy'});
    expect(component.selectedSet().has('BUSY')).toBeTrue();

    component.toggleValue({value: 'IDLE', displayLabel: 'Idle'});
    expect(component.selectedSet().has('IDLE')).toBeFalse();
  });

  describe('with exclusiveValues', () => {
    beforeEach(() => {
      mockStore.pickerConfig.set({
        key: 'status',
        title: 'Device Status',
        type: 'list',
        exclusiveValues: ['DYING'],
      });
      fixture.detectChanges();
    });

    it('lists exclusive values after a divider', () => {
      expect(component.displayList().map((i) => i.value)).not.toContain(
        'DYING',
      );
      expect(component.exclusiveList().map((i) => i.value)).toEqual(['DYING']);
      expect(
        overlayContainerElement.querySelector('.vp-exclusive-divider'),
      ).not.toBeNull();
      expect(
        overlayContainerElement.querySelector('.vp-exclusive-section')
          ?.textContent,
      ).toContain('Dying');
    });

    it('unchecks the other values when an exclusive value is checked', () => {
      component.toggleValue({value: 'BUSY', displayLabel: 'Busy'});

      component.toggleValue({value: 'DYING', displayLabel: 'Dying'});

      expect(Array.from(component.selectedSet())).toEqual(['DYING']);
    });

    it('unchecks an exclusive value when another value is checked', () => {
      component.toggleValue({value: 'DYING', displayLabel: 'Dying'});

      component.toggleValue({value: 'BUSY', displayLabel: 'Busy'});

      expect(Array.from(component.selectedSet())).toEqual(['BUSY']);
    });

    it('shows only exclusive matches without the divider', () => {
      component.searchQuery.set('dy');
      fixture.detectChanges();

      expect(component.displayList()).toEqual([]);
      expect(overlayContainerElement.querySelector('.vp-empty')).toBeNull();
      expect(
        overlayContainerElement.querySelector('.vp-exclusive-divider'),
      ).toBeNull();
      expect(
        overlayContainerElement.querySelector('.vp-exclusive-section'),
      ).not.toBeNull();
    });

    it('labels the divider with exclusiveLabel', () => {
      mockStore.pickerConfig.set({
        key: 'status',
        title: 'Device Status',
        type: 'list',
        exclusiveValues: ['DYING'],
        exclusiveLabel: 'Only alone',
      });
      fixture.detectChanges();

      expect(
        overlayContainerElement.querySelector('.vp-exclusive-divider'),
      ).toBeNull();
      expect(
        overlayContainerElement
          .querySelector('.vp-exclusive-label')
          ?.textContent?.trim(),
      ).toBe('Only alone');
    });

    it('drops exclusive values when staging a non-exclusive custom input while loading', () => {
      mockStore.effectivePickerState.set({
        ...createInitialValuePickerState(),
        loading: true,
        values: [],
        selectedValues: new Set(['DYING']),
      });
      fixture.detectChanges();

      component.addCustomInput('CUSTOM_STATE');

      expect(Array.from(component.selectedSet())).toEqual(['CUSTOM_STATE']);
    });

    it('clears other selected values when staging an exclusive custom input while loading', () => {
      mockStore.effectivePickerState.set({
        ...createInitialValuePickerState(),
        loading: true,
        values: [],
        selectedValues: new Set(['IDLE', 'BUSY']),
      });
      fixture.detectChanges();

      component.addCustomInput('DYING');

      expect(Array.from(component.selectedSet())).toEqual(['DYING']);
    });
  });

  it('should handle selectOnlyValue', () => {
    component.selectedSet.set(new Set(['IDLE', 'BUSY', 'INIT']));
    component.selectOnlyValue('INIT');
    expect(Array.from(component.selectedSet())).toEqual(['INIT']);
  });

  it('should handle clearAll', () => {
    component.selectedSet.set(new Set(['IDLE', 'BUSY']));
    component.clearAll();
    expect(component.selectedSet().size).toBe(0);
  });

  it('should filter candidate items by search query', () => {
    component.searchQuery.set('busy');
    fixture.detectChanges();

    const displayed = component.displayList();
    expect(displayed.length).toBe(1);
    expect(displayed[0].value).toBe('BUSY');
  });

  it('should toggle sort column and direction', () => {
    component.toggleSort('value');
    expect(component.sortBy()).toBe('value');
    expect(component.sortAsc()).toBeTrue();

    component.toggleSort('value');
    expect(component.sortAsc()).toBeFalse();
  });

  it('should pin selected items when list exceeds threshold', () => {
    const largeList: PickerValueItem[] = Array.from({length: 25}, (_, idx) => ({
      value: `val_${idx}`,
      displayLabel: `Value ${idx.toString().padStart(2, '0')}`,
      filtered: 10,
      total: 50,
    }));
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: largeList,
      selectedValues: new Set(['val_1', 'val_5', 'val_10', 'val_15']),
    });
    fixture.detectChanges();

    expect(component.pinnedValues().length).toBe(4);
    expect(component.viewportHeight()).toBe(220);
  });

  it('should adapt viewportHeight when no pinned values exist', () => {
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [
        {value: 'A', displayLabel: 'A'},
        {value: 'B', displayLabel: 'B'},
      ],
      selectedValues: new Set<string>(),
    });
    fixture.detectChanges();

    expect(component.pinnedValues().length).toBe(0);
    expect(component.viewportHeight()).toBe(72);
  });

  it('should call store.applyValuePicker on Apply button click', () => {
    component.onApply();
    expect(mockStore.applyValuePicker).toHaveBeenCalled();
  });

  it('should call store.closeValuePicker on Cancel button click', () => {
    component.onCancel();
    expect(mockStore.closeValuePicker).toHaveBeenCalled();
  });

  it('should handle date range picker type including identical from and to bounds', () => {
    mockStore.pickerConfig.set({
      key: 'created_time',
      title: 'Created Time',
      type: 'range',
    });
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [],
      selectedValues: new Set(['2026-01-01T00:00', '2026-01-02T00:00']),
    });
    fixture.detectChanges();

    expect(component.rangeFrom()).toBe('2026-01-01T00:00');
    expect(component.rangeTo()).toBe('2026-01-02T00:00');

    // Same timestamp for both from and to (Set collapses to 1 item, rawValues preserves both)
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [],
      selectedValues: new Set(['2026-07-15T21:30:00.000Z']),
      rawValues: ['2026-07-15T21:30:00.000Z', '2026-07-15T21:30:00.000Z'],
    });
    fixture.detectChanges();

    expect(component.rangeFrom()).toBe('2026-07-15T14:30');
    expect(component.rangeTo()).toBe('2026-07-15T14:30');
  });

  it('should handle namedPair picker type including when name and value are identical', () => {
    mockStore.pickerConfig.set({
      key: 'property',
      title: 'Property',
      type: 'namedPair',
      needsName: true,
    });
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [],
      selectedValues: new Set(['custom_key', 'custom_value']),
    });
    fixture.detectChanges();

    expect(component.propName()).toBe('custom_key');
    expect(component.propVal()).toBe('custom_value');
    expect(component.isApplyDisabled()).toBeFalse();

    // Identical name and value ('test' / 'test')
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [],
      selectedValues: new Set(['test']),
      rawValues: ['test', 'test'],
    });
    fixture.detectChanges();

    expect(component.propName()).toBe('test');
    expect(component.propVal()).toBe('test');
    expect(component.isApplyDisabled()).toBeFalse();
  });

  it('should disable apply button when namedPair has empty key or empty value', () => {
    mockStore.pickerConfig.set({
      key: 'property',
      title: 'Property',
      type: 'namedPair',
      needsName: true,
    });
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [],
      selectedValues: new Set(),
    });
    fixture.detectChanges();

    // 1. Both key and value are initially empty
    expect(component.propName()).toBe('');
    expect(component.propVal()).toBe('');
    expect(component.isApplyDisabled()).toBeTrue();
    const applyBtn = overlayContainerElement.querySelector(
      '.vp-btn.vp-apply',
    ) as HTMLButtonElement;
    expect(applyBtn.disabled).toBeTrue();

    // Attempting to apply does nothing
    component.onApply();
    expect(mockStore.applyValuePicker).not.toHaveBeenCalled();

    // 2. Only key is filled
    component.propName.set('my_key');
    fixture.detectChanges();
    expect(component.isApplyDisabled()).toBeTrue();
    expect(applyBtn.disabled).toBeTrue();

    component.onApply();
    expect(mockStore.applyValuePicker).not.toHaveBeenCalled();

    // 3. Only value is filled (key cleared or whitespace)
    component.propName.set('   ');
    component.propVal.set('my_value');
    fixture.detectChanges();
    expect(component.isApplyDisabled()).toBeTrue();
    expect(applyBtn.disabled).toBeTrue();

    component.onApply();
    expect(mockStore.applyValuePicker).not.toHaveBeenCalled();

    // 4. Both key and value are filled
    component.propName.set('my_key');
    component.propVal.set('my_value');
    fixture.detectChanges();
    expect(component.isApplyDisabled()).toBeFalse();
    expect(applyBtn.disabled).toBeFalse();

    // 5. Clicking apply dispatches event with both key and value
    applyBtn.click();
    expect(mockStore.applyValuePicker).toHaveBeenCalledWith(
      jasmine.objectContaining({
        propName: 'my_key',
        textVal: 'my_value',
        selected: ['my_value'],
      }),
    );
  });

  it('should handle plain text picker type', () => {
    mockStore.pickerConfig.set({
      key: 'description',
      title: 'Description',
      type: 'text',
    });
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [],
      selectedValues: new Set(['hello world']),
    });
    fixture.detectChanges();

    expect(component.textVal()).toBe('hello world');
  });

  it('should derive UI flags correctly for Fleet vs TJS modes', () => {
    // Fleet list mode with advanced
    mockStore.isTjs.set(false);
    mockStore.pickerConfig.set({
      key: 'status',
      title: 'Device Status',
      type: 'list',
      canUseAdvanced: true,
    });
    fixture.detectChanges();
    expect(component.showNegateToggle()).toBeTrue();
    expect(component.showAdvancedMenu()).toBeTrue();
    expect(component.showSearchInput()).toBeTrue();
    expect(component.showRowActions()).toBeTrue();

    // TJS list mode (no negation, no advanced, no row actions)
    mockStore.isTjs.set(true);
    mockStore.pickerConfig.set({
      key: 'status',
      title: 'Test Status',
      type: 'list',
      canUseAdvanced: false,
    });
    fixture.detectChanges();
    expect(component.showNegateToggle()).toBeFalse();
    expect(component.showAdvancedMenu()).toBeFalse();
    expect(component.showSearchInput()).toBeTrue();
    expect(component.showRowActions()).toBeFalse();

    // TJS text mode
    mockStore.pickerConfig.set({
      key: 'user',
      title: 'User',
      type: 'text',
    });
    fixture.detectChanges();
    expect(component.showNegateToggle()).toBeFalse();
    expect(component.showAdvancedMenu()).toBeFalse();
    expect(component.showSearchInput()).toBeFalse();
    expect(component.showRowActions()).toBeFalse();
  });

  it('should fold custom selected items not in backend values with count 0 and dimmed style, and allow deselecting', () => {
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: [
        {value: 'IDLE', displayLabel: 'Idle', filtered: 10, total: 100},
        {value: 'BUSY', displayLabel: 'Busy', filtered: 20, total: 200},
      ],
      selectedValues: new Set(['IDLE', 'CUSTOM_STATUS']),
    });
    fixture.detectChanges();

    const displayed = component.displayList();
    const customItem = displayed.find((i) => i.value === 'CUSTOM_STATUS');
    expect(customItem).toBeDefined();
    expect(customItem?.filtered).toBe(0);
    expect(customItem?.total).toBe(0);

    // The user can deselect the custom item
    expect(component.selectedSet().has('CUSTOM_STATUS')).toBeTrue();
    component.toggleValue(customItem!);
    expect(component.selectedSet().has('CUSTOM_STATUS')).toBeFalse();
  });

  it('should duplicate custom selected items in pinned section when list exceeds threshold', () => {
    const largeList: PickerValueItem[] = Array.from({length: 25}, (_, idx) => ({
      value: `val_${idx}`,
      displayLabel: `Value ${idx.toString().padStart(2, '0')}`,
      filtered: 10,
      total: 50,
    }));
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      values: largeList,
      selectedValues: new Set(['val_1', 'CUSTOM_STATUS']),
    });
    fixture.detectChanges();

    const pinned = component.pinnedValues();
    expect(pinned.length).toBe(2);
    expect(pinned.some((i) => i.value === 'CUSTOM_STATUS')).toBeTrue();
    expect(pinned.some((i) => i.value === 'val_1')).toBeTrue();

    const customPinned = pinned.find((i) => i.value === 'CUSTOM_STATUS');
    expect(customPinned?.filtered).toBe(0);
    expect(customPinned?.total).toBe(0);
  });

  it('should stage custom input on search enter only when loading is true', () => {
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      loading: true,
      values: [],
      selectedValues: new Set(),
    });
    fixture.detectChanges();

    component.searchQuery.set('custom_while_loading');
    component.onSearchEnter();

    expect(component.selectedSet().has('custom_while_loading')).toBeTrue();
    expect(mockStore.applyValuePicker).not.toHaveBeenCalled();
  });

  it('should not stage custom input on search enter when loading is false, but apply current search state', () => {
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      loading: false,
      values: [
        {value: 'IDLE', displayLabel: 'Idle', filtered: 10, total: 100},
        {value: 'BUSY', displayLabel: 'Busy', filtered: 20, total: 200},
      ],
      selectedValues: new Set(['IDLE']),
    });
    fixture.detectChanges();

    component.searchQuery.set('custom_query');
    component.onSearchEnter();

    expect(component.selectedSet().has('custom_query')).toBeFalse();
    expect(mockStore.applyValuePicker).toHaveBeenCalled();
  });

  it('should emit empty selected array on apply if no items are checked even if searchQuery has text', () => {
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      loading: false,
      values: [{value: 'IDLE', displayLabel: 'Idle', filtered: 10, total: 100}],
      selectedValues: new Set(),
    });
    fixture.detectChanges();

    component.searchQuery.set('unselected_query');
    component.onApply();

    expect(mockStore.applyValuePicker).toHaveBeenCalledWith(
      jasmine.objectContaining({
        selected: [],
      }),
    );
  });

  it('should reset searchQuery when picker is closed and reopened', () => {
    component.searchQuery.set('previous_query');
    expect(component.searchQuery()).toBe('previous_query');

    // Close picker
    mockStore.showValuePicker.set(false);
    mockStore.pickerConfig.set(null);
    fixture.detectChanges();

    // Reopen picker
    mockStore.pickerConfig.set({
      key: 'status',
      title: 'Device Status',
      type: 'list',
    });
    mockStore.showValuePicker.set(true);
    fixture.detectChanges();

    expect(component.searchQuery()).toBe('');
  });

  it('should apply updated advanced matching text on apply', () => {
    mockStore.pickerConfig.set({
      key: 'model',
      title: 'Model',
      type: 'list',
      canUseAdvanced: true,
    });
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      loading: false,
      advanced: {
        active: true,
        mode: 'prefix',
        text: 'old_prefix',
        values: [],
      },
    });
    mockStore.showValuePicker.set(true);
    fixture.detectChanges();

    expect(component.isAdvanced()).toBeTrue();
    expect(component.advMode()).toBe('prefix');
    expect(component.advText()).toBe('old_prefix');

    // User updates advText
    component.advText.set('new_prefix');
    component.onApply();

    expect(mockStore.applyValuePicker).toHaveBeenCalledWith(
      jasmine.objectContaining({
        isAdvanced: true,
        advMode: 'prefix',
        advText: 'new_prefix',
        advValues: undefined,
      }),
    );
  });

  it('should apply updated advanced matching values in multi-mode on apply', () => {
    mockStore.pickerConfig.set({
      key: 'model',
      title: 'Model',
      type: 'list',
      canUseAdvanced: true,
    });
    mockStore.effectivePickerState.set({
      ...createInitialValuePickerState(),
      loading: false,
      advanced: {
        active: true,
        mode: 'exactly',
        text: '',
        values: ['Pixel 6'],
      },
    });
    mockStore.showValuePicker.set(true);
    fixture.detectChanges();

    component.advValues.set(['Pixel 7', 'Pixel 8']);
    component.onApply();

    expect(mockStore.applyValuePicker).toHaveBeenCalledWith(
      jasmine.objectContaining({
        isAdvanced: true,
        advMode: 'exactly',
        advText: undefined,
        advValues: ['Pixel 7', 'Pixel 8'],
      }),
    );
  });

  describe('footerStatusText', () => {
    it('returns empty string for non-list filter types', () => {
      mockStore.pickerConfig.set({
        key: 'date',
        title: 'Date Range',
        type: 'range',
      });
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('');
    });

    it('computes selected and excluded status text for standard list filters', () => {
      mockStore.pickerConfig.set({
        key: 'status',
        title: 'Device Status',
        type: 'list',
      });
      component.isNegated.set(false);
      component.selectedSet.set(new Set());
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('No options selected');

      component.selectedSet.set(new Set(['IDLE']));
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('1 option selected');

      component.selectedSet.set(new Set(['IDLE', 'BUSY']));
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('2 options selected');

      component.isNegated.set(true);
      component.selectedSet.set(new Set());
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('No options excluded');

      component.selectedSet.set(new Set(['IDLE']));
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('1 option excluded');
    });

    it('computes status text for advanced single-mode (prefix, substring, regex)', () => {
      mockStore.pickerConfig.set({
        key: 'model',
        title: 'Model',
        type: 'list',
        canUseAdvanced: true,
      });
      mockStore.effectivePickerState.set({
        ...createInitialValuePickerState(),
        loading: false,
        advanced: {
          active: true,
          mode: 'prefix',
          text: '',
          values: [],
        },
      });
      mockStore.showValuePicker.set(true);
      fixture.detectChanges();

      expect(component.footerStatusText()).toBe('No values added');

      component.advText.set('Pixel');
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('1 value added');
    });

    it('computes status text for advanced multi-mode (exactly, at_least)', () => {
      mockStore.pickerConfig.set({
        key: 'model',
        title: 'Model',
        type: 'list',
        canUseAdvanced: true,
      });
      mockStore.effectivePickerState.set({
        ...createInitialValuePickerState(),
        loading: false,
        advanced: {
          active: true,
          mode: 'exactly',
          text: '',
          values: [],
        },
      });
      mockStore.showValuePicker.set(true);
      fixture.detectChanges();

      expect(component.footerStatusText()).toBe('No values added');

      component.advValues.set(['Pixel 7']);
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('1 value added');

      component.advValues.set(['Pixel 7', 'Pixel 8']);
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('2 values added');
    });

    it('computes status text, disables Apply on invalid integer, and dispatches intOp in compare_int mode', () => {
      mockStore.pickerConfig.set({
        key: 'dimension::battery_level',
        title: 'Battery Level',
        type: 'list',
        canUseAdvanced: true,
        canCompareInt: true,
      });
      mockStore.effectivePickerState.set({
        ...createInitialValuePickerState(),
        loading: false,
        advanced: {
          active: true,
          mode: 'compare_int',
          text: '',
          values: [],
          intOp: 'gte',
        },
      });
      mockStore.showValuePicker.set(true);
      fixture.detectChanges();

      expect(component.intOp()).toBe('gte');
      expect(component.footerStatusText()).toBe('No values added');
      expect(component.isApplyDisabled()).toBeFalse();

      component.advText.set('not_int');
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('Invalid integer');
      expect(component.isApplyDisabled()).toBeTrue();
      component.onApply();
      expect(mockStore.applyValuePicker).not.toHaveBeenCalled();

      component.advText.set('20');
      component.intOp.set('lte');
      fixture.detectChanges();
      expect(component.footerStatusText()).toBe('1 value added');
      expect(component.isApplyDisabled()).toBeFalse();

      component.onApply();
      expect(mockStore.applyValuePicker).toHaveBeenCalledWith(
        jasmine.objectContaining({
          isAdvanced: true,
          advMode: 'compare_int',
          advText: '20',
          intOp: 'lte',
        }),
      );
    });
  });
});
