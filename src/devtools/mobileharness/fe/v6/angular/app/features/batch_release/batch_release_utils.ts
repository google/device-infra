/**
 * @fileoverview Pure helpers for the Batch Release Lab Server dialog: host
 * extraction, version role and count calculation, review bucket classification
 * and sorting, skipped-host grouping, error classification, and tracking URL
 * validation.
 */

import {
  DeployableVersion,
  HostLabServerReleaseState,
  HostReleasePreflightItem,
} from '../../core/models/host_action';
import {Row} from '../../core/models/search';
import {getErrorMessage} from '../../shared/utils/error_utils';

/** Maximum number of unique hosts accepted by a single batch release. */
export const MAX_BATCH_RELEASE_HOSTS = 200;

/** Host count above which Step 2 renders the inline host search field. */
export const REVIEW_SEARCH_THRESHOLD = 10;

/** Maximum concurrent host steps executed by the Legislator rollout. */
export const LEGISLATOR_MAX_CONCURRENCY = 100;

/** Default Release Server release name for MobileHarness Lab Server. */
export const DEFAULT_RELEASE_NAME = 'mobileharness_lab_server';

const INTEGRATION_VERSION = '9.99.9';
const GRPC_FAILED_PRECONDITION_CODE = 9;
const DIGITS_ONLY_PATTERN = /^\d+$/;
const FAILED_PRECONDITION_PATTERN = /\bFAILED_PRECONDITION\b/;
const SENTENCE_END_PATTERN = /[.!?]$/;
const TRAILING_STATE_PATTERN = /\(([A-Za-z]+)\)\.?$/;
const TRANSITION_STATES: ReadonlySet<string> = new Set([
  'Preparing',
  'Starting',
  'Draining',
  'Drained',
  'Stopping',
]);

const PERMISSION_DENIED_STATUS =
  'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED';
const ROLLOUT_IN_PROGRESS_STATUS =
  'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS';

/** Input data passed to `BatchReleaseDialog` via `MAT_DIALOG_DATA`. */
export interface BatchReleaseDialogData {
  readonly hostNames: readonly string[];
}

/** Result emitted when `BatchReleaseDialog` closes. */
export interface BatchReleaseDialogResult {
  readonly started: boolean;
}

/** Review bucket for a host relative to the selected target version. */
export type ReviewBucket = 'will_deploy' | 'already_running' | 'ineligible';

/** Change verb shown in the Step 2 `To deploy` table. */
export type DeployChangeKind = 'redeploy' | 'downgrade' | 'deploy' | 'upgrade';

/** Visual tone for a candidate version's channel badge. */
export type VersionRoleTone = 'latest' | 'backup' | 'integration';

/** Channel label and badge tone for a candidate Lab Server version. */
export interface VersionRoleInfo {
  readonly label: string;
  readonly tone: VersionRoleTone;
}

/** Status dot style for the `Release status` cell in Step 2 `To deploy`. */
export type ReleaseStatusDot = 'running' | 'error' | 'stopped' | 'unknown';

/** View model for one card in the Step 1 version radio group. */
export interface VersionRowViewModel {
  readonly index: number;
  readonly config: DeployableVersion;
  readonly roleLabel: string;
  readonly roleTone: VersionRoleTone;
  readonly deployCount: number;
  readonly deployCountNumber: string;
  readonly deployCountSuffix: string;
  readonly runningCount: number;
  readonly runningCountNumber: string;
  readonly runningCountSuffix: string;
  readonly isSelected: boolean;
}

/** View model for one row in the Step 2 `To deploy` bucket. */
export interface DeployRowViewModel {
  readonly host: HostReleasePreflightItem;
  readonly bucket: 'will_deploy';
  readonly stateOrder: number;
  readonly changeOrder: number;
  readonly currentVersionLabel: string;
  readonly currentVersionMuted: boolean;
  readonly releaseStatusLabel: string;
  readonly releaseStatusDot: ReleaseStatusDot;
  readonly releaseStatusTooltip: string;
  readonly changeKind: DeployChangeKind;
  readonly changeLabel: string;
  readonly changeIcon: string;
  readonly tooltip: string;
}

/** View model for one row in the Step 2 `Already running` bucket. */
export interface RunningRowViewModel {
  readonly host: HostReleasePreflightItem;
  readonly bucket: 'already_running';
  readonly currentVersionLabel: string;
  readonly currentVersionMuted: boolean;
}

/** View model for one ineligible host inside a grouped-reason list. */
export interface SkippedRowViewModel {
  readonly host: HostReleasePreflightItem;
  readonly bucket: 'ineligible';
  readonly sortOrder: number;
  readonly groupKey: string;
  readonly groupIcon: string;
  readonly groupTitle: string;
  readonly meta: string;
  readonly tooltip: string;
}

/** View model for one reason group in the skipped-host list. */
export interface SkippedGroupViewModel {
  readonly key: string;
  readonly sortOrder: number;
  readonly icon: string;
  readonly title: string;
  readonly countText: string;
  readonly guidance: string;
  readonly rows: readonly SkippedRowViewModel[];
}

/** Discriminated union of classified review rows. */
export type ReviewRowViewModel =
  | DeployRowViewModel
  | RunningRowViewModel
  | SkippedRowViewModel;

/** Grouped and sorted review rows for a chosen target version. */
export interface ReviewBuckets {
  readonly willDeploy: readonly DeployRowViewModel[];
  readonly alreadyRunning: readonly RunningRowViewModel[];
  readonly ineligible: readonly SkippedRowViewModel[];
}

declare interface RawHttpErrorStatus {
  readonly status?: unknown;
}

declare interface RawHttpErrorBody {
  readonly status?: unknown;
  readonly code?: unknown;
  readonly error?: RawHttpErrorStatus | null;
}

declare interface HttpErrorLike {
  readonly status?: unknown;
  readonly error?: RawHttpErrorBody | null;
  readonly cause?: unknown;
}

const RELEASE_STATE_LABELS: Record<HostLabServerReleaseState, string> = {
  'LAB_SERVER_RELEASE_STATE_UNSPECIFIED': '',
  'LAB_SERVER_RELEASE_STATE_RUNNING': 'Running',
  'LAB_SERVER_RELEASE_STATE_STARTING': 'Starting',
  'LAB_SERVER_RELEASE_STATE_ERROR': 'Error',
  'LAB_SERVER_RELEASE_STATE_DRAINING': 'Draining',
  'LAB_SERVER_RELEASE_STATE_DRAINED': 'Drained',
  'LAB_SERVER_RELEASE_STATE_STOPPING': 'Stopping',
  'LAB_SERVER_RELEASE_STATE_STOPPED': 'Stopped',
  'LAB_SERVER_RELEASE_STATE_UNKNOWN': '',
};

/**
 * Trims, drops blank entries, and deduplicates host names in first-seen order.
 */
export function normalizeHostNames(rawHostNames: Iterable<string>): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of rawHostNames) {
    const trimmed = raw.trim();
    if (!trimmed || seen.has(trimmed)) continue;
    seen.add(trimmed);
    result.push(trimmed);
  }
  return result;
}

/**
 * Extracts the host name from a Host Search row, preferring a host link target
 * and falling back to `row.id`.
 */
export function extractHostName(row: Pick<Row, 'id' | 'cells'>): string {
  for (const cell of row.cells ?? []) {
    const linkedHost = (cell.link?.target?.host?.hostName ?? '').trim();
    if (linkedHost) return linkedHost;
  }
  return (row.id ?? '').trim();
}

/**
 * Extracts unique non-empty host names from selected Host Search rows in
 * first-seen order.
 */
export function extractUniqueHostNames(
  rows: Iterable<Pick<Row, 'id' | 'cells'>>,
): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const row of rows) {
    const hostName = extractHostName(row);
    if (!hostName || seen.has(hostName)) continue;
    seen.add(hostName);
    result.push(hostName);
  }
  return result;
}

/** Compares two host names using case-insensitive, numeric-aware ordering. */
export function compareHostNames(a: string, b: string): number {
  return a.localeCompare(b, undefined, {numeric: true, sensitivity: 'base'});
}

/** Trims a version string and strips a single leading `v` or `V` before a digit. */
export function normalizeVersion(version: string): string {
  return version.trim().replace(/^[vV](?=\d)/, '');
}

/**
 * Compares two dot-separated numeric version strings, returning `1` when
 * `a > b`, `-1` when `a < b`, and `0` when equal or when either is non-numeric.
 */
export function compareSemver(a: string, b: string): number {
  const parsedA = parseSemver(a);
  const parsedB = parseSemver(b);
  if (!parsedA || !parsedB) return 0;
  const length = Math.max(parsedA.length, parsedB.length);
  for (let i = 0; i < length; i++) {
    const partA = parsedA[i] ?? 0;
    const partB = parsedB[i] ?? 0;
    if (partA !== partB) return partA > partB ? 1 : -1;
  }
  return 0;
}

/** Returns whether a candidate release is marked as the latest stable build. */
export function isLatestVersion(
  config: DeployableVersion | undefined,
): boolean {
  if (!config) return false;
  return config.status === 'LATEST' || config.status === 'LATEST_AND_CURRENT';
}

/** Returns whether a candidate release represents the integration build. */
export function isIntegrationVersion(
  config: DeployableVersion | undefined,
): boolean {
  if (!config) return false;
  return (
    normalizeVersion(config.version) === INTEGRATION_VERSION ||
    config.name.toLowerCase().includes('integration')
  );
}

/**
 * Returns the role label and badge tone for a candidate version, ranking backup
 * slots among non-latest, non-integration entries so catalog order changes do
 * not mislabel the first backup.
 */
export function getVersionRoleInfo(
  config: DeployableVersion,
  index: number,
  releaseConfigs: readonly DeployableVersion[],
): VersionRoleInfo {
  if (isLatestVersion(config)) {
    return {label: 'Latest stable', tone: 'latest'};
  }
  if (isIntegrationVersion(config)) {
    return {label: 'Integration', tone: 'integration'};
  }
  let backupRank = 0;
  const limit = Math.min(index, releaseConfigs.length);
  for (let i = 0; i < limit; i++) {
    const candidate = releaseConfigs[i];
    if (!isLatestVersion(candidate) && !isIntegrationVersion(candidate)) {
      backupRank += 1;
    }
  }
  return {
    label: backupRank >= 1 ? 'Secondary backup' : 'Backup',
    tone: 'backup',
  };
}

/**
 * Builds Step 1 version radio card view models with aligned deploy and
 * already-running host counts computed against the eligible host subset.
 */
export function buildVersionRows(
  releaseConfigs: readonly DeployableVersion[],
  eligibleHosts: readonly HostReleasePreflightItem[],
  selectedIndex: number,
): VersionRowViewModel[] {
  return releaseConfigs.map((config, index) => {
    const targetNormalized = normalizeVersion(config.version);
    let runningCount = 0;
    for (const host of eligibleHosts) {
      if (
        targetNormalized &&
        normalizeVersion(host.currentVersion) === targetNormalized &&
        host.labServerReleaseState === 'LAB_SERVER_RELEASE_STATE_RUNNING'
      ) {
        runningCount += 1;
      }
    }
    const deployCount = eligibleHosts.length - runningCount;
    const role = getVersionRoleInfo(config, index, releaseConfigs);
    return {
      index,
      config,
      roleLabel: role.label,
      roleTone: role.tone,
      deployCount,
      deployCountNumber: deployCount.toLocaleString(),
      deployCountSuffix:
        deployCount === 1 ? 'host to deploy' : 'hosts to deploy',
      runningCount,
      runningCountNumber: runningCount.toLocaleString(),
      runningCountSuffix:
        runningCount === 1 ? 'host already running' : 'hosts already running',
      isSelected: index === selectedIndex,
    };
  });
}

/**
 * Builds skipped-host rows sorted with actionable reasons first, then by
 * numeric-aware host name, without mutating `ineligibleHosts`.
 */
export function buildSkippedRows(
  ineligibleHosts: readonly HostReleasePreflightItem[],
): SkippedRowViewModel[] {
  return ineligibleHosts
    .map((host) => toSkippedRow(host))
    .sort(
      (a, b) =>
        a.sortOrder - b.sortOrder ||
        compareHostNames(a.host.hostName, b.host.hostName),
    );
}

/**
 * Groups skipped-host rows by ineligibility reason, sorted with actionable
 * reasons first and numeric-aware host names within each group.
 */
export function buildSkippedGroups(
  rows: readonly SkippedRowViewModel[],
): SkippedGroupViewModel[] {
  const byKey = new Map<
    string,
    {
      readonly key: string;
      readonly sortOrder: number;
      readonly icon: string;
      readonly title: string;
      readonly rows: SkippedRowViewModel[];
    }
  >();
  for (const row of rows) {
    let group = byKey.get(row.groupKey);
    if (!group) {
      group = {
        key: row.groupKey,
        sortOrder: row.sortOrder,
        icon: row.groupIcon,
        title: row.groupTitle,
        rows: [],
      };
      byKey.set(row.groupKey, group);
    }
    group.rows.push(row);
  }
  return Array.from(byKey.values())
    .sort(
      (a, b) => a.sortOrder - b.sortOrder || a.title.localeCompare(b.title),
    )
    .map((group) => {
      const sortedRows = [...group.rows].sort((a, b) =>
        compareHostNames(a.host.hostName, b.host.hostName),
      );
      return {
        key: group.key,
        sortOrder: group.sortOrder,
        icon: group.icon,
        title: group.title,
        countText: sortedRows.length.toLocaleString(),
        guidance: getSkippedGroupGuidance(group.key, sortedRows.length),
        rows: sortedRows,
      };
    });
}

/**
 * Classifies one preflight host against `targetConfig` into `will_deploy`,
 * `already_running`, or `ineligible`, matching server-side `RolloutSkippable`
 * convergence (only `RUNNING` hosts already on the target version are skipped).
 */
export function classifyHostForTarget(
  host: HostReleasePreflightItem,
  targetConfig: DeployableVersion | undefined,
): ReviewRowViewModel {
  if (host.eligibilityStatus !== 'HOST_RELEASE_ELIGIBILITY_STATUS_ELIGIBLE') {
    return toSkippedRow(host);
  }

  const rawVersion = host.currentVersion.trim();
  const targetVersion = targetConfig?.version.trim() ?? '';
  const targetNormalized = normalizeVersion(targetVersion);
  const sameVersion =
    Boolean(targetNormalized) &&
    normalizeVersion(rawVersion) === targetNormalized;
  const state = host.labServerReleaseState;
  const isRunning = state === 'LAB_SERVER_RELEASE_STATE_RUNNING';

  if (sameVersion && isRunning) {
    return {
      host,
      bucket: 'already_running',
      currentVersionLabel: rawVersion || 'Unknown',
      currentVersionMuted: !rawVersion,
    };
  }

  const releaseStatus = getReleaseStatusDisplay(state);

  const base = {
    host,
    bucket: 'will_deploy' as const,
    stateOrder: releaseStatus.stateOrder,
    currentVersionLabel: rawVersion || 'Unknown',
    currentVersionMuted: !rawVersion,
    releaseStatusLabel: releaseStatus.label,
    releaseStatusDot: releaseStatus.dot,
    releaseStatusTooltip: releaseStatus.tooltip,
  };

  if (sameVersion) {
    return {
      ...base,
      changeOrder: 0,
      changeKind: 'redeploy',
      changeLabel: 'Redeploy',
      changeIcon: 'refresh',
      tooltip: getRedeployTooltip(state),
    };
  }

  // 9.99.9 is a fixed integration sentinel rather than a comparable release,
  // so moving onto or off it is shown as a neutral Deploy.
  const targetIsIntegration = isIntegrationVersion(targetConfig);
  if (
    targetIsIntegration ||
    normalizeVersion(rawVersion) === INTEGRATION_VERSION
  ) {
    return {
      ...base,
      changeOrder: 2,
      changeKind: 'deploy',
      changeLabel: 'Deploy',
      changeIcon: 'download',
      tooltip: targetIsIntegration
        ? `Deploys integration build ${targetVersion}.`
        : `Deploys Lab Server ${targetVersion} over integration build ${rawVersion}.`,
    };
  }

  const comparison = compareSemver(targetVersion, rawVersion);
  if (comparison < 0) {
    return {
      ...base,
      changeOrder: 1,
      changeKind: 'downgrade',
      changeLabel: 'Downgrade',
      changeIcon: 'arrow_downward',
      tooltip: `Downgrades Lab Server from ${rawVersion} to ${targetVersion}.`,
    };
  }
  if (comparison > 0) {
    return {
      ...base,
      changeOrder: 3,
      changeKind: 'upgrade',
      changeLabel: 'Upgrade',
      changeIcon: 'arrow_upward',
      tooltip: `Upgrades Lab Server from ${rawVersion} to ${targetVersion}.`,
    };
  }
  return {
    ...base,
    changeOrder: 2,
    changeKind: 'deploy',
    changeLabel: 'Deploy',
    changeIcon: 'download',
    tooltip: `Deploys Lab Server ${targetVersion}.`,
  };
}

/**
 * Classifies `hosts` against `targetConfig` and returns each bucket sorted for
 * Step 2 review without mutating the input array.
 */
export function buildReviewBuckets(
  hosts: readonly HostReleasePreflightItem[],
  targetConfig: DeployableVersion | undefined,
): ReviewBuckets {
  const willDeploy: DeployRowViewModel[] = [];
  const alreadyRunning: RunningRowViewModel[] = [];
  const ineligible: SkippedRowViewModel[] = [];
  for (const host of hosts) {
    const row = classifyHostForTarget(host, targetConfig);
    switch (row.bucket) {
      case 'will_deploy':
        willDeploy.push(row);
        break;
      case 'already_running':
        alreadyRunning.push(row);
        break;
      case 'ineligible':
        ineligible.push(row);
        break;
      default:
        assertNever(row);
    }
  }
  willDeploy.sort(
    (a, b) =>
      a.stateOrder - b.stateOrder ||
      a.changeOrder - b.changeOrder ||
      compareHostNames(a.host.hostName, b.host.hostName),
  );
  alreadyRunning.sort((a, b) =>
    compareHostNames(a.host.hostName, b.host.hostName),
  );
  ineligible.sort(
    (a, b) =>
      a.sortOrder - b.sortOrder ||
      compareHostNames(a.host.hostName, b.host.hostName),
  );
  return {willDeploy, alreadyRunning, ineligible};
}

/** Formats the lead sentence when zero selected hosts can be released. */
export function formatAllIneligibleSentence(totalCount: number): string {
  if (totalCount === 0) return 'No hosts were selected.';
  if (totalCount === 1) return "The selected host can't be released.";
  if (totalCount === 2) return 'Neither selected host can be released.';
  return `None of the ${totalCount.toLocaleString()} selected hosts can be released.`;
}

/**
 * Formats the Step 2 hint line when zero hosts will be deployed for
 * `targetVersion`.
 */
export function formatNothingToDeployMessage(
  alreadyRunningCount: number,
  ineligibleCount: number,
  targetVersion: string,
): string {
  if (ineligibleCount > 0) {
    const hostNoun = alreadyRunningCount === 1 ? 'host' : 'hosts';
    const runVerb = alreadyRunningCount === 1 ? 'runs' : 'run';
    return `${alreadyRunningCount.toLocaleString()} selected ${hostNoun} already ${runVerb} ${targetVersion}, and ${ineligibleCount.toLocaleString()} can't be released. Nothing will be deployed.`;
  }
  if (alreadyRunningCount === 1) {
    return `The selected host already runs ${targetVersion}. Nothing will be deployed.`;
  }
  if (alreadyRunningCount === 2) {
    return `Both selected hosts already run ${targetVersion}. Nothing will be deployed.`;
  }
  return `All ${alreadyRunningCount.toLocaleString()} selected hosts already run ${targetVersion}. Nothing will be deployed.`;
}

/**
 * Appends `sentence` after `base`, inserting a period when `base` lacks one.
 */
export function appendSentence(base: string, sentence: string): string {
  const trimmed = base.trim();
  if (!trimmed) return sentence;
  const separator = SENTENCE_END_PATTERN.test(trimmed) ? ' ' : '. ';
  return `${trimmed}${separator}${sentence}`;
}

/**
 * Returns whether an HTTP or wrapped `rxResource` error represents a
 * `FAILED_PRECONDITION` response from ESF or Envoy gRPC-JSON transcoding.
 */
export function isFailedPreconditionError(err: unknown): boolean {
  if (err == null || typeof err !== 'object') {
    return false;
  }
  const rawErr = err as HttpErrorLike;
  const httpErr =
    rawErr.error == null &&
    rawErr.cause != null &&
    typeof rawErr.cause === 'object'
      ? (rawErr.cause as HttpErrorLike)
      : rawErr;
  const body = httpErr.error;
  if (body != null && typeof body === 'object') {
    if (
      body.error != null &&
      typeof body.error === 'object' &&
      body.error.status === 'FAILED_PRECONDITION'
    ) {
      return true;
    }
    if (body.status === 'FAILED_PRECONDITION') {
      return true;
    }
    if (body.code === GRPC_FAILED_PRECONDITION_CODE) {
      return true;
    }
  }
  return (
    httpErr.status === 400 &&
    FAILED_PRECONDITION_PATTERN.test(getErrorMessage(err, ''))
  );
}

/**
 * Validates that `raw` is an absolute `http:` or `https:` URL and returns its
 * serialized form, or an empty string for empty, relative, malformed, or
 * non-HTTP(S) URLs (such as `javascript:`).
 */
export function toSafeHttpUrl(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return '';
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
      return '';
    }
    return parsed.hostname ? parsed.toString() : '';
  } catch {
    return '';
  }
}

function getReleaseStatusDisplay(state: HostLabServerReleaseState): {
  readonly label: string;
  readonly dot: ReleaseStatusDot;
  readonly stateOrder: number;
  readonly tooltip: string;
} {
  switch (state) {
    case 'LAB_SERVER_RELEASE_STATE_ERROR':
      return {
        label: 'Error',
        dot: 'error',
        stateOrder: 0,
        tooltip:
          'Daemon Server reported a Lab Server release error (process exited, or start, drain, or stop failed).',
      };
    case 'LAB_SERVER_RELEASE_STATE_STOPPED':
      return {
        label: 'Stopped',
        dot: 'stopped',
        stateOrder: 1,
        tooltip: 'Daemon Server reports Lab Server is stopped on this host.',
      };
    case 'LAB_SERVER_RELEASE_STATE_RUNNING':
      return {
        label: 'Running',
        dot: 'running',
        stateOrder: 3,
        tooltip: 'Daemon Server reports Lab Server is running on this host.',
      };
    default: {
      const label = RELEASE_STATE_LABELS[state] ?? '';
      if (label) {
        return {
          label,
          dot: 'stopped',
          stateOrder: 2,
          tooltip: `Daemon Server reports Lab Server is ${label.toLowerCase()} on this host.`,
        };
      }
      return {
        label: 'Unknown',
        dot: 'unknown',
        stateOrder: 2,
        tooltip:
          'Lab Server release status reported by Daemon Server is unknown.',
      };
    }
  }
}

function getRedeployTooltip(state: HostLabServerReleaseState): string {
  if (state === 'LAB_SERVER_RELEASE_STATE_ERROR') {
    return 'Lab Server is in Error state and will be redeployed.';
  }
  if (state === 'LAB_SERVER_RELEASE_STATE_STOPPED') {
    return 'Lab Server is stopped and will be redeployed on this version.';
  }
  return 'Lab Server state is unknown and will be redeployed on this version.';
}

function getSkippedGroupGuidance(groupKey: string, count: number): string {
  if (groupKey === PERMISSION_DENIED_STATUS) {
    return `Request the mobileharness.labdefaultdevice.config permission to release ${count === 1 ? 'this host' : 'these hosts'}.`;
  }
  if (groupKey === ROLLOUT_IN_PROGRESS_STATUS) {
    return 'Wait for the current rollout to finish, then try again.';
  }
  return '';
}

function extractTransitionState(host: HostReleasePreflightItem): string {
  // The BFF maps upstream PREPARING to STARTING in the enum while preserving
  // "(Preparing)" at the end of ineligibilityReason.
  const reason = (host.ineligibilityReason ?? '').trim();
  const match = TRAILING_STATE_PATTERN.exec(reason);
  if (match && TRANSITION_STATES.has(match[1])) {
    return match[1];
  }
  const stateLabel = RELEASE_STATE_LABELS[host.labServerReleaseState] ?? '';
  return TRANSITION_STATES.has(stateLabel) ? stateLabel : '';
}

function toSkippedRow(host: HostReleasePreflightItem): SkippedRowViewModel {
  const status = host.eligibilityStatus;
  const backendReason = (host.ineligibilityReason ?? '').trim();
  switch (status) {
    case PERMISSION_DENIED_STATUS:
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 0,
        groupKey: status,
        groupIcon: 'lock',
        groupTitle: 'Missing release permission',
        meta: '',
        tooltip: backendReason,
      };
    case 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_DAEMON_NOT_RUNNING':
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 1,
        groupKey: status,
        groupIcon: 'power_off',
        groupTitle: "Daemon Server isn't running",
        meta: '',
        tooltip: backendReason,
      };
    case ROLLOUT_IN_PROGRESS_STATUS:
      // Leave meta empty when no transition state is reported: a host listed
      // in a top-level active rollout may be queued or already past its step.
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 2,
        groupKey: status,
        groupIcon: 'sync',
        groupTitle: 'Another rollout is in progress',
        meta: extractTransitionState(host),
        tooltip: backendReason,
      };
    case 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_NOT_FOUND':
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 3,
        groupKey: status,
        groupIcon: 'search_off',
        groupTitle: 'Host not found',
        meta: '',
        tooltip: backendReason,
      };
    case 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_UNSUPPORTED_HOST_TYPE':
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 4,
        groupKey: status,
        groupIcon: 'block',
        groupTitle: "Lab Server release isn't supported on this host type",
        meta: '',
        tooltip: backendReason,
      };
    case 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB':
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 5,
        groupKey: status,
        groupIcon: 'domain',
        groupTitle: 'Core Lab hosts are managed centrally',
        meta: '',
        tooltip: backendReason,
      };
    case 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_FUSION_LAB':
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 6,
        groupKey: status,
        groupIcon: 'hub',
        groupTitle: "Fusion Lab hosts don't run MobileHarness Lab Server",
        meta: '',
        tooltip: backendReason,
      };
    default: {
      const title = backendReason || "Can't be released";
      return {
        host,
        bucket: 'ineligible',
        sortOrder: 7,
        groupKey: `other:${title}`,
        groupIcon: 'info',
        groupTitle: title,
        meta: '',
        tooltip: backendReason,
      };
    }
  }
}

function parseSemver(version: string): number[] | null {
  const clean = normalizeVersion(version);
  if (!clean) return null;
  const parts = clean.split('.');
  if (parts.length < 2) return null;
  const numbers: number[] = [];
  for (const part of parts) {
    if (!DIGITS_ONLY_PATTERN.test(part)) return null;
    const parsed = Number(part);
    if (!Number.isSafeInteger(parsed)) return null;
    numbers.push(parsed);
  }
  return numbers;
}

function assertNever(value: never): never {
  throw new Error(`Unhandled review bucket: ${String(value)}`);
}
