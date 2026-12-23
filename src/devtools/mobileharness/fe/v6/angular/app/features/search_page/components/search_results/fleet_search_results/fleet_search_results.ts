/**
 * @fileoverview Fleet search results view rendering the flat virtual-scrolled table, grouped accordion list, selection toolbar, and CSV/TSV export.
 */

import {DecimalPipe, DOCUMENT, NgTemplateOutlet} from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {MatCardModule} from '@angular/material/card';
import {MatCheckboxModule} from '@angular/material/checkbox';
import {MatDialog, MatDialogModule} from '@angular/material/dialog';
import {MatDividerModule} from '@angular/material/divider';
import {MatIconModule} from '@angular/material/icon';
import {MatMenuModule} from '@angular/material/menu';
import {MatProgressBarModule} from '@angular/material/progress-bar';
import {MatProgressSpinnerModule} from '@angular/material/progress-spinner';
import {MatSelectModule} from '@angular/material/select';
import {MatTableModule} from '@angular/material/table';
import {MatTooltipModule} from '@angular/material/tooltip';

import {DimensionList} from '../../../../../core/models/device_config_models';
import {Column} from '../../../../../core/models/search';
import {CONFIG_SERVICE} from '../../../../../core/services/config/config_service';
import {EnvUniverseService} from '../../../../../core/services/env_universe_service';
import {FeatureEnablementService} from '../../../../../core/services/feature_enablement_service';
import {useCopyToClipboard} from '../../../../../shared/composables/copy';
import {KeyDescriptionTooltipDirective} from '../../../../../shared/directives/key_description_tooltip/key_description_tooltip';
import {TooltipIfTruncatedDirective} from '../../../../../shared/directives/tooltip_if_truncated/tooltip_if_truncated';
import {SnackBarService} from '../../../../../shared/services/snackbar_service';
import {BatchReleaseDialogHost} from '../../../../batch_release/batch_release_dialog_host';
import {
  BatchReleaseDialogData,
  BatchReleaseDialogResult,
  extractUniqueHostNames,
  MAX_BATCH_RELEASE_HOSTS,
} from '../../../../batch_release/batch_release_utils';
import {useBulkConfigActions} from '../../../../bulk_config/bulk_config_actions';
import {extractDeviceTarget} from '../../../../bulk_config/utils/bulk_config_utils';
import {DeviceConfigTemplateFlow} from '../../../../device_config_template/device_config_template_flow';
import {
  ColumnSelectorDialogData,
  ColumnSelectorResult,
  MAX_EXPORT_ROWS,
  PAGE_SIZE_OPTIONS,
  ROW_HEIGHT_BY_DENSITY,
  SelectableRowItem,
} from '../../../models';
import {FleetSearchStore} from '../../../services/fleet_search_store';
import {
  buildCsvString,
  buildExportFileName,
  buildTsvString,
  FleetColumnClassPipe,
  getEntityNoun,
  toSelectableRows,
  triggerCsvDownload,
} from '../../../utils';
import {ColumnSelectorComponent} from '../common/column_selector/column_selector';
import {DensityDropdownComponent} from '../common/density_dropdown/density_dropdown';
import {SearchCellComponent} from '../common/search_cell/search_cell';
import {SearchPaginationComponent} from '../common/search_pagination/search_pagination';
import {
  isTableWindowSpacer,
  TableWindowDirective,
  TableWindowSpacer,
} from '../common/table_window/table_window';
import {FleetGroupCardComponent} from '../fleet_group_card/fleet_group_card';

/** Component representing search results for lab fleet (devices/hosts). */
@Component({
  selector: 'app-fleet-search-results',
  standalone: true,
  templateUrl: './fleet_search_results.ng.html',
  styleUrl: './fleet_search_results.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {'[class.ats-env]': 'isAts'},
  imports: [
    DecimalPipe,
    NgTemplateOutlet,
    MatCardModule,
    MatCheckboxModule,
    MatDialogModule,
    MatDividerModule,
    MatIconModule,
    MatMenuModule,
    MatProgressBarModule,
    MatProgressSpinnerModule,
    MatSelectModule,
    MatTableModule,
    MatTooltipModule,
    KeyDescriptionTooltipDirective,
    TooltipIfTruncatedDirective,
    BatchReleaseDialogHost,
    DensityDropdownComponent,
    FleetGroupCardComponent,
    SearchPaginationComponent,
    SearchCellComponent,
    TableWindowDirective,
    FleetColumnClassPipe,
  ],
})
export class FleetSearchResultsComponent {
  readonly store = inject(FleetSearchStore);
  /** Only the standalone ATS build fixes the widths of the common columns. */
  protected readonly isAts = inject(EnvUniverseService).isAts();
  readonly bulkConfig = useBulkConfigActions({
    isOwnFleetDevices: () =>
      this.store.entity() === 'devices' && this.store.fleet() === 'internal',
    isOwnFleetHosts: () =>
      this.store.entity() === 'hosts' && this.store.fleet() === 'internal',
    getSelectedHostNames: () =>
      Array.from(
        this.store.selectedItems().values(),
        (row) => row.id ?? '',
      ).filter(Boolean),
    hasSelection: () => this.store.selectedItems().size > 0,
    getSelectedTargets: () =>
      Array.from(this.store.selectedItems().values(), extractDeviceTarget),
    onUpdated: () => {
      this.store.clearSelection();
      this.store.executeSearch();
    },
  });
  private readonly dialog = inject(MatDialog);
  private readonly deviceConfigTemplateFlow = inject(DeviceConfigTemplateFlow);
  private readonly destroyRef = inject(DestroyRef);
  private readonly doc = inject(DOCUMENT);
  private readonly snackBarService = inject(SnackBarService);
  private readonly copyToClipboard = useCopyToClipboard();
  private readonly configService = inject(CONFIG_SERVICE, {optional: true});
  private readonly featureEnablementService = inject(FeatureEnablementService);

  /** Whether the ATS Device config template toolbar button is available. */
  readonly isDeviceConfigTemplateAvailable = computed<boolean>(
    () =>
      Boolean(this.configService) &&
      this.store.entity() === 'devices' &&
      this.featureEnablementService.isDeviceConfigTemplateEnabled(),
  );

  /** Whether the batch Lab Server release action is shown for selected hosts. */
  readonly isBatchReleaseAvailable = computed<boolean>(
    () =>
      this.store.entity() === 'hosts' &&
      this.store.fleet() === 'internal' &&
      this.featureEnablementService.isBatchReleaseLabServerEnabled(),
  );

  private readonly selectedBatchReleaseHostCount = computed<number>(() =>
    this.isBatchReleaseAvailable()
      ? extractUniqueHostNames(this.store.selectedItems().values()).length
      : 0,
  );

  /** Whether the selected unique host count exceeds the batch release limit. */
  readonly isBatchReleaseOverCap = computed<boolean>(
    () => this.selectedBatchReleaseHostCount() > MAX_BATCH_RELEASE_HOSTS,
  );

  /** Tooltip shown when the selected host count exceeds the batch release limit. */
  readonly batchReleaseOverCapTooltip = `Batch release is limited to ${MAX_BATCH_RELEASE_HOSTS} selected hosts`;

  /** Active dialog data while the deferred batch release dialog is open. */
  protected readonly batchReleaseDialogData =
    signal<BatchReleaseDialogData | null>(null);

  readonly DimensionList = DimensionList;
  readonly utilizationBusyTooltip =
    'In Service (BUSY): Devices with BUSY status and a healthy device type actively running tests.';
  readonly utilizationIdleTooltip =
    'In Service (IDLE): Devices with IDLE status that are not quarantined and have a healthy device type ready to run tests.';
  readonly utilizationOthersTooltip =
    'Others (Out of service): Devices with non-IDLE/BUSY status, quarantined IDLE devices, or IDLE/BUSY devices with missing or abnormal types (FAILED, ABNORMAL, DISCONNECTED, OFFLINE, UNAUTHORIZED, FASTBOOT).';

  /** Whether export is disabled because the number of selected items exceeds MAX_EXPORT_ROWS (5,000). */
  readonly isExportDisabled = computed<boolean>(
    () => this.store.selectedItems().size > MAX_EXPORT_ROWS,
  );

  /** Tooltip text shown on the Export trigger wrapper when the 5,000-item limit is exceeded. */
  readonly exportDisabledTooltip = computed<string>(() => {
    const noun = getEntityNoun(this.store.entity(), true);
    return `Export is limited to ${MAX_EXPORT_ROWS.toLocaleString()} selected ${noun}`;
  });

  /** Dynamic menu item label for the selection toolbar's Download CSV action. */
  readonly selectionExportLabel = computed<string>(() => {
    const count = this.store.selectedItems().size;
    const noun = getEntityNoun(this.store.entity(), count !== 1);
    return `Download CSV (${count.toLocaleString()} selected ${noun})`;
  });

  /** Flat table rows with pre-computed composite tracking keys and selection state. */
  readonly tableRows = computed<SelectableRowItem[]>(() =>
    toSelectableRows(this.store.rows(), this.store.selectedItems()),
  );

  readonly trackByRow = (_: number, item: {key: string}) => item.key;

  /** Rows-per-page choices of the flat table footer (10 … 5000). */
  readonly pageSizeOptions = PAGE_SIZE_OPTIONS;

  /** Initial row-height estimate for the windowed table; the directive measures the real height. */
  readonly rowHeightEstimate = computed<number>(
    () =>
      ROW_HEIGHT_BY_DENSITY[this.store.density()] ??
      ROW_HEIGHT_BY_DENSITY['default'],
  );

  /** Column list of the spacer row definition (a single cell spanning every column). */
  readonly vsSpacerColumns = ['vsSpacer'];

  /** `matRowDef` predicate routing the windowing spacers to the spacer row definition. */
  readonly isSpacerRow = (
    _index: number,
    item: SelectableRowItem | TableWindowSpacer,
  ): boolean => isTableWindowSpacer(item);

  /**
   * Label representing the current fleet partition. Empty when the build has a
   * single fleet (OSS), as labeling the only fleet would be meaningless.
   */
  readonly fleetLabel = computed<string>(() => {
    if (!this.store.isFleetSwitchable) return '';
    return this.store.fleet() === 'internal' ? 'Google Internal' : 'ATS Labs';
  });

  /** Fleet suffix appended to the toolbar counts (e.g. " · Google Internal"), empty when there is no fleet label. */
  readonly fleetLabelSuffix = computed<string>(() => {
    const label = this.fleetLabel();
    return label ? ` · ${label}` : '';
  });

  /** Derived table columns array including the selection checkbox column. */
  readonly columnsToDisplay = computed<string[]>(() => {
    const cols = this.store.displayColumns().map((col: Column) => col.key);
    if (cols.length === 0) return [];
    return ['checkbox', ...cols];
  });

  /** Display mode for the grouped results accordion. */
  readonly groupedViewMode = computed<
    'groups' | 'error' | 'empty_filtered' | 'empty_all' | 'loading'
  >(() => {
    if (this.store.groups().length > 0) return 'groups';
    if (this.store.isLoading()) return 'loading';
    if (this.store.searchError()) return 'error';
    return this.store.hasActiveFilters() ? 'empty_filtered' : 'empty_all';
  });

  /** Display mode for the flat table results view. */
  readonly flatTableViewMode = computed<
    'table' | 'error' | 'empty_filtered' | 'empty_all'
  >(() => {
    if (this.store.rows().length > 0 || this.store.isLoading()) {
      return 'table';
    }
    if (this.store.searchError()) return 'error';
    return this.store.hasActiveFilters() ? 'empty_filtered' : 'empty_all';
  });

  /** Opens the ATS Device config template dialog. */
  openDeviceConfigTemplate(): void {
    if (!this.isDeviceConfigTemplateAvailable()) return;
    this.deviceConfigTemplateFlow.open(() => {
      if (!this.destroyRef.destroyed) this.store.executeSearch();
    });
  }

  /** Opens the batch Lab Server release dialog for the selected 1P hosts. */
  openBatchReleaseDialog(): void {
    if (!this.isBatchReleaseAvailable() || this.batchReleaseDialogData()) {
      return;
    }
    const hostNames = extractUniqueHostNames(
      this.store.selectedItems().values(),
    );
    if (hostNames.length === 0 || hostNames.length > MAX_BATCH_RELEASE_HOSTS) {
      return;
    }

    this.batchReleaseDialogData.set({hostNames});
  }

  /** Clears the deferred batch release dialog host and refreshes on launch. */
  protected onBatchReleaseDialogClosed(
    result?: BatchReleaseDialogResult,
  ): void {
    this.batchReleaseDialogData.set(null);
    if (result?.started) {
      this.store.clearSelection();
      this.store.executeSearch();
    }
  }

  /** Opens the column selector dialog to configure visible table columns. */
  openColumnSelector() {
    const dialogRef = this.dialog.open<
      ColumnSelectorComponent,
      ColumnSelectorDialogData,
      ColumnSelectorResult
    >(ColumnSelectorComponent, {
      panelClass: 'column-selector-dialog-panel',
      data: {
        entity: this.store.entity(),
        fleet: this.store.fleet(),
        columns: this.store.visibleColumnDescriptors(),
        defaultColumns: this.store.searchConfig()?.columns?.defaults ?? [],
        activeFilters: this.store.effectiveFilters(),
      },
    });

    dialogRef
      .afterClosed()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((res?: ColumnSelectorResult) => {
        if (!res) return;
        if (res.isReset) {
          this.store.resetVisibleColumns();
        } else if (res.columns && res.columns.length > 0) {
          this.store.setVisibleColumns(res.columns);
        }
      });
  }

  /**
   * Directly exports the currently selected items (`store.selectedItems()`)
   * using the displayed table columns (`store.displayColumns()`).
   */
  exportSelection(format: 'csv' | 'tsv'): void {
    const selected = this.store.selectedItems();
    const count = selected.size;
    if (count === 0 || count > MAX_EXPORT_ROWS) return;

    const rows = Array.from(selected.values());
    const columns = this.store.displayColumns();
    const entity = this.store.entity();
    const fleet = this.store.fleet();
    const noun = getEntityNoun(entity, count !== 1);
    const colCount = columns.length;
    const colNoun = colCount === 1 ? 'column' : 'columns';

    if (format === 'csv') {
      const csv = buildCsvString(columns, rows);
      const fileName = buildExportFileName(entity, fleet);
      triggerCsvDownload(csv, fileName, this.doc);
      this.snackBarService.showSuccess(
        `Exported ${count.toLocaleString()} ${noun} (${colCount} ${colNoun}) to ${fileName}`,
      );
      return;
    }

    this.copyToClipboard(
      buildTsvString(columns, rows),
      `Copied ${count.toLocaleString()} ${noun} (${colCount} ${colNoun}) to clipboard`,
    );
  }
}
