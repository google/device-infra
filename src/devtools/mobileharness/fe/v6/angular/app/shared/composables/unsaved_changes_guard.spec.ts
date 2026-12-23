import {TestBed} from '@angular/core/testing';
import {MatDialog, MatDialogRef} from '@angular/material/dialog';
import {Subject} from 'rxjs';

import {ConfirmDialog} from '../components/confirm_dialog/confirm_dialog';
import {
  useAccidentalCloseGuard,
  useUnsavedChangesGuard,
} from './unsaved_changes_guard';

function setupDialog() {
  const backdrop = new Subject<MouseEvent>();
  const keys = new Subject<KeyboardEvent>();
  const ref = jasmine.createSpyObj<MatDialogRef<unknown>>('MatDialogRef', [
    'backdropClick',
    'keydownEvents',
    'close',
  ]);
  ref.backdropClick.and.returnValue(backdrop);
  ref.keydownEvents.and.returnValue(keys);
  return {
    ref,
    clickBackdrop: () => {
      backdrop.next(new MouseEvent('click'));
    },
    pressKey: (key: string) => {
      keys.next(new KeyboardEvent('keydown', {key}));
    },
  };
}

describe('useAccidentalCloseGuard', () => {
  it('only delegates Escape and backdrop clicks when there is no input', () => {
    const {ref, clickBackdrop, pressKey} = setupDialog();
    const close = jasmine.createSpy('close');
    let hasInput = true;
    TestBed.runInInjectionContext(() => {
      useAccidentalCloseGuard(ref, {hasInput: () => hasInput, close});
    });

    expect(ref.disableClose).toBeTrue();
    pressKey('Escape');
    clickBackdrop();
    expect(close).not.toHaveBeenCalled();

    hasInput = false;
    pressKey('Enter');
    expect(close).not.toHaveBeenCalled();
    pressKey('Escape');
    expect(close).toHaveBeenCalledTimes(1);
    clickBackdrop();
    expect(close).toHaveBeenCalledTimes(2);
    expect(ref.close).not.toHaveBeenCalled();
  });
});

describe('useUnsavedChangesGuard', () => {
  function setup() {
    const dialog = setupDialog();
    const result = new Subject<string | undefined>();
    const open = jasmine.createSpy('open').and.returnValue({
      afterClosed: () => result,
    });
    TestBed.configureTestingModule({
      providers: [{provide: MatDialog, useValue: {open}}],
    });
    const state = {dirty: false, locked: false};
    const guard = TestBed.runInInjectionContext(() =>
      useUnsavedChangesGuard(dialog.ref, {
        isDirty: () => state.dirty,
        isLocked: () => state.locked,
        message: 'Your edits will be lost.',
      }),
    );
    return {...dialog, ...guard, state, open, result};
  }

  it('closes immediately without prompting for a clean dialog', () => {
    const {ref, close, open} = setup();
    expect(ref.disableClose).toBeTrue();
    close();
    expect(ref.close).toHaveBeenCalledTimes(1);
    expect(open).not.toHaveBeenCalled();
  });

  it('ignores all close requests while locked, even when dirty', () => {
    const {ref, state, close, pressKey, clickBackdrop, open} = setup();
    state.locked = true;
    close();
    state.dirty = true;
    pressKey('Escape');
    clickBackdrop();
    close();
    expect(ref.close).not.toHaveBeenCalled();
    expect(open).not.toHaveBeenCalled();
  });

  it('waits for confirmation before discarding edits on Escape', () => {
    const {ref, state, pressKey, open, result} = setup();
    state.dirty = true;
    pressKey('Enter');
    expect(open).not.toHaveBeenCalled();
    pressKey('Escape');
    expect(open).toHaveBeenCalledOnceWith(ConfirmDialog, {
      data: jasmine.objectContaining({content: 'Your edits will be lost.'}),
    });
    expect(ref.close).not.toHaveBeenCalled();
    result.next('primary');
    expect(ref.close).toHaveBeenCalledTimes(1);
  });

  it('keeps editing after declining a backdrop close', () => {
    const {ref, state, clickBackdrop, open, result} = setup();
    state.dirty = true;
    clickBackdrop();
    expect(open).toHaveBeenCalledTimes(1);
    result.next('secondary');
    expect(ref.close).not.toHaveBeenCalled();
  });

  it('keeps edits when the explicit close confirmation is dismissed', () => {
    const {ref, state, close, open, result} = setup();
    state.dirty = true;
    close();
    expect(open).toHaveBeenCalledTimes(1);
    result.next(undefined);
    expect(ref.close).not.toHaveBeenCalled();
  });

  it('can confirm discarding edits without closing the dialog', () => {
    const {ref, state, confirmDiscard, result} = setup();
    state.dirty = true;
    const discard = jasmine.createSpy('discard');
    confirmDiscard().subscribe(discard);
    expect(discard).not.toHaveBeenCalled();
    result.next('primary');
    expect(discard).toHaveBeenCalledTimes(1);
    expect(ref.close).not.toHaveBeenCalled();
  });
});
