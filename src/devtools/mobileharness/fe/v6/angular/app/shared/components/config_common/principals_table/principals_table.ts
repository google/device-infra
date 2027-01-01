/**
 * @fileoverview Current-principals table for 1P batch access wizards (owners,
 * executors, and host admins), showing one row per principal with a toggleable
 * Use slot, Use all in Remove mode, and fixed-height scrolling with a filter
 * above eight rows.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  input,
  linkedSignal,
  model,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

import {PrincipalUsage} from '../../../../core/models/device_config_models';
import {formatCount, formatCountedNoun} from '../config_format_utils';
import {ConfigFilterFieldComponent} from '../filter_field/filter_field';
import {
  dedupePrincipals,
  getRealPrincipals,
  isPlaceholderPrincipal,
  PLACEHOLDER_OWNER,
} from '../principal_input/principal_input_utils';

const SCROLL_THRESHOLD = 8;

/** Batch access edit mode controlling which rows can be selected. */
export type PrincipalsTableMode = 'add' | 'remove' | 'replace';

interface PrincipalRow {
  readonly key: string;
  readonly name?: string;
  readonly label: string;
  readonly count: number;
  readonly interactive: boolean;
  readonly onlyRemove: boolean;
  readonly tip: string | null;
}

interface PrincipalRowView extends PrincipalRow {
  readonly countText: string;
  readonly used: boolean;
  readonly inert: boolean;
  readonly isUnset: boolean;
  readonly hidden: boolean;
}

/**
 * Lists the principals currently assigned across the selected devices or hosts,
 * placing empty and Unclaimed rows first. Above eight rows, the table locks to
 * 396px with a sticky header, a stable scrollbar gutter, a filter input, and a
 * polite live count.
 */
@Component({
  selector: 'app-config-principals-table',
  templateUrl: './principals_table.ng.html',
  styleUrl: './principals_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ConfigFilterFieldComponent, MatButtonModule, MatIconModule],
})
export class ConfigPrincipalsTableComponent {
  /** Per-principal usage counts across the editable targets. */
  readonly usages = input.required<readonly PrincipalUsage[]>();
  /** Total number of editable targets. */
  readonly totalCount = input.required<number>();
  /** Number of targets with no principals assigned. */
  readonly emptyCount = input(0);
  /** Number of targets holding only the default owner placeholder. */
  readonly unclaimedCount = input(0);
  /** Active batch edit mode. */
  readonly mode = input<PrincipalsTableMode>('add');
  /** Currently picked principal names, synced with the principal input. */
  readonly selectedValues = model<readonly string[]>([]);
  /** Singular noun for the principal column (for example, "owner"). */
  readonly singular = input('owner');
  /** Plural noun for copy and the filter label (for example, "owners"). */
  readonly plural = input('owners');
  /** Label of the non-interactive row for targets with no principals. */
  readonly emptyLabel = input('No owners');
  /** Target entity kind. */
  readonly noun = input<'device' | 'host'>('device');
  /** Whether to show the Unclaimed placeholder row (false for executors). */
  readonly showUnclaimed = input(true);
  /** Whether other selected targets are blocked from being updated. */
  readonly hasBlocked = input(false);

  protected readonly filterValue = linkedSignal<
    readonly PrincipalUsage[],
    string
  >({
    source: this.usages,
    computation: () => '',
  });

  private readonly filterQuery = computed(() =>
    this.filterValue().trim().toLowerCase(),
  );

  private readonly realUsages = computed(() =>
    this.usages().filter((usage) => !isPlaceholderPrincipal(usage.principal)),
  );

  private readonly rows = computed<readonly PrincipalRow[]>(() => {
    const result: PrincipalRow[] = [];
    const empty = this.emptyCount();
    if (empty > 0) {
      result.push({
        key: 'empty',
        label: this.emptyLabel(),
        count: empty,
        interactive: false,
        onlyRemove: false,
        tip: null,
      });
    }
    if (this.showUnclaimed()) {
      const unclaimed =
        this.unclaimedCount() ||
        (this.usages().find((usage) => usage.principal === PLACEHOLDER_OWNER)
          ?.targetCount ??
          0);
      if (unclaimed > 0) {
        result.push({
          key: `placeholder:${PLACEHOLDER_OWNER}`,
          name: PLACEHOLDER_OWNER,
          label: 'Unclaimed',
          count: unclaimed,
          interactive: true,
          onlyRemove: true,
          tip: PLACEHOLDER_OWNER,
        });
      }
    }
    for (const usage of this.realUsages()) {
      result.push({
        key: `principal:${usage.principal}`,
        name: usage.principal,
        label: usage.principal,
        count: usage.targetCount,
        interactive: true,
        onlyRemove: false,
        tip: null,
      });
    }
    return result;
  });

  protected readonly isEmptyOnly = computed(() => {
    const rows = this.rows();
    return rows.length === 0 || (rows.length === 1 && !rows[0].interactive);
  });

  protected readonly emptyIntro = computed(() => {
    if (this.emptyCount() <= 0) return '';
    if (this.totalCount() === 1) {
      return this.hasBlocked()
        ? `The ${this.noun()} that can be updated has no ${this.plural()}.`
        : `The selected ${this.noun()} has no ${this.plural()}.`;
    }
    const targets = formatCountedNoun(this.totalCount(), this.noun());
    return `None of the ${targets} has ${this.plural()}.`;
  });

  protected readonly isLong = computed(
    () => this.rows().length > SCROLL_THRESHOLD,
  );

  protected readonly headerTitle = computed(() => {
    const singular = this.singular();
    return singular ? singular.charAt(0).toUpperCase() + singular.slice(1) : '';
  });

  protected readonly countHeader = computed(() =>
    this.noun() === 'host' ? 'Hosts' : 'Devices',
  );

  protected readonly filterLabel = computed(() => `Filter ${this.plural()}`);

  protected readonly rowViews = computed<readonly PrincipalRowView[]>(() => {
    const total = this.totalCount();
    const totalText = formatCount(total);
    const mode = this.mode();
    const selected = new Set(
      this.selectedValues().map((name) => name.toLowerCase()),
    );
    const query = this.isLong() ? this.filterQuery() : '';

    return this.rows().map((row) => {
      const used =
        row.interactive && row.name !== undefined
          ? selected.has(row.name.toLowerCase())
          : false;
      const canUse =
        (!row.onlyRemove || mode === 'remove') &&
        !(mode === 'add' && row.count === total);
      const inert = row.interactive && !used && !canUse;
      const matches =
        !query ||
        row.label.toLowerCase().includes(query) ||
        (row.name?.toLowerCase().includes(query) ?? false);
      return {
        ...row,
        countText: `${formatCount(row.count)} of ${totalText}`,
        used,
        inert,
        isUnset: !row.interactive || inert,
        hidden: !matches,
      };
    });
  });

  private readonly shownRealNames = computed<readonly string[]>(() =>
    this.rowViews().flatMap((row) =>
      !row.hidden &&
      row.interactive &&
      !row.onlyRemove &&
      row.name !== undefined
        ? [row.name]
        : [],
    ),
  );

  protected readonly showUseAll = computed(
    () => this.mode() === 'remove' && this.shownRealNames().length > 1,
  );

  protected readonly useAllAriaLabel = computed(() =>
    this.isLong() && this.filterQuery()
      ? `Use all shown ${this.plural()}`
      : null,
  );

  protected readonly shownCount = computed(
    () => this.rowViews().filter((row) => !row.hidden).length,
  );

  protected readonly noteText = computed(() => {
    if (this.filterQuery()) {
      return formatCountedNoun(this.shownCount(), 'match', 'matches');
    }
    return formatCountedNoun(
      this.realUsages().length,
      this.singular(),
      this.plural(),
    );
  });

  protected onUseAll(): void {
    if (!this.showUseAll()) return;
    this.selectedValues.set(
      dedupePrincipals([...this.selectedValues(), ...this.shownRealNames()]),
    );
  }

  protected onRowClick(row: PrincipalRowView): void {
    const name = row.name;
    if (!row.interactive || name === undefined) return;
    const current = this.selectedValues();
    if (row.used) {
      const target = name.toLowerCase();
      this.selectedValues.set(
        current.filter((item) => item.toLowerCase() !== target),
      );
      return;
    }
    if (row.inert) return;
    const base =
      this.mode() === 'remove' || isPlaceholderPrincipal(name)
        ? current
        : getRealPrincipals(current);
    this.selectedValues.set([...base, name]);
  }
}
