/**
 * @fileoverview Dialog that copies selected configuration sections from another
 * device or host into an open 1P configuration form without saving.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  ElementRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatCheckboxModule} from '@angular/material/checkbox';
import {MAT_DIALOG_DATA, MatDialogRef} from '@angular/material/dialog';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';

import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {useAccidentalCloseGuard} from '../../../../../shared/composables/unsaved_changes_guard';

/** One selectable configuration section in {@link CopyConfigDialog}. */
export interface CopyConfigPart {
  readonly key: string;
  readonly label: string;
  readonly checked: boolean;
}

/** Input data for {@link CopyConfigDialog}. */
export interface CopyConfigDialogData {
  readonly noun: 'device' | 'host';
  readonly parts: readonly CopyConfigPart[];
  /** Loads `source`, fills the chosen sections, and returns the status text. */
  readonly apply: (
    source: string,
    chosen: ReadonlySet<string>,
  ) => Promise<string>;
}

/**
 * Centered 560px dialog prompting for a source device ID or host name and the
 * sections to copy. Closes with the status message returned by `apply`, or
 * `undefined` when dismissed.
 */
@Component({
  selector: 'app-copy-config-dialog',
  templateUrl: './copy_config_dialog.ng.html',
  styleUrl: './copy_config_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    Dialog,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
  ],
})
export class CopyConfigDialog {
  readonly data = inject<CopyConfigDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef =
    inject<MatDialogRef<CopyConfigDialog, string | undefined>>(MatDialogRef);
  private readonly destroyRef = inject(DestroyRef);
  private readonly sourceInput =
    viewChild<ElementRef<HTMLInputElement>>('sourceInput');

  protected readonly title = `Copy from another ${this.data.noun}`;
  protected readonly fieldLabel =
    this.data.noun === 'host' ? 'Host name' : 'Device ID';
  protected readonly supportId = inject(_IdGenerator).getId(
    'copy-config-support-',
  );

  protected readonly source = signal('');
  protected readonly chosen = signal<ReadonlySet<string>>(
    new Set(
      this.data.parts.filter((part) => part.checked).map((part) => part.key),
    ),
  );
  protected readonly errorText = signal('');
  protected readonly isBusy = signal(false);

  protected readonly canSubmit = computed(
    () =>
      !this.isBusy() &&
      this.source().trim().length > 0 &&
      this.chosen().size > 0,
  );

  private destroyed = false;

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.destroyed = true;
    });
    useAccidentalCloseGuard(this.dialogRef, {
      hasInput: () => this.isBusy(),
      close: () => {
        this.close();
      },
    });
    afterNextRender(() => {
      this.sourceInput()?.nativeElement.focus();
    });
  }

  /** Closes the dialog unless a copy request is in flight. */
  close(): void {
    if (this.isBusy()) return;
    this.dialogRef.close(undefined);
  }

  protected onSourceInput(value: string): void {
    this.source.set(value);
    if (this.errorText()) {
      this.errorText.set('');
    }
  }

  protected onSourceEnter(event: Event): void {
    if (!this.canSubmit()) return;
    event.preventDefault();
    void this.submit();
  }

  protected onTogglePart(key: string, checked: boolean): void {
    const next = new Set(this.chosen());
    if (checked) {
      next.add(key);
    } else {
      next.delete(key);
    }
    this.chosen.set(next);
  }

  /** Fetches and applies the chosen sections from the entered source. */
  async submit(): Promise<void> {
    if (!this.canSubmit()) return;
    const trimmed = this.source().trim();
    const selected = new Set(this.chosen());
    this.isBusy.set(true);
    this.errorText.set('');
    let message = '';
    try {
      message = await this.data.apply(trimmed, selected);
    } catch {
      if (!this.destroyed) {
        this.isBusy.set(false);
        this.errorText.set(
          `Couldn\u2019t load this ${this.data.noun}\u2019s configuration.`,
        );
      }
      return;
    }
    if (!this.destroyed) {
      this.dialogRef.close(message);
    }
  }
}
