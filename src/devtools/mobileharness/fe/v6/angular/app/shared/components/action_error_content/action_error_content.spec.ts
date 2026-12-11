import {Clipboard} from '@angular/cdk/clipboard';
import {ApplicationRef} from '@angular/core';
import {ComponentFixture, TestBed} from '@angular/core/testing';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {SnackBarService} from '../../services/snackbar_service';
import {
  ActionErrorContent,
  ActionErrorDialogData,
} from './action_error_content';

describe('ActionErrorContent', () => {
  let clipboardSpy: jasmine.SpyObj<Clipboard>;
  let snackBarSpy: jasmine.SpyObj<SnackBarService>;
  let fixture:
    | ComponentFixture<MatTestDialogOpener<ActionErrorContent>>
    | undefined;

  beforeEach(() => {
    clipboardSpy = jasmine.createSpyObj<Clipboard>('Clipboard', ['copy']);
    snackBarSpy = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showSuccess',
      'showError',
    ]);
    fixture = undefined;
  });

  afterEach(() => {
    fixture?.componentInstance.dialogRef.close();
    fixture?.destroy();
  });

  async function openDialog(
    data: ActionErrorDialogData,
  ): Promise<ActionErrorContent> {
    await TestBed.configureTestingModule({
      imports: [
        ActionErrorContent,
        NoopAnimationsModule,
        MatTestDialogOpenerModule,
      ],
      providers: [
        {provide: Clipboard, useValue: clipboardSpy},
        {provide: SnackBarService, useValue: snackBarSpy},
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(
      MatTestDialogOpener.withComponent(ActionErrorContent, {data}),
    );
    fixture.detectChanges();
    TestBed.inject(ApplicationRef).tick();
    return fixture.componentInstance.dialogRef.componentInstance;
  }

  it('should render default title, error message, and details', async () => {
    await openDialog({
      errorMessage: 'Internal error encountered.',
      errorDetails: 'Stack trace details',
    });

    const dialogEl = document.body.querySelector(
      'app-action-error-content',
    ) as HTMLElement;
    expect(dialogEl).toBeTruthy();
    expect(dialogEl.querySelector('.dialog-title')?.textContent?.trim()).toBe(
      'Action Failed',
    );
    expect(dialogEl.querySelector('.error-message')?.textContent?.trim()).toBe(
      'Internal error encountered.',
    );
    expect(dialogEl.querySelector('.error-details')?.textContent?.trim()).toBe(
      'Stack trace details',
    );
  });

  it('should open Buganizer triage component 322415 with template 1069222 when reporting a bug', async () => {
    const component = await openDialog({
      errorTitle: 'Screenshot Failed',
      errorMessage: 'Internal error',
      errorDetails: 'Detailed failure log',
    });
    const windowOpenSpy = spyOn(window, 'open');

    component.reportBug();

    expect(windowOpenSpy).toHaveBeenCalledTimes(1);
    const [url, target] = windowOpenSpy.calls.mostRecent().args;
    expect(target).toBe('_blank');

    const parsedUrl = new URL(url as string);
    expect(parsedUrl.origin + parsedUrl.pathname).toBe(
      'https://issuetracker.google.com/issues/new',
    );
    expect(parsedUrl.searchParams.get('component')).toBe('322415');
    expect(parsedUrl.searchParams.get('template')).toBe('1069222');
    expect(parsedUrl.searchParams.get('title')).toBe(
      '[MHFE] Screenshot Failed: Internal error',
    );
    expect(parsedUrl.searchParams.get('description')).toBe(
      'Action failed.\n\nError: Internal error\n\nDetails:\nDetailed failure log',
    );
  });

  it('should truncate long error details when reporting a bug', async () => {
    const longDetails = 'a'.repeat(1200);
    const component = await openDialog({
      errorMessage: 'Internal error',
      errorDetails: longDetails,
    });
    const windowOpenSpy = spyOn(window, 'open');

    component.reportBug();

    const [url] = windowOpenSpy.calls.mostRecent().args;
    const parsedUrl = new URL(url as string);
    const description = parsedUrl.searchParams.get('description') ?? '';
    expect(description).toContain('a'.repeat(1000));
    expect(description).not.toContain('a'.repeat(1001));
    expect(description).toContain('details truncated');
  });

  it('should copy error and show success snackbar', async () => {
    clipboardSpy.copy.and.returnValue(true);
    const component = await openDialog({
      errorMessage: 'Something broke',
      errorDetails: 'Trace',
    });

    component.copyError();

    expect(clipboardSpy.copy).toHaveBeenCalledWith(
      'Error: Something broke\nDetails: Trace',
    );
    expect(snackBarSpy.showSuccess).toHaveBeenCalledWith(
      'Error copied to clipboard',
    );
  });

  it('should show error snackbar when copy fails', async () => {
    clipboardSpy.copy.and.returnValue(false);
    const component = await openDialog({
      errorMessage: 'Something broke',
      errorDetails: 'Trace',
    });

    component.copyError();

    expect(snackBarSpy.showError).toHaveBeenCalledWith('Failed to copy error');
  });
});
