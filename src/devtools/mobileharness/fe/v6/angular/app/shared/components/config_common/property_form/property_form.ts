/**
 * @fileoverview Editable and read-only key/value list for 1P host properties,
 * with reserved-key and duplicate-pair validation in fixed-height message slots.
 */

import {_IdGenerator} from '@angular/cdk/a11y';
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  inject,
  Injector,
  input,
  linkedSignal,
  output,
  viewChildren,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

import {HostProperty} from '../../../../core/models/host_config_models';

/** Host property keys controlled by the console or Config Pusher. */
export const HOST_CONTROL_PROPERTIES = [
  'device_config_mode',
  'host_config_mode',
  'config_pusher_mode',
] as const;

/** Host property keys detected automatically by the lab server. */
export const HOST_DETECTED_PROPERTIES = [
  'host_ip',
  'host_name',
  'host_os',
  'host_os_version',
  'host_version',
  'lab_location',
  'lab_supports_container',
] as const;

const CONTROL_SET = new Set<string>(HOST_CONTROL_PROPERTIES);
const DETECTED_SET = new Set<string>(HOST_DETECTED_PROPERTIES);

/**
 * Returns a validation error when `name` is a detected, control, or
 * caller-blocked host property key, or an empty string when editable.
 */
export function getHostPropertyKeyProblem(
  name: string,
  extraBlockedKeys: readonly string[] = [],
): string {
  const key = name.trim().toLowerCase();
  if (!key) return '';
  if (DETECTED_SET.has(key)) {
    return `${key} is detected automatically and can\u2019t be set here.`;
  }
  if (key === 'device_config_mode') {
    return (
      'device_config_mode decides how devices are configured. ' +
      'It can\u2019t be set here.'
    );
  }
  if (CONTROL_SET.has(key)) {
    return `${key} is set by Config Pusher. It can\u2019t be set here.`;
  }
  if (extraBlockedKeys.some((item) => item.trim().toLowerCase() === key)) {
    return `${key} can\u2019t be set here.`;
  }
  return '';
}

interface PropertyRow {
  readonly id: number;
  readonly key: string;
  readonly value: string;
  readonly keyTouched: boolean;
  readonly valueTouched: boolean;
}

interface RowProblem {
  readonly field: 'key' | 'value';
  readonly immediate: boolean;
  readonly text: string;
}

interface PropertyRowView extends PropertyRow {
  readonly problem: RowProblem | null;
  readonly message: string;
  readonly messageId: string;
  readonly keyInvalid: boolean;
  readonly valueInvalid: boolean;
}

/**
 * Renders host properties as a read-only definition list or as editable 40px
 * Key/Value rows with a fixed 20px error slot per row and an Add property
 * button.
 */
@Component({
  selector: 'app-config-property-form',
  templateUrl: './property_form.ng.html',
  styleUrl: './property_form.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule],
})
export class ConfigPropertyFormComponent {
  /**
   * Saved host properties that seed the form and define `isDirty`. Callers in
   * editable mode must strip {@link HOST_CONTROL_PROPERTIES},
   * {@link HOST_DETECTED_PROPERTIES}, and {@link blockedKeys} before passing
   * them here, and preserve (or re-attach) any saved entries that must stay
   * stored on save.
   */
  readonly properties = input<readonly HostProperty[]>([]);
  /** Additional reserved keys rejected by the backend. */
  readonly blockedKeys = input<readonly string[]>([]);
  /** Whether to render a read-only definition list instead of inputs. */
  readonly readOnly = input(false);
  /** Emits the trimmed draft list whenever the user edits, adds, or removes. */
  readonly draftChange = output<HostProperty[]>();

  private readonly injector = inject(Injector);
  private readonly idPrefix = inject(_IdGenerator).getId(
    'config-property-form-',
  );
  private readonly keyInputs =
    viewChildren<ElementRef<HTMLInputElement>>('keyInput');
  private readonly valueInputs =
    viewChildren<ElementRef<HTMLInputElement>>('valueInput');
  private nextRowId = 0;

  private readonly rows = linkedSignal<
    readonly HostProperty[],
    readonly PropertyRow[]
  >({
    source: this.properties,
    computation: (saved) => this.toRows(saved),
  });

  protected readonly rowViews = computed<readonly PropertyRowView[]>(() => {
    const rows = this.rows();
    const blocked = this.blockedKeys();
    return rows.map((row) => {
      const problem = findRowProblem(row, rows, blocked);
      const fieldTouched =
        problem?.field === 'value' ? row.valueTouched : row.keyTouched;
      const shown = problem !== null && (problem.immediate || fieldTouched);
      return {
        ...row,
        problem,
        message: shown ? problem.text : '',
        messageId: `${this.idPrefix}-${row.id}`,
        keyInvalid: shown && problem.field === 'key',
        valueInvalid: shown && problem.field === 'value',
      };
    });
  });

  /** Current rows with trimmed keys and values. */
  readonly draft = computed<HostProperty[]>(() =>
    this.rows().map((row) => ({
      key: row.key.trim(),
      value: row.value.trim(),
    })),
  );

  /** Whether the trimmed draft differs from `properties`. */
  readonly isDirty = computed(
    () => serialize(this.rows()) !== serialize(this.properties()),
  );

  /** Number of rows with a validation problem (including untouched rows). */
  readonly problemCount = computed(
    () => this.rowViews().filter((row) => row.problem !== null).length,
  );

  /** Marks the first invalid row touched and focuses its offending input. */
  focusFirstProblem(): void {
    const views = this.rowViews();
    const index = views.findIndex((row) => row.problem !== null);
    if (index < 0) return;
    const target = views[index];
    const field = target.problem?.field ?? 'key';
    const isTouched =
      field === 'value' ? target.valueTouched : target.keyTouched;
    if (!isTouched) {
      this.markTouched(target.id, field);
    }
    afterNextRender(
      () => {
        const list = field === 'value' ? this.valueInputs() : this.keyInputs();
        list[index]?.nativeElement.focus();
      },
      {injector: this.injector},
    );
  }

  /** Restores the rows to the saved `properties` input. */
  reset(): void {
    this.fill(this.properties());
  }

  /** Replaces the rows with `properties` without changing the saved baseline. */
  fill(properties: readonly HostProperty[]): void {
    this.rows.set(this.toRows(properties));
    this.draftChange.emit(this.draft());
  }

  protected addRow(): void {
    const id = this.nextRowId++;
    this.rows.update((current) => [
      ...current,
      {id, key: '', value: '', keyTouched: false, valueTouched: false},
    ]);
    this.draftChange.emit(this.draft());
    afterNextRender(
      () => {
        const inputs = this.keyInputs();
        inputs[inputs.length - 1]?.nativeElement.focus();
      },
      {injector: this.injector},
    );
  }

  protected updateRow(id: number, field: 'key' | 'value', next: string): void {
    this.rows.update((current) =>
      current.map((row) => {
        if (row.id !== id) return row;
        return field === 'key' ? {...row, key: next} : {...row, value: next};
      }),
    );
    this.draftChange.emit(this.draft());
  }

  protected markTouched(id: number, field: 'key' | 'value'): void {
    this.rows.update((current) =>
      current.map((row) => {
        if (row.id !== id) return row;
        if (field === 'key') {
          return row.keyTouched ? row : {...row, keyTouched: true};
        }
        return row.valueTouched ? row : {...row, valueTouched: true};
      }),
    );
  }

  protected removeRow(id: number): void {
    this.rows.update((current) => current.filter((row) => row.id !== id));
    this.draftChange.emit(this.draft());
  }

  private toRows(list: readonly HostProperty[]): PropertyRow[] {
    return list.map((item) => ({
      id: this.nextRowId++,
      key: item.key,
      value: item.value,
      keyTouched: true,
      valueTouched: true,
    }));
  }
}

function findRowProblem(
  row: PropertyRow,
  all: readonly PropertyRow[],
  blockedKeys: readonly string[],
): RowProblem | null {
  const key = row.key.trim();
  const value = row.value.trim();
  const reserved = getHostPropertyKeyProblem(key, blockedKeys);
  if (reserved) return {field: 'key', immediate: true, text: reserved};
  if (!key && !value) {
    return {
      field: 'key',
      immediate: false,
      text: 'Enter a key and a value, or remove the row.',
    };
  }
  if (!key) return {field: 'key', immediate: false, text: 'Enter a key.'};
  if (!value) return {field: 'value', immediate: false, text: 'Enter a value.'};
  const first = all.find(
    (other) => other.key.trim() === key && other.value.trim() === value,
  );
  if (first && first.id !== row.id) {
    return {field: 'key', immediate: true, text: 'Already listed.'};
  }
  return null;
}

function serialize(
  list: ReadonlyArray<{readonly key: string; readonly value: string}>,
): string {
  return JSON.stringify(
    list.map((item) => [item.key.trim(), item.value.trim()]),
  );
}
