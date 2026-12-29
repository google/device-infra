/**
 * @fileoverview The fields of a Wi-Fi network: its name, picked from the
 * networks used elsewhere or typed, its password and whether it is hidden.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  Injector,
  input,
  linkedSignal,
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

import {DeviceWifi} from '../../../../core/models/device_config_models';
import {PluralPipe} from '../../../pipes/plural_pipe';
import {
  describeWifiSecurity,
  EMPTY_WIFI,
  matchesWifiTarget,
  toEditedWifi,
  WifiSuggestion,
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
  host: {
    '[class.wf-stacked]': 'variant() === "dialog"',
    '[class.wf-stable]': 'stableLayout()',
  },
})
export class WifiFormComponent {
  /** The edited network. */
  readonly wifi = model.required<DeviceWifi>();
  /**
   * Networks used on other hosts, as the backend returns them, offered under
   * the network name.
   */
  readonly suggestions = input<readonly WifiSuggestion[]>([]);
  /** Shown under the network name instead of the networks, e.g. while they load. */
  readonly suggestionsStatus = input('');
  /** Optional cap on how many matching suggestions appear in the menu. */
  readonly maxSuggestions = input<number | null>(null);
  /**
   * Where the form is used. As the content of a `dialog`, the fields are
   * stacked, each with a line of help, and the form starts in the network
   * name. `inline`, among other content, the name and the password are side by
   * side and "Clear fields" is offered once a field has a value.
   */
  readonly variant = input<'dialog' | 'inline'>('inline');
  /**
   * Whether to reserve fixed 16px supporting lines, keep Clear fields in
   * layout when empty, and stack the hidden-network hint (for 1P dialogs).
   */
  readonly stableLayout = input(false);
  /** Supporting text shown under an empty SSID in `stableLayout` mode. */
  readonly emptyText = input('');
  /** Whether to reserve a 40px context line beneath the options row. */
  readonly showContextLine = input(false);
  /** Text rendered in the optional context line. */
  readonly contextText = input('');
  /** Label for the optional context-line button; hidden when empty. */
  readonly contextActionLabel = input('');
  /** Whether a non-empty password is required for the current SSID. */
  readonly passwordRequired = model(false);
  /**
   * Whether leaving an empty password keeps a stored host password in
   * `stableLayout` mode.
   */
  readonly hasStoredPassword = input(false);
  /** Emits when the user presses Enter in a field. */
  readonly submitted = output<void>();
  /** Emits when the user clicks the optional context-line button. */
  readonly contextAction = output<void>();

  private readonly injector = inject(Injector);
  private readonly generatedId = inject(_IdGenerator).getId('wifi-form-');
  protected readonly ssidSupportId = `${this.generatedId}-ssid-support`;
  protected readonly pskSupportId = `${this.generatedId}-psk-support`;

  private readonly ssidInput = viewChild.required('ssidInput', {
    read: MatInput,
  });
  private readonly pskInput = viewChild.required('pskInput', {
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

  private deferPskFocus = false;

  private readonly pskTouched = linkedSignal<boolean, boolean>({
    source: this.passwordRequired,
    computation: () => false,
  });

  /** Validation error when password or hidden is set without an SSID. */
  protected readonly ssidProblem = computed(() => {
    const {ssid, psk, scanSsid} = this.wifi();
    return !ssid.trim() && (psk || scanSsid)
      ? 'Enter a network name, or clear the fields.'
      : '';
  });

  /** Validation error when a required password is still empty. */
  protected readonly pskProblem = computed(() => {
    const {ssid, psk} = this.wifi();
    return ssid.trim() && this.passwordRequired() && !psk
      ? 'Enter the password for this network.'
      : '';
  });

  /** Active validation error; a missing SSID takes precedence. */
  readonly problem = computed(() => this.ssidProblem() || this.pskProblem());

  protected readonly ssidSupportText = computed(() => {
    const err = this.ssidProblem();
    if (err) return err;
    return this.wifi().ssid.trim() ? '' : this.emptyText();
  });

  protected readonly pskInvalid = computed(
    () =>
      this.stableLayout() && Boolean(this.pskProblem()) && this.pskTouched(),
  );

  protected readonly keepsStoredPassword = computed(
    () =>
      this.stableLayout() &&
      this.hasStoredPassword() &&
      !this.wifi().psk &&
      !this.pskProblem(),
  );

  protected readonly pskPlaceholder = computed(() => {
    if (this.keepsStoredPassword()) return 'Password is set';
    return this.variant() === 'dialog' || this.stableLayout()
      ? ''
      : 'Optional (open network)';
  });

  protected readonly pskSupportText = computed(() => {
    const err = this.pskProblem();
    if (err) return err;
    if (this.keepsStoredPassword()) {
      return 'Leave empty to keep the host\u2019s password.';
    }
    return 'Leave empty for an open network.';
  });

  // Keep option identity stable across filtering, including networks that
  // share an SSID but have different credentials or hidden settings.
  private readonly networkOptions = computed(() => {
    const lowercaseHidden = this.stableLayout();
    return this.suggestions().map(
      ({wifi, usedOnOtherHostsCount = 0, hasPsk, meta}) => {
        const network = toEditedWifi(wifi);
        return {
          wifi: network,
          securityText: describeWifiSecurity(network, {
            hasPsk,
            lowercaseHidden,
          }),
          usedOnOtherHostsCount,
          ...(hasPsk !== undefined ? {hasPsk} : {}),
          ...(meta !== undefined ? {meta} : {}),
        };
      },
    );
  });

  /** Matching suggestions other than the network already in the form. */
  readonly options = computed(() => {
    const edited = this.wifi();
    const query =
      this.typedSsid() === edited.ssid ? edited.ssid.trim().toLowerCase() : '';
    const matching = this.networkOptions().filter(({wifi, hasPsk}) => {
      if (wifi.ssid === '' || !wifi.ssid.toLowerCase().includes(query)) {
        return false;
      }
      if (hasPsk && !wifi.psk) {
        return true;
      }
      return !matchesWifiTarget(wifi, edited);
    });
    const max = this.maxSuggestions();
    return max === null ? matching : matching.slice(0, max);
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
    this.passwordRequired.set(false);
    this.pskTouched.set(false);
    this.patch({ssid});
  }

  /** Changes the given fields of the network and keeps the others. */
  patch(change: Partial<DeviceWifi>): void {
    if (change.psk) {
      this.pskTouched.set(false);
    }
    this.wifi.update((wifi) => ({...wifi, ...change}));
  }

  /**
   * Fills all fields from a network. When `requirePassword` is true, clears
   * `psk`, marks the password as required, and focuses the password input.
   */
  useWifi(wifi: DeviceWifi, options?: {requirePassword?: boolean}): void {
    const requirePassword = Boolean(options?.requirePassword);
    this.typedSsid.set(undefined);
    this.passwordRequired.set(requirePassword);
    this.pskTouched.set(false);
    this.wifi.set(requirePassword ? {...wifi, psk: ''} : {...wifi});
    if (requirePassword && !this.deferPskFocus) {
      this.pskInput().focus();
    }
  }

  protected selectOption(option: {wifi: DeviceWifi; hasPsk?: boolean}): void {
    const requirePassword = Boolean(option.hasPsk && !option.wifi.psk);
    // MatAutocompleteTrigger returns focus to the SSID input after emitting
    // optionSelected, so focus the password field after the next render to
    // avoid losing focus and firing a premature blur error.
    this.deferPskFocus = requirePassword;
    try {
      this.useWifi(option.wifi, {requirePassword});
    } finally {
      this.deferPskFocus = false;
    }
    if (requirePassword) {
      afterNextRender(
        () => {
          if (this.passwordRequired() && !this.wifi().psk) {
            this.pskInput().focus();
          }
        },
        {injector: this.injector},
      );
    }
  }

  protected onPskBlur(): void {
    if (this.pskProblem()) {
      this.pskTouched.set(true);
    }
  }

  /**
   * Moves focus to the password input (and flags it) when a missing password is
   * the active problem, or to the network name input otherwise.
   */
  focus(): void {
    if (!this.ssidProblem() && this.pskProblem()) {
      this.pskTouched.set(true);
      this.pskInput().focus();
      return;
    }
    this.ssidInput().focus();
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
