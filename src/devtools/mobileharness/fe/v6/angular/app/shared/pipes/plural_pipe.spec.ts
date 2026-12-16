import {PluralPipe} from './plural_pipe';

describe('PluralPipe', () => {
  it('formats the count with its noun', () => {
    const pipe = new PluralPipe();

    expect(pipe.transform(1, 'device')).toBe('1 device');
    expect(pipe.transform(1200, 'device')).toBe('1,200 devices');
  });
});
