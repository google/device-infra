/**
 * @fileoverview Pure field metadata, validation, suggestion, and Review-mapping
 * helpers for the 1P v2 batch access wizard.
 */

import {
  BatchConfigChangeGroup,
  BatchDeviceConfigChange,
  BatchDeviceConfigField,
  BatchPrincipalChange,
  PrincipalUsage,
} from '../../../core/models/device_config_models';
import {
  formatCount,
  formatCountedNoun,
} from '../../../shared/components/config_common/config_format_utils';
import {
  PLACEHOLDER_EXECUTOR,
  PLACEHOLDER_OWNER,
  PrincipalRole,
  PrincipalSuggestion,
  PrincipalSupport,
} from '../../../shared/components/config_common/principal_input/principal_input_utils';
import {PrincipalsTableMode} from '../../../shared/components/config_common/principals_table/principals_table';
import {SelectableGroup} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table_utils';
import {BulkAccessField} from '../models/bulk_config_models';
import {
  buildGroupCautions,
  BulkV2AccessKind,
  BulkV2Noun,
  formatPrincipalChips,
} from '../v2_common/bulk_v2_copy';

/** Static copy and RPC metadata for one batch access field. */
export interface AccessFieldSpec {
  readonly field: BulkAccessField;
  readonly title: string;
  readonly one: string;
  readonly many: string;
  readonly noun: BulkV2Noun;
  readonly nounCap: string;
  readonly none: string;
  readonly role: PrincipalRole;
  readonly addSupport: string;
  readonly emptyTip: string;
  readonly showUnclaimed: boolean;
  readonly deviceField?: BatchDeviceConfigField;
  readonly absent: (name: string) => string;
}

/** Per-mode principal drafts preserved while toggling Add, Remove, Replace. */
export interface PickedByMode {
  readonly add: readonly string[];
  readonly remove: readonly string[];
  readonly replace: readonly string[] | null;
}

/** Review table row with precomputed principal diff chip labels. */
export interface AccessReviewGroup extends SelectableGroup {
  readonly keptChips: readonly string[];
  readonly removedChips: readonly string[];
  readonly addedChips: readonly string[];
}

/** Options for {@link canProceedAccess}. */
export interface AccessProceedOptions {
  readonly mode: PrincipalsTableMode;
  readonly names: readonly string[];
  readonly updatableCount: number;
  readonly hasInputProblem: boolean;
  readonly usageCountByName: ReadonlyMap<string, number>;
  readonly removableNamesLower: ReadonlySet<string>;
  readonly sharedList: readonly string[] | null;
  readonly showUnclaimed: boolean;
}

/** Options for {@link getAccessNoChangeText}. */
export interface AccessNoChangeOptions {
  readonly spec: AccessFieldSpec;
  readonly mode: PrincipalsTableMode;
  readonly names: readonly string[];
  readonly updatableCount: number;
  readonly selectedCount: number;
  readonly hasInputProblem: boolean;
  readonly canProceed: boolean;
}

/** Options for {@link buildAccessSuggestions}. */
export interface AccessSuggestionsOptions {
  readonly mode: PrincipalsTableMode;
  readonly noun: BulkV2Noun;
  readonly singular: string;
  readonly updatableCount: number;
  readonly realUsages: readonly PrincipalUsage[];
  readonly candidatePrincipals: readonly PrincipalUsage[];
}

/** Options for {@link getAccessSameText}. */
export interface AccessSameTextOptions {
  readonly spec: AccessFieldSpec;
  readonly mode: PrincipalsTableMode;
  readonly sameCount: number;
  readonly nameCount: number;
}

/** Returns the display and RPC metadata for `field`. */
export function getAccessFieldSpec(field: BulkAccessField): AccessFieldSpec {
  switch (field) {
    case 'owners':
      return {
        field,
        title: 'Configure owners',
        one: 'owner',
        many: 'owners',
        noun: 'device',
        nounCap: 'Devices',
        none: 'No owners',
        role: 'owner',
        addSupport: 'Current owners stay.',
        emptyTip: 'No selected device has owners',
        showUnclaimed: true,
        deviceField: 'BATCH_DEVICE_CONFIG_FIELD_OWNERS',
        absent: (name) => `${name} doesn\u2019t own any of these devices.`,
      };
    case 'executors':
      return {
        field,
        title: 'Configure executors',
        one: 'executor',
        many: 'executors',
        noun: 'device',
        nounCap: 'Devices',
        none: 'No executors',
        role: 'executor',
        addSupport: 'Current executors stay. Owners can always run tests.',
        emptyTip: 'No selected device has executors',
        showUnclaimed: false,
        deviceField: 'BATCH_DEVICE_CONFIG_FIELD_EXECUTORS',
        absent: (name) => `${name} isn\u2019t an executor of any of these devices.`,
      };
    case 'host_admins':
      return {
        field,
        title: 'Configure host admins',
        one: 'host admin',
        many: 'host admins',
        noun: 'host',
        nounCap: 'Hosts',
        none: 'No host admins',
        role: 'host_admin',
        addSupport:
          'Current host admins stay. New devices start with them as owners.',
        emptyTip: 'No selected host has admins',
        showUnclaimed: true,
        absent: (name) => `${name} isn\u2019t an admin of any of these hosts.`,
      };
    default:
      return checkExhaustive(field);
  }
}

/** Returns the draft principal list stored for `mode`. */
export function getPickedForMode(
  picked: PickedByMode,
  mode: PrincipalsTableMode,
): readonly string[] {
  switch (mode) {
    case 'add':
      return picked.add;
    case 'remove':
      return picked.remove;
    case 'replace':
      return picked.replace ?? [];
    default:
      return checkExhaustive(mode);
  }
}

/** Returns a copy of `picked` with `mode` replaced by `values`. */
export function withPickedForMode(
  picked: PickedByMode,
  mode: PrincipalsTableMode,
  values: readonly string[],
): PickedByMode {
  const next = [...values];
  switch (mode) {
    case 'add':
      return {...picked, add: next};
    case 'remove':
      return {...picked, remove: next};
    case 'replace':
      return {...picked, replace: next};
    default:
      return checkExhaustive(mode);
  }
}

/** Creates initial per-mode drafts when retrying failed targets with `names`. */
export function createRetryPicked(
  mode: PrincipalsTableMode,
  names: readonly string[],
): PickedByMode {
  const copy = [...names];
  return {
    add: mode === 'add' ? copy : [],
    remove: mode === 'remove' ? copy : [],
    replace: mode === 'replace' ? copy : null,
  };
}

/** Builds the lowercased set of principals currently removable from targets. */
export function buildRemovableNamesLower(
  realUsages: readonly PrincipalUsage[],
  showUnclaimed: boolean,
  unclaimedCount: number,
): Set<string> {
  const names = new Set<string>();
  for (const usage of realUsages) {
    names.add(usage.principal.toLowerCase());
  }
  if (showUnclaimed && unclaimedCount > 0) {
    names.add(PLACEHOLDER_OWNER.toLowerCase());
  }
  return names;
}

/** Returns whether Step 1 has a valid edit that changes at least one target. */
export function canProceedAccess({
  mode,
  names,
  updatableCount,
  hasInputProblem,
  usageCountByName,
  removableNamesLower,
  sharedList,
  showUnclaimed,
}: AccessProceedOptions): boolean {
  if (updatableCount === 0 || names.length === 0 || hasInputProblem) {
    return false;
  }
  switch (mode) {
    case 'add':
      return names.some(
        (name) => (usageCountByName.get(name) ?? 0) < updatableCount,
      );
    case 'remove':
      return names.some((name) => removableNamesLower.has(name.toLowerCase()));
    case 'replace': {
      if (sharedList === null) return true;
      const baseline = showUnclaimed
        ? sharedList
        : sharedList.filter((name) => name !== PLACEHOLDER_EXECUTOR);
      return !isSamePrincipalSet(baseline, names);
    }
    default:
      return checkExhaustive(mode);
  }
}

/** Returns the no-op hint when entered principals already match every target. */
export function getAccessNoChangeText({
  spec,
  mode,
  names,
  updatableCount,
  selectedCount,
  hasInputProblem,
  canProceed,
}: AccessNoChangeOptions): string {
  if (names.length === 0 || hasInputProblem || canProceed) return '';
  if (updatableCount === 1) {
    const hasBlocked = selectedCount > 1;
    if (mode === 'add') {
      const target = hasBlocked
        ? `the ${spec.noun} that can be updated`
        : `the selected ${spec.noun}`;
      return `Already on ${target}. Nothing to add.`;
    }
    if (mode === 'replace') {
      const target = hasBlocked
        ? `The ${spec.noun} that can be updated`
        : `The selected ${spec.noun}`;
      const obj =
        names.length === 1 ? `this ${spec.one}` : `these ${spec.many}`;
      return `${target} already has exactly ${obj}.`;
    }
    return '';
  }
  const totalText = formatCountedNoun(updatableCount, spec.noun);
  if (mode === 'add') {
    return `Already on all ${totalText}. Nothing to add.`;
  }
  if (mode === 'replace') {
    const obj = names.length === 1 ? `this ${spec.one}` : `these ${spec.many}`;
    return `All ${totalText} already have exactly ${obj}.`;
  }
  return '';
}

/** Returns the supporting line shown under the principal chip input. */
export function getAccessInputSupport(
  spec: AccessFieldSpec,
  mode: PrincipalsTableMode,
  noChangeText: string,
): PrincipalSupport {
  if (noChangeText) return {text: noChangeText};
  switch (mode) {
    case 'add':
      return {text: spec.addSupport};
    case 'remove':
      return {
        text: `Everyone else stays. You can exclude ${spec.noun}s on the next step.`,
      };
    case 'replace':
      return {
        text: `Updated ${spec.noun}s get exactly these ${spec.many}.`,
      };
    default:
      return checkExhaustive(mode);
  }
}

/** Builds autocomplete suggestions from current and candidate principals. */
export function buildAccessSuggestions({
  mode,
  noun,
  singular,
  updatableCount,
  realUsages,
  candidatePrincipals,
}: AccessSuggestionsOptions): PrincipalSuggestion[] {
  const own = realUsages
    .filter((usage) => mode !== 'add' || usage.targetCount < updatableCount)
    .map((usage) => ({
      name: usage.principal,
      meta:
        updatableCount === 1
          ? `Current ${singular}`
          : `${formatCount(usage.targetCount)} of ${formatCount(updatableCount)} ${noun}s`,
    }));
  if (mode === 'remove') return own;
  const known = new Set(realUsages.map((usage) => usage.principal));
  const others = candidatePrincipals
    .filter((item) => item.principal && !known.has(item.principal))
    .map((item) => ({
      name: item.principal,
      meta:
        noun !== 'host' && item.targetCount
          ? `Used on ${formatCountedNoun(item.targetCount, noun)}`
          : '',
    }));
  return [...own, ...others];
}

/** Returns the `<dt>` label in the Review target-value summary. */
export function getAccessTargetLabel(
  spec: AccessFieldSpec,
  mode: PrincipalsTableMode,
): string {
  switch (mode) {
    case 'add':
      return `Add ${spec.many}`;
    case 'remove':
      return `Remove ${spec.many}`;
    case 'replace':
      return `Replace all ${spec.many}`;
    default:
      return checkExhaustive(mode);
  }
}

/** Formats the Review summary line for targets that already match. */
export function getAccessSameText({
  spec,
  mode,
  sameCount,
  nameCount,
}: AccessSameTextOptions): string {
  if (sameCount <= 0) return '';
  const things = formatCountedNoun(sameCount, `selected ${spec.noun}`);
  const obj = nameCount === 1 ? `this ${spec.one}` : `these ${spec.many}`;
  const have = sameCount === 1 ? 'has' : 'have';
  switch (mode) {
    case 'add':
      return `${things} already ${have} ${obj}.`;
    case 'remove':
      return `${things} ${sameCount === 1 ? 'doesn\u2019t' : 'don\u2019t'} have ${obj}.`;
    case 'replace':
      return `${things} already ${have} exactly ${obj}.`;
    default:
      return checkExhaustive(mode);
  }
}

/** Builds a `BatchPrincipalChange` proto payload for `mode` and `names`. */
export function buildPrincipalChange(
  mode: PrincipalsTableMode,
  names: readonly string[],
): BatchPrincipalChange {
  const list = {principals: [...names]};
  switch (mode) {
    case 'add':
      return {add: list};
    case 'remove':
      return {remove: list};
    case 'replace':
      return {replaceAll: list};
    default:
      return checkExhaustive(mode);
  }
}

/** Builds a `BatchDeviceConfigChange` payload for device owners or executors. */
export function buildDeviceAccessChange(
  field: 'owners' | 'executors',
  mode: PrincipalsTableMode,
  names: readonly string[],
): BatchDeviceConfigChange {
  const principalChange = buildPrincipalChange(mode, names);
  return field === 'owners'
    ? {owners: principalChange}
    : {executors: principalChange};
}

/** Maps backend change groups into Review rows with formatted chips and cautions. */
export function toAccessReviewGroups(
  groups: readonly BatchConfigChangeGroup[],
  kind: BulkV2AccessKind,
): AccessReviewGroup[] {
  return groups.map((group) => ({
    devices: group.devices,
    hostNames: group.hostNames,
    hostCount: group.hostCount,
    keptChips: formatPrincipalChips(group.keptValues),
    removedChips: formatPrincipalChips(group.removedValues),
    addedChips: formatPrincipalChips(group.addedValues),
    cautions: buildGroupCautions(group, kind),
  }));
}

/** Returns whether two principal lists contain the same unique names. */
export function isSamePrincipalSet(
  a: readonly string[],
  b: readonly string[],
): boolean {
  const setA = new Set(a);
  const setB = new Set(b);
  if (setA.size !== setB.size) return false;
  for (const item of setA) {
    if (!setB.has(item)) return false;
  }
  return true;
}

function checkExhaustive(value: never): never {
  throw new Error(`Unhandled value: ${String(value)}`);
}
