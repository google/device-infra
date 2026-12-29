import {ApplicationRef} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {EMPTY, firstValueFrom} from 'rxjs';

import {
  BulkV2ConfirmDialog,
  BulkV2ConfirmDialogData,
  openBulkV2Confirm,
} from './bulk_v2_confirm_dialog';

describe('BulkV2ConfirmDialog', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [
        BulkV2ConfirmDialog,
        MatTestDialogOpenerModule,
        NoopAnimationsModule,
      ],
    }).compileComponents();
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
  });

  async function openDialog(data: BulkV2ConfirmDialogData) {
    const opener = MatTestDialogOpener.withComponent(BulkV2ConfirmDialog, {
      data,
    });
    const fixture = TestBed.createComponent(opener);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return {
      fixture,
      dialogRef: fixture.componentInstance.dialogRef,
      root: document.querySelector<HTMLElement>('app-bulk-v2-confirm-dialog')!,
    };
  }

  function findButton(root: HTMLElement, label: string): HTMLButtonElement {
    const match = Array.from(root.querySelectorAll('button')).find(
      (button) => button.textContent?.trim() === label,
    );
    expect(match).withContext(`button "${label}"`).toBeDefined();
    return match!;
  }

  it('renders a message without a close icon and returns false on Go back', async () => {
    const {fixture, dialogRef, root} = await openDialog({
      title: 'Remove your own access to 1 device?',
      message: 'You won\u2019t be able to change this device. An owner can add you back.',
      primaryLabel: 'Remove my access',
      danger: true,
    });
    const closed = firstValueFrom(dialogRef.afterClosed());

    expect(root.querySelector('h2')?.textContent?.trim()).toBe(
      'Remove your own access to 1 device?',
    );
    expect(root.querySelector('button[aria-label="Close dialog"]')).toBeNull();
    expect(root.querySelector('.c1-confirm-text')?.textContent?.trim()).toBe(
      'You won\u2019t be able to change this device. An owner can add you back.',
    );
    expect(root.querySelector('.c1-confirm-list')).toBeNull();
    expect(findButton(root, 'Remove my access').classList).toContain(
      'adt-btn-danger',
    );

    findButton(root, 'Go back').click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(await closed).toBeFalse();
  });

  it('renders bullet items and resolves true when the primary button is clicked', async () => {
    const dialog = TestBed.inject(MatDialog);
    const resultPromise = openBulkV2Confirm(dialog, {
      title: 'Apply these executor changes?',
      items: ['First item.', 'Second item.'],
      primaryLabel: 'Apply',
      secondaryLabel: 'Cancel',
    });
    const appRef = TestBed.inject(ApplicationRef);
    appRef.tick();
    await appRef.whenStable();
    appRef.tick();
    const root = document.querySelector<HTMLElement>(
      'app-bulk-v2-confirm-dialog',
    )!;
    expect(root).not.toBeNull();

    const bullets = Array.from(
      root.querySelectorAll('.c1-confirm-list li'),
      (item) => item.textContent?.trim(),
    );
    expect(bullets).toEqual(['First item.', 'Second item.']);
    expect(findButton(root, 'Cancel')).toBeDefined();
    expect(findButton(root, 'Apply').classList).not.toContain('adt-btn-danger');

    findButton(root, 'Apply').click();
    appRef.tick();
    await appRef.whenStable();

    expect(await resultPromise).toBeTrue();
  });

  it('resolves false when afterClosed completes without emitting', async () => {
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    dialog.open.and.returnValue({
      afterClosed: () => EMPTY,
    } as unknown as MatDialogRef<BulkV2ConfirmDialog, boolean>);

    const accepted = await openBulkV2Confirm(dialog, {
      title: 'Apply?',
      primaryLabel: 'Apply',
    });

    expect(accepted).toBeFalse();
  });
});
