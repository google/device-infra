import {ApplicationRef} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {of, Subject, throwError} from 'rxjs';

import {
  BatchGetConfigurableDimensionKeysResponse,
  BatchGetDeviceDimensionConfigsResponse,
  BatchUpdateDeviceDimensionConfigsResponse,
  DeviceConfigChangeStatus,
  DimensionList,
  GetDimensionValueSuggestionsResponse,
} from '../../../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../../core/services/config/config_service';
import {BulkConfigDialogData} from '../../../models';
import {BulkConfigDimensionDialog} from './bulk_config_dimension_dialog';

describe('BulkConfigDimensionDialog', () => {
  let fixture: ComponentFixture<MatTestDialogOpener<BulkConfigDimensionDialog>>;
  let component: BulkConfigDimensionDialog;
  let mockConfigService: jasmine.SpyObj<ConfigService>;
  let mockDialogRef: MatDialogRef<BulkConfigDimensionDialog, unknown>;
  let appRef: ApplicationRef;

  function detectChanges(
    targetFixture: ComponentFixture<
      MatTestDialogOpener<BulkConfigDimensionDialog>
    > = fixture,
  ) {
    targetFixture.detectChanges();
    appRef.tick();
  }

  const mockCuratedDialogData: BulkConfigDialogData = {
    devices: [
      {deviceId: 'device-1', hostName: 'host-1'},
      {deviceId: 'device-2', hostName: 'host-2'},
      {deviceId: 'device-3', hostName: 'host-3'},
    ],
    dimension: {
      dimensionName: 'recovery',
      dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
    },
  };

  const mockMixedInitialDeviceConfigs: BatchGetDeviceDimensionConfigsResponse =
    {
      entries: [
        {
          deviceId: 'device-1',
          hostName: 'host-1',
          values: ['true'],
          status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        },
        {
          deviceId: 'device-2',
          hostName: 'host-2',
          values: ['false'],
          status:
            DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
          readOnlyReason: 'Managed by Config Pusher',
        },
        {
          deviceId: 'device-3',
          hostName: 'host-3',
          values: [],
          status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
        },
      ],
    };

  const mockReviewDeviceConfigs: BatchGetDeviceDimensionConfigsResponse = {
    entries: [
      {
        deviceId: 'device-1',
        hostName: 'host-1',
        values: ['true'],
        status:
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES,
      },
      {
        deviceId: 'device-2',
        hostName: 'host-2',
        values: ['false'],
        status: DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
        readOnlyReason: 'Managed by Config Pusher',
      },
      {
        deviceId: 'device-3',
        hostName: 'host-3',
        values: [],
        status:
          DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
      },
    ],
  };

  const mockValueSuggestions: GetDimensionValueSuggestionsResponse = {
    candidateValues: [
      {values: ['true'], deviceCount: 5000},
      {values: ['false'], deviceCount: 2000},
      {values: ['other_val'], deviceCount: 15},
    ],
  };

  const mockCandidateKeysResponse: BatchGetConfigurableDimensionKeysResponse = {
    candidateKeys: [
      {
        dimensionName: 'recovery',
        selectedDeviceCount: 3,
        fleetDeviceCount: 8420,
      },
      {
        dimensionName: 'skip_suw_app',
        selectedDeviceCount: 1,
        fleetDeviceCount: 6150,
      },
      {
        dimensionName: 'pool',
        selectedDeviceCount: 0,
        fleetDeviceCount: 5280,
      },
    ],
    systemDimensionNames: [
      'model',
      'sdk_version',
      'battery_level',
      'status',
      'extra_system_prop',
    ],
  };

  async function openDialog(data: BulkConfigDialogData) {
    const openedFixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent(BulkConfigDimensionDialog, {
        autoFocus: false,
        data,
      }),
    );
    openedFixture.detectChanges();
    await openedFixture.whenStable();
    appRef.tick();
    return {
      openedFixture,
      openedComponent:
        openedFixture.componentInstance.dialogRef.componentInstance,
      openedDialogRef: openedFixture.componentInstance.dialogRef,
    };
  }

  beforeEach(async () => {
    mockConfigService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'batchGetDeviceDimensionConfigs',
      'getDimensionValueSuggestions',
      'batchGetConfigurableDimensionKeys',
      'batchUpdateDeviceDimensionConfigs',
    ]);
    mockConfigService.batchGetDeviceDimensionConfigs.and.callFake((req) =>
      of(req.target ? mockReviewDeviceConfigs : mockMixedInitialDeviceConfigs),
    );
    mockConfigService.getDimensionValueSuggestions.and.returnValue(
      of(mockValueSuggestions),
    );
    mockConfigService.batchGetConfigurableDimensionKeys.and.returnValue(
      of(mockCandidateKeysResponse),
    );
    mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
      of({errors: {}}),
    );

    await TestBed.configureTestingModule({
      imports: [
        BulkConfigDimensionDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [{provide: CONFIG_SERVICE, useValue: mockConfigService}],
    }).compileComponents();

    appRef = TestBed.inject(ApplicationRef);
  });

  describe('Curated Dimension Flow (2-step)', () => {
    beforeEach(async () => {
      const opened = await openDialog(mockCuratedDialogData);
      fixture = opened.openedFixture;
      component = opened.openedComponent;
      mockDialogRef = opened.openedDialogRef;
      spyOn(mockDialogRef, 'close');
    });

    it('initializes on Choose action phase with grouped Current table, disjoint other-device autocomplete options, and clickable selected-devices drawer', () => {
      expect(component.wizard.phase()).toBe('values');
      expect(component.isCustom).toBeFalse();
      expect(component.headline()).toBe('Configure recovery');
      expect(component.supportText()).toBe(
        'Supported dimension for 3 selected devices',
      );
      expect(component.wizardSteps().map((s) => s.label)).toEqual([
        'Choose action',
        'Review',
      ]);

      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).toHaveBeenCalledWith({
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      });
      expect(
        mockConfigService.batchGetDeviceDimensionConfigs,
      ).toHaveBeenCalledWith({
        devices: mockCuratedDialogData.devices,
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
      });

      expect(component.candidateValues().length).toBe(3);
      expect(component.targetValues()).toEqual([]);
      expect(component.valueContextNote()).toBe('');
      expect(component.canProceedFromValuesStep()).toBeFalse();
      expect(document.body.textContent).not.toContain('in fleet');
      expect(document.body.textContent).toContain(
        'Current values on selected devices',
      );
      expect(document.body.textContent).toContain('Set values for recovery');
      expect(document.body.textContent).toContain('Remove recovery');
      expect(document.body.querySelectorAll('.bd-use-txt').length).toBe(2);

      // Floating autocomplete options are strictly disjoint from selected values
      expect(component.otherValueOptions().map((o) => o.displayText)).toEqual([
        'other_val',
      ]);
      expect(component.otherValueOptions()[0].usageText).toBe(
        'Used on 15 other devices',
      );
      expect(component.autocompleteEnabled()).toBeTrue();

      // Does not auto-focus chip input on initial open so autocomplete stays closed
      expect(document.activeElement).not.toBe(
        component.chipInputField()!.nativeElement,
      );

      // Clickable selected-devices drawer in subtitle
      expect(component.showSelectedIds()).toBeFalse();
      expect(document.body.querySelector('#bd-sel-drawer')).toBeNull();
      component.toggleSelectedIds();
      detectChanges();
      expect(
        document.body.querySelector('#bd-sel-drawer')?.textContent,
      ).toContain('device-1');
      expect(
        document.body.querySelector('#bd-sel-drawer')?.textContent,
      ).toContain('device-3');
    });

    it('keeps values step interactive and shows inline loading/error while getDimensionValueSuggestions is pending or fails', () => {
      const suggestions$ = new Subject<GetDimensionValueSuggestionsResponse>();
      mockConfigService.getDimensionValueSuggestions.and.returnValue(
        suggestions$,
      );

      component.loadValuesStepData();
      detectChanges();

      expect(component.wizard.viewMode()).toBe('values');
      expect(component.valuesTask.isLoading()).toBeTrue();
      expect(component.candidateValues()).toEqual([]);
      expect(document.body.textContent).toContain('Loading suggested values…');

      // User can type values while suggestions are still loading
      component.onChipInputChange('custom_val');
      expect(component.canProceedFromValuesStep()).toBeTrue();

      suggestions$.error(new Error('Value suggestions RPC timed out'));
      detectChanges();

      expect(component.wizard.viewMode()).toBe('values');
      expect(component.valuesTask.isLoading()).toBeFalse();
      expect(component.valuesTask.error()).toBe(
        'Value suggestions RPC timed out',
      );
      expect(document.body.textContent).toContain(
        'Value suggestions RPC timed out',
      );
    });

    it('handles chip input interactions: enter, comma, backspace, paste, remove, clear, and reserved value validation', () => {
      component.onChipInputChange('chip1');
      const enterEvent = new KeyboardEvent('keydown', {key: 'Enter'});
      spyOn(enterEvent, 'preventDefault');
      component.onInputKeydown(enterEvent);
      expect(component.targetValues()).toEqual(['chip1']);
      expect(component.inputValue()).toBe('');

      // Comma commits token
      const inputEl = document.createElement('input');
      inputEl.value = 'chip2';
      component.onChipInputChange('chip2');
      const commaEvent = {
        key: ',',
        target: inputEl,
        preventDefault: jasmine.createSpy('preventDefault'),
      } as unknown as KeyboardEvent;
      component.onInputKeydown(commaEvent);
      expect(component.targetValues()).toEqual(['chip1', 'chip2']);

      // Backspace on empty input pops last chip
      inputEl.value = '';
      inputEl.selectionStart = 0;
      inputEl.selectionEnd = 0;
      const backspaceEvent = {
        key: 'Backspace',
        target: inputEl,
        preventDefault: jasmine.createSpy('preventDefault'),
      } as unknown as KeyboardEvent;
      component.onInputKeydown(backspaceEvent);
      expect(component.targetValues()).toEqual(['chip1']);
      expect(component.inputValue()).toBe('chip2');

      // Paste tokenizes
      const pasteEvent = {
        preventDefault: jasmine.createSpy('preventDefault'),
        clipboardData: {getData: () => 'valA, valB\nvalC'},
      } as unknown as ClipboardEvent;
      component.onInputPaste(pasteEvent);
      expect(component.targetValues()).toEqual([
        'chip1',
        'chip2valA',
        'valB',
        'valC',
      ]);

      // Remove chip
      component.removeChip(0);
      expect(component.targetValues()).toEqual(['chip2valA', 'valB', 'valC']);

      // Clear values resets chips and stays in set mode
      component.clearChips();
      expect(component.targetValues()).toEqual([]);
      expect(component.isClearDimension()).toBeFalse();
      expect(component.canProceedFromValuesStep()).toBeFalse();

      // Reserved values are rejected before commit
      component.onChipInputChange('regex:bad.*');
      expect(component.valueError()).toContain('reserved');
      expect(component.canProceedFromValuesStep()).toBeFalse();
      expect(component.commitInput()).toBeFalse();
      expect(component.targetValues()).toEqual([]);

      // Clicking a suggestion populates chips and swaps Use to check
      component.useValueSet(['optA', 'optB']);
      expect(component.targetValues()).toEqual(['optA', 'optB']);
      expect(component.canProceedFromValuesStep()).toBeTrue();
      expect(component.chipPlaceholder()).toBe('Add value');
    });

    it('focuses chip input when clicking chip box except on remove button', () => {
      component.targetValues.set(['chip1']);
      detectChanges();

      const inputNative = component.chipInputField()!.nativeElement;
      const focusSpy = spyOn(inputNative, 'focus');

      const removeBtn = document.body.querySelector(
        '.bd-chip-x',
      ) as HTMLButtonElement;
      removeBtn.click();
      expect(focusSpy).not.toHaveBeenCalled();
      expect(component.targetValues()).toEqual([]);

      const chipsContainer = document.body.querySelector(
        '.bd-chip-box',
      ) as HTMLElement;
      chipsContainer.click();
      expect(focusSpy).toHaveBeenCalledTimes(1);
    });

    it('switches to Remove via radio, hides Use actions, advances via Next, and preserves Remove on Back', () => {
      mockConfigService.batchGetDeviceDimensionConfigs.calls.reset();

      component.setActionMode('remove');
      detectChanges();

      expect(component.isClearDimension()).toBeTrue();
      expect(component.canProceedFromValuesStep()).toBeTrue();
      expect(document.body.querySelector('#bd-chip-input')).toBeNull();
      expect(document.body.querySelectorAll('.bd-use-txt').length).toBe(0);
      expect(document.body.textContent).toContain(
        'Clear recovery from selected devices.',
      );

      component.goToReview();
      detectChanges();

      expect(component.wizard.phase()).toBe('review');
      expect(
        mockConfigService.batchGetDeviceDimensionConfigs,
      ).toHaveBeenCalledWith({
        devices: mockCuratedDialogData.devices,
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        target: {clearValues: {}},
      });
      expect(document.body.textContent).toContain('Not set (removed)');

      component.goBackToValues();
      detectChanges();

      expect(component.wizard.phase()).toBe('values');
      expect(component.isClearDimension()).toBeTrue();
    });

    it('groups review devices by current value set, renders diff chips, allows excluding outliers, and expands read-only details', () => {
      mockConfigService.batchGetDeviceDimensionConfigs.and.returnValue(
        of({
          entries: [
            {
              deviceId: 'device-1',
              hostName: 'host-1',
              values: ['old_a', 'kept_b'],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
            },
            {
              deviceId: 'device-2',
              hostName: 'host-2',
              values: ['kept_b', 'old_a'],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE,
            },
            {
              deviceId: 'device-3',
              hostName: 'host-3',
              values: ['kept_b', 'new_c'],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES,
            },
            {
              deviceId: 'device-4',
              hostName: 'host-4',
              values: ['locked'],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY,
              readOnlyReason: 'Managed by Config Pusher',
            },
          ],
        }),
      );

      component.useValueSet(['kept_b', 'new_c']);
      component.goToReview();
      detectChanges();

      expect(component.wizard.phase()).toBe('review');
      expect(component.reviewGroups().length).toBe(1);
      const group = component.reviewGroups()[0];
      expect(group.deviceCountLabel).toBe('2 devices');
      expect(group.hostCountLabel).toBe('on 2 hosts');
      expect(group.diffChips).toEqual([
        {value: 'kept_b', kind: 'kept'},
        {value: 'old_a', kind: 'removed'},
        {value: 'new_c', kind: 'added'},
      ]);
      expect(component.includedTargets().length).toBe(2);
      expect(document.body.textContent).toContain('Select devices to update');
      expect(document.body.textContent).toContain(
        'Changes to current recovery',
      );
      expect(document.body.textContent).toContain(
        '1 selected device already has these values.',
      );
      expect(document.body.textContent).toContain(
        '1 selected device is read-only and cannot be updated.',
      );

      // Expand group and uncheck device-2
      component.toggleReviewGroupExpanded(group.key);
      const uncheckEvent = {
        target: Object.assign(document.createElement('input'), {
          checked: false,
        }),
      } as unknown as Event;
      component.toggleReviewDevice('device-2@@host-2', uncheckEvent);
      detectChanges();

      expect(component.reviewGroups()[0].isExpanded).toBeTrue();
      expect(component.reviewGroups()[0].someIncluded).toBeTrue();
      expect(component.includedTargets()).toEqual([
        {deviceId: 'device-1', hostName: 'host-1'},
      ]);
      expect(component.includedDeviceLabel()).toBe('1 device');

      // Expand read-only details
      expect(component.showReadOnlyDetails()).toBeFalse();
      component.toggleReadOnlyDetails();
      detectChanges();
      expect(component.showReadOnlyDetails()).toBeTrue();
      expect(document.body.textContent).toContain('Managed by Config Pusher');

      // Apply sends only the remaining checked device
      component.apply();
      expect(
        mockConfigService.batchUpdateDeviceDimensionConfigs,
      ).toHaveBeenCalledWith({
        devices: [{deviceId: 'device-1', hostName: 'host-1'}],
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        target: {valueList: {values: ['kept_b', 'new_c']}},
      });
      detectChanges();
      expect(
        document.body
          .querySelector('.bw-success-headline')
          ?.textContent?.trim(),
      ).toBe('1 device updated');
      expect(
        document.body.querySelector('.bw-success-support')?.textContent,
      ).toBe(
        '1 device already matched; 1 device excluded; 1 device read-only.',
      );
    });

    it('applies batch update for WILL_UPDATE devices and transitions through applying/success states', () => {
      const applySubject =
        new Subject<BatchUpdateDeviceDimensionConfigsResponse>();
      mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
        applySubject,
      );

      component.useValueSet(['true']);
      component.goToReview();
      component.apply();

      expect(component.wizard.viewMode()).toBe('applying');
      expect(component.headline()).toBe('Applying recovery');
      expect(component.supportText()).toBe('');

      applySubject.next({errors: {}});
      applySubject.complete();

      expect(
        mockConfigService.batchUpdateDeviceDimensionConfigs,
      ).toHaveBeenCalledWith({
        devices: [{deviceId: 'device-3', hostName: 'host-3'}],
        dimensionName: 'recovery',
        dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        target: {valueList: {values: ['true']}},
      });
      expect(component.wizard.viewMode()).toBe('success');
      expect(component.headline()).toBe('recovery updated');
      detectChanges();
      expect(
        document.body.querySelector('.bw-success-support')?.textContent,
      ).toBe('1 device already matched; 1 device read-only.');

      component.wizard.close();
      expect(mockDialogRef.close).toHaveBeenCalledWith({updated: true});
    });

    it('displays error screen when backend returns per-device update errors', () => {
      mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
        of({
          errors: {
            'device-3': {
              code: 'PERMISSION_DENIED',
              message: 'Locked by system policy',
            },
          },
        }),
      );

      component.useValueSet(['true']);
      component.goToReview();
      component.apply();

      expect(component.wizard.viewMode()).toBe('errors');
      expect(component.headline()).toBe('Configure recovery');
      expect(component.supportText()).toBe('Apply completed with errors');
      expect(component.wizard.applyErrors()).toEqual([
        {deviceId: 'device-3', reason: 'Locked by system policy'},
      ]);

      component.wizard.close();
      expect(mockDialogRef.close).toHaveBeenCalledWith(undefined);
    });

    it('keeps user on review step and displays inline error banner when apply RPC fails', () => {
      mockConfigService.batchUpdateDeviceDimensionConfigs.and.returnValue(
        throwError(() => ({
          error: {error: {message: 'Deadline exceeded calling LabServer'}},
        })),
      );

      component.useValueSet(['true']);
      component.goToReview();
      component.apply();
      detectChanges();

      expect(component.wizard.viewMode()).toBe('review');
      expect(component.wizard.applyRpcError()).toBe(
        'Deadline exceeded calling LabServer',
      );
      const bannerEl = document.body.querySelector('.bd-err-banner');
      expect(bannerEl?.textContent).toContain(
        'Failed to apply recovery update',
      );
      expect(bannerEl?.textContent).toContain(
        'Deadline exceeded calling LabServer',
      );
      const primaryBtn = document.body.querySelector('.dialog-button-primary');
      expect(primaryBtn?.textContent?.trim()).toBe('Retry Apply');
    });

    it('displays nothing-to-update message in singular and plural when willUpdateCount is 0', () => {
      mockConfigService.batchGetDeviceDimensionConfigs.and.returnValue(
        of({
          entries: [
            {
              deviceId: 'device-1',
              values: ['true'],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES,
            },
          ],
        }),
      );

      component.useValueSet(['true']);
      component.goToReview();

      expect(component.wizard.reviewSummary().willUpdateCount).toBe(0);
      expect(component.nothingToUpdateMessage()).toBe(
        'The selected device already has this recovery value. No update is needed.',
      );

      component.startRemoveReview();
      expect(component.nothingToUpdateMessage()).toBe(
        'The selected device already has recovery unset. No update is needed.',
      );
    });
  });

  describe('Curated Dimension Flow initial states', () => {
    it('prefills shared values and disables Next until edited, while keeping Remove visible', async () => {
      mockConfigService.batchGetDeviceDimensionConfigs.and.returnValue(
        of({
          entries: [
            {
              deviceId: 'device-1',
              hostName: 'host-1',
              values: ['v1', 'v2'],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
            },
            {
              deviceId: 'device-2',
              hostName: 'host-2',
              values: ['v2', 'v1'],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
            },
          ],
        }),
      );

      const {openedFixture, openedComponent} = await openDialog({
        devices: [
          {deviceId: 'device-1', hostName: 'host-1'},
          {deviceId: 'device-2', hostName: 'host-2'},
        ],
        dimension: {
          dimensionName: 'skip_suw_app',
          dimensionList: DimensionList.DIMENSION_LIST_SUPPORTED,
        },
      });

      expect(openedComponent.targetValues()).toEqual(['v1', 'v2']);
      expect(openedComponent.allSelectedMatchTarget()).toBeTrue();
      expect(openedComponent.canProceedFromValuesStep()).toBeFalse();
      expect(openedComponent.allSelectedUnset()).toBeFalse();
      expect(openedComponent.valueContextNote()).toBe(
        'All 2 selected devices currently have these values. Edit or select another value.',
      );
      expect(document.body.textContent).toContain('Clear values');
      expect(document.body.textContent).toContain('Remove skip_suw_app');
      expect(openedComponent.autocompleteEnabled()).toBeTrue();

      openedComponent.removeChip(0);
      detectChanges(openedFixture);

      expect(openedComponent.targetValues()).toEqual(['v2']);
      expect(openedComponent.allSelectedMatchTarget()).toBeFalse();
      expect(openedComponent.canProceedFromValuesStep()).toBeTrue();
    });

    it('disables Remove radio and shows unset context note when all selected devices have the key unset', async () => {
      mockConfigService.batchGetDeviceDimensionConfigs.and.returnValue(
        of({
          entries: [
            {
              deviceId: 'device-1',
              hostName: 'host-1',
              values: [],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
            },
            {
              deviceId: 'device-2',
              hostName: 'host-2',
              values: [],
              status:
                DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE,
            },
          ],
        }),
      );

      const {openedComponent} = await openDialog({
        devices: [
          {deviceId: 'device-1', hostName: 'host-1'},
          {deviceId: 'device-2', hostName: 'host-2'},
        ],
        dimension: {
          dimensionName: 'pool',
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        },
      });

      expect(openedComponent.allSelectedUnset()).toBeTrue();
      expect(openedComponent.valueContextNote()).toBe(
        'Not currently set on any of the 2 selected devices.',
      );
      const removeRadio = document.body.querySelector(
        'input[name="bd-action"][value="remove"]',
      ) as HTMLInputElement;
      expect(removeRadio.disabled).toBeTrue();
      openedComponent.setActionMode('remove');
      expect(openedComponent.isClearDimension()).toBeFalse();
    });
  });

  describe('Custom Dimension Flow (3-step)', () => {
    let customFixture: ComponentFixture<
      MatTestDialogOpener<BulkConfigDimensionDialog>
    >;
    let customComponent: BulkConfigDimensionDialog;

    const mockCustomDialogData: BulkConfigDialogData = {
      devices: [
        {deviceId: 'device-1', hostName: 'host-1'},
        {deviceId: 'device-2', hostName: 'host-2'},
      ],
      dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
    };

    beforeEach(async () => {
      const opened = await openDialog(mockCustomDialogData);
      customFixture = opened.openedFixture;
      customComponent = opened.openedComponent;
    });

    it('initializes on key phase, fetches candidate keys, and shows disjoint selected vs other sections without in-fleet wording', () => {
      expect(customComponent.isCustom).toBeTrue();
      expect(customComponent.wizard.phase()).toBe('key');
      expect(customComponent.headline()).toBe('Configure required dimension');
      expect(customComponent.supportText()).toBe('For 2 selected devices');
      expect(customComponent.wizardSteps().map((s) => s.label)).toEqual([
        'Dimension key',
        'Choose action',
        'Review',
      ]);

      expect(
        mockConfigService.batchGetConfigurableDimensionKeys,
      ).toHaveBeenCalledWith(
        jasmine.objectContaining({
          devices: mockCustomDialogData.devices,
          dimensionList: DimensionList.DIMENSION_LIST_REQUIRED,
        }),
      );
      expect(customComponent.candidateKeys().length).toBe(3);
      expect(customComponent.selectedCandidateKeys().length).toBe(2);
      expect(customComponent.otherCandidateKeys().length).toBe(1);
      expect(document.body.textContent).not.toContain('in fleet');
      expect(document.body.textContent).toContain(
        'Current required dimensions on selected devices',
      );
      expect(document.body.textContent).toContain(
        'Required dimensions used on other devices',
      );
      expect(document.body.textContent).toContain(
        'Used on 5,280 other devices',
      );
      expect(document.activeElement).toBe(
        customComponent.customKeyInputField()!.nativeElement,
      );
    });

    it('validates custom key against regex, system dimensions, and subdevice_dimensions, and hides existing sections for new keys', () => {
      customComponent.onCustomKeyInput('model');
      expect(customComponent.customKeyError()).toContain(
        'automatically detected by OmniLab',
      );
      expect(customComponent.canProceedFromKeyStep()).toBeFalse();

      customComponent.onCustomKeyInput('subdevice_dimensions');
      expect(customComponent.customKeyError()).toContain(
        'automatically detected by OmniLab',
      );
      expect(customComponent.canProceedFromKeyStep()).toBeFalse();

      customComponent.onCustomKeyInput('invalid key');
      expect(customComponent.customKeyError()).toContain('lowercase letters');
      expect(customComponent.canProceedFromKeyStep()).toBeFalse();

      customComponent.onCustomKeyInput('brand_new_rack');
      detectChanges(customFixture);
      expect(customComponent.customKeyError()).toBe('');
      expect(customComponent.canProceedFromKeyStep()).toBeTrue();
      expect(customComponent.isNewKey()).toBeTrue();
      expect(customComponent.selectedCandidateKeys().length).toBe(0);
      expect(customComponent.otherCandidateKeys().length).toBe(0);
      expect(document.body.textContent).toContain(
        'Use “brand_new_rack” as a new key',
      );
    });

    it('preserves drafted values on a brand-new key across Back and Next, and resets when switching keys', () => {
      mockConfigService.getDimensionValueSuggestions.calls.reset();

      customComponent.onCustomKeyInput('rack');
      customComponent.goFromKeyToValues();
      expect(customComponent.wizard.phase()).toBe('values');
      expect(customComponent.dimensionKey()).toBe('rack');
      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).toHaveBeenCalledTimes(1);

      customComponent.useValueSet(['rack-b2']);
      customComponent.goBackToKey();
      expect(customComponent.wizard.phase()).toBe('key');

      // Advancing again with the same key reuses state and preserves drafted chips
      customComponent.goFromKeyToValues();
      expect(customComponent.wizard.phase()).toBe('values');
      expect(customComponent.targetValues()).toEqual(['rack-b2']);
      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).toHaveBeenCalledTimes(1);

      // Picking a different existing key immediately advances and reloads
      customComponent.goBackToKey();
      customComponent.pickAndAdvanceKey('pool');
      expect(customComponent.wizard.phase()).toBe('values');
      expect(customComponent.dimensionKey()).toBe('pool');
      expect(
        mockConfigService.getDimensionValueSuggestions,
      ).toHaveBeenCalledTimes(2);
    });

    it('supports jumping back to completed steps via the step bar', () => {
      customComponent.pickAndAdvanceKey('pool');
      customComponent.useValueSet(['shared']);
      customComponent.goToReview();
      expect(customComponent.wizard.phase()).toBe('review');

      customComponent.jumpToStep('values');
      expect(customComponent.wizard.phase()).toBe('values');

      customComponent.jumpToStep('key');
      expect(customComponent.wizard.phase()).toBe('key');
    });

    it('keeps key step interactive while batchGetConfigurableDimensionKeys is loading or fails', () => {
      const keys$ = new Subject<BatchGetConfigurableDimensionKeysResponse>();
      mockConfigService.batchGetConfigurableDimensionKeys.and.returnValue(
        keys$,
      );

      customComponent.loadConfigurableDimensionKeys();
      customComponent.onCustomKeyInput('brand_new_key');
      detectChanges(customFixture);

      expect(customComponent.wizard.viewMode()).toBe('key');
      expect(customComponent.keysTask.isLoading()).toBeTrue();
      expect(customComponent.isNewKey()).toBeFalse();
      expect(customComponent.canProceedFromKeyStep()).toBeTrue();
      expect(document.body.textContent).toContain(
        'Loading existing dimensions…',
      );

      keys$.error(new Error('Scan deadline exceeded'));
      detectChanges(customFixture);

      expect(customComponent.wizard.viewMode()).toBe('key');
      expect(customComponent.keysTask.error()).toBe('Scan deadline exceeded');
      expect(customComponent.isNewKey()).toBeFalse();
      expect(customComponent.canProceedFromKeyStep()).toBeTrue();
    });
  });
});
