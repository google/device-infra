import {ApplicationRef, provideZonelessChangeDetection} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';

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
