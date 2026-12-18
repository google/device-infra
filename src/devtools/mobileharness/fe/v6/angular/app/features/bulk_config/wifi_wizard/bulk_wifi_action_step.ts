/**
 * @fileoverview "Choose action" step of the bulk Wi-Fi wizard: Set a network (form, autocomplete, current networks) or Remove Wi-Fi.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  model,
  output,
  signal,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatIconModule} from '@angular/material/icon';
import {MatRadioModule} from '@angular/material/radio';
import {MatTooltipModule} from '@angular/material/tooltip';

import {DeviceWifi} from '../../../core/models/device_config_models';
import {
  WifiFormComponent,
  WifiSuggestion,
} from '../../../shared/components/config_common/wifi_form/wifi_form';
import {BulkPanelStatus} from '../common/bulk_panel_status';
import {
  BulkConfigActionMode,
  BulkConfigEntityNoun,
  BulkInlineTask,
} from '../models/bulk_config_models';

import {BulkWifiGroup, normalizeWifi, wifiKey} from './wifi_groups';

/**
 * Presentational "Choose action" step for the bulk Wi-Fi wizard.
 *
 * The network is edited in the shared `WifiFormComponent`. The two-way
 * bindings (`actionMode`, `wifi`) let the parent wizard dialog own the form
 * state across step transitions.
 */
@Component({
  selector: 'app-bulk-wifi-action-step',
  standalone: true,
  templateUrl: './bulk_wifi_action_step.ng.html',
  styleUrl: './bulk_wifi_action_step.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BulkPanelStatus,
    FormsModule,
    MatIconModule,
    MatRadioModule,
    MatTooltipModule,
    WifiFormComponent,
  ],
})
export class BulkWifiActionStep {
  /** Selected action mode ('set' or 'remove'). */
  readonly actionMode = model.required<BulkConfigActionMode>();

  /** Current Wi-Fi form value. */
  readonly wifi = model.required<DeviceWifi>();

  /** Entity noun used in copy ('host' or 'device'). */
  readonly entityNoun = input<BulkConfigEntityNoun>('host');

  /** Number of selected entities. */
  readonly targetCount = input.required<number>();

  /** Selected entities grouped by their current Wi-Fi network. */
  readonly currentGroups = input.required<readonly BulkWifiGroup[]>();

  /** Whether the selected entities' current Wi-Fi has finished loading. */
  readonly currentLoaded = input.required<boolean>();

  /** Inline loading/error/retry status for the current Wi-Fi query. */
  readonly currentStatus =
    input.required<Pick<BulkInlineTask, 'isLoading' | 'error' | 'retry'>>();

  /** Networks used outside the selection, offered in the SSID autocomplete. */
  readonly suggestions = input<readonly WifiSuggestion[]>([]);

  /** Loading or error message rendered inside the SSID autocomplete panel. */
  readonly suggestionsStatus = input<string>('');

  /** Emitted when the user presses Enter in the form to go to Review. */
  readonly proceed = output<void>();

  /** Expanded entity lists in the current networks table, keyed by group. */
  private readonly expandedGroupKeys = signal<ReadonlySet<string>>(new Set());

  readonly entityPlural = computed(() => `${this.entityNoun()}s`);
  readonly entityPluralCap = computed(() => {
    const plural = this.entityPlural();
    return plural.charAt(0).toUpperCase() + plural.slice(1);
  });

  readonly isRemove = computed(() => this.actionMode() === 'remove');

  readonly isMixedSelection = computed(() => this.currentGroups().length > 1);

  readonly allSelectedUnset = computed(() => {
    const groups = this.currentGroups();
    return groups.length === 1 && groups[0].isUnset;
  });

  /** Remove needs at least one selected entity that has Wi-Fi set. */
  readonly removeDisabled = computed(
    () =>
      !this.currentLoaded() ||
      !this.currentGroups().some((group) => !group.isUnset),
  );

  readonly activeGroupKey = computed<string | null>(() => {
    const key = wifiKey(normalizeWifi(this.wifi()));
    return !this.isRemove() && key ? key : null;
  });

  readonly allSelectedMatchTarget = computed(() => {
    const groups = this.currentGroups();
    const key = wifiKey(normalizeWifi(this.wifi()));
    return Boolean(key) && groups.length === 1 && groups[0].key === key;
  });

  /**
   * One-line summary when all selected entities share one network or are
   * unset.
   */
  readonly currentWifiSummary = computed(() => {
    const groups = this.currentGroups();
    const count = this.targetCount();
    const noun = this.entityNoun();
    const plural = this.entityPlural();
    if (groups.length === 1 && !groups[0].isUnset) {
      const ssid = groups[0].wifi.ssid;
      if (count > 1) {
        return `All ${count} selected ${plural} currently use ${ssid}.`;
      }
      return `Currently using ${ssid}.`;
    }
    if (this.allSelectedUnset()) {
      return count === 1
        ? `No Wi-Fi is currently set on the selected ${noun}.`
        : `No Wi-Fi is currently set on any of the ${count} selected ${plural}.`;
    }
    return '';
  });

  /** Grouped current-network rows decorated with selection & expansion state. */
  readonly currentWifiRows = computed(() => {
    const activeKey = this.activeGroupKey();
    const expanded = this.expandedGroupKeys();
    return this.currentGroups().map((group) => ({
      ...group,
      isActive: !group.isUnset && group.key === activeKey,
      isExpanded: expanded.has(group.key),
    }));
  });

  /** Sets the network of a current group as the network to configure. */
  useWifi(network: DeviceWifi) {
    this.actionMode.set('set');
    this.wifi.set({
      ssid: network.ssid,
      psk: network.psk ?? '',
      scanSsid: Boolean(network.scanSsid),
    });
  }

  toggleGroup(key: string) {
    this.expandedGroupKeys.update((current) => {
      const next = new Set(current);
      if (!next.delete(key)) next.add(key);
      return next;
    });
  }
}
