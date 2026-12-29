/**
 * @fileoverview Overview table for a host's default or shared device
 * configuration, with optional per-setting drift counts against existing
 * devices on the host.
 */

import {
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  input,
  linkedSignal,
  output,
  viewChildren,
} from '@angular/core';
import {MatButtonModule} from '@angular/material/button';
import {MatIconModule} from '@angular/material/icon';

import {
  ConfiguredDimension,
  DimensionList,
} from '../../../../core/models/device_config_models';
import {formatCount} from '../config_format_utils';
import {REBOOT_LIMITS, RebootLimitKind} from '../limit_field/limit_field';
import {getRealPrincipals} from '../principal_input/principal_input_utils';

const FIRST_VALUES = 4;
const NOWRAP_MAX_LENGTH = 28;
const LABEL_TITLE_THRESHOLD = 20;
const VALUE_TITLE_THRESHOLD = 90;
const VALUE_TITLE_MAX_LENGTH = 2400;

/** One row in {@link ConfigDefaultConfigTableComponent}. */
export interface DefaultConfigItem {
  readonly key: string;
  readonly label: string;
  readonly hint?: string;
  readonly values: readonly string[];
  readonly none?: string;
  /** Noun phrase completing "Show N more ..." and "their current ...". */
  readonly now: string;
  readonly required?: boolean;
  readonly dimension?: boolean;
  readonly invalid?: boolean;
  readonly changed?: boolean;
}

/** Drift comparison state for existing devices on the host. */
export type DefaultConfigDriftState =
  | {readonly state: 'loading'}
  | {readonly state: 'failed'}
  | {
      readonly state: 'ready';
      readonly deviceCount: number;
      readonly differing: ReadonlyMap<string, number>;
    };

/** Source fields accepted by {@link buildDefaultConfigItems}. */
export interface DefaultConfigInput {
  readonly owners?: readonly string[];
  readonly executors?: readonly string[];
  readonly wifi?: {
    readonly ssid?: string;
    readonly scanSsid?: boolean;
  } | null;
  readonly dimensions?: readonly ConfiguredDimension[];
  readonly maxConsecutiveFail?: number | null;
  readonly maxConsecutiveTest?: number | null;
}

/**
 * Builds the ordered overview items for a host's default or shared device
 * configuration: owners, executors, Wi-Fi, supported then required dimensions
 * (or one empty Dimensions row), and both reboot limits.
 */
export function buildDefaultConfigItems(
  config: DefaultConfigInput,
): DefaultConfigItem[] {
  const dims = (config.dimensions ?? []).filter(
    (dim) => dim.name && dim.values.length > 0,
  );
  const supported = dims.filter(
    (dim) => dim.dimensionList !== DimensionList.DIMENSION_LIST_REQUIRED,
  );
  const required = dims.filter(
    (dim) => dim.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED,
  );
  const ssid = config.wifi?.ssid?.trim() ?? '';
  const wifiValues = ssid
    ? [`${ssid}${config.wifi?.scanSsid ? ' (hidden)' : ''}`]
    : [];

  const dimensionItems: DefaultConfigItem[] =
    dims.length > 0
      ? [
          ...supported.map((dim) => toDimensionItem(dim, false)),
          ...required.map((dim) => toDimensionItem(dim, true)),
        ]
      : [
          {
            key: 'dimensions',
            label: 'Dimensions',
            values: [],
            none: 'None',
            now: 'dimensions',
          },
        ];

  return [
    {
      key: 'owners',
      label: 'Owners',
      hint: 'Same as host admins',
      values: getRealPrincipals(config.owners ?? []),
      none: 'None',
      now: 'owners',
    },
    {
      key: 'executors',
      label: 'Executors',
      values: getRealPrincipals(config.executors ?? []),
      none: 'None',
      now: 'executors',
    },
    {
      key: 'wifi',
      label: 'Wi-Fi',
      values: wifiValues,
      none: 'Not set',
      now: 'Wi-Fi',
    },
    ...dimensionItems,
    toLimitItem('fails', config.maxConsecutiveFail),
    toLimitItem('tests', config.maxConsecutiveTest),
  ];
}

/** Returns whether two value lists hold the same case-sensitive set. */
export function hasSameConfigValues(
  a: readonly string[],
  b: readonly string[],
): boolean {
  const setA = new Set(a);
  const setB = new Set(b);
  return setA.size === setB.size && a.every((value) => setB.has(value));
}

interface ValuePart {
  readonly text: string;
  readonly nowrap: boolean;
}

type StateCellView =
  | {readonly kind: 'empty'}
  | {readonly kind: 'quiet'; readonly text: string}
  | {readonly kind: 'button'; readonly text: string; readonly ariaLabel: string};

interface RowView {
  readonly item: DefaultConfigItem;
  readonly labelTitle: string | null;
  readonly parts: readonly ValuePart[];
  readonly expanded: boolean;
  readonly valueTitle: string | null;
  readonly moreLabel: string;
  readonly moreAriaLabel: string;
  readonly state: StateCellView;
}

/**
 * Renders a host's default or shared device configuration under a sticky 40px
 * header, truncating lists past five values to four plus a 32px `+N more`
 * button, and stacking values below 600px via a container query.
 */
@Component({
  selector: 'app-config-default-config-table',
  templateUrl: './default_config_table.ng.html',
  styleUrl: './default_config_table.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule],
})
export class ConfigDefaultConfigTableComponent {
  /** Ordered configuration items to display. */
  readonly items = input.required<readonly DefaultConfigItem[]>();
  /** Header text for the value column. */
  readonly valueTitle = input('Default value');
  /** Whether to show the "Devices on this host" drift column. */
  readonly compare = input(true);
  /** Drift state across existing devices on the host. */
  readonly drift = input<DefaultConfigDriftState>({state: 'loading'});
  /** Emits when the user clicks a differing-devices button for an item. */
  readonly openItem = output<DefaultConfigItem>();

  private readonly stateButtons = viewChildren('stateButton', {
    read: ElementRef,
  });

  private readonly expandedKeys = linkedSignal<
    readonly DefaultConfigItem[],
    ReadonlySet<string>
  >({
    source: this.items,
    computation: () => new Set<string>(),
  });

  protected readonly rowViews = computed<readonly RowView[]>(() => {
    const expandedSet = this.expandedKeys();
    const drift = this.drift();
    const compare = this.compare();
    return this.items().map((item) => {
      const isShort = item.values.length > FIRST_VALUES + 1;
      const expanded = isShort && expandedSet.has(item.key);
      const shown =
        isShort && !expanded
          ? item.values.slice(0, FIRST_VALUES)
          : item.values;
      const all = item.values.join(', ');
      const rest = isShort && !expanded ? item.values.length - FIRST_VALUES : 0;
      const restText = rest > 0 ? formatCount(rest) : '';
      return {
        item,
        labelTitle:
          item.label.length > LABEL_TITLE_THRESHOLD ? item.label : null,
        parts: shown.map((value, index) => ({
          text: index < shown.length - 1 ? `${value},` : value,
          nowrap: value.length <= NOWRAP_MAX_LENGTH,
        })),
        expanded,
        valueTitle:
          !expanded && all.length > VALUE_TITLE_THRESHOLD
            ? all.slice(0, VALUE_TITLE_MAX_LENGTH)
            : null,
        moreLabel: rest > 0 ? `+${restText} more` : '',
        moreAriaLabel: rest > 0 ? `Show ${restText} more ${item.now}` : '',
        state: compare ? buildStateCell(item, drift) : {kind: 'empty'},
      };
    });
  });

  /**
   * Focuses the differing-devices button for `key` if rendered, returning
   * whether focus was moved.
   */
  focusItem(key: string): boolean {
    for (const ref of this.stateButtons()) {
      const el: unknown = ref.nativeElement;
      if (el instanceof HTMLButtonElement && el.dataset['itemKey'] === key) {
        el.focus({preventScroll: true});
        return true;
      }
    }
    return false;
  }

  protected expand(key: string): void {
    this.expandedKeys.update((current) => {
      const next = new Set(current);
      next.add(key);
      return next;
    });
  }
}

function toDimensionItem(
  dim: ConfiguredDimension,
  required: boolean,
): DefaultConfigItem {
  return {
    key: `${required ? 'required' : 'supported'}:${dim.name}`,
    label: dim.name,
    hint: required ? 'Required dimension' : 'Supported dimension',
    required,
    dimension: true,
    values: [...dim.values],
    none: 'None',
    now: `${dim.name} values`,
  };
}

function toLimitItem(
  kind: RebootLimitKind,
  value: number | null | undefined,
): DefaultConfigItem {
  const spec = kind === 'fails' ? REBOOT_LIMITS.fails : REBOOT_LIMITS.tests;
  const isValid =
    typeof value === 'number' && Number.isInteger(value) && value >= 0;
  return {
    key: kind,
    label: spec.label,
    hint: spec.name,
    now: 'limit',
    values: isValid ? [formatCount(value)] : [],
    ...(isValid ? {} : {none: 'Not a valid number', invalid: true}),
  };
}

function buildStateCell(
  item: DefaultConfigItem,
  drift: DefaultConfigDriftState,
): StateCellView {
  if (item.changed) return {kind: 'quiet', text: 'Not saved yet'};
  if (item.values.length === 0 || drift.state === 'failed') {
    return {kind: 'empty'};
  }
  if (drift.state === 'loading') {
    return {kind: 'quiet', text: 'Comparing\u2026'};
  }
  const total = drift.deviceCount;
  if (total === 0) return {kind: 'quiet', text: 'No devices'};
  const differing = drift.differing.get(item.key) ?? 0;
  if (differing === 0) {
    return {
      kind: 'quiet',
      text:
        total === 1
          ? 'The device matches'
          : `All ${formatCount(total)} devices match`,
    };
  }
  const text =
    total === 1
      ? 'The device differs'
      : `${formatCount(differing)} of ${formatCount(total)} devices ` +
        `${differing === 1 ? 'differs' : 'differ'}`;
  return {kind: 'button', text, ariaLabel: `${item.label}: ${text}`};
}
