import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  InputSignal,
  OutputEmitterRef,
  TemplateRef,
  computed,
  contentChild,
  inject,
  input,
  output,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatDialogActions, MatDialogRef} from '@angular/material/dialog';
import {MatIconModule} from '@angular/material/icon';

import {SafeHtmlPipe} from '../../pipes/safe_html_pipe';

/** Footer layout variant for common dialog. */
export type DialogFooterType = 'normal' | 'none';

/**
 * Shared presentational dialog shell component.
 *
 * Provides consistent modal chrome (card sizing, header with title/subtitle/slots,
 * close button with optional interception, body projection, and either a standard
 * `#actionsTemplate` footer or a custom `[dialog-footer]` slot).
 *
 * Implements Angular 20+ signal-based reactivity:
 * - Signal inputs, outputs, and content child queries.
 * - Host accessibility metadata (`role="dialog"`, `aria-modal="true"`, `aria-label`).
 * - Computed dimension helpers and header visibility signals.
 * - CSS custom property design tokens (`--dialog-*`) for clean styling without prop bloat.
 */
@Component({
  selector: 'app-dialog',
  standalone: true,
  templateUrl: './dialog.ng.html',
  styleUrl: './dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    'role': 'dialog',
    '[attr.aria-modal]': 'true',
    '[attr.aria-label]': 'dialogTitle() || null',
  },
  imports: [
    NgTemplateOutlet,
    MatButtonModule,
    MatIconModule,
    MatDialogActions,
    SafeHtmlPipe,
  ],
})
export class Dialog {
  private readonly dialogRef = inject(MatDialogRef, {optional: true});

  // ===========================================================================
  // 1. Dimensions & Sizing
  // ===========================================================================

  readonly width = input<string>('48rem');
  readonly height = input<string>('');
  readonly maxHeight = input<string>('');
  readonly maxWidth = input<string>('');

  /** Effective maximum width defaulting to width when maxWidth is unspecified. */
  readonly effectiveMaxWidth = computed<string>(
    () => this.maxWidth() || this.width(),
  );

  // ===========================================================================
  // 2. Header Content & Visibility
  // ===========================================================================

  readonly dialogTitle = input<string>('');
  readonly subtitle = input<string>('');
  readonly showHeader = input<boolean>(true);

  /** Whether the default header has non-empty title or subtitle content to render. */
  readonly hasHeaderContent = computed<boolean>(() =>
    Boolean(this.dialogTitle().trim() || this.subtitle().trim()),
  );

  // ===========================================================================
  // 3. Close Behavior & Footer Layout
  // ===========================================================================

  readonly disableClose: InputSignal<boolean> = input<boolean>(false);
  readonly interceptClose: InputSignal<boolean> = input<boolean>(false);
  readonly footerType: InputSignal<DialogFooterType> =
    input<DialogFooterType>('normal');

  // ===========================================================================
  // 4. Queries & Outputs
  // ===========================================================================

  readonly closeRequested: OutputEmitterRef<void> = output<void>();

  readonly actionsTemplate =
    contentChild<TemplateRef<unknown>>('actionsTemplate');

  onCloseClick(): void {
    if (this.disableClose()) {
      return;
    }
    if (this.interceptClose()) {
      this.closeRequested.emit();
      return;
    }
    this.dialogRef?.close();
  }
}
