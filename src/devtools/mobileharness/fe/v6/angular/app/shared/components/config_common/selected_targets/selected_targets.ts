/**
 * @fileoverview The devices or hosts that a config dialog applies to, under
 * its title.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  ChangeDetectionStrategy,
  Component,
  inject,
  input,
  signal,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

import {PluralPipe} from '../../../pipes/plural_pipe';

/**
 * Tells how many devices or hosts are selected ("For 20 selected hosts"). The
 * count opens the list of their IDs, which scrolls when it is long.
 */
@Component({
  selector: 'app-config-selected-targets',
  templateUrl: './selected_targets.ng.html',
  styleUrl: './selected_targets.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, PluralPipe],
})
export class ConfigSelectedTargetsComponent {
  /** Device IDs or host names. */
  readonly ids = input.required<readonly string[]>();
  /** What precedes the count, e.g. "Supported dimension for". */
  readonly prefix = input('For');
  /** What is selected. */
  readonly noun = input<'device' | 'host'>('device');

  /** Whether the IDs are listed. */
  readonly isOpen = signal(false);

  /** ID of the list, for the button that opens it. */
  readonly listId = inject(_IdGenerator).getId('config-selected-targets-');
}
