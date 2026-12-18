import {formatPlural} from './plural_utils';

describe('formatPlural', () => {
  it('keeps the noun as it is for one', () => {
    expect(formatPlural(1, 'device')).toBe('1 device');
  });

  it('adds "s" to the noun for other counts', () => {
    expect(formatPlural(0, 'device')).toBe('0 devices');
    expect(formatPlural(12, 'host')).toBe('12 hosts');
  });

  it('groups the digits of large counts', () => {
    expect(formatPlural(1200, 'device')).toBe('1,200 devices');
  });
});
