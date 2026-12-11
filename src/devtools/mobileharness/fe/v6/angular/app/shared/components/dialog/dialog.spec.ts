import {ApplicationRef, Component, signal} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {MatDialogModule, MatDialogRef} from '@angular/material/dialog';
import {
  MatTestDialogOpener,
  MatTestDialogOpenerModule,
} from '@angular/material/dialog/testing';
import {NoopAnimationsModule} from '@angular/platform-browser/animations';
import {provideRouter} from '@angular/router';

import {Dialog, DialogFooterType} from './dialog';

@Component({
  standalone: true,
  imports: [Dialog],
  template: `
    <app-dialog
      [dialogTitle]="title()"
      [subtitle]="subtitle()"
      [showHeader]="showHeader()"
      [footerType]="footerType()"
      [disableClose]="disableClose()"
      [interceptClose]="interceptClose()"
      (closeRequested)="closeRequests.set(closeRequests() + 1)"
    >
      <div dialog-header class="projected-custom-header">Custom Header Content</div>
      <div class="dialog-body-content">Body Content</div>
      @if (showCustomFooter()) {
        <div dialog-footer class="projected-custom-footer">Custom Footer</div>
      }
      @if (showActionsTemplate()) {
        <ng-template #actionsTemplate>
          <button type="button" class="projected-action-btn">Save</button>
        </ng-template>
      }
    </app-dialog>
  `,
})
class TestHostComponent {
  readonly title = signal<string>('My Test Title');
  readonly subtitle = signal<string>('My Test Subtitle');
  readonly showHeader = signal<boolean>(true);
  readonly footerType = signal<DialogFooterType>('none');
  readonly disableClose = signal<boolean>(false);
  readonly interceptClose = signal<boolean>(false);
  readonly showCustomFooter = signal<boolean>(false);
  readonly showActionsTemplate = signal<boolean>(false);
  readonly closeRequests = signal<number>(0);
}

describe('Dialog Component', () => {
  let host: TestHostComponent;
  let dialogRef: MatDialogRef<TestHostComponent>;

  /** Runs change detection on the opened dialog, which lives in an overlay. */
  function detectChanges() {
    TestBed.inject(ApplicationRef).tick();
  }

  /** Finds an element of the opened dialog. */
  function query<T extends HTMLElement = HTMLElement>(selector: string) {
    return document.querySelector<T>(selector);
  }

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [
        TestHostComponent,
        NoopAnimationsModule,
        MatDialogModule,
        MatTestDialogOpenerModule,
      ],
      providers: [provideRouter([])],
    }).compileComponents();

    const opener = TestBed.createComponent(
      MatTestDialogOpener.withComponent<TestHostComponent>(TestHostComponent),
    );
    opener.detectChanges();
    dialogRef = opener.componentInstance.dialogRef;
    host = dialogRef.componentInstance;
    spyOn(dialogRef, 'close');
    detectChanges();
  });

  it('opens with MatTestDialogOpener', () => {
    expect(dialogRef).toBeTruthy();
    expect(query('app-dialog')).toBeTruthy();
  });

  it('renders default header with title, subtitle, and close button', () => {
    const titleEl = query('.config-title');
    const subtitleEl = query('.config-subtitle');
    const headerEl = query('.config-header');
    const closeBtn = query('.close-button');

    expect(titleEl?.textContent?.trim()).toBe('My Test Title');
    expect(subtitleEl?.textContent?.trim()).toBe('My Test Subtitle');
    expect(headerEl).toBeTruthy();
    expect(closeBtn).toBeTruthy();
  });

  it('hides header completely when showHeader is false', () => {
    host.showHeader.set(false);
    detectChanges();

    const headerEl = query('.config-header');
    expect(headerEl).toBeFalsy();
  });

  it('projects custom header, body, and dialog-footer content', () => {
    host.showCustomFooter.set(true);
    detectChanges();

    const customHeaderEl = query(
      '.projected-custom-header',
    );
    const bodyEl = query('.dialog-body-content');
    const customFooterEl = query(
      '.projected-custom-footer',
    );

    expect(customHeaderEl?.textContent?.trim()).toBe('Custom Header Content');
    expect(bodyEl?.textContent?.trim()).toBe('Body Content');
    expect(customFooterEl?.textContent?.trim()).toBe('Custom Footer');
  });

  it('renders standard footer only when footerType is normal and actionsTemplate is provided', () => {
    host.footerType.set('normal');
    host.showActionsTemplate.set(false);
    detectChanges();
    expect(query('.config-footer')).toBeFalsy();

    host.showActionsTemplate.set(true);
    detectChanges();
    const footerEl = query('.config-footer');
    const actionBtn = query(
      '.projected-action-btn',
    );
    expect(footerEl).toBeTruthy();
    expect(actionBtn?.textContent?.trim()).toBe('Save');

    host.footerType.set('none');
    detectChanges();
    expect(query('.config-footer')).toBeFalsy();
  });

  it('closes MatDialogRef by default when close button is clicked', () => {
    query('.close-button')!.click();

    expect(dialogRef.close).toHaveBeenCalledTimes(1);
    expect(host.closeRequests()).toBe(0);
  });

  it('emits closeRequested instead of closing when interceptClose is true', () => {
    host.interceptClose.set(true);
    detectChanges();

    query('.close-button')!.click();

    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(host.closeRequests()).toBe(1);
  });

  it('disables close button and blocks close when disableClose is true', () => {
    host.disableClose.set(true);
    detectChanges();

    const closeBtn = query<HTMLButtonElement>('.close-button')!;
    expect(closeBtn.disabled).toBeTrue();

    closeBtn.click();
    expect(dialogRef.close).not.toHaveBeenCalled();
    expect(host.closeRequests()).toBe(0);
  });
});
