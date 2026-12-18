/**
 * @fileoverview The fields of a Wi-Fi network: its name, picked from the
 * networks used elsewhere or typed, its password and whether it is hidden.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  input,
  model,
  output,
  signal,
  viewChild,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatAutocompleteModule} from '@angular/material/autocomplete';
import {MatButtonModule} from '@angular/material/button';
import {MatCheckboxModule} from '@angular/material/checkbox';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';

import {DeviceWifi} from '../../../../core/models/device_config_models';
import {PluralPipe} from '../../../pipes/plural_pipe';

/** A Wi-Fi network offered under the network name. */
export interface WifiSuggestion {
  readonly wifi?: DeviceWifi;
  /** Number of other hosts or devices that use the network. */
  readonly usageCount: number;
}

/** Summarizes a network's security (e.g. 'Password protected, Hidden'). */
export function describeWifiSecurity(wifi: DeviceWifi): string {
  const security = wifi.psk ? 'Password protected' : 'Open network';
  return wifi.scanSsid ? `${security}, Hidden` : security;
}

/**
 * Edits a Wi-Fi network. The network name offers the networks used
 * elsewhere; picking one fills all fields.
 */
@Component({
  selector: 'app-wifi-form',
  standalone: true,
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
  host: {'[class.wf-stacked]': 'isStacked()'},
})
export class WifiFormComponent {
  /** The edited network. */
  readonly wifi = model.required<DeviceWifi>();
  /** Networks used elsewhere, offered under the network name. */
  readonly suggestions = input<readonly WifiSuggestion[]>([]);
  /** Shown under the network name instead of the networks, e.g. while they load. */
  readonly suggestionsStatus = input('');
  /** What uses the suggested networks, for "Used on 3 other hosts". */
  readonly noun = input<'host' | 'device'>('host');
  /**
   * Whether the fields are stacked, each with a line of help, instead of the
   * name and the password side by side.
   */
  readonly isStacked = input(false);
  /** Whether "Clear fields" is offered once a field has a value. */
  readonly showsClear = input(false);
  /** Emits when the user presses Enter in a field. */
  readonly submitted = output<void>();

  private readonly ssidInput =
    viewChild.required<ElementRef<HTMLInputElement>>('ssidInput');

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

  /** The suggested networks that match the typed network name. */
  readonly options = computed(() => {
    const ssid = this.wifi().ssid;
    const query = this.typedSsid() === ssid ? ssid.trim().toLowerCase() : '';
    return this.suggestions()
      .filter(({wifi}) => wifi?.ssid && wifi.ssid.toLowerCase().includes(query))
      .map(({wifi, usageCount}) => {
        const network: DeviceWifi = {
          ssid: wifi!.ssid,
          psk: wifi!.psk ?? '',
          scanSsid: Boolean(wifi!.scanSsid),
        };
        return {
          wifi: network,
          securityText: describeWifiSecurity(network),
          usageCount,
        };
      });
  });

  /** Shows the name of a picked network in the network name field. */
  readonly displaySsid = (value: {wifi: DeviceWifi} | string | null): string =>
    typeof value === 'string' ? value : (value?.wifi.ssid ?? '');

  setSsid(ssid: string): void {
    this.typedSsid.set(ssid);
    this.wifi.update((wifi) => ({...wifi, ssid}));
  }

  setPsk(psk: string): void {
    this.wifi.update((wifi) => ({...wifi, psk}));
  }

  setScanSsid(scanSsid: boolean): void {
    this.wifi.update((wifi) => ({...wifi, scanSsid}));
  }

  /** Fills all fields from a network. */
  useWifi(wifi: DeviceWifi): void {
    this.typedSsid.set(undefined);
    this.wifi.set({...wifi});
  }

  /** Empties all fields and returns to the network name. */
  clear(): void {
    this.useWifi({ssid: '', psk: '', scanSsid: false});
    this.ssidInput().nativeElement.focus();
  }

  /** Reports Enter, unless it picked a suggested network. */
  submit(event: Event): void {
    if (event.defaultPrevented) return;
    event.preventDefault();
    this.submitted.emit();
  }
}
