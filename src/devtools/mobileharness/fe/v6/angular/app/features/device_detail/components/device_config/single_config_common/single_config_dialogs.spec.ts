import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';

import {CopyConfigDialog, CopyConfigDialogData} from './copy_config_dialog';
import {SingleConfigConfirmDialog} from './single_config_confirm_dialog';
import {SingleConfigConfirmSpec} from './single_config_utils';

function getButton(
  root: HTMLElement,
  label: string,
): HTMLButtonElement | undefined {
  return Array.from(root.querySelectorAll<HTMLButtonElement>('button')).find(
    (button) => button.textContent?.trim() === label,
  );
}

async function flush(): Promise<void> {
  const appRef = TestBed.inject(ApplicationRef);
  appRef.tick();
  await appRef.whenStable();
  appRef.tick();
}

describe('SingleConfigConfirmDialog', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [
        SingleConfigConfirmDialog,
        MatTestDialogOpenerModule,
        NoopAnimationsModule,
      ],
      providers: [provideZonelessChangeDetection()],
    }).compileComponents();
  });

  async function open(data: SingleConfigConfirmSpec): Promise<{
    root: HTMLElement;
    dialogRef: MatDialogRef<SingleConfigConfirmDialog, boolean>;
  }> {
    const fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent<SingleConfigConfirmDialog, boolean>(
        SingleConfigConfirmDialog,
        {data, autoFocus: false},
      ),
    );
    fixture.detectChanges();
    await fixture.whenStable();
    const dialogRef = fixture.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    const root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    return {root, dialogRef};
  }

  it('renders paragraphs, list items, trailing text, and default secondary label', async () => {
    const {root} = await open({
      title: 'Stop using Config Pusher?',
      paragraphs: ['These sections become editable:'],
      listItems: ['Host admins', 'Host properties'],
      trailingParagraphs: ['The next push will not change this host.'],
      primary: 'Stop using',
      danger: true,
    });

    expect(root.querySelector('h2')?.textContent?.trim()).toBe(
      'Stop using Config Pusher?',
    );
    expect(root.querySelector('.sc-close')).toBeNull();
    const items = Array.from(root.querySelectorAll('li'), (li) =>
      li.textContent?.trim(),
    );
    expect(items).toEqual(['Host admins', 'Host properties']);
    expect(root.textContent).toContain(
      'The next push will not change this host.',
    );
    expect(getButton(root, 'Go back')).toBeDefined();
    expect(
      getButton(root, 'Stop using')?.classList.contains('adt-btn-danger'),
    ).toBeTrue();
  });

  it('closes with true on primary and false on secondary or Escape', async () => {
    const {root, dialogRef} = await open({
      title: 'Discard changes?',
      paragraphs: ['Your edits to Wi-Fi are not saved.'],
      primary: 'Discard',
      secondary: 'Keep editing',
    });

    expect(
      getButton(root, 'Discard')?.classList.contains('adt-btn-danger'),
    ).toBeFalse();
    getButton(root, 'Keep editing')!.click();
    expect(dialogRef.close).toHaveBeenCalledWith(false);

    getButton(root, 'Discard')!.click();
    expect(dialogRef.close).toHaveBeenCalledWith(true);

    (dialogRef.close as jasmine.Spy).calls.reset();
    document.body.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    await flush();
    expect(dialogRef.close).toHaveBeenCalledWith(false);
  });
});

describe('CopyConfigDialog', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [
        CopyConfigDialog,
        MatTestDialogOpenerModule,
        NoopAnimationsModule,
      ],
      providers: [provideZonelessChangeDetection()],
    }).compileComponents();
  });

  async function open(data: CopyConfigDialogData): Promise<{
    root: HTMLElement;
    dialogRef: MatDialogRef<CopyConfigDialog, string | undefined>;
  }> {
    const fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent<CopyConfigDialog, string | undefined>(
        CopyConfigDialog,
        {data, autoFocus: false},
      ),
    );
    fixture.detectChanges();
    await fixture.whenStable();
    const dialogRef = fixture.componentInstance.dialogRef;
    spyOn(dialogRef, 'close');
    const root = document.querySelector<HTMLElement>('mat-dialog-container')!;
    return {root, dialogRef};
  }

  function typeSource(root: HTMLElement, value: string): HTMLInputElement {
    const input = root.querySelector<HTMLInputElement>('input[type="text"]')!;
    input.value = value;
    input.dispatchEvent(new Event('input', {bubbles: true}));
    return input;
  }

  it('uses host labels and disables Copy until a source and part are selected', async () => {
    const apply = jasmine.createSpy('apply');
    const {root} = await open({
      noun: 'host',
      parts: [
        {key: 'admins', label: 'Host admins', checked: false},
        {key: 'properties', label: 'Host properties', checked: true},
      ],
      apply,
    });

    expect(root.querySelector('h2')?.textContent?.trim()).toBe(
      'Copy from another host',
    );
    expect(root.textContent).toContain(
      'This fills in the form. Nothing changes until you save.',
    );
    expect(root.querySelector('mat-label')?.textContent?.trim()).toBe(
      'Host name',
    );
    const copyButton = getButton(root, 'Copy')!;
    expect(copyButton.disabled).toBeTrue();

    typeSource(root, '  host-2  ');
    await flush();
    expect(copyButton.disabled).toBeFalse();

    const checkboxes = root.querySelectorAll<HTMLInputElement>(
      'input[type="checkbox"]',
    );
    checkboxes[1].click();
    await flush();
    expect(copyButton.disabled).toBeTrue();

    checkboxes[0].click();
    await flush();
    expect(copyButton.disabled).toBeFalse();
  });

  it('submits on Enter, blocks dismiss while busy, and closes with status text', async () => {
    let resolveApply!: (value: string) => void;
    const apply = jasmine.createSpy('apply').and.callFake(
      () =>
        new Promise<string>((resolve) => {
          resolveApply = resolve;
        }),
    );
    const {root, dialogRef} = await open({
      noun: 'device',
      parts: [
        {key: 'permissions', label: 'Permissions', checked: false},
        {key: 'wifi', label: 'Wi-Fi', checked: true},
      ],
      apply,
    });

    expect(root.querySelector('mat-label')?.textContent?.trim()).toBe(
      'Device ID',
    );
    const input = typeSource(root, '  dev-2 ');
    await flush();
    input.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Enter', bubbles: true}),
    );
    await flush();

    expect(apply).toHaveBeenCalledTimes(1);
    const [source, chosen] = apply.calls.mostRecent().args as [
      string,
      ReadonlySet<string>,
    ];
    expect(source).toBe('dev-2');
    expect(Array.from(chosen)).toEqual(['wifi']);
    expect(getButton(root, 'Copy')?.disabled).toBeTrue();
    expect(getButton(root, 'Cancel')?.disabled).toBeTrue();
    expect(root.querySelector('mat-progress-spinner')).not.toBeNull();

    document.body.dispatchEvent(
      new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}),
    );
    await flush();
    expect(dialogRef.close).not.toHaveBeenCalled();

    resolveApply('Copied from dev-2. Save to apply.');
    await Promise.resolve();
    await flush();
    expect(dialogRef.close).toHaveBeenCalledWith(
      'Copied from dev-2. Save to apply.',
    );
  });

  it('shows a load error on failure and clears it when typing', async () => {
    const apply = jasmine.createSpy('apply').and.rejectWith(new Error('503'));
    const {root, dialogRef} = await open({
      noun: 'device',
      parts: [{key: 'wifi', label: 'Wi-Fi', checked: true}],
      apply,
    });

    typeSource(root, 'missing-dev');
    await flush();
    getButton(root, 'Copy')!.click();
    await Promise.resolve();
    await Promise.resolve();
    await flush();

    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(root.querySelector('.cc-support')?.textContent?.trim()).toBe(
      'Couldn\u2019t load this device\u2019s configuration.',
    );
    expect(getButton(root, 'Copy')?.disabled).toBeFalse();

    typeSource(root, 'other-dev');
    await flush();
    expect(root.querySelector('.cc-support')?.textContent?.trim()).toBe('');
  });
});
