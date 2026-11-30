import {CommonModule} from '@angular/common';
import {ChangeDetectionStrategy, Component, inject} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';
import {MAT_SNACK_BAR_DATA, MatSnackBarRef} from '@angular/material/snack-bar';

/** Data for the SnackBar component. */
export interface SnackBarData {
  message: string;
  icon: string;
  type: 'success' | 'error' | 'info' | 'inprogress' | 'warning';
}

/**
 * Snackbar types that show a leading status icon. Info and warning snackbars
 * are text only, following Material 3.
 */
const TYPES_WITH_ICON: ReadonlySet<SnackBarData['type']> = new Set([
  'success',
  'error',
  'inprogress',
]);

/** A component used to display snack bar notifications. */
@Component({
  selector: 'app-snackbar',
  standalone: true,
  imports: [CommonModule, MatIconModule, MatButtonModule],
  templateUrl: './snackbar.ng.html',
  styleUrls: ['./snackbar.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SnackBar {
  /** Injected data for the snackbar. */
  data: SnackBarData = inject(MAT_SNACK_BAR_DATA);
  snackBarRef = inject(MatSnackBarRef);

  /** Whether the snackbar shows a leading status icon. */
  protected readonly showIcon = TYPES_WITH_ICON.has(this.data.type);

  /** Whether the status icon spins, which marks work in progress. */
  protected readonly spinIcon = this.data.type === 'inprogress';

  dismiss() {
    this.snackBarRef.dismiss();
  }
}
