import {
  formatCount,
  formatCountedNoun,
  formatNames,
} from './config_format_utils';

describe('config_format_utils', () => {
  it('formats counts with US English grouping', () => {
    expect(formatCount(0)).toBe('0');
    expect(formatCount(1000)).toBe('1,000');
    expect(formatCount(2147483647)).toBe('2,147,483,647');
  });

  it('formats singular, regular plural, and custom plural nouns', () => {
    expect(formatCountedNoun(1, 'device')).toBe('1 device');
    expect(formatCountedNoun(1200, 'device')).toBe('1,200 devices');
    expect(formatCountedNoun(1, 'match', 'matches')).toBe('1 match');
    expect(formatCountedNoun(3, 'match', 'matches')).toBe('3 matches');
  });

  it('formats name lists and truncates past max', () => {
    expect(formatNames([])).toBe('');
    expect(formatNames(['a'])).toBe('a');
    expect(formatNames(['a', 'b'])).toBe('a and b');
    expect(formatNames(['a', 'b', 'c'])).toBe('a, b and c');
    expect(formatNames(['a', 'b', 'c', 'd', 'e'])).toBe('a, b, c and 2 more');
    expect(formatNames(['d1', 'd2', 'd3'], 2)).toBe('d1, d2 and 1 more');
  });
});
