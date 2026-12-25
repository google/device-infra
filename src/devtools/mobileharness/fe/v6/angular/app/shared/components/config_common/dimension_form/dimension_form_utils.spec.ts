import {DimensionList} from '../../../../core/models/device_config_models';
import {
  formatDimensionValues,
  hasSameDimensions,
  parseDimensionValues,
  toDimensionKeyOptions,
} from './dimension_form_utils';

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

describe('hasSameDimensions', () => {
  const SUPPORTED = DimensionList.DIMENSION_LIST_SUPPORTED;
  const REQUIRED = DimensionList.DIMENSION_LIST_REQUIRED;
  const SAVED = [
    {name: 'recovery', dimensionList: SUPPORTED, values: ['wipe', 'none']},
    {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
  ];

  it('ignores the order of the dimensions and of their values', () => {
    expect(
      hasSameDimensions(
        [
          {name: 'pool', dimensionList: REQUIRED, values: ['shared']},
          {
            name: 'recovery',
            dimensionList: SUPPORTED,
            values: ['none', 'wipe'],
          },
        ],
        SAVED,
      ),
    ).toBeTrue();
  });

  it('tells dimensions with other values, or in the other list, apart', () => {
    expect(
      hasSameDimensions(
        [SAVED[0], {name: 'pool', dimensionList: REQUIRED, values: ['other']}],
        SAVED,
      ),
    ).toBeFalse();
    expect(
      hasSameDimensions(
        [
          SAVED[0],
          {name: 'pool', dimensionList: SUPPORTED, values: ['shared']},
        ],
        SAVED,
      ),
    ).toBeFalse();
    expect(hasSameDimensions([SAVED[0]], SAVED)).toBeFalse();
  });
});

describe('formatDimensionValues', () => {
  it('distinguishes a comma in one value from two values', () => {
    expect(formatDimensionValues(['lab, spare'])).toBe('"lab, spare"');
    expect(formatDimensionValues(['lab', 'spare'])).toBe('lab, spare');
  });
});

describe('parseDimensionValues', () => {
  it('keeps embedded apostrophes and unmatched quotes literal', () => {
    expect(parseDimensionValues(`it's,lab; "open,more`).values).toEqual([
      "it's",
      'lab',
      '"open',
      'more',
    ]);
  });

  it('splits on commas, semicolons and line breaks, and trims the values', () => {
    expect(parseDimensionValues(' a, b;c\nd\r\n e ,,').values).toEqual([
      'a',
      'b',
      'c',
      'd',
      'e',
    ]);
  });

  it('keeps the separators inside quotes and drops the quotes', () => {
    expect(parseDimensionValues('"a, b"; \'c;d\', e').values).toEqual([
      'a, b',
      'c;d',
      'e',
    ]);
  });

  it('tells whether a quote is still open at the end of the text', () => {
    expect(parseDimensionValues('a, "b').hasOpenQuote).toBeTrue();
    expect(parseDimensionValues('a, "b"').hasOpenQuote).toBeFalse();
    expect(parseDimensionValues("it's").hasOpenQuote).toBeFalse();
  });
});
