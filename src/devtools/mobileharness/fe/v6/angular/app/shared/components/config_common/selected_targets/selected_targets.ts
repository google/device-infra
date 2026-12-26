/**
 * @fileoverview The devices or hosts that a config dialog applies to, under
 * its title.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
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
  /** Optional host names parallel to `ids`, shown when a device ID repeats. */
  readonly hostNames = input<readonly string[]>([]);
  /** What precedes the count, e.g. "Supported dimension for". */
  readonly prefix = input('For');
  /** What is selected. */
  readonly noun = input<'device' | 'host'>('device');

  /** Display labels for the chips, adding hostName when an ID repeats. */
  readonly items = computed(() => {
    const ids = this.ids();
    const hosts = this.hostNames();
    const counts = new Map<string, number>();
    for (const id of ids) {
      counts.set(id, (counts.get(id) ?? 0) + 1);
    }
    return ids.map((id, i) => {
      const host = hosts[i];
      const showHost =
        this.noun() !== 'host' && !!host && (counts.get(id) ?? 0) > 1;
      const label = showHost ? `${id} (${host})` : id;
      const title = this.noun() !== 'host' && host ? `${id} (${host})` : id;
      return {
        key: host ? `${host}\0${id}\0${i}` : `${id}\0${i}`,
        label,
        title,
      };
    });
  });

  /** Whether the IDs are listed. */
  readonly isOpen = signal(false);

  /** ID of the list, for the button that opens it. */
  readonly listId = inject(_IdGenerator).getId('config-selected-targets-');
}
