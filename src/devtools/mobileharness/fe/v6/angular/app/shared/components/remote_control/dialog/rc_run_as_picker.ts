import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  output,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';
import {MatSelectModule} from '@angular/material/select';
import {MatTooltipModule} from '@angular/material/tooltip';
import {RunAsCandidate} from '@deviceinfra/app/core/models/host_overview';
import {RUN_AS_CANDIDATE_ICONS} from '../remote_control.types';

/**
 * Run as identity picker used for both the global "Run all as" bar and
 * per-device rows in RemoteControlDialog. Renders a GM3 outlined select when
 * identities are available, or a read-only "Default" pill otherwise.
 */
@Component({
  selector: 'app-rc-run-as-picker',
  imports: [MatIconModule, MatSelectModule, MatTooltipModule],
  templateUrl: './rc_run_as_picker.ng.html',
  styleUrl: './rc_run_as_picker.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RcRunAsPicker {
  readonly inputId = input.required<string>();
  readonly label = input.required<string>();
  readonly value = input.required<string>();
  readonly options = input.required<readonly RunAsCandidate[]>();
  readonly panelClass = input('gm3-select-panel');
  readonly uniformWidth = input(false);

  readonly valueChange = output<string>();

  protected readonly candidateIcons = RUN_AS_CANDIDATE_ICONS;

  protected readonly selectedTooltip = computed(() => {
    const current = this.value();
    if (!current) {
      return 'Default';
    }
    return this.options().find((opt) => opt.name === current)?.tooltip ?? '';
  });
}
