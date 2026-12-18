/**
 * @fileoverview Dimension editor. Shows the Supported and Required dimension
 * sections and lets the operator add, edit and remove their dimensions.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  linkedSignal,
} from '@angular/core';
import {MatIconModule} from '@angular/material/icon';

import {
  ConfigDimensionKey,
  ConfigurableDimension,
  ConfiguredDimension,
  DimensionList,
} from '../../../../core/models/device_config_models';
import {
  DIMENSION_SECTIONS,
  DimensionFormLabels,
  DimensionFormRow,
  hasSameDimensions,
  toDimensionKeyOptions,
} from './dimension_form_utils';
import {DimensionRowComponent} from './dimension_row';
import {DimensionSectionHeadComponent} from './dimension_section_head';

/** Editor for the Supported and Required dimensions of a device config. */
@Component({
  selector: 'app-dimension-form',
  standalone: true,
  templateUrl: './dimension_form.ng.html',
  styleUrl: './dimension_form.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    DimensionRowComponent,
    DimensionSectionHeadComponent,
    MatIconModule,
  ],
})
export class DimensionFormComponent {
  /** Dimensions that are already saved. */
  readonly dimensions = input<readonly ConfiguredDimension[]>([]);
  /** Wording that depends on what the dimensions belong to. */
  readonly labels = input.required<DimensionFormLabels>();
  /** Recommended keys, which the key picker offers. */
  readonly curatedDimensions = input<readonly ConfigurableDimension[]>([]);
  /** Keys that devices of the controller use, which the key picker offers. */
  readonly candidateKeys = input<readonly ConfigDimensionKey[]>([]);
  /** The keys that the key picker offers. */
  readonly keyOptions = computed(() =>
    toDimensionKeyOptions(this.curatedDimensions(), this.candidateKeys()),
  );
  /** Keys that are detected automatically and cannot be configured. */
  readonly blockedDimensionNames = input<readonly string[]>([]);
  /**
   * The device that the dimensions belong to, if any. Suggested values then
   * tell how many other devices use them.
   */
  readonly targetDeviceId = input<string>();

  /** The edited dimensions; they start as the saved dimensions. */
  private readonly rows = linkedSignal<readonly DimensionFormRow[]>(() =>
    this.dimensions().map(({name, dimensionList, values}, id) => ({
      id,
      name,
      dimensionList,
      values,
      isRemoved: false,
    })),
  );

  /**
   * Keys that a dimension cannot take, each with the reason shown to the
   * user: the automatically detected keys and the keys already in use. A key
   * in use in one list cannot be added to the other list either, although
   * the backend would accept it: a key is edited in one place.
   */
  readonly unavailableKeys = computed(() => {
    const {keyInUse} = this.labels();
    const reasons = new Map<string, string>();
    for (const name of this.blockedDimensionNames()) {
      reasons.set(
        name,
        `${name} is detected automatically by OmniLab and can't be set here.`,
      );
    }
    for (const {name, isRemoved} of this.rows()) {
      if (name) {
        reasons.set(
          name,
          isRemoved
            ? `${name} is marked for removal. Click Undo to restore it.`
            : `${name} is already ${keyInUse}.`,
        );
      }
    }
    return reasons;
  });

  /** The dimension sections with their dimensions. */
  readonly sections = computed(() => {
    const rows = this.rows();
    const {emptySupported, emptyRequired} = this.labels();
    return DIMENSION_SECTIONS.map((section) => ({
      ...section,
      emptyLabel:
        section.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED
          ? emptyRequired
          : emptySupported,
      rows: rows.filter((row) => row.dimensionList === section.dimensionList),
    }));
  });

  /** The edited dimensions that stay in the template. */
  private readonly keptRows = computed(() =>
    this.rows().filter((row) => !row.isRemoved),
  );

  /** The edited dimensions in the form they are saved in. */
  readonly draft = computed<ConfiguredDimension[]>(() =>
    this.keptRows().map(({name, dimensionList, values}) => ({
      name,
      dimensionList,
      values: [...values],
    })),
  );

  /** Whether the edited dimensions differ from the saved dimensions. */
  readonly isDirty = computed(
    () =>
      !hasSameDimensions(
        this.draft().filter((dimension) => dimension.name),
        this.dimensions(),
      ),
  );

  /**
   * Whether the edited dimensions can be saved: they differ from the saved
   * dimensions, each of them has a key and a value, and no typed value is
   * rejected.
   */
  readonly canSave = computed(
    () =>
      this.isDirty() &&
      this.keptRows().every(
        (row) => row.name && row.values.length > 0 && !row.rejectedValue,
      ),
  );

  /**
   * Adds a dimension without a key to the list. A dimension of the list that
   * still has no key is replaced, so that a list has at most one of them.
   */
  addRow(dimensionList: DimensionList): void {
    this.rows.update((rows) => [
      ...rows.filter((row) => row.dimensionList !== dimensionList || row.name),
      {
        id: Math.max(-1, ...rows.map((row) => row.id)) + 1,
        dimensionList,
        name: '',
        values: [],
        isRemoved: false,
      },
    ]);
  }

  setRowName(rowId: number, name: string): void {
    this.updateRow(rowId, {name});
  }

  setRowValues(rowId: number, values: readonly string[]): void {
    this.updateRow(rowId, {values});
  }

  setRowRejectedValue(rowId: number, rejectedValue: string): void {
    this.updateRow(rowId, {rejectedValue});
  }

  /**
   * Removes a dimension. A saved dimension stays visible as removed until the
   * template is saved, so that the removal can be undone.
   */
  removeRow(rowId: number): void {
    const removed = this.rows().find((row) => row.id === rowId);
    const isSaved = this.dimensions().some(
      (dimension) =>
        dimension.name === removed?.name &&
        dimension.dimensionList === removed.dimensionList,
    );
    if (isSaved) {
      this.updateRow(rowId, {isRemoved: true, rejectedValue: ''});
    } else {
      this.rows.update((rows) => rows.filter((row) => row.id !== rowId));
    }
  }

  /**
   * Undoes the removal of a saved dimension. A dimension that had no values
   * left gets its saved values back.
   */
  restoreRow(rowId: number): void {
    const restored = this.rows().find((row) => row.id === rowId);
    const savedValues =
      this.dimensions().find(
        (dimension) =>
          dimension.name === restored?.name &&
          dimension.dimensionList === restored.dimensionList,
      )?.values ?? [];
    this.updateRow(rowId, {
      isRemoved: false,
      values: restored?.values.length ? restored.values : savedValues,
    });
  }

  private updateRow(rowId: number, change: Partial<DimensionFormRow>): void {
    this.rows.update((rows) =>
      rows.map((row) => (row.id === rowId ? {...row, ...change} : row)),
    );
  }
}
