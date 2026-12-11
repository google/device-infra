import {DimensionList} from '../../../core/models/device_config_models';
import {
  ApplyStep,
  getApplyResultLabel,
  getSingleApplyNote,
  toApplyResults,
  toFailedResults,
} from './device_config_template_apply_utils';

describe('device config template apply utils', () => {
  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const RECOVERY: ApplyStep = {
    change: {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe']},
    drift: {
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
    change: {name: 'label', dimensionList: SUPPORTED, values: ['lab_a']},
    drift: {groups: [{devices: [{deviceId: 'd1', hostName: 'h1'}]}]},
  };

  describe('toApplyResults', () => {
    it('counts the updated devices and lists the failed ones of each step', () => {
      const [result] = toApplyResults(
        [RECOVERY],
        [
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            updatedDeviceIds: ['d1', 'd2'],
            errors: {
              'd3': {code: 'UNKNOWN', message: 'Device not found'},
              'd4': {code: 'UNKNOWN'},
            },
          },
        ],
      );

      expect(result).toEqual({
        dimensionName: 'recovery',
        isApplied: true,
        updatedCount: 2,
        failures: [
          {
            deviceId: 'd3',
            dimensionName: 'recovery',
            reason: 'Device not found',
          },
          {deviceId: 'd4', dimensionName: 'recovery', reason: 'Unknown error'},
        ],
      });
      expect(getApplyResultLabel(result)).toBe(
        '2 devices updated, 2 devices could not be updated',
      );
    });

    it('marks a step without a result as not applied', () => {
      const results = toApplyResults(
        [RECOVERY, LABEL],
        [{name: 'label', dimensionList: SUPPORTED, updatedDeviceIds: ['d1']}],
      );

      expect(results).toEqual([
        {
          dimensionName: 'recovery',
          isApplied: false,
          updatedCount: 0,
          failures: [],
        },
        {
          dimensionName: 'label',
          isApplied: true,
          updatedCount: 1,
          failures: [],
        },
      ]);
    });
  });

  describe('toFailedResults', () => {
    it('fails every device of the requested dimensions', () => {
      expect(
        toFailedResults(
          [
            {
              name: 'recovery',
              dimensionList: SUPPORTED,
              values: ['wipe'],
              devices: [{deviceId: 'd1'}, {deviceId: 'd2'}],
            },
          ],
          'Server unavailable',
        ),
      ).toEqual([
        {
          name: 'recovery',
          dimensionList: SUPPORTED,
          errors: {
            'd1': {code: 'UNKNOWN', message: 'Server unavailable'},
            'd2': {code: 'UNKNOWN', message: 'Server unavailable'},
          },
        },
      ]);
    });
  });

  describe('getApplyResultLabel', () => {
    const RESULT = {dimensionName: 'recovery', updatedCount: 0, failures: []};

    it('tells how many devices were updated', () => {
      expect(
        getApplyResultLabel({...RESULT, isApplied: true, updatedCount: 1}),
      ).toBe('1 device updated');
    });

    it('tells that a change was not applied', () => {
      expect(getApplyResultLabel({...RESULT, isApplied: false})).toBe(
        'Not applied',
      );
    });
  });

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
});
