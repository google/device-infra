/**
 * @fileoverview "Choose action" step of the bulk Wi-Fi wizard: Set a network (form, autocomplete, current networks) or Remove Wi-Fi.
 */

import {NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  model,
  output,
  viewChild,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatIconModule} from '@angular/material/icon';
import {MatRadioModule} from '@angular/material/radio';
import {MatTooltipModule} from '@angular/material/tooltip';

import {
  CandidateHostWifi,
  DeviceWifi,
  HostWifiGroup,
} from '../../../core/models/device_config_models';
import {ConfigCurrentGroupsTableComponent} from '../../../shared/components/config_common/current_groups_table/current_groups_table';
import {WifiFormComponent} from '../../../shared/components/config_common/wifi_form/wifi_form';
import {
  describeWifiSecurity,
  EMPTY_WIFI,
  matchesWifiTarget,
} from '../../../shared/components/config_common/wifi_form/wifi_form_utils';
import {BulkPanelStatus} from '../common/bulk_panel_status';
import {
  BulkConfigActionMode,
  BulkInlineTask,
} from '../models/bulk_config_models';

/**
 * Presentational "Choose action" step for the bulk Wi-Fi wizard.
 *
 * The network is edited in the shared `WifiFormComponent`. The two-way
 * bindings (`actionMode`, `wifi`) let the parent wizard dialog own the form
 * state across step transitions.
 */
@Component({
  selector: 'app-bulk-wifi-action-step',
  templateUrl: './bulk_wifi_action_step.ng.html',
  styleUrl: './bulk_wifi_action_step.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    BulkPanelStatus,
    FormsModule,
    MatIconModule,
    MatRadioModule,
    ConfigCurrentGroupsTableComponent,
    MatTooltipModule,
    NgTemplateOutlet,
    WifiFormComponent,
  ],
})
export class BulkWifiActionStep {
  private readonly wifiForm = viewChild(WifiFormComponent);

  /** Selected action mode ('set' or 'remove'). */
  readonly actionMode = model.required<BulkConfigActionMode>();

  /** Current Wi-Fi form value. */
  readonly wifi = model.required<DeviceWifi>();

  /**
   * Selected hosts grouped by their current Wi-Fi network, as the backend
   * returns them.
   */
  readonly currentGroups = input.required<readonly HostWifiGroup[]>();

  /** Loading, error and retry of the current Wi-Fi of the selected hosts. */
  readonly currentStatus =
    input.required<Pick<BulkInlineTask, 'isLoading' | 'error' | 'retry'>>();

  /** Whether every selected host already has the network in the form. */
  readonly allMatchTarget = input.required<boolean>();

  /** Whether Wi-Fi can be removed from at least one selected host. */
  readonly canRemove = input.required<boolean>();

  /** Networks used outside the selection, offered in the SSID autocomplete. */
  readonly suggestions = input<readonly CandidateHostWifi[]>([]);

  /** Emitted when the user presses Enter in the form to go to Review. */
  readonly proceed = output<void>();

  /**
   * The groups as rows of the current networks table: what to show of each,
   * and whether its network is in the form.
   */
  readonly currentWifiRows = computed(() => {
    const target = this.actionMode() === 'remove' ? undefined : this.wifi();
    return this.currentGroups().map((group) => {
      const wifi = group.currentWifi ?? EMPTY_WIFI;
      const hostNames = group.hostNames ?? [];
      const isUnset = !wifi.ssid;
      return {
        targets: hostNames.map((id) => ({id})),
        label: wifi.ssid,
        wifi,
        /** Whether no Wi-Fi is set on the hosts of the group. */
        isUnset,
        /** Security summary (e.g. 'Password protected, Hidden'). */
        securityText: describeWifiSecurity(wifi),
        isActive:
          target !== undefined && !isUnset && matchesWifiTarget(wifi, target),
      };
    });
  });

  /** The group of all the selected hosts, when they have the same Wi-Fi. */
  readonly sharedGroup = computed(() => {
    const rows = this.currentWifiRows();
    return rows.length === 1 ? rows[0] : undefined;
  });

  /** Sets the network of a current group as the network to configure. */
  useWifi(network: DeviceWifi): void {
    this.wifiForm()?.useWifi(network);
  }
}
