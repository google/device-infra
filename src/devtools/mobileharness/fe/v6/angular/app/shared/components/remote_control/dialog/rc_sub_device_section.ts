import {
  ChangeDetectionStrategy,
  Component,
  input,
  model,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {SubDeviceEligibilityResult} from '@deviceinfra/app/core/models/host_overview';
import {RcNotice} from './rc_notice';

/**
 * Expandable sub-device eligibility summary shared by a solo testbed card and
 * a ready testbed row alongside skipped devices in RemoteControlDialog.
 */
@Component({
  selector: 'app-rc-sub-device-section',
  imports: [MatIconModule, RcNotice],
  templateUrl: './rc_sub_device_section.ng.html',
  styleUrl: './rc_sub_device_section.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    'class': 'sub-device-section',
  },
})
export class RcSubDeviceSection {
  readonly subDevices = input.required<readonly SubDeviceEligibilityResult[]>();
  readonly readyCount = input.required<number>();
  readonly skippedWarning = input('');
  readonly expanded = model(false);

  protected toggle(): void {
    this.expanded.update((v) => !v);
  }
}
