import {Injectable, inject} from '@angular/core';

import {
  CommonParamsService,
  CommonQueryParamKey,
} from './common_params_service';
import {Environment} from './environment';

/**
 * Names of the comma-separated `force_ready` common query parameter that this
 * app knows. The names are trimmed and case-insensitive; other names (e.g.
 * `search`, used by the ATS page embedding this app) are ignored here.
 */
enum ForceReadyFeature {
  /**
   * The device configuration features: the bulk dimension configuration
   * action, and the host / device Configuration buttons.
   */
  CONFIG = 'config',
  /**
   * The redesigned 1P configuration dialogs and bulk configuration wizards in
   * the Google-internal build.
   */
  INTERNAL_CONFIG_V2 = '1p_config_v2',
  /**
   * The batch Lab Server release action on the Google-internal host search
   * selection toolbar.
   */
  BATCH_RELEASE = 'batch_release',
}

/**
 * Service answering whether a frontend feature is enabled for the current
 * session, so that components only ask "is feature X on?" instead of
 * interpreting raw query parameters themselves.
 *
 * Features that are still under development are hidden from end users and
 * opened to developers through the `force_ready` common query parameter
 * captured by {@link CommonParamsService}, e.g. `force_ready=config`;
 * `force_all_ready` is the global switch implying every feature. Like the
 * common query parameters, the answers are fixed for the SPA's lifetime (until
 * a full page reload). Graduating a feature to general availability only
 * requires its method here to stop consulting the flags, for every build or
 * only for the Google-internal one.
 */
@Injectable({providedIn: 'root'})
export class FeatureEnablementService {
  private readonly commonParamsService = inject(CommonParamsService);
  private readonly environment = inject(Environment);

  /** Names listed in `force_ready`, captured once for the SPA's lifetime. */
  private readonly forceReadyNames: ReadonlySet<string> = new Set(
    (this.commonParamsService.getParam('force_ready') ?? '')
      .split(',')
      .map((name) => name.trim().toLowerCase()),
  );

  /** Whether the `force_all_ready` global switch is on, read once. */
  private readonly isForceAllReady = this.isFlagActive('force_all_ready');

  /**
   * Whether the bulk Wi-Fi configuration action (Configure Wi-Fi for the
   * selected devices, on the device search page and in the Devices table of
   * the host detail page) is enabled: Google-internal build only. In ATS (OSS
   * build), Wi-Fi is configured per host, so devices have no such action.
   */
  isBulkWifiConfigEnabled(): boolean {
    return this.environment.isGoogleInternal();
  }

  /**
   * Whether the bulk dimension configuration action (the Configure menu for
   * the selected devices, in the same places as the Wi-Fi one) is enabled:
   * always in the Google-internal build, where it's launched; with
   * `force_ready=config` in the OSS build.
   */
  isBulkDimensionConfigEnabled(): boolean {
    return (
      this.environment.isGoogleInternal() ||
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Whether a dimension chosen in the Configure menu of the selected devices
   * opens the bulk dimension wizard (Choose action and Review) instead of the
   * bulk dimension dialog of the Google-internal build: in the OSS build
   * (ATS), with `force_ready=config`.
   */
  isBulkDimensionWizardEnabled(): boolean {
    return (
      !this.environment.isGoogleInternal() &&
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Whether the bulk host Wi-Fi configuration action (Configure Wi-Fi for the
   * selected hosts, on the host search page) is enabled. Host-level Wi-Fi is
   * an ATS feature, so it is never enabled in the Google-internal build; in
   * the OSS build it needs `force_ready=config`.
   */
  isBulkHostWifiConfigEnabled(): boolean {
    return (
      !this.environment.isGoogleInternal() &&
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Whether the Configuration button of the host detail page opens the
   * Configure Wi-Fi dialog of the host instead of the host configuration
   * dialog. Host-level Wi-Fi is an ATS feature, so never in the
   * Google-internal build; in the OSS build it needs `force_ready=config`,
   * like the Configuration button itself.
   */
  isHostWifiConfigEnabled(): boolean {
    return (
      !this.environment.isGoogleInternal() &&
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Whether the Configuration button of the host detail page is enabled:
   * always in the Google-internal build, where the backend decides; with
   * `force_ready=config` in the OSS build.
   */
  isHostConfigEnabled(): boolean {
    return (
      this.environment.isGoogleInternal() ||
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Whether the device Configuration action is enabled, i.e. the Configuration
   * button of the device detail page and the per-device Configuration action
   * in the Devices table of the host detail page: always in the
   * Google-internal build, where the backend decides; with
   * `force_ready=config` in the OSS build.
   */
  isDeviceConfigEnabled(): boolean {
    return (
      this.environment.isGoogleInternal() ||
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Whether the ATS Device config template dialog entry point on the device
   * search results toolbar is enabled: ATS (OSS) build only, gated behind
   * `force_ready=config` (or `force_all_ready`).
   */
  isDeviceConfigTemplateEnabled(): boolean {
    return (
      !this.environment.isGoogleInternal() &&
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Whether the device Configuration action edits only the dimensions of the
   * device, in the Device configuration dialog, instead of the whole device
   * configuration: ATS (OSS) build only, gated behind `force_ready=config`
   * (or `force_all_ready`) like the device Configuration action itself.
   */
  isDeviceDimensionsConfigEnabled(): boolean {
    return (
      !this.environment.isGoogleInternal() &&
      this.isForceReady(ForceReadyFeature.CONFIG)
    );
  }

  /**
   * Returns whether the redesigned 1P configuration UI (single-device and
   * single-host configuration dialogs and bulk configuration wizards) is
   * enabled: Google-internal build only, gated behind
   * `force_ready=1p_config_v2` (or `force_all_ready`).
   */
  isInternalConfigV2Enabled(): boolean {
    return (
      this.environment.isGoogleInternal() &&
      this.isForceReady(ForceReadyFeature.INTERNAL_CONFIG_V2)
    );
  }

  /**
   * Whether the batch Lab Server release action on the host search selection
   * toolbar is enabled: Google-internal build only, gated behind
   * `force_ready=batch_release` (or `force_all_ready`).
   */
  isBatchReleaseLabServerEnabled(): boolean {
    return (
      this.environment.isGoogleInternal() &&
      this.isForceReady(ForceReadyFeature.BATCH_RELEASE)
    );
  }

  /**
   * Whether `force_ready` lists the given feature, or the `force_all_ready`
   * global switch is on.
   */
  private isForceReady(feature: ForceReadyFeature): boolean {
    return this.isForceAllReady || this.forceReadyNames.has(feature);
  }

  /**
   * A flag is active when present with any value other than '', '0' or
   * 'false' (case-insensitive), e.g. `=true` or `=1`. This mirrors how
   * `force_all_ready` is interpreted by the forceReadyInterceptor.
   */
  private isFlagActive(key: CommonQueryParamKey): boolean {
    const val = this.commonParamsService.getParam(key);
    return val !== null && !['', '0', 'false'].includes(val.toLowerCase());
  }
}
