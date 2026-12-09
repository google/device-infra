import {ChangeDetectionStrategy, Component, input} from '@angular/core';

/**
 * Component to display incompatible devices info.
 */
@Component({
  selector: 'app-incompatible-devices-content',
  templateUrl: './incompatible_devices_content.ng.html',
  styleUrl: './incompatible_devices_content.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class IncompatibleDevicesContent {
  readonly invalidDevices = input<Array<{id: string; reason: string}>>([]);
  readonly isSingleDevice = input(false);
}
