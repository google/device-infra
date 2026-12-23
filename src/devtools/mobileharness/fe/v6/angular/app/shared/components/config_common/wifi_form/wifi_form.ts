/**
 * @fileoverview The fields of a Wi-Fi network: its name, picked from the
 * networks used elsewhere or typed, its password and whether it is hidden.
 */

import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  model,
  output,
  signal,
  viewChild,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {
  MatAutocompleteModule,
  MatAutocompleteTrigger,
} from '@angular/material/autocomplete';
import {MatButtonModule} from '@angular/material/button';
import {MatCheckboxModule} from '@angular/material/checkbox';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInput, MatInputModule} from '@angular/material/input';

import {
  CandidateHostWifi,
  DeviceWifi,
} from '../../../../core/models/device_config_models';
import {PluralPipe} from '../../../pipes/plural_pipe';
import {
  describeWifiSecurity,
  EMPTY_WIFI,
  matchesWifiTarget,
  toEditedWifi,
} from './wifi_form_utils';

/**
 * Edits a Wi-Fi network. The network name offers the networks used
 * elsewhere; picking one fills all fields.
 */
@Component({
  selector: 'app-wifi-form',
  templateUrl: './wifi_form.ng.html',
  styleUrl: './wifi_form.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    FormsModule,
    MatAutocompleteModule,
    MatButtonModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    PluralPipe,
  ],
  host: {'[class.wf-stacked]': 'variant() === "dialog"'},
})
export class WifiFormComponent {
  /** The edited network. */
  readonly wifi = model.required<DeviceWifi>();
  /**
   * Networks used on other hosts, as the backend returns them, offered under
   * the network name.
   */
  readonly suggestions = input<readonly CandidateHostWifi[]>([]);
  /** Shown under the network name instead of the networks, e.g. while they load. */
  readonly suggestionsStatus = input('');
  /**
   * Where the form is used. As the content of a `dialog`, the fields are
   * stacked, each with a line of help, and the form starts in the network
   * name. `inline`, among other content, the name and the password are side by
   * side and "Clear fields" is offered once a field has a value.
   */
  readonly variant = input<'dialog' | 'inline'>('inline');
  /** Emits when the user presses Enter in a field. */
  readonly submitted = output<void>();

  private readonly ssidInput = viewChild.required('ssidInput', {
    read: MatInput,
  });

  private readonly ssidPicker = viewChild.required(MatAutocompleteTrigger);

  /** Whether the password is shown in plain text. */
  readonly showsPassword = signal(false);

  /**
   * The network name as the user last typed it. The suggestions are narrowed
   * by the name only while it is what the user typed, not once a network was
   * picked or prefilled.
   */
  private readonly typedSsid = signal<string | undefined>(undefined);

  readonly hasValue = computed(() => {
    const {ssid, psk, scanSsid} = this.wifi();
    return Boolean(ssid || psk || scanSsid);
  });

  // Keep option identity stable across filtering, including networks that
  // share an SSID but have different credentials or hidden settings.
  private readonly networkOptions = computed(() =>
    this.suggestions().map(({wifi, usedOnOtherHostsCount = 0}) => {
      const network = toEditedWifi(wifi);
      return {
        wifi: network,
        securityText: describeWifiSecurity(network),
        usedOnOtherHostsCount,
      };
    }),
  );

  /** Matching suggestions other than the network already in the form. */
  readonly options = computed(() => {
    const edited = this.wifi();
    const query =
      this.typedSsid() === edited.ssid ? edited.ssid.trim().toLowerCase() : '';
    return this.networkOptions().filter(
      ({wifi}) =>
        wifi.ssid !== '' &&
        wifi.ssid.toLowerCase().includes(query) &&
        !matchesWifiTarget(wifi, edited),
    );
  });

  constructor() {
    // Focus alone would open the networks used elsewhere over the form, so
    // they stay closed until the user types or clicks.
    afterNextRender(() => {
      if (this.variant() !== 'dialog') return;
      this.ssidInput().focus({preventScroll: true});
      this.ssidPicker().closePanel();
    });
  }

  /** Shows the name of a picked network in the network name field. */
  readonly displaySsid = (value: {wifi: DeviceWifi} | string | null): string =>
    typeof value === 'string' ? value : (value?.wifi.ssid ?? '');

  setSsid(ssid: unknown): void {
    // Autocomplete also sends the option object before optionSelected handles it.
    if (typeof ssid !== 'string') return;
    this.typedSsid.set(ssid);
    this.patch({ssid});
  }

  /** Changes the given fields of the network and keeps the others. */
  patch(change: Partial<DeviceWifi>): void {
    this.wifi.update((wifi) => ({...wifi, ...change}));
  }

  /** Fills all fields from a network. */
  useWifi(wifi: DeviceWifi): void {
    this.typedSsid.set(undefined);
    this.wifi.set({...wifi});
  }

  /** Empties all fields and returns to the network name. */
  clear(): void {
    this.useWifi(EMPTY_WIFI);
    this.ssidInput().focus();
  }

  /** Reports Enter, unless it picked a suggested network. */
  submit(event: Event): void {
    if (event.defaultPrevented) return;
    event.preventDefault();
    this.ssidPicker().closePanel();
    this.submitted.emit();
  }
}
