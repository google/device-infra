import {ComponentFixture, TestBed} from '@angular/core/testing';

import {ClipboardService} from '../../../services/clipboard_service';
import {SnackBarService} from '../../../services/snackbar_service';
import {ConfigCopyListButtonComponent} from './copy_list_button';

describe('ConfigCopyListButtonComponent', () => {
  let fixture: ComponentFixture<ConfigCopyListButtonComponent>;
  let mockClipboard: jasmine.SpyObj<ClipboardService>;
  let mockSnackBar: jasmine.SpyObj<SnackBarService>;

  function getButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector('button')!;
  }

  beforeEach(async () => {
    mockClipboard = jasmine.createSpyObj<ClipboardService>('ClipboardService', [
      'copyToClipboard',
    ]);
    mockClipboard.copyToClipboard.and.returnValue(true);
    mockSnackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showSuccess',
      'showError',
    ]);

    await TestBed.configureTestingModule({
      imports: [ConfigCopyListButtonComponent],
      providers: [
        {provide: ClipboardService, useValue: mockClipboard},
        {provide: SnackBarService, useValue: mockSnackBar},
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(ConfigCopyListButtonComponent);
  });

  it('copies multiple entries one per line and announces the count', () => {
    fixture.componentRef.setInput('items', ['d1', 'd2', 'd3']);
    fixture.componentRef.setInput('word', 'device ID');
    fixture.detectChanges();

    getButton().click();

    expect(getButton().textContent).toContain('Copy 3 device IDs');
    expect(getButton().hasAttribute('aria-label')).toBeFalse();
    expect(mockClipboard.copyToClipboard).toHaveBeenCalledOnceWith(
      'd1\nd2\nd3',
    );
    expect(mockSnackBar.showSuccess).toHaveBeenCalledOnceWith(
      'Copied 3 device IDs',
    );
  });

  it('uses singular wording for a single entry', () => {
    fixture.componentRef.setInput('items', ['host-a']);
    fixture.componentRef.setInput('word', 'host name');
    fixture.detectChanges();

    getButton().click();

    expect(getButton().textContent).toContain('Copy host name');
    expect(mockSnackBar.showSuccess).toHaveBeenCalledOnceWith(
      'Copied 1 host name',
    );
  });

  it('supports a custom label, aria-label, and hiding the icon', () => {
    fixture.componentRef.setInput('items', ['d1', 'd2']);
    fixture.componentRef.setInput('word', 'device ID');
    fixture.componentRef.setInput('label', 'Copy IDs');
    fixture.componentRef.setInput(
      'ariaLabel',
      'Copy 2 device IDs owned by alice',
    );
    fixture.componentRef.setInput('showIcon', false);
    fixture.detectChanges();

    expect(getButton().textContent?.trim()).toBe('Copy IDs');
    expect(getButton().getAttribute('aria-label')).toBe(
      'Copy 2 device IDs owned by alice',
    );
    expect(getButton().querySelector('mat-icon')).toBeNull();
  });

  it('disables the button and does not copy when items is empty', () => {
    fixture.componentRef.setInput('items', []);
    fixture.componentRef.setInput('word', 'device ID');
    fixture.detectChanges();

    getButton().click();
    getButton().dispatchEvent(new MouseEvent('click'));

    expect(getButton().disabled).toBeTrue();
    expect(mockClipboard.copyToClipboard).not.toHaveBeenCalled();
    expect(mockSnackBar.showSuccess).not.toHaveBeenCalled();
    expect(mockSnackBar.showError).not.toHaveBeenCalled();
  });
});
