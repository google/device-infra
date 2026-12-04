import {Component} from '@angular/core';
import {TestBed} from '@angular/core/testing';

import {ClipboardService} from '../services/clipboard_service';
import {SnackBarService} from '../services/snackbar_service';
import {useCopiedIds, useCopyFeedback, useCopyToClipboard} from './copy';

@Component({
  selector: 'test-copied-ids-host',
  template: '',
})
class CopiedIdsHost {
  readonly copied = useCopiedIds('ID copied!', 2000);
}

@Component({
  selector: 'test-copy-feedback-host',
  template: '',
})
class CopyFeedbackHost {
  readonly feedback = useCopyFeedback();
}

describe('copy composables', () => {
  let mockClipboard: jasmine.SpyObj<ClipboardService>;
  let mockSnackBar: jasmine.SpyObj<SnackBarService>;

  beforeEach(() => {
    mockClipboard = jasmine.createSpyObj<ClipboardService>('ClipboardService', [
      'copyToClipboard',
    ]);
    mockSnackBar = jasmine.createSpyObj<SnackBarService>('SnackBarService', [
      'showSuccess',
      'showError',
      'showInfo',
    ]);

    TestBed.configureTestingModule({
      providers: [
        {provide: ClipboardService, useValue: mockClipboard},
        {provide: SnackBarService, useValue: mockSnackBar},
      ],
    });
  });

  describe('useCopyToClipboard', () => {
    it('shows success or error toast depending on clipboard copy result', () => {
      const copyToClipboard = TestBed.runInInjectionContext(() =>
        useCopyToClipboard(),
      );

      mockClipboard.copyToClipboard.and.returnValue(true);
      expect(copyToClipboard('hello')).toBeTrue();
      expect(mockSnackBar.showSuccess).toHaveBeenCalledWith(
        'Copied to clipboard!',
      );

      mockClipboard.copyToClipboard.and.returnValue(false);
      expect(copyToClipboard('world', 'Custom')).toBeFalse();
      expect(mockSnackBar.showError).toHaveBeenCalledWith(
        'Failed to copy text.',
      );
    });
  });

  describe('useCopiedIds', () => {
    it('tracks copied state, extends delay on repeat copy, and resets after timeout', () => {
      jasmine.clock().install();
      try {
        mockClipboard.copyToClipboard.and.returnValue(true);
        const fixture = TestBed.createComponent(CopiedIdsHost);
        const {copiedIds, copyId} = fixture.componentInstance.copied;

        copyId('id-1');
        expect(copiedIds()['id-1']).toBeTrue();
        expect(mockSnackBar.showSuccess).toHaveBeenCalledWith('ID copied!');

        jasmine.clock().tick(1000);
        copyId('id-1');
        jasmine.clock().tick(1000);
        expect(copiedIds()['id-1']).toBeTrue();

        jasmine.clock().tick(1000);
        expect(copiedIds()['id-1']).toBeFalse();

        mockClipboard.copyToClipboard.and.returnValue(false);
        copyId('id-2');
        expect(copiedIds()['id-2']).toBeUndefined();
      } finally {
        jasmine.clock().uninstall();
      }
    });

    it('clears active reset timers when the host is destroyed', () => {
      jasmine.clock().install();
      try {
        mockClipboard.copyToClipboard.and.returnValue(true);
        const fixture = TestBed.createComponent(CopiedIdsHost);
        const {copiedIds, copyId} = fixture.componentInstance.copied;

        copyId('id-1');
        expect(copiedIds()['id-1']).toBeTrue();

        fixture.destroy();
        jasmine.clock().tick(2500);
        // Timer was cleared on destroy, so no post-destroy mutation reset it to false.
        expect(copiedIds()['id-1']).toBeTrue();
      } finally {
        jasmine.clock().uninstall();
      }
    });
  });

  describe('useCopyFeedback', () => {
    it('tracks feedback keys, resets after 3 seconds, and clears timers on destroy', () => {
      jasmine.clock().install();
      try {
        const fixture = TestBed.createComponent(CopyFeedbackHost);
        const {copy, isCopied} = fixture.componentInstance.feedback;

        mockClipboard.copyToClipboard.and.returnValue(false);
        copy('text', 'Copied!', 'btn-1');
        expect(mockSnackBar.showError).toHaveBeenCalledWith(
          'Failed to copy to clipboard.',
        );
        expect(isCopied('btn-1')).toBeFalse();

        mockClipboard.copyToClipboard.and.returnValue(true);
        copy('text', 'Copied without key');
        expect(mockSnackBar.showInfo).toHaveBeenCalledWith(
          'Copied without key',
        );

        copy('text', 'Copied!', 'btn-1');
        expect(isCopied('btn-1')).toBeTrue();
        jasmine.clock().tick(3000);
        expect(isCopied('btn-1')).toBeFalse();

        copy('text', 'Copied!', 'btn-2');
        expect(isCopied('btn-2')).toBeTrue();
        fixture.destroy();
        jasmine.clock().tick(3500);
        expect(isCopied('btn-2')).toBeTrue();
      } finally {
        jasmine.clock().uninstall();
      }
    });
  });
});
