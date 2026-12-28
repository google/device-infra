import {TestBed} from '@angular/core/testing';

import {CommonParamsService} from './common_params_service';
import {Environment} from './environment';
import {FeatureEnablementService} from './feature_enablement_service';

describe('FeatureEnablementService', () => {
  /**
   * Creates the service on top of the given captured common params, for the
   * Google-internal build or the OSS build.
   */
  function createService(
    commonParams: Record<string, string>,
    {isGoogleInternal = false}: {isGoogleInternal?: boolean} = {},
  ): FeatureEnablementService {
    // Allow several services to be created within a single spec.
    TestBed.resetTestingModule();
    const mockCommonParamsService = jasmine.createSpyObj<CommonParamsService>(
      'CommonParamsService',
      ['getParam'],
    );
    mockCommonParamsService.getParam.and.callFake(
      (key: string) => commonParams[key] ?? null,
    );
    const mockEnvironment = jasmine.createSpyObj<Environment>('Environment', [
      'isGoogleInternal',
    ]);
    mockEnvironment.isGoogleInternal.and.returnValue(isGoogleInternal);
    TestBed.configureTestingModule({
      providers: [
        FeatureEnablementService,
        {provide: CommonParamsService, useValue: mockCommonParamsService},
        {provide: Environment, useValue: mockEnvironment},
      ],
    });
    return TestBed.inject(FeatureEnablementService);
  }

  /** Returns the answers of all the feature functions of a service. */
  function featuresOf(service: FeatureEnablementService) {
    return {
      bulkWifi: service.isBulkWifiConfigEnabled(),
      bulkHostWifi: service.isBulkHostWifiConfigEnabled(),
      bulkDimension: service.isBulkDimensionConfigEnabled(),
      bulkDimensionWizard: service.isBulkDimensionWizardEnabled(),
      host: service.isHostConfigEnabled(),
      device: service.isDeviceConfigEnabled(),
      deviceConfigTemplate: service.isDeviceConfigTemplateEnabled(),
      deviceDimensions: service.isDeviceDimensionsConfigEnabled(),
      hostWifi: service.isHostWifiConfigEnabled(),
      internalConfigV2: service.isInternalConfigV2Enabled(),
      batchRelease: service.isBatchReleaseLabServerEnabled(),
    };
  }

  const INTERNAL_ENABLED = {
    bulkWifi: true,
    bulkDimension: true,
    bulkDimensionWizard: false,
    host: true,
    device: true,
    deviceConfigTemplate: false,
    deviceDimensions: false,
    hostWifi: false,
    bulkHostWifi: false,
    internalConfigV2: false,
    batchRelease: false,
  };

  // Bulk Wi-Fi stays off: in ATS, Wi-Fi is configured per host.
  const OSS_ALL_ENABLED = {
    bulkWifi: false,
    bulkDimension: true,
    bulkDimensionWizard: true,
    host: true,
    device: true,
    deviceConfigTemplate: true,
    deviceDimensions: true,
    hostWifi: true,
    bulkHostWifi: true,
    internalConfigV2: false,
    batchRelease: false,
  };

  const ALL_DISABLED = {
    bulkWifi: false,
    bulkDimension: false,
    bulkDimensionWizard: false,
    host: false,
    device: false,
    deviceConfigTemplate: false,
    deviceDimensions: false,
    hostWifi: false,
    bulkHostWifi: false,
    internalConfigV2: false,
    batchRelease: false,
  };

  describe('in the Google-internal build', () => {
    it('should turn on internal configuration features and keep ATS device config template off without any force flag', () => {
      expect(featuresOf(createService({}, {isGoogleInternal: true}))).toEqual(
        INTERNAL_ENABLED,
      );
    });

    it('should keep internal configuration features on and ATS device config template off with force_ready=config', () => {
      expect(
        featuresOf(
          createService({'force_ready': 'config'}, {isGoogleInternal: true}),
        ),
      ).toEqual(INTERNAL_ENABLED);
    });

    it('should turn on internal config v2 with force_ready=1p_config_v2', () => {
      expect(
        featuresOf(
          createService(
            {'force_ready': '1p_config_v2'},
            {isGoogleInternal: true},
          ),
        ),
      ).toEqual({...INTERNAL_ENABLED, internalConfigV2: true});
    });

    it('should accept 1p_config_v2 among other names, ignoring surrounding whitespace and case', () => {
      expect(
        featuresOf(
          createService(
            {'force_ready': 'search, 1P_CONFIG_V2 '},
            {isGoogleInternal: true},
          ),
        ),
      ).toEqual({...INTERNAL_ENABLED, internalConfigV2: true});
    });

    it('turns on batch release with force_ready=batch_release, ignoring whitespace and case', () => {
      expect(
        featuresOf(
          createService(
            {'force_ready': 'config, Batch_Release '},
            {isGoogleInternal: true},
          ),
        ),
      ).toEqual({...INTERNAL_ENABLED, batchRelease: true});
    });

    it('should turn on internal config v2 and batch release and keep ATS features off with force_all_ready', () => {
      expect(
        featuresOf(
          createService({'force_all_ready': 'true'}, {isGoogleInternal: true}),
        ),
      ).toEqual({
        ...INTERNAL_ENABLED,
        internalConfigV2: true,
        batchRelease: true,
      });
    });
  });

  describe('in the OSS build', () => {
    it('should keep every configuration feature off without any force flag', () => {
      expect(featuresOf(createService({}))).toEqual(ALL_DISABLED);
      expect(featuresOf(createService({'debug': 'true'}))).toEqual(
        ALL_DISABLED,
      );
    });

    it('should turn on every configuration feature with force_ready=config', () => {
      expect(featuresOf(createService({'force_ready': 'config'}))).toEqual(
        OSS_ALL_ENABLED,
      );
    });

    it('should accept config among other names, ignoring surrounding whitespace and case', () => {
      expect(
        featuresOf(createService({'force_ready': 'search, Config '})),
      ).toEqual(OSS_ALL_ENABLED);
    });

    it('should keep every configuration feature off with force_ready=1p_config_v2', () => {
      expect(
        featuresOf(createService({'force_ready': '1p_config_v2'})),
      ).toEqual(ALL_DISABLED);
    });

    it('should ignore the force_ready names it does not know', () => {
      expect(
        featuresOf(createService({'force_ready': 'search,configs'})),
      ).toEqual(ALL_DISABLED);
    });

    it('should turn on every configuration feature with the force_all_ready global switch', () => {
      expect(featuresOf(createService({'force_all_ready': 'true'}))).toEqual(
        OSS_ALL_ENABLED,
      );
    });

    it('keeps batch release off with force_ready=batch_release', () => {
      expect(
        featuresOf(createService({'force_ready': 'batch_release'})),
      ).toEqual(ALL_DISABLED);
    });

    it('should ignore the removed force_bulk_config_ready flag', () => {
      expect(
        featuresOf(createService({'force_bulk_config_ready': 'true'})),
      ).toEqual(ALL_DISABLED);
    });
  });

  describe('force_all_ready', () => {
    it('should treat any value other than empty, 0 or false as active, case-insensitively', () => {
      for (const value of ['1', 'yes', 'TRUE']) {
        expect(featuresOf(createService({'force_all_ready': value}))).toEqual(
          OSS_ALL_ENABLED,
        );
      }
    });

    it('should treat empty, 0 and false (case-insensitive) as inactive', () => {
      for (const value of ['', '0', 'false', 'FALSE', 'False']) {
        expect(
          createService({
            'force_all_ready': value,
          }).isBulkDimensionConfigEnabled(),
        ).toBeFalse();
      }
    });
  });
});
