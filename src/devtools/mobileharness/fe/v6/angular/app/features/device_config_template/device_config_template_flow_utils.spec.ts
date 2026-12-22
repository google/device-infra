import {DimensionList} from '../../core/models/device_config_models';
import {getApplyPrompt} from './device_config_template_flow_utils';

describe('getApplyPrompt', () => {
  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const SET_RECOVERY = {
    name: 'recovery',
    dimensionList: SUPPORTED,
    addedValues: ['wipe'],
  };
  const SET_LABEL = {
    name: 'label',
    dimensionList: SUPPORTED,
    keptValues: ['lab_a'],
    removedValues: ['lab_b'],
  };
  const REMOVE_POOL = {
    name: 'pool',
    dimensionList: SUPPORTED,
    removedValues: ['shared'],
  };
  const REMOVE_LABEL = {
    name: 'label',
    dimensionList: SUPPORTED,
    removedValues: ['lab_a'],
  };
  const REMOVE_RECOVERY = {
    name: 'recovery',
    dimensionList: SUPPORTED,
    removedValues: ['wipe'],
  };

  it('asks to apply one change', () => {
    expect(getApplyPrompt([SET_RECOVERY], 12)).toBe(
      'Apply this change to the 12 existing devices that differ?',
    );
    expect(getApplyPrompt([SET_RECOVERY], 1)).toBe(
      'Apply this change to the 1 existing device that differs?',
    );
    expect(getApplyPrompt([SET_RECOVERY], 1200)).toBe(
      'Apply this change to the 1,200 existing devices that differ?',
    );
  });

  it('asks to apply several changes', () => {
    expect(getApplyPrompt([SET_RECOVERY, SET_LABEL, REMOVE_POOL], 12)).toBe(
      'Apply these 3 changes to the 12 existing devices that differ? ' +
        'You review them one dimension at a time.',
    );
  });

  it('asks to remove the dimensions when all changes remove one', () => {
    expect(getApplyPrompt([REMOVE_POOL], 1)).toBe(
      'Remove pool from the 1 existing device that has it?',
    );
    expect(getApplyPrompt([REMOVE_POOL, REMOVE_LABEL], 12)).toBe(
      'Remove pool and label from the 12 existing devices that have them?',
    );
    expect(
      getApplyPrompt([REMOVE_POOL, REMOVE_LABEL, REMOVE_RECOVERY], 12),
    ).toBe(
      'Remove pool, label, and recovery from the 12 existing devices that have them?',
    );
  });
});
