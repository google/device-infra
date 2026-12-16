import {DimensionList} from '../../../../core/models/device_config_models';
import {toDimensionKeyOptions} from './dimension_form_utils';

describe('toDimensionKeyOptions', () => {
  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;

  it('lists the recommended keys, then the other keys that devices use', () => {
    const recovery = {
      dimensionName: 'recovery',
      dimensionList: SUPPORTED,
      description: 'Recovery action between tests',
    };
    const requiredPool = {dimensionName: 'pool', dimensionList: REQUIRED};
    const label = {
      dimensionName: 'label',
      dimensionList: SUPPORTED,
      deviceCount: 9,
    };
    // Not the recommended pool, which is a Required dimension.
    const supportedPool = {
      dimensionName: 'pool',
      dimensionList: SUPPORTED,
      deviceCount: 2,
    };

    expect(
      toDimensionKeyOptions(
        [recovery, requiredPool],
        [
          label,
          {dimensionName: 'recovery', dimensionList: SUPPORTED, deviceCount: 1},
          supportedPool,
        ],
      ),
    ).toEqual([
      {...recovery, deviceCount: 1},
      requiredPool,
      label,
      supportedPool,
    ]);
  });

  it('is empty without keys', () => {
    expect(toDimensionKeyOptions([], [])).toEqual([]);
  });
});
