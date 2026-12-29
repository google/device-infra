import {
  createEnvironmentInjector,
  DestroyRef,
  EnvironmentInjector,
} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogRef} from '@angular/material/dialog';
import {Observable, of, Subject, throwError} from 'rxjs';

import {BulkConfigDialogResult} from '../models/bulk_config_models';

import {BulkV2PreviewResponse, BulkV2WizardState} from './bulk_v2_wizard_state';

function createFakeDestroyRef() {
  const injector = createEnvironmentInjector(
    [],
    TestBed.inject(EnvironmentInjector),
  );
  return {
    destroyRef: injector.get(DestroyRef),
    destroy: () => {
      injector.destroy();
    },
  };
}

describe('BulkV2WizardState', () => {
  it('ignores stale load responses and routes errors to load_error', async () => {
    const {destroyRef} = createFakeDestroyRef();
    const state = new BulkV2WizardState(destroyRef);
    const first$ = new Subject<string>();
    const seen: string[] = [];

    const firstPromise = state.runLoad(() => first$, (v) => {
      seen.push(v);
    });
    await state.runLoad(() => of('second'), (v) => {
      seen.push(v);
      state.view.set('step');
    });
    first$.next('first');
    first$.complete();
    await firstPromise;

    expect(seen).toEqual(['second']);
    expect(state.view()).toBe('step');

    await state.runLoad(() => throwError(() => new Error('down')), () => {});
    expect(state.view()).toBe('load_error');
    expect(state.loadError()).toBeInstanceOf(Error);
  });

  it('populates Review on preview success and docks an error on failure', async () => {
    const {destroyRef} = createFakeDestroyRef();
    const state = new BulkV2WizardState(destroyRef);
    const preview: BulkV2PreviewResponse = {
      alreadyMatchesCount: 1,
      groups: [{devices: [{deviceId: 'd1', hostName: 'h1'}]}],
      blockedGroups: [
        {
          reason: 'CONFIG_BLOCKED_REASON_NO_PERMISSION',
          devices: [{deviceId: 'd2', hostName: 'h2'}],
        },
      ],
    };

    await state.runPreview(() => throwError(() => new Error('fail')), () => {});
    expect(state.view()).toBe('step');
    expect(state.isLoadingPreview()).toBeFalse();
    expect(state.dockError()).toEqual({
      title: 'Couldn\u2019t prepare the review',
      detail: 'Nothing was changed. Try again.',
    });

    await state.runPreview(() => of(preview), () => {});
    expect(state.view()).toBe('review');
    expect(state.dockError()).toBeNull();
    expect(state.changingCount()).toBe(1);
    expect(state.selectedKeys().size).toBe(1);
    expect(state.sameCount()).toBe(1);
  });

  it('blocks close while applying, preserves updated=true, and ignores post-destroy apply', () => {
    const {destroyRef, destroy} = createFakeDestroyRef();
    const state = new BulkV2WizardState(destroyRef);
    const dialogRef = jasmine.createSpyObj<
      MatDialogRef<unknown, BulkConfigDialogResult>
    >('MatDialogRef', ['close']);

    state.beginApply(2);
    state.close(dialogRef);
    expect(dialogRef.close).not.toHaveBeenCalled();

    expect(
      state.finishApply({updatedCount: 1, failures: [], unsureCount: 0}),
    ).toBeTrue();
    state.beginApply(1);
    expect(
      state.finishApply({updatedCount: 0, failures: [], unsureCount: 1}),
    ).toBeTrue();
    state.close(dialogRef);
    expect(dialogRef.close).toHaveBeenCalledOnceWith({updated: true});

    destroy();
    expect(state.isDestroyed).toBeTrue();
    expect(
      state.finishApply({updatedCount: 1, failures: [], unsureCount: 0}),
    ).toBeFalse();
  });

  it('unsubscribes in-flight load and preview requests on destroy', async () => {
    const loadRef = createFakeDestroyRef();
    const loadState = new BulkV2WizardState(loadRef.destroyRef);
    const loadTeardown = jasmine.createSpy<() => void>('loadTeardown');
    const previewRef = createFakeDestroyRef();
    const previewState = new BulkV2WizardState(previewRef.destroyRef);
    const previewTeardown = jasmine.createSpy<() => void>('previewTeardown');

    const loadDone = loadState.runLoad(
      () => new Observable<string>(() => loadTeardown),
      () => {},
    );
    const previewDone = previewState.runPreview(
      () => new Observable<BulkV2PreviewResponse>(() => previewTeardown),
      () => {},
    );
    loadRef.destroy();
    previewRef.destroy();
    await Promise.all([loadDone, previewDone]);

    expect(loadTeardown).toHaveBeenCalledTimes(1);
    expect(loadState.view()).toBe('loading');
    expect(previewTeardown).toHaveBeenCalledTimes(1);
    expect(previewState.dockError()).toBeNull();
  });
});
