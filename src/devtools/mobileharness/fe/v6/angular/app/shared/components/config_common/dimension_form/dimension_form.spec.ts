import {provideZonelessChangeDetection} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {of} from 'rxjs';

import {DimensionList} from '../../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../core/services/config/config_service';
import {DimensionFormComponent} from './dimension_form';

describe('DimensionFormComponent', () => {
  let fixture: ComponentFixture<DimensionFormComponent>;
  let mockConfigService: jasmine.SpyObj<ConfigService>;

  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

  function getText(): string {
    return fixture.nativeElement.textContent as string;
  }

  function queryAll(selector: string): HTMLElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLElement>(selector));
  }

  function queryInputs(selector: string): HTMLInputElement[] {
    const root: HTMLElement = fixture.nativeElement;
    return Array.from(root.querySelectorAll<HTMLInputElement>(selector));
  }

  /** Renders pending changes and waits for loaded data to be shown. */
  async function settle(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  /** Clicks the add button of the Supported (0) or Required (1) section. */
  function clickAdd(sectionIndex: number): void {
    queryAll('.dfm-add')[sectionIndex].click();
    fixture.detectChanges();
  }

  function typeInto(input: HTMLInputElement, text: string): void {
    input.value = text;
    input.dispatchEvent(new Event('input', {bubbles: true}));
    fixture.detectChanges();
  }

  /** Opens the picker of an input and returns the options it shows. */
  function openPicker(input: HTMLInputElement): HTMLElement[] {
    input.dispatchEvent(new Event('focus'));
    input.dispatchEvent(new Event('focusin', {bubbles: true}));
    fixture.detectChanges();
    const panelId = input.getAttribute('aria-controls');
    return panelId
      ? Array.from(document.querySelectorAll(`#${panelId} mat-option`))
      : [];
  }

  /** Returns the main text, then the notes, of each option. */
  function getOptionTexts(options: HTMLElement[]): string[][] {
    return options.map((option) =>
      Array.from(
        option.querySelectorAll(
          '.dfm-option-name, .dfm-option-text, .dfm-option-note',
        ),
        (element) => (element.textContent ?? '').trim(),
      ),
    );
  }

  function getKeyInput(): HTMLInputElement {
    return queryInputs('.dfm-key-input')[0];
  }

  function getValueInput(): HTMLInputElement {
    return queryInputs('.dfm-value-input')[0];
  }

  function getKeys(): string[] {
    return queryAll('.dfm-key').map((key) => key.textContent?.trim() ?? '');
  }

  function getValues(): string[] {
    return queryAll('mat-chip-row .mat-mdc-chip-action-label').map(
      (label) => label.textContent?.trim() ?? '',
    );
  }

  /** Adds a Supported dimension and picks the first offered key (recovery). */
  async function addRecovery(): Promise<void> {
    clickAdd(0);
    openPicker(getKeyInput())[0].click();
    await settle();
  }

  function pressKey(
    input: HTMLInputElement,
    key: string,
    keyCode: number,
  ): void {
    input.dispatchEvent(
      new KeyboardEvent('keydown', {
        key,
        keyCode,
        bubbles: true,
        cancelable: true,
      }),
    );
    fixture.detectChanges();
  }

  function leave(input: HTMLInputElement): void {
    input.dispatchEvent(new Event('blur'));
    fixture.detectChanges();
  }

  beforeEach(async () => {
    mockConfigService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getDimensionValueSuggestions',
    ]);
    mockConfigService.getDimensionValueSuggestions.and.returnValue(
      of({
        candidateValues: [
          {
            values: ['wipe', 'test_harness'],
            deviceCount: 90,
            usedOnOtherDevicesCount: 90,
          },
          {values: [], deviceCount: 7, usedOnOtherDevicesCount: 7},
          {values: ['none'], deviceCount: 1, usedOnOtherDevicesCount: 1},
        ],
      }),
    );

    await TestBed.configureTestingModule({
      imports: [DimensionFormComponent],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: mockConfigService},
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(DimensionFormComponent);
    fixture.componentRef.setInput('labels', {
      emptySupported: 'No supported dimensions in template.',
      emptyRequired: 'No required dimensions in template.',
      keyInUse: 'in the template',
    });
    fixture.componentRef.setInput('curatedDimensions', [
      {
        dimensionName: 'recovery',
        dimensionList: SUPPORTED,
        description:
          'Recovery action between tests, such as wipe or test_harness',
      },
      {
        dimensionName: 'skip_suw_app',
        dimensionList: SUPPORTED,
        description:
          'Setup wizard packages disabled on the device during preparation',
      },
      {dimensionName: 'pool', dimensionList: REQUIRED},
    ]);
    fixture.componentRef.setInput('blockedDimensionNames', ['model']);
    fixture.detectChanges();
  });

  describe('sections', () => {
    it('shows the empty copy and an add button for both dimension lists', () => {
      expect(getText()).toContain('No supported dimensions in template.');
      expect(getText()).toContain('No required dimensions in template.');
      expect(
        queryAll('.dfm-add').map((button) => button.textContent?.trim()),
      ).toEqual(['add Supported Dimension', 'add Required Dimension']);
      expect(queryAll('app-dimension-row').length).toBe(0);
    });

    it('hides the empty copy of a list that has saved dimensions', () => {
      fixture.componentRef.setInput('dimensions', [
        {name: 'recovery', dimensionList: SUPPORTED, values: ['test_harness']},
      ]);
      fixture.detectChanges();

      expect(getText()).not.toContain('No supported dimensions in template.');
      expect(getText()).toContain('No required dimensions in template.');
    });

    it('adds a dimension with a focused key input and no values input', () => {
      clickAdd(0);

      expect(document.activeElement).toBe(getKeyInput());
      expect(getText()).toContain('Choose a dimension key first');
      expect(queryAll('.dfm-value-input').length).toBe(0);
      expect(getText()).not.toContain('No supported dimensions in template.');
      expect(getText()).toContain('No required dimensions in template.');
    });

    it('replaces a dimension that still has no key when adding another', () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'la');
      clickAdd(0);

      expect(queryAll('.dfm-key-input').length).toBe(1);
      expect(getKeyInput().value).toBe('');
      expect(document.activeElement).toBe(getKeyInput());
    });

    it('removes an added dimension', () => {
      clickAdd(1);
      queryAll('.dfm-remove')[0].click();
      fixture.detectChanges();

      expect(queryAll('app-dimension-row').length).toBe(0);
      expect(getText()).toContain('No required dimensions in template.');
    });
  });

  describe('saved dimensions', () => {
    beforeEach(() => {
      fixture.componentRef.setInput('dimensions', [
        {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
        {
          name: 'recovery',
          dimensionList: SUPPORTED,
          values: ['wipe', 'test_harness'],
          differingDeviceCount: 3,
        },
      ]);
      fixture.detectChanges();
    });

    it('shows them in their sections without moving the focus to them', () => {
      expect(getKeys()).toEqual(['recovery', 'pool']);
      expect(getValues()).toEqual(['wipe', 'test_harness', 'shared']);
      expect(queryAll('.dfm-value-input')).not.toContain(
        document.activeElement as HTMLElement,
      );
      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).not.toHaveBeenCalled();
    });

    it('does not offer their keys for another dimension', () => {
      clickAdd(0);

      expect(getOptionTexts(openPicker(getKeyInput()))).toEqual([
        [
          'skip_suw_app',
          'Setup wizard packages disabled on the device during preparation',
        ],
      ]);
    });

    it('can be saved once they are changed', () => {
      const form = fixture.componentInstance;
      expect(form.canSave()).toBeFalse();

      queryAll('[matChipRemove]')[0].click();
      fixture.detectChanges();

      expect(form.canSave()).toBeTrue();
      expect(form.draft()).toEqual([
        {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
        {name: 'recovery', dimensionList: SUPPORTED, values: ['test_harness']},
      ]);
    });

    it('can be saved without any dimension once all are removed', () => {
      for (const button of queryAll('.dfm-remove')) {
        button.click();
      }
      fixture.detectChanges();

      expect(fixture.componentInstance.canSave()).toBeTrue();
      expect(fixture.componentInstance.draft()).toEqual([]);
    });

    it('stay visible as removed until saving, with an Undo', () => {
      const form = fixture.componentInstance;
      queryAll('.dfm-remove')[0].click();
      fixture.detectChanges();

      expect(
        queryAll('.dfm-removed-key, .dfm-removed-note, .dfm-undo').map(
          (element) => element.textContent?.trim(),
        ),
      ).toEqual(['recovery', 'Removed when you save.', 'Undo']);
      expect(getKeys()).toEqual(['pool']);
      expect(getText()).not.toContain('No supported dimensions in template.');
      expect(form.isDirty()).toBeTrue();

      queryAll('.dfm-undo')[0].click();
      fixture.detectChanges();

      expect(queryAll('.dfm-removed').length).toBe(0);
      expect(getKeys()).toEqual(['recovery', 'pool']);
      expect(form.isDirty()).toBeFalse();
    });

    it('get their saved values back on Undo when they had none left', () => {
      queryAll('.dfm-clear')[0].click();
      fixture.detectChanges();
      queryAll('.dfm-remove')[0].click();
      fixture.detectChanges();
      queryAll('.dfm-undo')[0].click();
      fixture.detectChanges();

      expect(getValues()).toEqual(['wipe', 'test_harness', 'shared']);
    });

    it('cannot be added again while they are removed', () => {
      queryAll('.dfm-remove')[0].click();
      clickAdd(0);
      typeInto(getKeyInput(), 'recovery');

      expect(getText()).toContain(
        'recovery is marked for removal. Click Undo to restore it.',
      );
    });

    it('are removed at once when they were added in this dialog', () => {
      clickAdd(0);
      queryAll('.dfm-remove')[1].click();
      fixture.detectChanges();

      expect(queryAll('.dfm-removed').length).toBe(0);
      expect(queryAll('.dfm-key-input').length).toBe(0);
      expect(fixture.componentInstance.isDirty()).toBeFalse();
    });
  });

  describe('saving', () => {
    it('needs a key and a value for every dimension', async () => {
      const form = fixture.componentInstance;
      expect(form.canSave()).toBeFalse();

      clickAdd(0);
      expect(form.canSave()).toBeFalse();

      openPicker(getKeyInput())[0].click();
      await settle();
      expect(form.canSave()).toBeFalse();

      typeInto(getValueInput(), 'wipe');
      pressKey(getValueInput(), 'Enter', 13);
      expect(form.canSave()).toBeTrue();
      expect(form.draft()).toEqual([
        {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
      ]);

      clickAdd(1);
      expect(form.canSave()).toBeFalse();
    });
  });

  describe('key', () => {
    it('offers the keys that devices use after the recommended keys, with how many devices use a key', () => {
      fixture.componentRef.setInput('candidateKeys', [
        {dimensionName: 'label', dimensionList: SUPPORTED, deviceCount: 9},
        {dimensionName: 'recovery', dimensionList: SUPPORTED, deviceCount: 1},
        {dimensionName: 'rack', dimensionList: REQUIRED, deviceCount: 3},
        {dimensionName: 'model', dimensionList: SUPPORTED, deviceCount: 2},
      ]);
      clickAdd(0);

      expect(getOptionTexts(openPicker(getKeyInput()))).toEqual([
        [
          'recovery',
          'Recovery action between tests, such as wipe or test_harness',
          'Used on 1 device',
        ],
        [
          'skip_suw_app',
          'Setup wizard packages disabled on the device during preparation',
        ],
        ['label', 'Used on 9 devices'],
      ]);
    });

    it('offers the recommended keys of the dimension list with their description', () => {
      clickAdd(0);

      expect(getOptionTexts(openPicker(getKeyInput()))).toEqual([
        [
          'recovery',
          'Recovery action between tests, such as wipe or test_harness',
        ],
        [
          'skip_suw_app',
          'Setup wizard packages disabled on the device during preparation',
        ],
      ]);
    });

    it('offers the typed text as a new key before the matching recommended keys', () => {
      clickAdd(0);
      typeInto(getKeyInput(), ' SKIP ');

      expect(getOptionTexts(openPicker(getKeyInput()))).toEqual([
        ['Use \u201cskip\u201d as a new key'],
        [
          'skip_suw_app',
          'Setup wizard packages disabled on the device during preparation',
        ],
      ]);
    });

    it('does not offer a recommended key as a new key', () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'recovery');

      expect(getOptionTexts(openPicker(getKeyInput()))).toEqual([
        [
          'recovery',
          'Recovery action between tests, such as wipe or test_harness',
        ],
      ]);
    });

    it('shows no error once a key is picked', async () => {
      await addRecovery();

      expect(getKeys()).toEqual(['recovery']);
      expect(queryAll('.dfm-error').length).toBe(0);
    });

    it('uses the typed text as the key when the new key option is picked', async () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'my_key');
      openPicker(getKeyInput())[0].click();
      await settle();

      expect(getKeys()).toEqual(['my_key']);
      expect(queryAll('.dfm-key-input').length).toBe(0);
    });

    it('uses the typed text as the key on Enter', async () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'my_key');
      pressKey(getKeyInput(), 'Enter', 13);
      await settle();

      expect(getKeys()).toEqual(['my_key']);
      expect(document.activeElement).toBe(getValueInput());
    });

    it('uses the typed text as the key when leaving the input', async () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'My_Key');
      leave(getKeyInput());
      await settle();

      expect(getKeys()).toEqual(['my_key']);
      expect(document.activeElement).not.toBe(getValueInput());
      expect(getText()).toContain(
        'Add at least one value, or click Remove to delete this dimension.',
      );
    });

    it('loads the value sets of a key taken over on leaving only once the user is in the values', async () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'my_key');
      leave(getKeyInput());
      await settle();

      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).not.toHaveBeenCalled();

      getValueInput().dispatchEvent(new Event('focus'));
      fixture.detectChanges();
      await settle();

      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).toHaveBeenCalledTimes(1);
      expect(
        mockConfigService.getDimensionValueSuggestions.calls.mostRecent()
          .args[0].dimensionName,
      ).toBe('my_key');
    });

    it('rejects a key that is detected automatically', () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'model');
      leave(getKeyInput());

      expect(queryAll('.dfm-error').map((e) => e.textContent?.trim())).toEqual([
        "model is detected automatically by OmniLab and can't be set here.",
      ]);
      expect(getKeys()).toEqual([]);
      expect(openPicker(getKeyInput())).toEqual([]);
    });

    it('rejects a key with characters that are not allowed', () => {
      clickAdd(0);
      typeInto(getKeyInput(), 'my key');
      leave(getKeyInput());

      expect(getText()).toContain(
        'Use lowercase letters, digits, underscores, dashes, or dots.',
      );
      expect(getKeys()).toEqual([]);
      expect(openPicker(getKeyInput())).toEqual([]);
    });

    it('rejects and stops offering a key that another dimension uses', async () => {
      await addRecovery();
      clickAdd(1);
      typeInto(getKeyInput(), 'recovery');

      expect(getText()).toContain('recovery is already in the template.');
      expect(openPicker(getKeyInput())).toEqual([]);

      clickAdd(0);

      expect(getOptionTexts(openPicker(getKeyInput()))).toEqual([
        [
          'skip_suw_app',
          'Setup wizard packages disabled on the device during preparation',
        ],
      ]);
    });
  });

  describe('values', () => {
    it('shows the picked key and focuses the values input', async () => {
      await addRecovery();

      expect(getKeys()).toEqual(['recovery']);
      expect(getValueInput().placeholder).toBe('Add value');
      expect(document.activeElement).toBe(getValueInput());
    });

    it('offers the value sets that devices use for the picked key', async () => {
      await addRecovery();

      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).toHaveBeenCalledOnceWith({
        dimensionName: 'recovery',
        dimensionList: SUPPORTED,
        targetDeviceId: undefined,
      });
      expect(getOptionTexts(openPicker(getValueInput()))).toEqual([
        ['wipe, test_harness', 'Used on 90 devices'],
        ['none', 'Used on 1 device'],
      ]);
    });

    it('offers the value sets that other devices use for the dimensions of a device', async () => {
      fixture.componentRef.setInput('targetDeviceId', 'device-1');
      await addRecovery();

      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).toHaveBeenCalledOnceWith({
        dimensionName: 'recovery',
        dimensionList: SUPPORTED,
        targetDeviceId: 'device-1',
      });
      expect(getOptionTexts(openPicker(getValueInput()))).toEqual([
        ['wipe, test_harness', 'Used on 90 other devices'],
        ['none', 'Used on 1 other device'],
      ]);
    });

    it('takes over a picked value set and stops offering value sets', async () => {
      await addRecovery();
      openPicker(getValueInput())[0].click();
      await settle();

      expect(getValues()).toEqual(['wipe', 'test_harness']);
      expect(getValueInput().value).toBe('');
      expect(openPicker(getValueInput())).toEqual([]);
    });

    it('offers to add the typed text instead of the value sets', async () => {
      await addRecovery();
      typeInto(getValueInput(), 'a, b');

      const options = openPicker(getValueInput());
      expect(getOptionTexts(options)).toEqual([['Add \u201ca, b\u201d']]);

      options[0].click();
      await settle();

      expect(getValues()).toEqual(['a', 'b']);
    });

    it('adds the typed text as values on Enter, a comma and leaving the input', async () => {
      await addRecovery();

      typeInto(getValueInput(), 'wipe');
      pressKey(getValueInput(), 'Enter', 13);
      expect(getValues()).toEqual(['wipe']);
      expect(getValueInput().value).toBe('');

      typeInto(getValueInput(), 'test_harness');
      pressKey(getValueInput(), ',', 188);
      expect(getValues()).toEqual(['wipe', 'test_harness']);

      typeInto(getValueInput(), 'none; fastboot');
      leave(getValueInput());
      expect(getValues()).toEqual(['wipe', 'test_harness', 'none', 'fastboot']);
    });

    it('does not add a value the dimension already has', async () => {
      await addRecovery();

      typeInto(getValueInput(), 'wipe, wipe, ,');
      pressKey(getValueInput(), 'Enter', 13);

      expect(getValues()).toEqual(['wipe']);
    });

    it('treats values that differ in case as different values', async () => {
      await addRecovery();

      typeInto(getValueInput(), 'wipe, WIPE');
      pressKey(getValueInput(), 'Enter', 13);

      expect(getValues()).toEqual(['wipe', 'WIPE']);
    });

    it('keeps the typed text while other keys are pressed', async () => {
      await addRecovery();

      typeInto(getValueInput(), 'wipe');
      pressKey(getValueInput(), 'a', 65);

      expect(getValues()).toEqual([]);
      expect(getValueInput().value).toBe('wipe');
    });

    it('removes a value with its chip button', async () => {
      await addRecovery();
      typeInto(getValueInput(), 'wipe, test_harness');
      pressKey(getValueInput(), 'Enter', 13);

      queryAll('[matChipRemove]')[0].click();
      fixture.detectChanges();

      expect(getValues()).toEqual(['test_harness']);
    });

    it('removes all values with Clear values, offered from two values on', async () => {
      await addRecovery();
      typeInto(getValueInput(), 'wipe');
      pressKey(getValueInput(), 'Enter', 13);
      expect(queryAll('.dfm-clear').length).toBe(0);

      typeInto(getValueInput(), 'test_harness');
      pressKey(getValueInput(), 'Enter', 13);
      queryAll('.dfm-clear')[0].click();
      fixture.detectChanges();

      expect(getValues()).toEqual([]);
    });

    it('rejects a value that is reserved for job matching until the text is corrected', async () => {
      const form = fixture.componentInstance;
      await addRecovery();
      typeInto(getValueInput(), 'wipe');
      pressKey(getValueInput(), 'Enter', 13);

      typeInto(getValueInput(), 'none, REGEX:a.*');
      pressKey(getValueInput(), 'Enter', 13);

      expect(getValues()).toEqual(['wipe']);
      expect(getValueInput().value).toBe('none, REGEX:a.*');
      expect(getText()).toContain(
        `"REGEX:a.*" is reserved for job matching and can't be stored as a value.`,
      );
      expect(queryAll('.dfm-values.dfm-invalid').length).toBe(1);
      expect(form.canSave()).toBeFalse();

      typeInto(getValueInput(), 'none');

      expect(queryAll('.dfm-error').length).toBe(0);
      expect(form.canSave()).toBeTrue();
    });

    it('rejects the reserved value exclude when leaving the input', async () => {
      await addRecovery();

      typeInto(getValueInput(), 'Exclude');
      leave(getValueInput());

      expect(getValues()).toEqual([]);
      expect(getText()).toContain(
        `"Exclude" is reserved for job matching and can't be stored as a value.`,
      );
      expect(getText()).not.toContain('Add at least one value');
    });

    it('asks for a value after the values input is left without one', async () => {
      await addRecovery();
      expect(queryAll('.dfm-error').length).toBe(0);

      leave(getValueInput());

      expect(getText()).toContain(
        'Add at least one value, or click Remove to delete this dimension.',
      );
    });
  });
});
