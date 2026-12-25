import {
  ApplicationRef,
  getDebugNode,
  provideZonelessChangeDetection,
} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {NEVER, of, Subject, throwError} from 'rxjs';

import {
  DimensionList,
  GetDeviceDimensionConfigResponse,
  UpdateDeviceDimensionConfigResponse,
} from '../../../../../core/models/device_config_models';
import {
  CONFIG_SERVICE,
  ConfigService,
} from '../../../../../core/services/config/config_service';
import {DimensionFormComponent} from '../../../../../shared/components/config_common/dimension_form/dimension_form';
import {ConfirmDialog} from '../../../../../shared/components/confirm_dialog/confirm_dialog';
import {DeviceDimensionsDialog} from './device_dimensions_dialog';

describe('DeviceDimensionsDialog', () => {
  /** The container element of the opened dialog. */
  let root: HTMLElement;
  let mockConfigService: jasmine.SpyObj<ConfigService>;
  let dialogRef: MatDialogRef<DeviceDimensionsDialog>;
  /** Spies on the dialogs that the opened dialog opens itself. */
  let dialogOpenSpy: jasmine.Spy;
  let confirmDialogRef: jasmine.SpyObj<MatDialogRef<ConfirmDialog>>;
  /** Emits the button the user picks in the opened confirmation dialog. */
  let confirmResult: Subject<string>;

  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

  const NO_DIMENSIONS: GetDeviceDimensionConfigResponse = {
    deviceId: 'device-1',
    hostName: 'host-1',
    dimensions: [],
    curatedDimensions: [{dimensionName: 'recovery', dimensionList: SUPPORTED}],
    candidateKeys: [
      {dimensionName: 'label', dimensionList: SUPPORTED, deviceCount: 3},
    ],
    blockedDimensionNames: ['model'],
  };

  const WITH_DIMENSIONS: GetDeviceDimensionConfigResponse = {
    ...NO_DIMENSIONS,
    dimensions: [
      {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe', 'none']},
      {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
    ],
  };

  /** Runs change detection on the opened dialog, which lives in an overlay. */
  function detectChanges(): void {
    TestBed.inject(ApplicationRef).tick();
  }

  function getText(): string {
    return root.textContent ?? '';
  }

  function getButton(label: string): HTMLButtonElement | undefined {
    return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === label,
    );
  }

  function getForm(): DimensionFormComponent | undefined {
    const form = root.querySelector('app-dimension-form');
    return form ? getDebugNode(form)?.componentInstance : undefined;
  }

  /** Waits for the data the dialog loads, then renders it. */
  async function settle(): Promise<void> {
    await TestBed.inject(ApplicationRef).whenStable();
    detectChanges();
  }

  /**
   * Opens the dialog; from then on, the dialogs it opens are spied on. Unless
   * `isLoaded` is false, waits for the data the dialog loads.
   */
  async function openDialog(isLoaded = true): Promise<void> {
    dialogOpenSpy.and.callThrough();
    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent<DeviceDimensionsDialog>(
        DeviceDimensionsDialog,
        {data: {deviceId: 'device-1', hostName: 'host-1'}, autoFocus: false},
      ),
    );
    opener.detectChanges();
    dialogOpenSpy.calls.reset();
    dialogOpenSpy.and.returnValue(confirmDialogRef);
    dialogRef = opener.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    if (isLoaded) {
      await settle();
    } else {
      // The application is not stable while the data loads.
      await Promise.resolve();
      detectChanges();
    }
  }

  /** Opens the dialog on a device with the given dimensions. */
  async function open(response = WITH_DIMENSIONS): Promise<void> {
    mockConfigService.getDeviceDimensionConfig.and.returnValue(of(response));
    await openDialog();
  }

  beforeEach(async () => {
    mockConfigService = jasmine.createSpyObj<ConfigService>('ConfigService', [
      'getDeviceDimensionConfig',
      'updateDeviceDimensionConfig',
      'getDimensionValueSuggestions',
    ]);
    mockConfigService.getDimensionValueSuggestions.and.returnValue(
      of({candidateValues: []}),
    );
    confirmResult = new Subject<string>();
    confirmDialogRef = jasmine.createSpyObj<MatDialogRef<ConfirmDialog>>(
      'MatDialogRef',
      ['afterClosed'],
    );
    confirmDialogRef.afterClosed.and.returnValue(confirmResult);

    await TestBed.configureTestingModule({
      imports: [
        DeviceDimensionsDialog,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        provideZonelessChangeDetection(),
        {provide: CONFIG_SERVICE, useValue: mockConfigService},
      ],
    }).compileComponents();
    dialogOpenSpy = spyOn(TestBed.inject(MatDialog), 'open');
  });

  it('loads the dimensions of the device', async () => {
    await open();

    expect(mockConfigService.getDeviceDimensionConfig).toHaveBeenCalledOnceWith(
      {
        deviceId: 'device-1',
        hostName: 'host-1',
      },
    );
    expect(getText()).toContain('Device configuration');
    expect(getText()).toContain('device-1');
  });

  it('opens in the dimension editor with the configured dimensions', async () => {
    await open();

    const form = getForm()!;
    expect(form.draft()).toEqual(WITH_DIMENSIONS.dimensions!);
    expect(form.curatedDimensions()).toEqual(
      WITH_DIMENSIONS.curatedDimensions!,
    );
    expect(form.candidateKeys()).toEqual(WITH_DIMENSIONS.candidateKeys!);
    expect(form.blockedDimensionNames()).toEqual(['model']);
    expect(form.targetDeviceId()).toBe('device-1');
    expect(getButton('Cancel')).toBeDefined();
    expect(getButton('Save')?.disabled).toBeTrue();
  });

  it('tells that a device without dimensions has none configured', async () => {
    await open(NO_DIMENSIONS);

    expect(getText()).toContain('No supported dimensions configured.');
    expect(getText()).toContain('No required dimensions configured.');
  });

  it('only offers Close while the dimensions load', async () => {
    mockConfigService.getDeviceDimensionConfig.and.returnValue(NEVER);
    await openDialog(false);

    expect(getText()).toContain('Loading');
    expect(getButton('Save')).toBeUndefined();
    expect(getButton('Cancel')).toBeUndefined();

    getButton('Close')!.click();

    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  it('shows the load error and only offers Close', async () => {
    mockConfigService.getDeviceDimensionConfig.and.returnValue(
      throwError(() => ({error: {message: 'Request failed (503)'}})),
    );
    await openDialog();

    expect(getText()).toContain("Couldn't load the dimensions.");
    expect(getText()).toContain('Request failed (503)');
    expect(getButton('Save')).toBeUndefined();
    expect(getButton('Retry')).toBeUndefined();

    getButton('Close')!.click();

    expect(dialogRef.close).toHaveBeenCalledTimes(1);
  });

  it('closes at once on Cancel when nothing is edited', async () => {
    await open();

    getButton('Cancel')!.click();

    expect(dialogOpenSpy).not.toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledOnceWith();
  });

  describe('with unsaved edits', () => {
    beforeEach(async () => {
      await open();
      getForm()!.setRowValues(0, ['wipe']);
      detectChanges();
    });

    it('enables Save', () => {
      expect(getButton('Save')?.disabled).toBeFalse();
    });

    it('asks for confirmation before the dialog closes', () => {
      getButton('Cancel')!.click();

      expect(dialogOpenSpy).toHaveBeenCalledOnceWith(ConfirmDialog, {
        data: {
          title: 'Discard changes?',
          content: 'Your dimension edits for device-1 are not saved.',
          type: 'warning',
          primaryButtonLabel: 'Discard',
          secondaryButtonLabel: 'Keep editing',
        },
      });
      expect(dialogRef.close).not.toHaveBeenCalled();

      confirmResult.next('primary');

      expect(dialogRef.close).toHaveBeenCalledOnceWith();
    });

    it('keeps the edits when the user chooses to keep editing', () => {
      root.querySelector<HTMLElement>('.close-button')!.click();
      confirmResult.next('secondary');
      detectChanges();

      expect(getForm()!.draft()[0].values).toEqual(['wipe']);
      expect(dialogRef.close).not.toHaveBeenCalled();
    });

    it('asks for confirmation on Escape and on a click outside', () => {
      document.body.dispatchEvent(
        new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
      );
      document.querySelector<HTMLElement>('.cdk-overlay-backdrop')!.click();

      expect(dialogOpenSpy).toHaveBeenCalledTimes(2);
      expect(dialogRef.close).not.toHaveBeenCalled();
    });
  });

  it('saves existing chips, pasted quoted values and the next value committed on blur', async () => {
    await open();
    mockConfigService.updateDeviceDimensionConfig.and.returnValue(
      new Subject<UpdateDeviceDimensionConfigResponse>(),
    );
    const input = root.querySelector<HTMLInputElement>('.dfm-value-input')!;
    input.focus();
    await settle();
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/plain', `"lab, spare"; '"lab"'\n"'lab'"`);
    const paste = new ClipboardEvent('paste', {
      clipboardData,
      cancelable: true,
      bubbles: true,
    });
    input.dispatchEvent(paste);
    expect(paste.defaultPrevented).toBeTrue();
    await settle();
    expect(input.value).toBe('');

    input.value += "it's ready";
    input.dispatchEvent(new Event('input', {bubbles: true}));
    await settle();
    input.blur();
    await settle();
    expect(input.value).toBe('');

    getButton('Save')!.click();
    expect(
      mockConfigService.updateDeviceDimensionConfig,
    ).toHaveBeenCalledOnceWith({
      deviceId: 'device-1',
      hostName: 'host-1',
      dimensions: [
        {
          name: 'recovery',
          dimensionList: SUPPORTED,
          values: [
            'wipe',
            'none',
            'lab, spare',
            '"lab"',
            "'lab'",
            "it's ready",
          ],
        },
        {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
      ],
    });
  });

  describe('saving', () => {
    let saveResponse: Subject<UpdateDeviceDimensionConfigResponse>;

    beforeEach(async () => {
      saveResponse = new Subject<UpdateDeviceDimensionConfigResponse>();
      mockConfigService.updateDeviceDimensionConfig.and.returnValue(
        saveResponse,
      );
      await open();
      getForm()!.removeRow(1);
      detectChanges();
      getButton('Save')!.click();
      detectChanges();
    });

    it('sends the dimensions that stay on the device', () => {
      expect(
        mockConfigService.updateDeviceDimensionConfig,
      ).toHaveBeenCalledOnceWith({
        deviceId: 'device-1',
        hostName: 'host-1',
        dimensions: [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            values: ['wipe', 'none'],
          },
        ],
      });
    });

    it('locks the dialog until the dimensions are saved', () => {
      expect(getButton('Save')?.disabled).toBeTrue();
      expect(getButton('Cancel')?.disabled).toBeTrue();
      expect(root.querySelector('.adt-body')!.hasAttribute('inert')).toBeTrue();

      document.querySelector<HTMLElement>('.cdk-overlay-backdrop')!.click();

      expect(dialogRef.close).not.toHaveBeenCalled();
    });

    it('closes as saved once the dimensions are saved', () => {
      saveResponse.next({});

      expect(dialogRef.close).toHaveBeenCalledOnceWith('saved');
    });

    it('shows why saving failed and keeps the edits for another try', () => {
      saveResponse.error({error: {message: 'Request failed (503)'}});
      detectChanges();

      expect(getText()).toContain("Couldn't save the dimensions. Try again.");
      expect(getText()).toContain('Request failed (503)');
      expect(dialogRef.close).not.toHaveBeenCalled();
      expect(getButton('Save')?.disabled).toBeFalse();
      expect(getForm()!.draft().length).toBe(1);
    });
  });
});
