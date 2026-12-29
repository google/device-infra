/**
 * @fileoverview Neutral informational note for a config dialog or section.
 */

import {ChangeDetectionStrategy, Component, input} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

/**
 * Renders a neutral note with an info icon, message text (via `text` or
 * default projected content), and optional projected `[actions]` that share a
 * line with the text when both fit and wrap underneath otherwise.
 */
@Component({
  selector: 'app-config-note',
  templateUrl: './config_note.ng.html',
  styleUrl: './config_note.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule],
  host: {'role': 'note'},
})
export class ConfigNoteComponent {
  /** Optional plain-text message; callers may also project default content. */
  readonly text = input('');
}
