import {CommonModule} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  EventEmitter,
  Input,
  OnInit,
  Output,
} from '@angular/core';
import {FormsModule, ReactiveFormsModule} from '@angular/forms';
import {MatAutocompleteModule} from '@angular/material/autocomplete';
import {MatButtonModule} from '@angular/material/button';
import {MatChipsModule} from '@angular/material/chips';
import {MatIconModule} from '@angular/material/icon';
import {MatInputModule} from '@angular/material/input';

/**
 * The component for adding users and groups.
 *
 * It is used in the common config page to add users and groups.
 */
@Component({
  selector: 'app-entry-chip',
  standalone: true,
  templateUrl: './entry_chip.ng.html',
  styleUrl: './entry_chip.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    CommonModule,
    FormsModule,
    ReactiveFormsModule,
    MatAutocompleteModule,
    MatChipsModule,
    MatIconModule,
    MatInputModule,
    MatButtonModule,
  ],
})
export class EntryChip implements OnInit {
  @Input() editable = true;
  @Input() emptyLabel = 'None added.';
  @Input() placeholder = 'Add user or group...';
  @Input() entries: string[] = [];
  @Output() readonly entriesChange = new EventEmitter<string[]>();

  entry = '';

  ngOnInit() {}

  remove(index: number): void {
    if (index > -1 && index < this.entries.length) {
      this.entries = this.entries.filter((_, i) => i !== index);
      this.entriesChange.emit(this.entries);
    }
  }

  add(): void {
    const rawEntry = this.entry;
    if (rawEntry) {
      const updated = [...this.entries];
      let changed = false;
      const newEntries = rawEntry.split(',');
      for (let entry of newEntries) {
        entry = entry.trim();
        if (entry && !updated.includes(entry)) {
          updated.push(entry);
          changed = true;
        }
      }
      if (changed) {
        this.entries = updated;
        this.entriesChange.emit(this.entries);
      }
    }

    this.entry = '';
  }
}
