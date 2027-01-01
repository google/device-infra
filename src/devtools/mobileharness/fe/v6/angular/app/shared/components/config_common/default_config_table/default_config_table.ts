/**
 * @fileoverview Overview table for a host's default or shared device
 * configuration, with optional per-setting drift counts against existing
 * devices on the host.
 */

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

import {
  ConfiguredDimension,
  DimensionList,
  WifiConfig,
} from '../../../../core/models/device_config_models';
import {formatCount} from '../config_format_utils';
import {
  MAX_REBOOT_LIMIT,
  REBOOT_LIMITS,
  RebootLimitKind,
} from '../limit_field/limit_field';
import {getRealPrincipals} from '../principal_input/principal_input_utils';

const FIRST_VALUES = 4;
const LABEL_TITLE_THRESHOLD = 20;
const VALUE_CUT_THRESHOLD = 80;
const VALUE_CUT_LENGTH = 60;
const VALUE_TITLE_MAX_LENGTH = 2400;

/** One row in {@link ConfigDefaultConfigTableComponent}. */
export interface DefaultConfigItem {
  readonly key: string;
  readonly label: string;
  readonly hint?: string;
  readonly values: readonly string[];
  readonly none?: string;
  /**
   * Noun phrase completing "Show N more ...", "Show all ...", and "their
   * current ...".
   */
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
    readonly type?: WifiConfig['type'];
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
  const ssid =
    config.wifi?.type === 'none' ? '' : (config.wifi?.ssid?.trim() ?? '');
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

type StateCellView =
  | {readonly kind: 'empty'}
  | {readonly kind: 'quiet'; readonly text: string}
  | {readonly kind: 'button'; readonly text: string; readonly ariaLabel: string};

interface RowView {
  readonly item: DefaultConfigItem;
  readonly labelTitle: string | null;
  readonly parts: readonly string[];
  readonly valueTitle: string | null;
  readonly moreLabel: string;
  readonly moreAriaLabel: string;
  readonly state: StateCellView;
}

/**
 * Renders a host's default or shared device configuration under a sticky 40px
 * header, collapsing lists past five values to four and values past 80
 * characters to 60 with an ellipsis behind a 32px `+N more` or `Show all`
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

  private readonly injector = inject(Injector);

  private readonly stateButtons = viewChildren('stateButton', {
    read: ElementRef,
  });
  private readonly valueTexts =
    viewChildren<ElementRef<HTMLElement>>('valueText');

  private readonly expandedKeys = linkedSignal<
    readonly DefaultConfigItem[],
    ReadonlySet<string>
  >({
    source: this.items,
    computation: (items, previous) => {
      if (!previous || previous.value.size === 0) {
        return new Set<string>();
      }
      const prevByKey = new Map(
        previous.source.map((item) => [item.key, item]),
      );
      const next = new Set<string>();
      for (const item of items) {
        if (!previous.value.has(item.key) || !isCollapsible(item.values)) {
          continue;
        }
        const prev = prevByKey.get(item.key);
        if (
          prev !== undefined &&
          prev.values.length === item.values.length &&
          prev.values.every((value, i) => value === item.values[i])
        ) {
          next.add(item.key);
        }
      }
      return next;
    },
  });

  protected readonly rowViews = computed<readonly RowView[]>(() => {
    const expandedSet = this.expandedKeys();
    const drift = this.drift();
    const compare = this.compare();
    return this.items().map((item) => {
      const isShort = item.values.length > FIRST_VALUES + 1;
      const hasCut = item.values.some(
        (value) => value.length > VALUE_CUT_THRESHOLD,
      );
      const expanded = (isShort || hasCut) && expandedSet.has(item.key);
      const shown =
        isShort && !expanded
          ? item.values.slice(0, FIRST_VALUES)
          : item.values;
      const all = item.values.join(', ');
      const rest = isShort && !expanded ? item.values.length - FIRST_VALUES : 0;
      const restText = rest > 0 ? formatCount(rest) : '';
      const showAll = rest === 0 && !expanded && hasCut;
      return {
        item,
        labelTitle:
          item.label.length > LABEL_TITLE_THRESHOLD ? item.label : null,
        parts: shown.map((value, index) => {
          const text =
            !expanded && value.length > VALUE_CUT_THRESHOLD
              ? `${value.slice(0, VALUE_CUT_LENGTH)}\u2026`
              : value;
          return index < shown.length - 1 ? `${text},` : text;
        }),
        valueTitle:
          !expanded && (isShort || hasCut)
            ? all.slice(0, VALUE_TITLE_MAX_LENGTH)
            : null,
        moreLabel: rest > 0 ? `+${restText} more` : showAll ? 'Show all' : '',
        moreAriaLabel:
          rest > 0
            ? `Show ${restText} more ${item.now}`
            : showAll
              ? `Show all ${item.now}`
              : '',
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
    afterNextRender(
      () => {
        for (const ref of this.valueTexts()) {
          const el = ref.nativeElement;
          if (el.dataset['itemKey'] === key) {
            el.focus({preventScroll: true});
            return;
          }
        }
      },
      {injector: this.injector},
    );
  }
}

function isCollapsible(values: readonly string[]): boolean {
  return (
    values.length > FIRST_VALUES + 1 ||
    values.some((value) => value.length > VALUE_CUT_THRESHOLD)
  );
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
  const resolved = value === undefined ? spec.defaultValue : value;
  const isValid =
    typeof resolved === 'number' &&
    Number.isInteger(resolved) &&
    resolved >= 0 &&
    resolved <= MAX_REBOOT_LIMIT;
  return {
    key: kind,
    label: spec.label,
    hint: spec.name,
    now: 'limit',
    values: isValid ? [formatCount(resolved)] : [],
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
