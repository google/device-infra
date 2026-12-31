/**
 * @fileoverview Text button that copies a list of IDs or names, one per line.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

import {useCopyToClipboard} from '../../../composables/copy';
import {formatCountedNoun} from '../config_format_utils';

/**
 * Copies `items` joined by newlines to the clipboard and confirms with a
 * snackbar naming the count (for example, "Copied 3 device IDs").
 */
@Component({
  selector: 'app-config-copy-list-button',
  templateUrl: './copy_list_button.ng.html',
  styleUrl: './copy_list_button.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule],
})
export class ConfigCopyListButtonComponent {
  /** Entries to copy, one per line. */
  readonly items = input.required<readonly string[]>();
  /** Singular noun describing one entry, such as "device ID" or "host name". */
  readonly word = input.required<string>();
  /** Optional visible label overriding "Copy <word>" or "Copy N <word>s". */
  readonly label = input('');
  /** Optional accessible label overriding the visible button text. */
  readonly ariaLabel = input('');
  /** Whether to show the leading content_copy icon. */
  readonly showIcon = input(true);

  private readonly copyToClipboard = useCopyToClipboard();

  protected readonly resolvedLabel = computed(() => {
    const custom = this.label();
    if (custom) return custom;
    const count = this.items().length;
    const word = this.word();
    return count === 1
      ? `Copy ${word}`
      : `Copy ${formatCountedNoun(count, word)}`;
  });

  protected copy(): void {
    const items = this.items();
    if (items.length === 0) return;
    this.copyToClipboard(
      items.join('\n'),
      `Copied ${formatCountedNoun(items.length, this.word())}`,
    );
  }
}
