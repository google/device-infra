import {getValueDiff} from './diff_chips_utils';

describe('getValueDiff', () => {
  it('splits the values into kept, removed and added ones', () => {
    expect(getValueDiff(['wipe', 'none'], ['test_harness', 'Wipe'])).toEqual({
      kept: ['wipe'],
      removed: ['none'],
      added: ['test_harness'],
    });
  });

  it('is empty when there are no values before and after', () => {
    expect(getValueDiff([], [])).toEqual({kept: [], removed: [], added: []});
  });
});
