import {DimensionList} from '../../../core/models/device_config_models';
import {
  ApplyStep,
  getSingleApplyNote,
  normalizeApplyResult,
} from './device_config_template_apply_utils';

describe('device config template apply utils', () => {
  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const RECOVERY: ApplyStep = {
    change: {name: 'recovery', dimensionList: SUPPORTED},
    drift: {
      name: 'recovery',
      dimensionList: SUPPORTED,
      templateValues: ['wipe'],
      groups: [
        {
          devices: [
            {deviceId: 'd1', hostName: 'h1'},
            {deviceId: 'd2', hostName: 'h1'},
          ],
        },
        {devices: [{deviceId: 'd3', hostName: 'h2'}]},
      ],
      alreadyMatchesCount: 4,
    },
  };
  const LABEL: ApplyStep = {
    change: {name: 'label', dimensionList: SUPPORTED},
    drift: {
      name: 'label',
      dimensionList: SUPPORTED,
      groups: [{devices: [{deviceId: 'd1', hostName: 'h1'}]}],
    },
  };

  describe('getSingleApplyNote', () => {
    it('tells how many devices already matched and how many were left out', () => {
      expect(getSingleApplyNote(RECOVERY, 2)).toBe(
        '4 devices already matched. 1 device was excluded.',
      );
    });

    it('tells that every device matches when none was left out', () => {
      expect(getSingleApplyNote(LABEL, 1)).toBe(
        'Every updated device now matches the template.',
      );
    });
  });

  describe('normalizeApplyResult', () => {
    it('supports new-only, legacy-only, explicit zero, and empty failures with legacy errors', () => {
      expect(
        normalizeApplyResult({
          name: 'recovery',
          dimensionList: SUPPORTED,
          updatedCount: 2,
          failures: [
            {
              device: {deviceId: 'd1', hostName: 'h1'},
              error: {code: 'UNKNOWN', message: 'boom'},
            },
          ],
        }),
      ).toEqual({
        updated: 2,
        failures: [
          {
            id: 'd1',
            hostName: 'h1',
            dimensionName: 'recovery',
            reason: 'boom',
          },
        ],
      });

      expect(
        normalizeApplyResult({
          name: 'recovery',
          dimensionList: SUPPORTED,
          updatedCount: 0,
          updatedDeviceIds: ['stale'],
          failures: [],
          errors: {'d2': {code: 'UNKNOWN', message: 'legacy'}},
        }),
      ).toEqual({
        updated: 0,
        failures: [{id: 'd2', dimensionName: 'recovery', reason: 'legacy'}],
      });

      expect(
        normalizeApplyResult({
          name: 'recovery',
          dimensionList: SUPPORTED,
          updatedDeviceIds: ['d3'],
        }),
      ).toEqual({updated: 1, failures: []});
    });
  });
});
