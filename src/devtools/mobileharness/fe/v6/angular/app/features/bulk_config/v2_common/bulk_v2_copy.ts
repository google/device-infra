/**
 * @fileoverview Formatting, Review caution, and access-confirmation helpers
 * shared by 1P v2 batch configuration wizards.
 */

import {
  BatchConfigChangeGroup,
  PublicAccessChange,
} from '../../../core/models/device_config_models';
import {
  formatCount,
  formatCountedNoun,
} from '../../../shared/components/config_common/config_format_utils';
import {
  getPrincipalLabel,
  PLACEHOLDER_EXECUTOR,
  PLACEHOLDER_OWNER,
} from '../../../shared/components/config_common/principal_input/principal_input_utils';
import {
  getTargetKey,
  getTargets,
} from '../../../shared/components/config_common/selectable_groups_table/selectable_groups_table_utils';

import {BATCH_APPLY_CHUNK_SIZE} from './bulk_v2_apply';
import {BulkV2ConfirmDialogData} from './bulk_v2_confirm_dialog';

/** Hover tooltips for principal labels rendered inside Review diff chips. */
export const PRINCIPAL_CHIP_TOOLTIPS: ReadonlyMap<string, string> = new Map([
  ['Unclaimed', PLACEHOLDER_OWNER],
]);

/** Target entity kind for 1P v2 batch wizards. */
export type BulkV2Noun = 'device' | 'host';

/** Wizard field category selecting caution and access-confirmation wording. */
export type BulkV2AccessKind =
  | 'owners'
  | 'executors'
  | 'host_admins'
  | 'device_other'
  | 'host_default_wifi'
  | 'host_other';

/** Options for {@link formatCurrentHeading}. */
export interface CurrentHeadingOptions {
  readonly what: string;
  readonly noun: BulkV2Noun;
  readonly updatableCount: number;
  readonly selectedCount: number;
}

/** Options for {@link formatSelectionLine}. */
export interface SelectionLineOptions {
  readonly selectedCount: number;
  readonly totalCount: number;
  readonly noun: BulkV2Noun;
  readonly keepText: string;
}

/** Options for {@link buildSuccessFacts}. */
export interface SuccessFactsOptions {
  readonly sameCount: number;
  readonly excludedCount: number;
  readonly blockedCount: number;
  /** When set, includes the entity noun in each sentence (e.g. "2 devices"). */
  readonly noun?: BulkV2Noun;
}

/** Options for {@link buildFailureBanner}. */
export interface FailureBannerOptions {
  readonly failureCount: number;
  readonly unsureCount: number;
  readonly updatedCount: number;
  readonly noun: BulkV2Noun;
}

/** Headline and detail text for a batch apply failure banner. */
export interface FailureBannerCopy {
  readonly title: string;
  readonly detail: string;
}

/** Confirmation dialog data and backend acknowledgment flags for an apply. */
export interface AccessConfirmPlan {
  readonly confirm: BulkV2ConfirmDialogData | null;
  readonly acknowledgesAccessLoss: boolean;
  readonly acknowledgesPublicAccess: boolean;
}

/** Maps raw principal names to display labels, dropping the default executor. */
export function formatPrincipalChips(
  values: readonly string[] | undefined,
): string[] {
  return (values ?? [])
    .filter((name) => name !== PLACEHOLDER_EXECUTOR)
    .map(getPrincipalLabel);
}

/** Formats a Step 1 current-state heading, scoping to updatable targets. */
export function formatCurrentHeading({
  what,
  noun,
  updatableCount,
  selectedCount,
}: CurrentHeadingOptions): string {
  if (updatableCount < selectedCount) {
    return `Current ${what} on ${formatCount(updatableCount)} of ${formatCountedNoun(selectedCount, `selected ${noun}`)}`;
  }
  return `Current ${what} on selected ${noun}s`;
}

/** Formats the always-visible selection summary under a 1P Review table. */
export function formatSelectionLine({
  selectedCount,
  totalCount,
  noun,
  keepText,
}: SelectionLineOptions): string {
  if (selectedCount > 0) {
    return `${formatCount(selectedCount)} of ${formatCountedNoun(totalCount, noun)} selected.`;
  }
  return `No ${noun}s are selected, so existing ${noun}s keep their current ${keepText}.`;
}

/** Formats the widest Apply button label so toggling rows keeps width fixed. */
export function formatApplyWidestLabel(
  totalCount: number,
  noun: BulkV2Noun,
): string {
  return `Apply to ${formatCountedNoun(Math.max(totalCount, 2), noun)}`;
}

/** Formats the supporting progress line while a batch update is applying. */
export function formatApplyProgress(done: number, total: number): string {
  return total > BATCH_APPLY_CHUNK_SIZE
    ? `${formatCount(done)} of ${formatCount(total)} done`
    : 'This usually takes a few seconds.';
}

/** Builds the already-matched, excluded, and blocked facts for a success view. */
export function buildSuccessFacts({
  sameCount,
  excludedCount,
  blockedCount,
  noun,
}: SuccessFactsOptions): string {
  const fmt = (n: number) =>
    noun ? formatCountedNoun(n, noun) : formatCount(n);
  const facts: string[] = [];
  if (sameCount > 0) facts.push(`${fmt(sameCount)} already matched.`);
  if (excludedCount > 0) {
    facts.push(
      `${fmt(excludedCount)} ${excludedCount === 1 ? 'was' : 'were'} excluded.`,
    );
  }
  if (blockedCount > 0) {
    facts.push(`${fmt(blockedCount)} can\u2019t be updated.`);
  }
  return facts.join(' ');
}

/** Builds the error banner headline and detail after a failed or unsure apply. */
export function buildFailureBanner({
  failureCount,
  unsureCount,
  updatedCount,
  noun,
}: FailureBannerOptions): FailureBannerCopy {
  if (failureCount > 0) {
    const unsureSuffix =
      unsureCount > 0
        ? ` Couldn\u2019t confirm ${formatCount(unsureCount)} more.`
        : '';
    return {
      title: `${formatCountedNoun(failureCount, noun)} could not be updated`,
      detail: `Updated ${formatCountedNoun(updatedCount, noun)}.${unsureSuffix}`,
    };
  }
  return {
    title: `Couldn\u2019t confirm the update for ${formatCountedNoun(unsureCount, noun)}`,
    detail: 'They may have been updated. Check them again to see.',
  };
}

/** Builds the caution lines shown under one Review change group. */
export function buildGroupCautions(
  group: BatchConfigChangeGroup,
  kind: BulkV2AccessKind,
): string[] {
  const one = getTargets(group).length === 1;
  const noun: BulkV2Noun = isHostKind(kind) ? 'host' : 'device';
  const target = one ? `this ${noun}` : `these ${noun}s`;
  const them = one ? 'it' : 'them';
  const cautions: string[] = [];
  const publicChange = group.publicAccessChange;
  const opensConfig = isOpensConfiguration(publicChange);

  if (group.removesCallerAccess && !opensConfig) {
    if (kind === 'executors' || kind === 'device_other') {
      cautions.push(
        one
          ? 'This device gets its host\u2019s default owners. You would lose access to it.'
          : 'These devices get their host\u2019s default owners. You would lose access to them.',
      );
    } else {
      cautions.push(`You would lose access to ${target}.`);
    }
  }

  const publicCaution = getPublicAccessCaution(publicChange, kind, target, them);
  if (publicCaution) cautions.push(publicCaution);

  const deviceCount = group.sharedDeviceCount ?? 0;
  if (
    group.sharedHostConfig &&
    deviceCount > 0 &&
    (kind === 'host_admins' || kind === 'host_default_wifi')
  ) {
    const devices = formatCountedNoun(deviceCount, 'device');
    const pronoun = deviceCount === 1 ? 'its' : 'their';
    const effect =
      kind === 'host_admins'
        ? `${pronoun} owners change too`
        : `${pronoun} Wi-Fi changes too`;
    cautions.push(
      one
        ? `Shares one configuration with its ${devices}, so ${effect}.`
        : `These hosts share one configuration with their ${devices}, so ${effect}.`,
    );
  }

  return cautions;
}

/**
 * Computes the single confirmation dialog (if any) and backend acknowledgment
 * flags required for the currently selected targets in `groups`.
 */
export function buildAccessConfirmPlan(
  groups: readonly BatchConfigChangeGroup[],
  selectedKeys: ReadonlySet<string>,
  kind: BulkV2AccessKind,
): AccessConfirmPlan {
  let publicConfig = 0;
  let publicTests = 0;
  let testsOnly = 0;
  let selfLoss = 0;
  let acknowledgesAccessLoss = false;

  for (const group of groups) {
    let selectedInGroup = 0;
    for (const target of getTargets(group)) {
      if (selectedKeys.has(getTargetKey(target))) selectedInGroup += 1;
    }
    if (selectedInGroup === 0) continue;
    const opensConfig = isOpensConfiguration(group.publicAccessChange);
    if (group.removesCallerAccess) {
      acknowledgesAccessLoss = true;
      if (!opensConfig) selfLoss += selectedInGroup;
    }
    if (opensConfig) {
      publicConfig += selectedInGroup;
      if (
        group.publicAccessChange ===
        'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS'
      ) {
        publicTests += selectedInGroup;
      }
    } else if (group.publicAccessChange === 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS') {
      testsOnly += selectedInGroup;
    }
  }

  const acknowledgesPublicAccess = publicConfig > 0 || testsOnly > 0;
  const flags = {acknowledgesAccessLoss, acknowledgesPublicAccess};
  const isHost = isHostKind(kind);
  const noun: BulkV2Noun = isHost ? 'host' : 'device';
  const oneRole = isHost ? 'host admin' : 'owner';
  const manyRole = isHost ? 'host admins' : 'owners';
  const it = (n: number) => (n === 1 ? 'it' : 'them');
  const its = (n: number) => (n === 1 ? 'its' : 'their');
  let runTests = '';
  if (publicTests > 0) {
    const testTarget = isHost
      ? publicTests === publicConfig
        ? `${its(publicConfig)} devices`
        : `the devices of ${formatCount(publicTests)} of them`
      : publicTests === publicConfig
        ? it(publicConfig)
        : `${formatCount(publicTests)} of them`;
    runTests = `, and run tests on ${testTarget}`;
  }

  if (publicConfig > 0 && selfLoss > 0) {
    return {
      ...flags,
      confirm: {
        title: `Apply these ${oneRole} changes?`,
        items: [
          `${formatCountedNoun(publicConfig, noun)} will have no ${manyRole}, so anyone at Google can change ${it(publicConfig)}${runTests}.`,
          `You will lose access to ${formatCountedNoun(selfLoss, `other ${noun}`)}.`,
        ],
        primaryLabel: 'Apply',
        danger: true,
      },
    };
  }
  if (publicConfig > 0) {
    return {
      ...flags,
      confirm: {
        title: `Leave ${formatCountedNoun(publicConfig, noun)} without ${manyRole}?`,
        message: `Anyone at Google will be able to change ${its(publicConfig)} configuration${runTests}.`,
        primaryLabel: `Leave without ${manyRole}`,
        danger: true,
      },
    };
  }
  if (testsOnly > 0 && selfLoss > 0) {
    return {
      ...flags,
      confirm: {
        title: 'Apply these executor changes?',
        items: [
          `${formatCountedNoun(testsOnly, 'device')} will have no owners or executors, so anyone at Google can run tests on ${it(testsOnly)}.`,
          `You will lose access to ${formatCountedNoun(selfLoss, 'other device')}, because ${selfLoss === 1 ? 'it gets its' : 'they get their'} host\u2019s default owners.`,
        ],
        primaryLabel: 'Apply',
        danger: true,
      },
    };
  }
  if (testsOnly > 0) {
    return {
      ...flags,
      confirm: {
        title: `Let anyone run tests on ${formatCountedNoun(testsOnly, noun)}?`,
        message: `${testsOnly === 1 ? 'This device has' : 'These devices have'} no owners. Without executors, anyone at Google can run tests on ${it(testsOnly)}.`,
        primaryLabel: 'Remove executors',
        danger: true,
      },
    };
  }
  if (selfLoss > 0) {
    const isSeededDeviceLoss = kind === 'executors' || kind === 'device_other';
    return {
      ...flags,
      confirm: isSeededDeviceLoss
        ? {
            title: `Lose access to ${formatCountedNoun(selfLoss, 'device')}?`,
            message:
              selfLoss === 1
                ? 'This device has no saved config yet. Applying gives it one with its host\u2019s default owners, and you aren\u2019t one of them. An owner can add you.'
                : 'These devices have no saved config yet. Applying gives them one with their host\u2019s default owners, and you aren\u2019t one of them. An owner can add you.',
            primaryLabel: 'Apply',
            danger: true,
          }
        : {
            title: `Remove your own access to ${formatCountedNoun(selfLoss, noun)}?`,
            message: `You won\u2019t be able to change ${selfLoss === 1 ? `this ${noun}` : `these ${noun}s`}. ${isHost ? 'A host admin' : 'An owner'} can add you back.`,
            primaryLabel: 'Remove my access',
            danger: true,
          },
    };
  }
  return {...flags, confirm: null};
}

function isHostKind(kind: BulkV2AccessKind): boolean {
  return (
    kind === 'host_admins' ||
    kind === 'host_default_wifi' ||
    kind === 'host_other'
  );
}

function isOpensConfiguration(change: PublicAccessChange | undefined): boolean {
  return (
    change === 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION' ||
    change === 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS'
  );
}

function getPublicAccessCaution(
  change: PublicAccessChange | undefined,
  kind: BulkV2AccessKind,
  target: string,
  them: string,
): string {
  switch (change) {
    case 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION':
      return isHostKind(kind)
        ? `No host admins left. Anyone at Google could change ${target}.`
        : `No owners left. Anyone at Google could change ${target}.`;
    case 'PUBLIC_ACCESS_CHANGE_OPENS_CONFIGURATION_AND_TESTS': {
      const their = them === 'it' ? 'its' : 'their';
      return isHostKind(kind)
        ? `No host admins left. Anyone at Google could change ${target} and run tests on ${their} devices.`
        : `No owners left. Anyone at Google could change ${target} and run tests on ${them}.`;
    }
    case 'PUBLIC_ACCESS_CHANGE_OPENS_TESTS':
      return `No owners or executors left. Anyone at Google could run tests on ${target}.`;
    case 'PUBLIC_ACCESS_CHANGE_CLOSES':
      if (kind === 'executors') {
        return 'Open to everyone now. Only executors can run tests afterwards.';
      }
      return isHostKind(kind)
        ? `Open to everyone now. Only host admins can change ${target} afterwards.`
        : `Open to everyone now. Only owners and executors can use ${target} afterwards.`;
    case 'PUBLIC_ACCESS_CHANGE_UNSPECIFIED':
    case undefined:
      return '';
    default: {
      const exhaustive: never = change;
      return exhaustive;
    }
  }
}
