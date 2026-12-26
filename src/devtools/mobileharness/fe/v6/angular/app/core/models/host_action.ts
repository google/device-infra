import {ActionButtonState} from './action_common';


/**
 * Represents the state of action buttons for a host.
 */
export declare interface HostActions {
  readonly configuration: ActionButtonState;
  readonly debug: ActionButtonState;
  readonly decommission: ActionButtonState;
  readonly advancedOperations: ActionButtonState;
}

/**
 * Represents the state of action buttons for a device.
 */
export declare interface LabServerActions {
  readonly release: ActionButtonState;
  readonly start: ActionButtonState;
  readonly restart: ActionButtonState;
  readonly stop: ActionButtonState;
}

/**
 * Data required to render the host detail page header and action bar.
 */
export declare interface HostHeaderInfo {
  readonly hostName: string;
  readonly actions: HostActions;
}

/**
 * Result of diagnostic command collection.
 */
export declare interface GetHostDebugInfoResponse {
  readonly results: CommandResult[];
  readonly timestamp: string;
}

/**
 * Result of a single diagnostic command.
 */
export declare interface CommandResult {
  readonly command: string;
  readonly stdout: string;
  readonly stderr: string;
}

/**
 * Represents a popular or recommended pass-through flag.
 */
export declare interface PopularFlag {
  readonly name: string;
  readonly description: string;
  readonly cmd: string;
}

/**
 * Response for GetPopularFlags API.
 */
export declare interface GetPopularFlagsResponse {
  readonly flags: PopularFlag[];
}

/**
 * Response for PreflightLabServerRelease API.
 */
export declare interface PreflightLabServerReleaseResponse {
  readonly permissionDenied?: PermissionDenied;
  readonly ready?: ReleaseReady;
}

/**
 * No deploy permission.
 */
export declare interface PermissionDenied {}

/**
 * All checks passed. Here are the available versions to deploy.
 */
export declare interface ReleaseReady {
  readonly versions: DeployableVersion[];
}

/**
 * Action type for lifecycle preflight check.
 */
export type LifecycleActionType = 'START' | 'RESTART' | 'STOP';

/**
 * Response for PreflightLabServerLifecycle API.
 */
export declare interface PreflightLabServerLifecycleResponse {
  readonly permissionDenied?: PermissionDenied;
  readonly actionUnavailable?: ActionUnavailable;
  readonly versionIssue?: VersionIssue;
  readonly ready?: ActionReady;
}

/**
 * The action is not available under the current Activity.
 */
export declare interface ActionUnavailable {
  readonly actualActivity: string;
}

/**
 * Version issue type.
 */
export type VersionIssueType =
  | 'TYPE_UNSPECIFIED'
  | 'NO_VERSION_RECORD'
  | 'CURRENT_VERSION_UNAVAILABLE';

/**
 * Version is unavailable; user needs to select a version before proceeding.
 */
export declare interface VersionIssue {
  readonly type: VersionIssueType;
  readonly currentVersion: string;
  readonly availableVersions: DeployableVersion[];
}

/**
 * All checks passed. Ready to proceed.
 */
export declare interface ActionReady {
  readonly actualActivity: string;
}

/**
 * Represents the status of a Lab Server release.
 */
export type ReleaseStatus =
  | 'LATEST'
  | 'CURRENT'
  | 'LATEST_AND_CURRENT'
  | 'VERSION_STATUS_UNSPECIFIED'
  | '';

/**
 * Configuration for a specific Lab Server release.
 */
export declare interface DeployableVersion {
  readonly name: string;
  readonly version: string;
  readonly status: ReleaseStatus;
  readonly buildTime: string;
  readonly ports?: ReleasePort[];
  readonly releaseDetails?: ReleaseDetails;
  readonly releaseName?: string;
}

/**
 * Port configuration for a release.
 */
export declare interface ReleasePort {
  readonly protocol: string;
  readonly portNumber: number;
}

/**
 * Details about a specific release.
 */
export declare interface ReleaseDetails {
  readonly changeLogs?: ChangeLogGroup[];
  readonly files?: FileRecord[];
  readonly syncCommands?: CommandRecord[];
  readonly asyncCommands?: CommandRecord[];
}

/**
 * Represents a group of changes or bugs related to a release.
 */
export declare interface ChangeLogGroup {
  readonly name: string;
  readonly items: ChangeLogItem[];
}

/**
 * Represents a single change record or bug record for a release.
 */
export declare interface ChangeLogItem {
  readonly change?: ChangeRecord;
  readonly bug?: BugRecord;
}

/**
 * Represents a single change record for a release.
 */
export declare interface ChangeRecord {
  readonly cl: number;
  readonly author: string;
  readonly text: string;
  readonly bugs: number[];
}

/**
 * Represents a single bug record for a release.
 */
export declare interface BugRecord {
  readonly bug: number;
  readonly text: string;
}

/**
 * Represents a single file record for a release.
 */
export declare interface FileRecord {
  readonly name: string;
  readonly path: string;
}

/**
 * Represents a single command record for a release.
 */
export declare interface CommandRecord {
  readonly name: string;
  readonly command: string;
}

/**
 * Response for DecommissionHost API.
 */
export declare interface DecommissionHostResponse {}

/**
 * Response for UpdatePassThroughFlags API.
 */
export declare interface UpdatePassThroughFlagsResponse {
  readonly success: boolean;
  readonly error?: {
    readonly code:
      | 'CODE_UNSPECIFIED'
      | 'PERMISSION_DENIED'
      | 'INVALID_FLAGS'
      | 'HOST_NOT_FOUND'
      | 'WARPGATE_ERROR'
      | 'UNKNOWN';
    readonly message?: string;
  };
}

/**
 * Response for those rollout action
 */
export declare interface RolloutResponse {
  readonly trackingUrl: string;
}

/**
 * Response for ReleaseLabServer API.
 */
export declare interface ReleaseLabServerResponse extends RolloutResponse {}

/**
 * Response for StartLabServer API.
 */
export declare interface StartLabServerResponse extends RolloutResponse {}

/**
 * Response for RestartLabServer API.
 */
export declare interface RestartLabServerResponse extends RolloutResponse {}

/**
 * Response for StopLabServer API.
 */
export declare interface StopLabServerResponse extends RolloutResponse {}

/**
 * Request for ReleaseLabServer API.
 */
export declare interface ReleaseLabServerRequest {
  readonly version: string;
  readonly flags?: string;
  readonly releaseName?: string;
}

/**
 * Response for RunTroubleshootScript API.
 */
export declare interface RunTroubleshootScriptResponse {
  readonly exitCode?: number;
  readonly stdout: string;
  readonly stderr: string;
}

/**
 * Troubleshoot script types.
 */
export type TroubleshootScript = 'UNKNOWN' | 'RESET_USB_HUB';

/**
 * Represents an individual dynamic troubleshoot action model.
 */
export declare interface TroubleshootScriptAction {
  readonly script: TroubleshootScript;
  readonly displayName: string;
  readonly description: string;
  readonly enabled: boolean;
  readonly constraintTooltip: string;
}

/**
 * Response for ListTroubleshootScripts API.
 */
export declare interface ListTroubleshootScriptsResponse {
  readonly actions: TroubleshootScriptAction[];
}

/**
 * Semantic state of Lab Server release status.
 * Frontend uses this to determine icon, color, and spinning animation.
 */
export type LabServerReleaseState =
  | 'LAB_SERVER_RELEASE_STATE_RUNNING'
  | 'LAB_SERVER_RELEASE_STATE_STARTING'
  | 'LAB_SERVER_RELEASE_STATE_ERROR'
  | 'LAB_SERVER_RELEASE_STATE_DRAINING'
  | 'LAB_SERVER_RELEASE_STATE_DRAINED'
  | 'LAB_SERVER_RELEASE_STATE_STOPPING'
  | 'LAB_SERVER_RELEASE_STATE_STOPPED'
  | 'LAB_SERVER_RELEASE_STATE_UNKNOWN';

/**
 * Semantic state of Lab Server release status for batch release preflight.
 */
export type HostLabServerReleaseState =
  | LabServerReleaseState
  | 'LAB_SERVER_RELEASE_STATE_UNSPECIFIED';

/**
 * Eligibility status of a single host in a batch Lab Server release.
 */
export type HostReleaseEligibilityStatus =
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_UNSPECIFIED'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_ELIGIBLE'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_CORE_LAB'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_FUSION_LAB'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_DAEMON_NOT_RUNNING'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_ROLLOUT_IN_PROGRESS'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_PERMISSION_DENIED'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_NOT_FOUND'
  | 'HOST_RELEASE_ELIGIBILITY_STATUS_INELIGIBLE_UNSUPPORTED_HOST_TYPE';

/**
 * Per-host preflight result for BatchPreflightLabServerRelease.
 */
export declare interface HostReleasePreflightItem {
  readonly hostName: string;
  readonly labType: string;
  readonly currentVersion: string;
  readonly labServerReleaseState: HostLabServerReleaseState;
  readonly eligibilityStatus: HostReleaseEligibilityStatus;
  readonly ineligibilityReason?: string;
}

/**
 * Request for BatchPreflightLabServerRelease API.
 */
export declare interface BatchPreflightLabServerReleaseRequest {
  readonly hostNames: string[];
  readonly universe?: string;
}

/**
 * Response for BatchPreflightLabServerRelease API.
 */
export declare interface BatchPreflightLabServerReleaseResponse {
  readonly enabled: boolean;
  readonly releaseConfigs: DeployableVersion[];
  readonly hosts: HostReleasePreflightItem[];
}

/**
 * Request for BatchReleaseLabServers API.
 */
export declare interface BatchReleaseLabServersRequest {
  readonly hostNames: string[];
  readonly version: string;
  readonly releaseName?: string;
  readonly universe?: string;
}

/**
 * Response for BatchReleaseLabServers API.
 */
export declare interface BatchReleaseLabServersResponse
  extends RolloutResponse {}

