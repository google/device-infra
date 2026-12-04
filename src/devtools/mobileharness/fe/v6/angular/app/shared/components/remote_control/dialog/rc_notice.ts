import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

/** Visual tone for an inline notice inside the Remote control dialog. */
type RcNoticeTone = 'warning' | 'neutral';

/**
 * Shared borderless inline notice row (warning or neutral) used inside
 * RemoteControlDialog for flash warnings, skipped-device summaries, and the
 * shared-pool 3-hour cap note.
 */
@Component({
  selector: 'app-rc-notice',
  imports: [MatIconModule],
  template: `
    <mat-icon aria-hidden="true">{{ resolvedIcon() }}</mat-icon>
    <span><ng-content /></span>
  `,
  styleUrl: './rc_notice.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '[class.rc-notice-warning]': 'tone() === "warning"',
    '[class.rc-notice-neutral]': 'tone() === "neutral"',
    '[attr.role]': 'tone() === "warning" ? "status" : null',
  },
})
export class RcNotice {
  readonly tone = input<RcNoticeTone>('warning');

  protected readonly resolvedIcon = computed(() =>
    this.tone() === 'warning' ? 'warning' : 'schedule',
  );
}
