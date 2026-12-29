/**
 * @fileoverview Pure helpers for 1P host default device config overview
 * diffing, drift mapping, post-save offers, Apply defaults to devices, and
 * Switch to per-device config.
 */

import {
  BatchConfigChangeGroup,
  ConfigBlockedGroup,
  DeviceWifi,
  DimensionList,
} from '../../../../../core/models/device_config_models';
import {
  GetHostDefaultDeviceConfigDriftResponse,
  HostDefaultConfigItemDrift,
  HostDefaultConfigItemKey,
  SwitchHostToPerDeviceConfigResponse,
} from '../../../../../core/models/host_config_models';
import {countBlockedTargets} from '../../../../../shared/components/config_common/blocked_targets/blocked_targets';
import {
  formatCount,
  formatCountedNoun,
  formatNames,
} from '../../../../../shared/components/config_common/config_format_utils';
import {
  buildDefaultConfigItems,
  DefaultConfigDriftState,
  DefaultConfigInput,
  DefaultConfigItem,
  hasSameConfigValues,
} from '../../../../../shared/components/config_common/default_config_table/default_config_table';
import {
  getPrincipalLabel,
  PLACEHOLDER_EXECUTOR,
} from '../../../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  TemplateChangeStep,
  TemplateChangeStepDiff,
  TemplateChangeStepGroup,
} from '../../../../../shared/components/config_common/template_change_step/template_change_step';
import {getDeviceKey} from '../../../../../shared/utils/device_target_utils';
import {
  hasSamePrincipalSet,
  SingleConfigConfirmSpec,
} from '../../../../device_detail/components/device_config/single_config_common/single_config_utils';

const SWITCH_MAX_ROWS = 6;
const SWITCH_TRUNCATED_ROWS = 5;

/** Password-only change kind for a Wi-Fi network keeping the same SSID. */
export type WifiPasswordDiff = 'added' | 'changed' | 'removed';

/** One default config item to inspect or apply in `ApplyHostDefaultsDialog`. */
export interface HostDefaultChange {
  readonly item: DefaultConfigItem;
  /** Values before Save; omitted when opened directly from the overview. */
  readonly before?: readonly string[];
  readonly wifiPasswordDiff?: WifiPasswordDiff;
}

/** Prepared `TemplateChangeStepComponent` state for one default config item. */
export interface ApplyItemPart {
  readonly change: HostDefaultChange;
  readonly itemKey: HostDefaultConfigItemKey;
  readonly step: TemplateChangeStep;
  readonly blockedGroups: readonly ConfigBlockedGroup[];
  readonly deviceIdByKey: ReadonlyMap<string, string>;
  readonly groupByDeviceId: ReadonlyMap<string, BatchConfigChangeGroup>;
  readonly summaryHeading: string;
  readonly itemHint: string;
  readonly keptWord: string;
  readonly groupedByText: string;
  readonly changesHeader: string;
  readonly emptySelectionText: string;
}

/** Distinct device counts affected by access-changing selections. */
export interface ApplyAccessStats {
  readonly ownerAccessLossCount: number;
  readonly otherAccessLossCount: number;
  readonly opensConfigCount: number;
  readonly opensConfigAndTestsCount: number;
  readonly opensTestsCount: number;
}

/** Confirmation prompt and acknowledgment flags for applying host defaults. */
export interface ApplyAccessConfirmation {
  readonly spec: SingleConfigConfirmSpec;
  readonly acknowledgesAccessLoss: boolean;
  readonly acknowledgesPublicAccess: boolean;
}

/** Copy and metadata derived from a `validateOnly` switch preview. */
export interface SwitchSummaryView {
  readonly paragraphs: readonly string[];
  readonly othersText: string;
  readonly ownedByOthersGroups: readonly ConfigBlockedGroup[];
  readonly busyText: string;
}

/** One device copy failure shown inside `SwitchToPerDeviceDialog`. */
export interface SwitchFailureRow {
  readonly id: string;
  readonly reason: string;
}

/** Failure state rendered inside `SwitchToPerDeviceDialog`. */
export interface SwitchFailureView {
  readonly title: string;
  readonly message: string;
  readonly visibleRows: readonly SwitchFailureRow[];
  readonly moreText: string;
  readonly failureIds: readonly string[];
}

/**
 * Computes overview table items reflecting current edits. Saved dimensions that
 * were emptied or removed remain after their preceding row until Save.
 */
export function computeCurrentDefaultItems(
  savedItems: readonly DefaultConfigItem[],
  draftInput: DefaultConfigInput,
  options: {readonly wifiDirty: boolean},
): DefaultConfigItem[] {
  const was = new Map(savedItems.map((item) => [item.key, item]));
  const now: DefaultConfigItem[] = buildDefaultConfigItems(draftInput).map(
    (item) => {
      const oldValues = was.get(item.key)?.values ?? [];
      let changed: boolean;
      if (item.key === 'wifi') {
        changed = options.wifiDirty;
      } else if (item.key === 'owners' || item.key === 'executors') {
        changed = !hasSamePrincipalSet(oldValues, item.values);
      } else {
        changed =
          Boolean(item.invalid) || !hasSameConfigValues(oldValues, item.values);
      }
      return {...item, changed};
    },
  );

  const draftDims = draftInput.dimensions ?? [];
  const indexOf = (key: string) => now.findIndex((item) => item.key === key);
  savedItems.forEach((item, index) => {
    if (!item.dimension || indexOf(item.key) >= 0) return;
    const isEmptied = draftDims.some(
      (dim) =>
        dim.name === item.label &&
        (dim.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED) ===
          Boolean(item.required) &&
        dim.values.length === 0,
    );
    let insertAt = 0;
    for (let i = index - 1; i >= 0; i--) {
      const pos = indexOf(savedItems[i].key);
      if (pos >= 0) {
        insertAt = pos + 1;
        break;
      }
    }
    now.splice(insertAt, 0, {
      ...item,
      values: [],
      none: isEmptied ? 'No values' : 'Removed',
      changed: true,
    });
  });

  return now.some((item) => item.dimension)
    ? now.filter((item) => item.key !== 'dimensions')
    : now;
}

/** Converts a wire `HostDefaultConfigItemKey` to its overview table key. */
export function toItemKeyString(key: HostDefaultConfigItemKey): string {
  switch (key.kind) {
    case 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS':
      return 'owners';
    case 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS':
      return 'executors';
    case 'HOST_DEFAULT_CONFIG_ITEM_KIND_WIFI':
      return 'wifi';
    case 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_FAIL':
      return 'fails';
    case 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_TEST':
      return 'tests';
    case 'HOST_DEFAULT_CONFIG_ITEM_KIND_DIMENSION': {
      const prefix =
        key.dimensionList === DimensionList.DIMENSION_LIST_REQUIRED
          ? 'required'
          : 'supported';
      return `${prefix}:${key.dimensionName ?? ''}`;
    }
    default:
      return '';
  }
}

/** Converts an overview `DefaultConfigItem` to a wire item key, if valid. */
export function toHostDefaultConfigItemKey(
  item: DefaultConfigItem,
): HostDefaultConfigItemKey | null {
  switch (item.key) {
    case 'owners':
      return {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_OWNERS'};
    case 'executors':
      return {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_EXECUTORS'};
    case 'wifi':
      return {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_WIFI'};
    case 'fails':
      return {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_FAIL'};
    case 'tests':
      return {kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_MAX_CONSECUTIVE_TEST'};
    default:
      if (!item.dimension) return null;
      return {
        kind: 'HOST_DEFAULT_CONFIG_ITEM_KIND_DIMENSION',
        dimensionList: item.required
          ? DimensionList.DIMENSION_LIST_REQUIRED
          : DimensionList.DIMENSION_LIST_SUPPORTED,
        dimensionName: item.label,
      };
  }
}

/** Maps a counts-only drift response into `DefaultConfigDriftState`. */
export function toDefaultConfigDriftState(
  response: GetHostDefaultDeviceConfigDriftResponse,
): DefaultConfigDriftState {
  const differing = new Map<string, number>();
  for (const row of response.items ?? []) {
    const key = toItemKeyString(row.item);
    if (key) differing.set(key, Number(row.differingDeviceCount ?? 0));
  }
  return {
    state: 'ready',
    deviceCount: Number(response.deviceCount ?? 0),
    differing,
  };
}

/** Returns the password-change kind when an edited Wi-Fi keeps its SSID. */
export function getWifiPasswordDiff(
  savedWifi: DeviceWifi,
  savedHadPassword: boolean,
  nextWifi: DeviceWifi,
): WifiPasswordDiff | undefined {
  const nextSsid = nextWifi.ssid.trim();
  if (!nextSsid || savedWifi.ssid.trim() !== nextSsid) return undefined;
  const nextHas = Boolean(nextWifi.psk);
  if (!savedHadPassword && nextHas) return 'added';
  if (savedHadPassword && !nextHas) return 'removed';
  if (
    savedHadPassword &&
    nextHas &&
    (savedWifi.psk ?? '') !== (nextWifi.psk ?? '')
  ) {
    return 'changed';
  }
  return undefined;
}

/** Builds changed default items comparing `currentItems` against `savedItems`. */
export function buildHostDefaultChanges(
  savedItems: readonly DefaultConfigItem[],
  currentItems: readonly DefaultConfigItem[],
  wifiPasswordDiff?: WifiPasswordDiff,
): HostDefaultChange[] {
  const was = new Map(savedItems.map((item) => [item.key, item.values]));
  return currentItems
    .filter((item) => item.changed)
    .map((item) => ({
      item,
      before: was.get(item.key) ?? [],
      ...(item.key === 'wifi' && wifiPasswordDiff ? {wifiPasswordDiff} : {}),
    }));
}

/**
 * Keeps only changes eligible for the post-save prompt. Clearing owners,
 * executors, or Wi-Fi is never offered; removing a dimension is offered.
 */
export function filterOfferableChanges(
  changes: readonly HostDefaultChange[],
): HostDefaultChange[] {
  return changes.filter(
    (change) => change.item.values.length > 0 || Boolean(change.item.dimension),
  );
}

/** Builds the post-save confirmation asking whether to update devices too. */
export function buildPostSaveOfferConfirm(
  differingDeviceCount: number,
  changes: readonly HostDefaultChange[],
): SingleConfigConfirmSpec {
  const names = Array.from(
    new Set(
      changes.map((change) =>
        change.item.dimension
          ? change.item.label
          : change.item.now === 'limit'
            ? 'reboot limits'
            : change.item.now,
      ),
    ),
  );
  const have = differingDeviceCount === 1 ? 'has' : 'have';
  const them = differingDeviceCount === 1 ? 'it' : 'them';
  return {
    title: 'Update existing devices too?',
    paragraphs: [
      `Your changes are saved. ${formatCountedNoun(differingDeviceCount, 'device')} ` +
        `on this host still ${have} other values for ${formatNames(names)}, ` +
        `until you update ${them}.`,
    ],
    primary: 'Review devices',
    secondary: 'Not now',
  };
}

/** Builds the summary diff chips for a changed default item, if post-save. */
export function buildApplySummaryDiff(
  change: HostDefaultChange,
): TemplateChangeStepDiff | undefined {
  const before = change.before;
  if (!before) return undefined;
  const after = change.item.values;
  const keptValues = before.filter((value) => after.includes(value));
  const removedValues = before.filter((value) => !after.includes(value));
  const addedValues = after.filter((value) => !before.includes(value));
  if (change.item.key === 'wifi') {
    switch (change.wifiPasswordDiff) {
      case 'added':
        addedValues.push('Password');
        break;
      case 'changed':
        addedValues.push('New password');
        break;
      case 'removed':
        removedValues.push('Password');
        break;
      default:
        break;
    }
  }
  return {keptValues, removedValues, addedValues};
}

/** Builds per-group caution lines for one differing-device group. */
export function buildApplyGroupCautions(
  item: DefaultConfigItem,
  group: BatchConfigChangeGroup,
): string[] {
  const count = group.devices?.length ?? 0;
  const these = count === 1 ? 'this device' : 'these devices';
  const them = count === 1 ? 'it' : 'them';
  const cautions: string[] = [];

  if (group.removesCallerAccess) {
    cautions.push(
      item.key === 'owners'
        ? `You would lose access to ${these}.`
        : count === 1
          ? 'This device gets its host\u2019s default owners. ' +
            'You would lose access to it.'
          : 'These devices get their host\u2019s default owners. ' +
            'You would lose access to them.',
    );
  }

  switch (group.publicAccessChange) {
    case 'PUBLIC_ACCESS_CHANGE_CLOSES':
      cautions.push(
        item.key === 'executors'
          ? 'Open to everyone now. Only executors can run tests afterwards.'
          : `Open to everyone now. Only owners and executors can use ${these} afterwards.`,
      );
      break;
    case 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS':
      cautions.push(
        `No owners or executors left. Anyone at Google could run tests on ${these}.`,
      );
      break;
    case 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION':
      cautions.push(
        `No owners left. Anyone at Google could change ${these}.`,
      );
      break;
    case 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS':
      cautions.push(
        `No owners left. Anyone at Google could change ${these} and run tests on ${them}.`,
      );
      break;
    default:
      break;
  }
  return cautions;
}

/** Builds one `ApplyItemPart` from a requested change and its drift row. */
export function buildApplyItemPart(
  change: HostDefaultChange,
  drift: HostDefaultConfigItemDrift | undefined,
): ApplyItemPart | null {
  const {item} = change;
  const itemKey = toHostDefaultConfigItemKey(item);
  if (!itemKey) return null;
  const isPrincipal = item.key === 'owners' || item.key === 'executors';
  const formatValues = (values: readonly string[] | undefined): string[] =>
    isPrincipal
      ? (values ?? [])
          .filter((value) => value !== PLACEHOLDER_EXECUTOR)
          .map(getPrincipalLabel)
      : [...(values ?? [])];

  const deviceIdByKey = new Map<string, string>();
  const groupByDeviceId = new Map<string, BatchConfigChangeGroup>();
  const groups: TemplateChangeStepGroup[] = (drift?.groups ?? []).map(
    (group) => {
      // Omit hostName so single-host rows do not repeat the dialog subtitle.
      const devices = (group.devices ?? []).map((device) => {
        const target = {deviceId: device.deviceId};
        deviceIdByKey.set(getDeviceKey(target), device.deviceId);
        groupByDeviceId.set(device.deviceId, group);
        return target;
      });
      const cautions = buildApplyGroupCautions(item, group);
      return {
        devices,
        hostCount: 0,
        keptValues: formatValues(group.keptValues),
        removedValues: formatValues(group.removedValues),
        addedValues: formatValues(group.addedValues),
        ...(cautions.length > 0 ? {cautions} : {}),
      };
    },
  );

  const summaryDiff = buildApplySummaryDiff(change);
  return {
    change,
    itemKey,
    step: {
      drift: {
        name: item.label,
        ...(item.dimension
          ? {
              dimensionList: item.required
                ? DimensionList.DIMENSION_LIST_REQUIRED
                : DimensionList.DIMENSION_LIST_SUPPORTED,
            }
          : {}),
        templateValues: item.values,
        groups,
        alreadyMatchesCount: drift?.alreadyMatchesCount ?? 0,
      },
      ...(summaryDiff ? {change: summaryDiff} : {}),
    },
    blockedGroups: drift?.blockedGroups ?? [],
    deviceIdByKey,
    groupByDeviceId,
    summaryHeading: change.before ? 'New default' : 'Default value',
    itemHint: item.key === 'owners' ? '' : (item.hint ?? ''),
    keptWord:
      item.key === 'owners'
        ? 'owner'
        : item.key === 'executors'
          ? 'executor'
          : '',
    groupedByText: `Devices are grouped by their current ${item.now}.`,
    changesHeader: `Changes to current ${item.dimension ? item.label : item.now}`,
    emptySelectionText:
      `No devices are selected, so existing devices keep their current ` +
      `${item.now}.`,
  };
}

/** Aggregates distinct selected devices affected by access-change warnings. */
export function collectApplyAccessStats(
  selections: ReadonlyArray<{
    readonly part: ApplyItemPart;
    readonly deviceIds: readonly string[];
  }>,
): ApplyAccessStats {
  const ownerLoss = new Set<string>();
  const otherLoss = new Set<string>();
  const opensConfig = new Set<string>();
  const opensConfigAndTests = new Set<string>();
  const opensTests = new Set<string>();

  for (const {part, deviceIds} of selections) {
    for (const id of deviceIds) {
      const group = part.groupByDeviceId.get(id);
      if (!group) continue;
      if (group.removesCallerAccess) {
        (part.change.item.key === 'owners' ? ownerLoss : otherLoss).add(id);
      }
      switch (group.publicAccessChange) {
        case 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION':
          opensConfig.add(id);
          break;
        case 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS':
          opensConfig.add(id);
          opensConfigAndTests.add(id);
          break;
        case 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS':
          opensTests.add(id);
          break;
        default:
          break;
      }
    }
  }
  for (const id of ownerLoss) otherLoss.delete(id);
  for (const id of opensConfig) opensTests.delete(id);
  return {
    ownerAccessLossCount: ownerLoss.size,
    otherAccessLossCount: otherLoss.size,
    opensConfigCount: opensConfig.size,
    opensConfigAndTestsCount: opensConfigAndTests.size,
    opensTestsCount: opensTests.size,
  };
}

/** Builds the confirmation prompt before applying access-changing defaults. */
export function buildApplyAccessConfirm(
  stats: ApplyAccessStats,
): ApplyAccessConfirmation | null {
  const totalLoss = stats.ownerAccessLossCount + stats.otherAccessLossCount;
  const acknowledgesAccessLoss = totalLoss > 0;
  const acknowledgesPublicAccess =
    stats.opensConfigCount > 0 || stats.opensTestsCount > 0;
  if (!acknowledgesAccessLoss && !acknowledgesPublicAccess) return null;

  const things = (n: number) => formatCountedNoun(n, 'device');
  const it = (n: number) => (n === 1 ? 'it' : 'them');
  const its = (n: number) => (n === 1 ? 'its' : 'their');
  const runTests =
    stats.opensConfigAndTestsCount === 0
      ? ''
      : `, and run tests on ${
          stats.opensConfigAndTestsCount === stats.opensConfigCount
            ? it(stats.opensConfigCount)
            : `${formatCount(stats.opensConfigAndTestsCount)} of them`
        }`;
  const wrap = (spec: SingleConfigConfirmSpec): ApplyAccessConfirmation => ({
    spec,
    acknowledgesAccessLoss,
    acknowledgesPublicAccess,
  });

  if (stats.opensConfigCount > 0 && totalLoss > 0) {
    return wrap({
      title: 'Apply these owner changes?',
      paragraphs: [],
      listItems: [
        `${things(stats.opensConfigCount)} will have no owners, so anyone at ` +
          `Google can change ${it(stats.opensConfigCount)}${runTests}.`,
        `You will lose access to ${formatCountedNoun(totalLoss, 'other device')}.`,
      ],
      primary: 'Apply',
      danger: true,
    });
  }
  if (stats.opensConfigCount > 0) {
    return wrap({
      title: `Leave ${things(stats.opensConfigCount)} without owners?`,
      paragraphs: [
        `Anyone at Google will be able to change ${its(stats.opensConfigCount)} ` +
          `configuration${runTests}.`,
      ],
      primary: 'Leave without owners',
      danger: true,
    });
  }
  if (stats.opensTestsCount > 0 && totalLoss > 0) {
    const reason =
      totalLoss === 1
        ? 'it gets its host\u2019s default owners.'
        : 'they get their host\u2019s default owners.';
    return wrap({
      title: 'Apply these executor changes?',
      paragraphs: [],
      listItems: [
        `${things(stats.opensTestsCount)} will have no owners or executors, ` +
          `so anyone at Google can run tests on ${it(stats.opensTestsCount)}.`,
        `You will lose access to ${formatCountedNoun(totalLoss, 'other device')}, ` +
          `because ${reason}`,
      ],
      primary: 'Apply',
      danger: true,
    });
  }
  if (stats.opensTestsCount > 0) {
    const lead =
      stats.opensTestsCount === 1 ? 'This device has' : 'These devices have';
    return wrap({
      title: `Let anyone run tests on ${things(stats.opensTestsCount)}?`,
      paragraphs: [
        `${lead} no owners. Without executors, anyone at Google can run tests ` +
          `on ${it(stats.opensTestsCount)}.`,
      ],
      primary: 'Remove executors',
      danger: true,
    });
  }
  if (stats.ownerAccessLossCount > 0) {
    return wrap({
      title: 'Apply these owner changes?',
      paragraphs: [`You will lose access to ${things(totalLoss)}.`],
      primary: 'Apply',
      danger: true,
    });
  }
  const n = stats.otherAccessLossCount;
  return wrap({
    title: `Lose access to ${things(n)}?`,
    paragraphs: [
      n === 1
        ? 'This device has no saved config yet. Applying gives it one with ' +
          'its host\u2019s default owners, and you aren\u2019t one of them. ' +
          'An owner can add you.'
        : 'These devices have no saved config yet. Applying gives them one ' +
          'with their host\u2019s default owners, and you aren\u2019t one of ' +
          'them. An owner can add you.',
    ],
    primary: 'Apply',
    danger: true,
  });
}

/** Builds the initial copy and busy label for `SwitchToPerDeviceDialog`. */
export function buildSwitchSummary(
  preview: SwitchHostToPerDeviceConfigResponse,
): SwitchSummaryView {
  const total = Number(preview.deviceCount ?? 0);
  const ownedByOthersGroups = preview.ownedByOthersGroups ?? [];
  const others = countBlockedTargets(ownedByOthersGroups);
  const keep = Math.max(0, total - others);

  let kept = '';
  if (total === 0) {
    kept = 'This host has no devices now.';
  } else if (keep > 0 && others > 0) {
    const verb =
      keep === 1 ? 'keeps the values it uses' : 'keep the values they use';
    kept = `${formatCount(keep)} of ${formatCountedNoun(total, 'device')} ${verb} now.`;
  } else if (keep > 0) {
    kept =
      total === 1
        ? 'The device keeps the values it uses now.'
        : `All ${formatCount(total)} devices keep the values they use now.`;
  }

  const othersText =
    others > 0
      ? `${formatCountedNoun(others, 'device')} ${
          others === 1
            ? 'has a saved config that belongs to someone else. It switches'
            : 'have saved configs that belong to someone else. They switch'
        } to the values saved there.`
      : '';

  return {
    paragraphs: [
      'Per-device config is now recommended, because you can change each ' +
        'device\u2019s config separately.',
      [
        kept,
        'This config becomes the default for new devices.',
        'You can\u2019t switch back in the console.',
      ]
        .filter(Boolean)
        .join(' '),
    ],
    othersText,
    ownedByOthersGroups,
    busyText:
      Number(preview.copyTargetCount ?? 0) > 0
        ? 'Copying the config\u2026'
        : 'Switching\u2026',
  };
}

/** Builds the failure state shown when switching to per-device mode fails. */
export function buildSwitchFailureView(
  response: SwitchHostToPerDeviceConfigResponse | null,
): SwitchFailureView {
  const same = 'All devices still use the shared config, so nothing changed.';
  const allRows: SwitchFailureRow[] = (response?.failures ?? []).map(
    (failure) => ({
      id: failure.device?.deviceId ?? '',
      reason: failure.error?.message || 'The update was rejected',
    }),
  );
  const first =
    allRows.length > SWITCH_MAX_ROWS ? SWITCH_TRUNCATED_ROWS : allRows.length;
  const message = !response
    ? 'The service didn\u2019t answer. Devices keep the values they use now, ' +
      'either way. Try again to finish.'
    : allRows.length > 0
      ? `${formatCountedNoun(allRows.length, 'device')} didn\u2019t get ` +
        `${allRows.length === 1 ? 'its' : 'their'} copy. ${same}`
      : `Every device has its copy, but the last step failed. ${same}`;
  return {
    title: response
      ? 'The host didn\u2019t switch'
      : 'Couldn\u2019t confirm the switch',
    message,
    visibleRows: allRows.slice(0, first),
    moreText:
      first < allRows.length
        ? `And ${formatCount(allRows.length - first)} more.`
        : '',
    failureIds: allRows.map((row) => row.id),
  };
}
