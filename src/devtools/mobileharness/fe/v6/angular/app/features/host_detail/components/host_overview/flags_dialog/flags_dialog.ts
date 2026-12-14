import {CommonModule} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  OnInit,
  signal,
  ViewEncapsulation,
} from '@angular/core';
import {FormsModule} from '@angular/forms';
import {MatButtonModule} from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import {MatFormFieldModule} from '@angular/material/form-field';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {finalize, take} from 'rxjs/operators';

import {SnackBarService} from '@deviceinfra/app/shared/services/snackbar_service';
import {WritePermissionResult} from '../../../../../core/models/action_common';
import {
  PopularFlag,
  UpdatePassThroughFlagsResponse,
} from '../../../../../core/models/host_action';
import {HOST_SERVICE} from '../../../../../core/services/host/host_service';
import {Footer} from '../../../../../shared/components/config_common/footer/footer';
import {ConfirmDialog} from '../../../../../shared/components/confirm_dialog/confirm_dialog';
import {Dialog} from '../../../../../shared/components/dialog/dialog';
import {
  parsePassThroughFlag,
  splitPassThroughFlags,
} from '../pass_through_flags_utils';
import {SaveFlagsConfirmContent} from './save_flags_confirm_content/save_flags_confirm_content';

/**
 * Structure for passing data including host identity and current flags to FlagsDialog.
 */
export interface FlagsDialogData {
  hostName: string;
  currentFlags: string;
}
/**
 * Handles configuration and synchronization operations for Pass-through Flags in the Lab Console.
 */
@Component({
  selector: 'app-flags-dialog',
  standalone: true,
  imports: [
    CommonModule,
    FormsModule,
    MatButtonModule,
    MatDialogModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressSpinnerModule,
    Dialog,
    Footer,
  ],
  templateUrl: './flags_dialog.ng.html',
  styleUrl: './flags_dialog.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  encapsulation: ViewEncapsulation.None,
})
export class FlagsDialog implements OnInit {
  readonly data = inject<FlagsDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<FlagsDialog>);
  private readonly dialog = inject(MatDialog);
  private readonly hostService = inject(HOST_SERVICE);
  private readonly snackBarService = inject(SnackBarService);

  readonly isListMode = signal(true);
  readonly currentFlagsArray = signal<string[]>([]);
  readonly initialFlagsArray = signal<string[]>([]);
  readonly presets = signal<PopularFlag[]>([]);
  readonly isLoadingPresets = signal(false);
  readonly isSaving = signal(false);
  readonly addInput = signal('');
  readonly filterText = signal('');
  readonly rawTextFlags = signal('');
  readonly hasPermission = signal(true);

  readonly isDirty = computed(() => {
    const currentFlags = this.isListMode()
      ? this.currentFlagsArray().join(' ')
      : this.rawTextFlags();
    const normalizedCurrentStr = splitPassThroughFlags(currentFlags).join(' ');
    const normalizedInitialStr = this.initialFlagsArray().join(' ');
    return normalizedCurrentStr !== normalizedInitialStr;
  });

  readonly filteredPresets = computed(() => {
    const filter = (this.addInput() || '').toLowerCase();
    if (!filter) return this.presets();
    return this.presets().filter(
      (p) =>
        (p.name || '').toLowerCase().includes(filter) ||
        (p.description || '').toLowerCase().includes(filter) ||
        (p.cmd || '').toLowerCase().includes(filter),
    );
  });

  readonly flagDescriptions = computed(() => {
    const entries = this.presets().flatMap((p) => {
      const flags = splitPassThroughFlags(p.cmd);
      const desc = flags.length === 1 ? p.description : `Part of: ${p.name}`;
      return flags.map((f) => [f, desc] as [string, string]);
    });
    return new Map<string, string>(entries);
  });

  readonly displayedFlags = computed(() => {
    const map = this.flagDescriptions();
    return this.currentFlagsArray().map((flag) => {
      let description = map.get(flag) || '';
      if (!description) {
        const baseFlag = parsePassThroughFlag(flag).name;
        description = map.get(baseFlag) || '';
      }
      return {name: flag, description};
    });
  });

  readonly displayedPresets = computed(() => {
    const activeFlags = this.isListMode()
      ? this.currentFlagsArray()
      : splitPassThroughFlags(this.rawTextFlags());
    const currentSet = new Set(activeFlags);
    return this.filteredPresets().map((p) => {
      const presetFlags = splitPassThroughFlags(p.cmd);
      const isAdded =
        presetFlags.length > 0 && presetFlags.every((f) => currentSet.has(f));
      return {...p, isAdded};
    });
  });

  ngOnInit() {
    this.parseInitialFlags();
    this.loadPresets();
  }

  parseInitialFlags() {
    const flags = this.data.currentFlags
      ? splitPassThroughFlags(this.data.currentFlags)
      : [];
    this.rawTextFlags.set(this.data.currentFlags);
    this.currentFlagsArray.set([...flags]);
    this.initialFlagsArray.set([...flags]);
  }

  updateFlagsFromText(text: string) {
    this.rawTextFlags.set(text);
  }

  loadPresets() {
    this.isLoadingPresets.set(true);
    this.hostService
      .getPopularFlags(this.data.hostName)
      .pipe(take(1))
      .subscribe({
        next: (response) => {
          this.presets.set(response?.flags || []);
          this.isLoadingPresets.set(false);
        },
        error: () => {
          this.isLoadingPresets.set(false);
        },
      });
  }

  toggleMode(isList: boolean) {
    if (this.isListMode() && !isList) {
      // Switching from List to Text: Update rawTextFlags from current array
      this.rawTextFlags.set(this.currentFlagsArray().join(' '));
    } else if (!this.isListMode() && isList) {
      // Switching from Text to List: Parse rawTextFlags into currentFlagsArray
      const flags = this.rawTextFlags()
        ? splitPassThroughFlags(this.rawTextFlags())
        : [];
      this.currentFlagsArray.set(flags);
    }
    this.isListMode.set(isList);
  }

  addFlag() {
    if (!this.hasPermission()) return;
    const val = this.addInput().trim();
    if (val) {
      const newFlags = splitPassThroughFlags(val);
      this.currentFlagsArray.update((flags) => [...flags, ...newFlags]);
      this.addInput.set('');
    }
  }

  removeFlag(index: number) {
    if (!this.hasPermission()) return;
    this.currentFlagsArray.update((flags) =>
      flags.filter((_, i) => i !== index),
    );
  }

  appendPreset(preset: PopularFlag) {
    if (!this.hasPermission()) return;
    const newFlags = splitPassThroughFlags(preset.cmd);
    if (this.isListMode()) {
      this.currentFlagsArray.update((flags) => {
        const currentSet = new Set(flags);
        const flagsToAppend = newFlags.filter((f) => !currentSet.has(f));
        return [...flags, ...flagsToAppend];
      });
    } else {
      this.rawTextFlags.update((text) => {
        const currentFlags = splitPassThroughFlags(text);
        const currentSet = new Set(currentFlags);
        const flagsToAppend = newFlags.filter((f) => !currentSet.has(f));
        if (flagsToAppend.length === 0) return text;
        const trimmed = text.trim();
        return trimmed
          ? `${trimmed} ${flagsToAppend.join(' ')}`
          : flagsToAppend.join(' ');
      });
    }
  }

  clearAll() {
    if (!this.hasPermission()) return;
    this.currentFlagsArray.set([]);
  }

  discardChanges() {
    if (!this.hasPermission()) return;
    this.rawTextFlags.set(this.initialFlagsArray().join(' '));
    this.currentFlagsArray.set([...this.initialFlagsArray()]);
  }

  save() {
    if (!this.hasPermission()) return;
    const finalString = this.isListMode()
      ? this.currentFlagsArray().join(' ').trim()
      : this.rawTextFlags().trim();

    // If in text mode, re-parse to ensure currentFlagsArray is in sync
    if (!this.isListMode()) {
      const flags = finalString ? splitPassThroughFlags(finalString) : [];
      this.currentFlagsArray.set(flags);
    }

    const confirmDialogRef = this.dialog.open(ConfirmDialog, {
      data: {
        title: 'Save Pass-through Flags?',
        contentComponent: SaveFlagsConfirmContent,
        contentComponentInputs: {
          flags: finalString,
        },
        type: 'warning',
        customIcon: 'warning',
        primaryButtonLabel: 'Save Anyway',
        secondaryButtonLabel: 'Cancel',
      },
      panelClass: 'confirm-dialog-panel',
      autoFocus: false,
    });

    confirmDialogRef.afterClosed().subscribe((result) => {
      if (result === 'primary') {
        this.isSaving.set(true);
        this.hostService
          .updatePassThroughFlags(this.data.hostName, finalString)
          .pipe(
            take(1),
            finalize(() => {
              this.isSaving.set(false);
            }),
          )
          .subscribe({
            next: (response: UpdatePassThroughFlagsResponse) => {
              if (response.success) {
                this.dialogRef.close(finalString);
              } else {
                const msg =
                  response.error?.message ||
                  response.error?.code ||
                  'Failed to save flags';
                this.snackBarService.showError(msg);
              }
            },
            error: () => {
              this.snackBarService.showError('Failed to save flags');
            },
          });
      }
    });
  }

  handlePermissionChange(result: WritePermissionResult) {
    this.hasPermission.set(result.hasPermission);
  }

  close() {
    this.dialogRef.close();
  }
}
