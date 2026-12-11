import {DimensionList} from '../../../../core/models/device_config_models';
import {toDimensionKeyOptions} from './dimension_form_utils';

describe('toDimensionKeyOptions', () => {
  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

  it('lists the recommended keys, then the other keys that devices use', () => {
    expect(
      toDimensionKeyOptions(
        [
          {
            dimensionName: 'recovery',
            dimensionList: SUPPORTED,
            description: 'Recovery action between tests',
          },
          {dimensionName: 'pool', dimensionList: REQUIRED},
        ],
        [
          {dimensionName: 'label', dimensionList: SUPPORTED, deviceCount: 9},
          {dimensionName: 'recovery', dimensionList: SUPPORTED, deviceCount: 1},
          // Not the recommended pool, which is a Required dimension.
          {dimensionName: 'pool', dimensionList: SUPPORTED, deviceCount: 2},
        ],
      ),
    ).toEqual([
      {
        name: 'recovery',
        dimensionList: SUPPORTED,
        description: 'Recovery action between tests',
        deviceCountLabel: 'Used on 1 device',
      },
      {
        name: 'pool',
        dimensionList: REQUIRED,
        description: '',
        deviceCountLabel: '',
      },
      {
        name: 'label',
        dimensionList: SUPPORTED,
        description: '',
        deviceCountLabel: 'Used on 9 devices',
      },
      {
        name: 'pool',
        dimensionList: SUPPORTED,
        description: '',
        deviceCountLabel: 'Used on 2 devices',
      },
    ]);
  });

  it('is empty without keys', () => {
    expect(toDimensionKeyOptions([], [])).toEqual([]);
  });
});
