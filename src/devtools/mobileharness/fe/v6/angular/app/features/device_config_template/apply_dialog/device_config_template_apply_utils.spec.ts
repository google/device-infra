import {DimensionList} from '../../../core/models/device_config_models';
import {
  ApplyStep,
  getSingleApplyNote,
  toFailedResults,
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
